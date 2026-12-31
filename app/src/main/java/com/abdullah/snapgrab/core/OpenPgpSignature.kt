package com.abdullah.snapgrab.core

import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/**
 * Verifies an OpenPGP v4 detached signature made by a single pinned RSA key.
 *
 * This is deliberately narrow rather than a general OpenPGP implementation: yt-dlp signs
 * its `SHA2-256SUMS` with one RSA-4096 key, so anything that is not a v4 binary-document
 * RSA signature is refused outright. Refusing is the safe failure — the engine simply
 * stays on the version it already has. The cryptography itself is the platform's own
 * `SHA*withRSA` (PKCS#1 v1.5, exactly what RFC 4880 §5.2.2 specifies), available on every
 * Android version the app supports, so no OpenPGP library is pulled in.
 */
class OpenPgpSignature(
    /** Body of the v4 public-key packet (tag 6), without its packet header. */
    publicKeyPacket: ByteArray,
    /** Upper-case hex v4 fingerprint the packet must hash to. */
    expectedFingerprint: String,
) {

    private val key: RSAPublicKey
    private val fingerprint: ByteArray

    init {
        fingerprint = v4Fingerprint(publicKeyPacket)
        require(fingerprint.toHex() == expectedFingerprint.uppercase()) {
            "pinned key does not match its fingerprint"
        }
        val reader = Reader(publicKeyPacket)
        require(reader.u8() == 4) { "not a v4 key" }
        reader.skip(4) // creation time
        require(reader.u8() == ALGO_RSA) { "not an RSA key" }
        val modulus = reader.mpi()
        val exponent = reader.mpi()
        key = KeyFactory.getInstance("RSA")
            .generatePublic(RSAPublicKeySpec(modulus, exponent)) as RSAPublicKey
    }

    /**
     * True only when [signature] (a binary detached signature, as in `SHA2-256SUMS.sig`)
     * is a valid signature over [data] by the pinned key. Malformed input is false, never
     * an exception, so a caller cannot accidentally treat a parse error as "no signature
     * to check".
     */
    fun verify(data: ByteArray, signature: ByteArray): Boolean =
        runCatching { verifyOrThrow(data, signature) }.getOrDefault(false)

    private fun verifyOrThrow(data: ByteArray, signature: ByteArray): Boolean {
        val body = signaturePacketBody(signature)
        val reader = Reader(body)

        if (reader.u8() != 4) return false
        if (reader.u8() != SIG_BINARY_DOCUMENT) return false
        if (reader.u8() != ALGO_RSA) return false
        val algorithm = JCA_HASHES[reader.u8()] ?: return false

        val hashedLength = reader.u16()
        val hashed = reader.bytes(hashedLength)
        // Only a signature that names this exact key in its *hashed* (signed) area is
        // accepted. RSA would reject another key's signature anyway; this just makes the
        // intent explicit and fails fast.
        if (!issuerFingerprints(hashed).any { it.contentEquals(fingerprint) }) return false

        reader.skip(reader.u16()) // unhashed subpackets carry nothing we rely on
        reader.skip(2) // left 16 bits of the hash, a quick-reject hint only
        val signatureValue = reader.mpi()
        if (!reader.atEnd()) return false

        // RFC 4880 §5.2.4: the document, then the signature's own version..hashed area,
        // then a trailer of 0x04 0xFF and that area's length.
        val signedPrefixLength = 6 + hashedLength
        val trailer = byteArrayOf(
            0x04, 0xFF.toByte(),
            (signedPrefixLength ushr 24).toByte(),
            (signedPrefixLength ushr 16).toByte(),
            (signedPrefixLength ushr 8).toByte(),
            signedPrefixLength.toByte(),
        )

        return Signature.getInstance(algorithm).run {
            initVerify(key)
            update(data)
            update(body, 0, signedPrefixLength)
            update(trailer)
            verify(leftPad(signatureValue, (key.modulus.bitLength() + 7) / 8))
        }
    }

    private fun issuerFingerprints(hashed: ByteArray): List<ByteArray> {
        val found = mutableListOf<ByteArray>()
        val reader = Reader(hashed)
        while (!reader.atEnd()) {
            val length = reader.subpacketLength()
            require(length >= 1) { "empty subpacket" }
            val type = reader.u8() and 0x7F
            val content = reader.bytes(length - 1)
            // Issuer fingerprint (RFC 9580 §5.2.3.35): a version byte, then the fingerprint.
            if (type == SUBPACKET_ISSUER_FINGERPRINT && content.size == 21 && content[0].toInt() == 4) {
                found += content.copyOfRange(1, 21)
            }
        }
        return found
    }

    /** Accepts exactly one signature packet, in either old or new packet format. */
    private fun signaturePacketBody(packet: ByteArray): ByteArray {
        val reader = Reader(packet)
        val ctb = reader.u8()
        require(ctb and 0x80 != 0) { "not an OpenPGP packet" }
        val tag: Int
        val length: Int
        if (ctb and 0x40 != 0) {
            tag = ctb and 0x3F
            length = reader.newFormatLength()
        } else {
            tag = (ctb ushr 2) and 0x0F
            length = when (ctb and 0x03) {
                0 -> reader.u8()
                1 -> reader.u16()
                2 -> reader.u32()
                else -> error("indeterminate length")
            }
        }
        require(tag == TAG_SIGNATURE) { "not a signature packet" }
        val body = reader.bytes(length)
        require(reader.atEnd()) { "trailing data after the signature" }
        return body
    }

    private class Reader(private val data: ByteArray) {
        private var position = 0

        fun atEnd() = position == data.size

        fun u8(): Int {
            require(position < data.size) { "truncated" }
            return data[position++].toInt() and 0xFF
        }

        fun u16() = (u8() shl 8) or u8()

        fun u32(): Int {
            val value = (u16().toLong() shl 16) or u16().toLong()
            require(value <= Int.MAX_VALUE) { "length too large" }
            return value.toInt()
        }

        fun bytes(count: Int): ByteArray {
            require(count >= 0 && count <= data.size - position) { "truncated" }
            return data.copyOfRange(position, position + count).also { position += count }
        }

        fun skip(count: Int) {
            bytes(count)
        }

        fun mpi(): BigInteger {
            val bits = u16()
            return BigInteger(1, bytes((bits + 7) / 8))
        }

        fun newFormatLength(): Int {
            val first = u8()
            return when {
                first < 192 -> first
                first < 224 -> ((first - 192) shl 8) + u8() + 192
                first == 255 -> u32()
                else -> error("partial lengths are not supported")
            }
        }

        /** Subpacket lengths use the new-format scheme, minus partial lengths. */
        fun subpacketLength(): Int = newFormatLength()
    }

    companion object {
        private const val TAG_SIGNATURE = 2
        private const val SIG_BINARY_DOCUMENT = 0x00
        private const val ALGO_RSA = 1
        private const val SUBPACKET_ISSUER_FINGERPRINT = 33

        /** RFC 4880 §9.4 hash ids. SHA-1 and MD5 are left out on purpose. */
        private val JCA_HASHES = mapOf(
            8 to "SHA256withRSA",
            9 to "SHA384withRSA",
            10 to "SHA512withRSA",
        )

        fun fromBase64(publicKeyPacket: String, expectedFingerprint: String) =
            OpenPgpSignature(Base64.getDecoder().decode(publicKeyPacket), expectedFingerprint)

        /** RFC 4880 §12.2: SHA-1 over 0x99, a two-byte length, and the key packet body. */
        internal fun v4Fingerprint(packet: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-1").run {
                update(0x99.toByte())
                update((packet.size ushr 8).toByte())
                update(packet.size.toByte())
                digest(packet)
            }

        private fun leftPad(value: BigInteger, length: Int): ByteArray {
            val raw = value.toByteArray().let { if (it.size > 1 && it[0].toInt() == 0) it.copyOfRange(1, it.size) else it }
            require(raw.size <= length) { "signature longer than the modulus" }
            return ByteArray(length - raw.size) + raw
        }

        private fun ByteArray.toHex() = joinToString("") { "%02X".format(it) }
    }
}
