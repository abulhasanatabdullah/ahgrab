package com.abdullah.snapgrab.core

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Posts answers to a public Google Form, which files each one as a row in the owner's
 * Google Sheet. Plain HTTPS, no SDK: the app is GPL-3, and the analytics and crash SDKs
 * on offer pull in closed-source Play services code that the licence does not allow.
 */
internal object GoogleForm {

    private const val TIMEOUT_MS = 15_000

    /** The form's POST body: `entry.N=value` pairs, url-encoded. */
    fun body(fields: List<Pair<String, String>>): String = fields.joinToString("&") { (entry, value) ->
        entry + "=" + URLEncoder.encode(value, Charsets.UTF_8.name())
    }

    /**
     * Posts to [submitUrl] (a form's `/formResponse`). Blocking; call it off the main
     * thread. True only when the form answered 200: a redirect means it now wants a
     * sign-in, and the entry was lost.
     */
    fun post(
        submitUrl: String,
        fields: List<Pair<String, String>>,
        open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    ): Boolean {
        val connection = open(URL(submitUrl))
        return try {
            connection.apply {
                requestMethod = "POST"
                instanceFollowRedirects = false
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            }
            connection.outputStream.use { it.write(body(fields).toByteArray(Charsets.UTF_8)) }
            connection.responseCode == HttpURLConnection.HTTP_OK
        } catch (_: java.io.IOException) {
            false
        } finally {
            connection.disconnect()
        }
    }
}
