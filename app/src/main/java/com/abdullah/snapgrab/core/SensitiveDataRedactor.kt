package com.abdullah.snapgrab.core

/** Removes credentials and private URL material before data reaches logs or the UI. */
object SensitiveDataRedactor {

    private val url = Regex("""https?://[^\s<>\"']+""", RegexOption.IGNORE_CASE)

    /** `Bearer <token>`, wherever it appears (usually after `Authorization:`). */
    private val bearer = Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]+""")

    /**
     * `name=value` or `name: value`. The separator is required: without it, "sig" and
     * "session" matched as bare prefixes, and the message the user reads turned
     * "Sign in to confirm…" into "sig=<redacted> in to confirm…". The name must end at a
     * word boundary for the same reason ("sessions", "tokens" are just words).
     */
    private val credentials = Regex(
        """(?i)\b(cookie|authorization|token|access_token|refresh_token|signature|sig|password|session|sid)\b\s*[=:]\s*(?!<redacted)[^\s,;&]+""",
    )

    /**
     * A whole `Cookie:` / `Set-Cookie:` header. Its value is `a=1; b=2; …`, and the
     * general rule below stops at the first `;`, which used to leave every cookie after
     * the first one in the text. It ends at a `)` or `,` (where the message quoting the
     * header goes on), so the rest of the line survives; the last character taken is
     * never a space, so neither does the gap before it.
     */
    private val cookieHeader = Regex("""(?i)\b(set-cookie|cookie)\s*:\s*[^\r\n),]*[^\s),]""")

    /**
     * The query of a URL that arrives without its scheme and host, as Python's network
     * errors quote it (`… with url: /videoplayback?expire=…&ip=…`). Its parameters carry
     * signing tokens and the phone's own IP address.
     */
    private val pathQuery = Regex("""(/[^\s?"'<>]*)\?[^\s"'<>]+""")

    /** A bare IPv4 address, such as the phone's own in a CDN error. */
    private val ipv4 = Regex("""(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.])""")

    fun redact(value: String?): String {
        if (value.isNullOrBlank()) return ""
        return value
            .replace(url, "<redacted-url>")
            .replace(cookieHeader, "${'$'}1: <redacted>")
            .replace(pathQuery, "${'$'}1?<redacted>")
            .replace(ipv4, "<redacted-ip>")
            .replace(bearer, "Bearer <redacted>")
            .replace(credentials, "${'$'}1=<redacted>")
            .take(180)
    }
}
