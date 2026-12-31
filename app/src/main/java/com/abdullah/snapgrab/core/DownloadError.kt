package com.abdullah.snapgrab.core

import android.content.Context
import com.abdullah.snapgrab.R
import java.util.concurrent.TimeUnit

/**
 * Turns yt-dlp's stderr into something a person can act on.
 *
 * yt-dlp writes for a terminal, so a failure arrives as a wall of Python-flavoured text
 * that says what broke rather than what to do about it, and the user is left thinking
 * the app is broken.
 *
 * The rules below deliberately map to an *action*. Where there is nothing useful to
 * suggest, the raw text is passed through rather than replaced by a vague reassurance:
 * a developer reading a bug report is better served by the real message than by
 * "something went wrong".
 */
object DownloadError {

    /** An engine checked this recently is treated as current (see [EnginePrefs]). */
    private val ENGINE_FRESH_FOR_MS = TimeUnit.DAYS.toMillis(1)

    private class Rule(
        /** Which message to show, given whether the engine is known to be up to date. */
        val message: (engineIsCurrent: Boolean) -> Int,
        val markers: List<String>,
    )

    private fun rule(message: Int, vararg markers: String) = Rule({ message }, markers.toList())

    /**
     * The connection itself failed: the one kind of failure worth trying again by itself
     * a little later ([isNetworkFailure]).
     */
    private val OFFLINE = rule(
        R.string.error_offline,
        "unable to connect",
        "getaddrinfo",
        "name or service not known",
        "temporary failure in name resolution",
        // Android's own wording for a failed DNS lookup (errno 7).
        "no address associated with hostname",
        "network is unreachable",
        "connection reset",
        // Also matches Android's "Software caused connection abort".
        "connection abort",
        "timed out",
        "connection refused",
        "remote end closed connection",
        "incompleteread",
        // A fragment cut off part way: "Downloaded 100 bytes, expected 200 bytes".
        "bytes, expected",
    )

    /**
     * Matched in order, so the specific comes before the general. `403` in particular has
     * to be tested before the generic network rules, since it is a *site* problem rather
     * than a connection one and has a completely different fix.
     */
    private val RULES: List<Rule> = listOf(
        // Cookies are the fix, and the app already has the machinery — the browser just
        // has to be used for the sign-in first.
        rule(
            R.string.error_needs_sign_in,
            "sign in to confirm your age",
            "sign in to confirm you're not a bot",
            "confirm you're not a bot",
            "login required",
            "only works when logged-in",
            "requires authentication",
            "members-only",
            "join this channel",
            "private video",
            "this video is available to this channel's members",
        ),
        rule(
            R.string.error_video_gone,
            // Both orderings, because yt-dlp uses "Video unavailable" as a bare heading
            // and "This video is unavailable" as a sentence, and matching only the first
            // let the most common phrasing of all fall through to the raw text.
            "video unavailable",
            "video is unavailable",
            "has been removed",
            "no longer available",
            "account associated with this video has been terminated",
        ),
        rule(
            R.string.error_geo_blocked,
            "not available in your country",
            "geo restricted",
            "geo-restricted",
            "blocked it in your country",
            "not available from your location",
        ),
        rule(
            R.string.error_is_live,
            "is live",
            "live event will begin",
            "this live event",
        ),
        rule(
            R.string.error_rate_limited,
            "http error 429",
            "too many requests",
        ),
        // A 403 has two common causes with different fixes: a stale extractor (update the
        // engine) or the site refusing this client (sign in, or wait). Telling the user to
        // update an engine that is already current was observed on device and sent them
        // round in circles, so the advice depends on what we know about the engine.
        Rule(
            message = { engineIsCurrent ->
                if (engineIsCurrent) R.string.error_forbidden_engine_current else R.string.error_forbidden
            },
            markers = listOf("http error 403", "403: forbidden"),
        ),
        // Failures to read the site's player are the extractor's own: only a newer
        // yt-dlp fixes those.
        rule(
            R.string.error_engine_stale,
            "unable to extract",
            "failed to extract",
            "nsig",
            "signature extraction",
            "unable to parse",
            "player response",
        ),
        rule(
            R.string.error_no_space,
            "no space left",
            "enospc",
            "not enough space",
        ),
        OFFLINE,
        // A piece of an HLS or DASH video that the site would not give. yt-dlp words it
        // three ways; with fragments fetched in parallel it can also trip over itself.
        rule(
            R.string.error_missing_part,
            "not found, unable to continue",
            "write to closed file",
            ".part-frag",
        ),
        rule(
            R.string.error_nothing_to_download,
            "unsupported url",
            "no video formats found",
            "requested format is not available",
            "there's no video",
            "no media found",
        ),
        rule(
            R.string.error_convert_failed,
            "postprocessing",
            "ffmpeg exited",
            "conversion failed",
        ),
    )

    /** True when the engine updater confirmed the newest yt-dlp within the last day. */
    fun engineLooksCurrent(context: Context): Boolean =
        !EnginePrefs.isStale(context, ENGINE_FRESH_FOR_MS)

    /**
     * [raw] is yt-dlp's own output. Returns a message for the downloads list — a mapped
     * one when the failure is recognised, otherwise the most useful line of the original.
     */
    fun describe(
        context: Context,
        raw: String?,
        engineIsCurrent: Boolean = engineLooksCurrent(context),
    ): String {
        val text = raw.orEmpty()
        matching(text)?.let { rule -> return context.getString(rule.message(engineIsCurrent)) }
        return fallback(context, text)
    }

    /**
     * True when [raw] says the connection failed (no network, a timeout, a reset) and
     * nothing more specific: a 403, a missing video or a full disk is that problem even
     * with a timeout in the same output, and trying again would not fix it.
     */
    fun isNetworkFailure(raw: String?): Boolean = matching(raw.orEmpty()) === OFFLINE

    /** The first rule whose markers appear in [text], in [RULES]' order. */
    private fun matching(text: String): Rule? {
        if (text.isBlank()) return null
        // yt-dlp sometimes writes a typographic apostrophe ("you’re"); the markers use '.
        val haystack = text.lowercase().replace('’', '\'')
        return RULES.firstOrNull { rule -> rule.markers.any { it in haystack } }
    }

    /**
     * No rule matched, so show what yt-dlp actually said. Its ERROR line carries the real
     * reason; everything around it is stack noise.
     */
    private fun fallback(context: Context, raw: String): String {
        val line = raw.lineSequence().firstOrNull { it.contains("ERROR", ignoreCase = true) }
            ?: raw.lineSequence().lastOrNull { it.isNotBlank() }
            ?: return context.getString(R.string.error_generic)

        return SensitiveDataRedactor.redact(line.replace("ERROR:", "").trim())
            .ifBlank { context.getString(R.string.error_generic) }
    }
}
