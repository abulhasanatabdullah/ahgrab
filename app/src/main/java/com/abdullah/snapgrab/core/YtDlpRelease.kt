package com.abdullah.snapgrab.core

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** One published yt-dlp release, as the GitHub releases API describes it. */
data class YtDlpRelease(
    val version: String,
    val binaryUrl: String,
    val checksumsUrl: String,
    val signatureUrl: String,
) {
    companion object {
        const val BINARY = "yt-dlp"
        const val CHECKSUMS = "SHA2-256SUMS"
        const val SIGNATURE = "SHA2-256SUMS.sig"

        private const val DOWNLOAD_ROOT = "https://github.com/yt-dlp/yt-dlp/releases/download/"
        private val VERSION = Regex("""^\d{4}\.\d{2}\.\d{2}(\.\d+)?$""")

        /**
         * Reads `releases/latest`. Every asset URL has to sit under this exact release's
         * own download path: the JSON is only trusted to say *which* release is current,
         * never to send the download somewhere else.
         */
        fun parse(json: String): YtDlpRelease {
            val root = JSONObject(json)
            val tag = root.getString("tag_name")
            require(VERSION.matches(tag)) { "unexpected release tag" }

            val assets = root.getJSONArray("assets")
            val urls = buildMap {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    put(asset.getString("name"), asset.getString("browser_download_url"))
                }
            }
            fun asset(name: String): String {
                val url = urls[name] ?: error("release has no $name")
                require(url == "$DOWNLOAD_ROOT$tag/$name") { "$name points outside the release" }
                return url
            }
            return YtDlpRelease(
                version = tag,
                binaryUrl = asset(BINARY),
                checksumsUrl = asset(CHECKSUMS),
                signatureUrl = asset(SIGNATURE),
            )
        }

        /**
         * The SHA-256 the signed checksum file lists for [name], lower-case, or null.
         * The match is on the whole file name: `yt-dlp` must not pick up `yt-dlp.tar.gz`
         * or `yt-dlp_linux`.
         */
        fun checksumFor(checksums: String, name: String = BINARY): String? =
            checksums.lineSequence()
                .map { it.trim() }
                .mapNotNull { line ->
                    val hash = line.substringBefore(' ')
                    val file = line.substringAfter(' ', "").trim().removePrefix("*")
                    if (file == name && hash.length == 64 && hash.all { it.isHexDigit() }) {
                        hash.lowercase()
                    } else {
                        null
                    }
                }
                .firstOrNull()

        /**
         * True when [candidate] is a strictly later release than [current]. Versions are
         * dates with an optional hotfix counter (`2026.10.26`, `2026.10.26.1`), compared
         * numerically. Anything unparseable is never "newer" — a refusal keeps the engine
         * on what it has, which is the safe direction.
         */
        fun isNewer(candidate: String, current: String?): Boolean {
            val next = parts(candidate) ?: return false
            val now = current?.let(::parts) ?: return true
            for (i in 0 until maxOf(next.size, now.size)) {
                val a = next.getOrElse(i) { 0 }
                val b = now.getOrElse(i) { 0 }
                if (a != b) return a > b
            }
            return false
        }

        private fun parts(version: String): List<Int>? =
            version.takeIf { VERSION.matches(it) }?.split('.')?.map { it.toInt() }

        private fun Char.isHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        /**
         * The `__version__` baked into a yt-dlp zipapp, or null.
         *
         * The release binary is a zip with a `#!/usr/bin/env python3` line in front of it,
         * so this skips to the first local-file header and reads entries from there rather
         * than trusting the platform's ZipFile to cope with the prefix.
         */
        fun readVersion(file: File): String? = runCatching {
            file.inputStream().buffered().use { readVersion(it) }
        }.getOrNull()

        internal fun readVersion(raw: InputStream): String? {
            val input = if (raw.markSupported()) raw else raw.buffered()
            if (!skipToZip(input)) return null
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: return null
                    if (entry.name == "yt_dlp/version.py") {
                        val source = zip.readBytes().decodeToString()
                        return Regex("""__version__\s*=\s*['"]([^'"]+)['"]""")
                            .find(source)?.groupValues?.get(1)
                    }
                }
            }
        }

        /** Consumes [input] up to (not including) the first `PK\u0003\u0004`. */
        private fun skipToZip(input: InputStream): Boolean {
            input.mark(MAX_PREFIX)
            var matched = 0
            var consumed = 0
            while (consumed < MAX_PREFIX) {
                val b = input.read()
                if (b == -1) return false
                consumed++
                matched = when {
                    b == LOCAL_HEADER[matched] -> matched + 1
                    b == LOCAL_HEADER[0] -> 1
                    else -> 0
                }
                if (matched == LOCAL_HEADER.size) {
                    input.reset()
                    input.skip((consumed - LOCAL_HEADER.size).toLong())
                    return true
                }
            }
            return false
        }

        private val LOCAL_HEADER = intArrayOf(0x50, 0x4B, 0x03, 0x04)

        /** The shebang prefix is one short line; a megabyte of junk is not a zipapp. */
        private const val MAX_PREFIX = 4096
    }
}
