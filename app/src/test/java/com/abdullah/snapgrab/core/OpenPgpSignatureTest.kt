package com.abdullah.snapgrab.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checked against a real yt-dlp release (2026.10.26): its `SHA2-256SUMS` and the
 * detached `SHA2-256SUMS.sig` exactly as published, which `gpg --verify` accepts with the
 * key from yt-dlp's `public.key`. Pure `java.security`, so no Robolectric.
 */
class OpenPgpSignatureTest {

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/ytdlp/2026.10.26/$name")) { "missing $name" }
            .use { it.readBytes() }

    private val checksums = fixture("SHA2-256SUMS")
    private val signature = fixture("SHA2-256SUMS.sig")
    private val key = EngineUpdater.signingKey

    @Test
    fun `a genuine yt-dlp release signature verifies`() {
        assertTrue(key.verify(checksums, signature))
    }

    /** The whole point: a swapped hash for the binary must not pass. */
    @Test
    fun `changing one byte of the checksums breaks the signature`() {
        val tampered = checksums.copyOf().also { it[0] = (if (it[0] == 'a'.code.toByte()) 'b' else 'a').code.toByte() }
        assertFalse(key.verify(tampered, signature))
    }

    @Test
    fun `a corrupted signature value is refused`() {
        val tampered = signature.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x01).toByte() }
        assertFalse(key.verify(checksums, tampered))
    }

    /** Byte 4 is the signature type; 0x01 (canonical text) is not what yt-dlp publishes. */
    @Test
    fun `a signature of another type is refused`() {
        val tampered = signature.copyOf().also { it[4] = 0x01 }
        assertFalse(key.verify(checksums, tampered))
    }

    @Test
    fun `truncated or junk input is false, not an exception`() {
        assertFalse(key.verify(checksums, signature.copyOf(signature.size - 10)))
        assertFalse(key.verify(checksums, ByteArray(0)))
        assertFalse(key.verify(checksums, "not a signature".toByteArray()))
    }

    @Test
    fun `trailing data after the signature packet is refused`() {
        assertFalse(key.verify(checksums, signature + byteArrayOf(0)))
    }

    @Test
    fun `a pinned key that does not hash to its fingerprint is rejected up front`() {
        val wrongFingerprint = "0".repeat(40)
        val packet = java.util.Base64.getEncoder().encodeToString(byteArrayOf(4, 0, 0, 0, 0, 1))
        assertThrows(IllegalArgumentException::class.java) {
            OpenPgpSignature.fromBase64(packet, wrongFingerprint)
        }
    }
}
