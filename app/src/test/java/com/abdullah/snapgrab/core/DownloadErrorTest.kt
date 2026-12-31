package com.abdullah.snapgrab.core

import android.content.Context
import com.abdullah.snapgrab.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * These rules match substrings of yt-dlp's real stderr, so they break on *phrasing*
 * rather than on meaning — which makes them exactly the kind of thing that looks correct
 * and silently is not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadErrorTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun describe(raw: String) = DownloadError.describe(context, raw)
    private fun expected(res: Int) = context.getString(res)

    /**
     * The regression. yt-dlp writes "Video unavailable" as a heading *and* "This video is
     * unavailable" as a sentence; the first version of these rules only matched the
     * former, so the most common phrasing of all fell through to raw text. It took a
     * device round trip to notice — this is the test that replaces that round trip.
     */
    @Test
    fun `both phrasings of an unavailable video map to the same message`() {
        assertEquals(
            expected(R.string.error_video_gone),
            describe("ERROR: [youtube] aaaaaaaaaaa: This video is unavailable"),
        )
        assertEquals(
            expected(R.string.error_video_gone),
            describe("ERROR: [youtube] abc: Video unavailable"),
        )
    }

    @Test
    fun `a forbidden response on a stale engine points at the engine updater first`() {
        assertEquals(
            expected(R.string.error_forbidden),
            DownloadError.describe(
                context,
                "ERROR: unable to download video data: HTTP Error 403: Forbidden",
                engineIsCurrent = false,
            ),
        )
    }

    /**
     * Observed on device: every YouTube attempt returned 403 while the engine was already
     * the newest yt-dlp, and "tap Update now" could not help. The site was refusing the
     * client, which signing in can fix.
     */
    @Test
    fun `a forbidden response on a current engine does not send the user to update`() {
        val message = DownloadError.describe(
            context,
            "ERROR: unable to download video data: HTTP Error 403: Forbidden",
            engineIsCurrent = true,
        )
        assertEquals(expected(R.string.error_forbidden_engine_current), message)
        assertTrue(!message.contains("Update now"))
    }

    @Test
    fun `an extractor failure points at the engine updater`() {
        assertEquals(
            expected(R.string.error_engine_stale),
            describe("ERROR: Unable to extract nsig function name"),
        )
    }

    /** With no successful check recorded, the engine cannot be assumed current. */
    @Test
    fun `an engine that was never checked is not treated as current`() {
        assertTrue(!DownloadError.engineLooksCurrent(context))
        EnginePrefs.recordSuccess(context, "2026.10.26")
        assertTrue(DownloadError.engineLooksCurrent(context))
    }

    @Test
    fun `a gated video points at signing in`() {
        assertEquals(
            expected(R.string.error_needs_sign_in),
            describe("ERROR: Sign in to confirm your age. This video may be inappropriate."),
        )
        assertEquals(
            expected(R.string.error_needs_sign_in),
            describe("ERROR: Private video. Sign in if you've been granted access."),
        )
    }

    /**
     * Seen on an emulator, 2026-11-15: yt-dlp writes "you’re" with a typographic
     * apostrophe, which the "you're" marker missed, so the raw English text reached a
     * Bengali screen.
     */
    @Test
    fun `a curly apostrophe still matches`() {
        assertEquals(
            expected(R.string.error_needs_sign_in),
            describe(
                "ERROR: [youtube] jNQXAC9IVRw: Sign in to confirm you’re not a bot. " +
                    "This helps protect our community.",
            ),
        )
    }

    /** Seen on an emulator, 2026-11-15, for a public Vimeo link. */
    @Test
    fun `a site that needs a login for its web client points at signing in`() {
        assertEquals(
            expected(R.string.error_needs_sign_in),
            describe(
                "ERROR: [vimeo] 76979871: The web client only works when logged-in. Use --cookies, " +
                    "--cookies-from-browser, --username and --password, --netrc-cmd, or --netrc (vimeo) " +
                    "to provide account credentials.",
            ),
        )
    }

    @Test
    fun `rate limiting is distinguished from a dead link`() {
        assertEquals(
            expected(R.string.error_rate_limited),
            describe("ERROR: Unable to download API page: HTTP Error 429: Too Many Requests"),
        )
    }

    @Test
    fun `a link with nothing behind it says so`() {
        assertEquals(
            expected(R.string.error_nothing_to_download),
            describe("ERROR: Unsupported URL: https://example.com/"),
        )
    }

    @Test
    fun `a fragment the site will not give says part of the video is missing`() {
        val gaveUp = "[download] Got error: HTTP Error 404: Not Found. Giving up after 10 retries\nERROR: \n"
        listOf(
            "ERROR: fragment 11 not found, unable to continue",
            "ERROR: write to closed file",
            "ERROR: Unable to download video: [Errno 2] No such file or directory: '/work/job_1/v.mp4.part-Frag11'",
        ).forEach { last ->
            assertEquals(last, expected(R.string.error_missing_part), describe(gaveUp + last))
            assertFalse(last, DownloadError.isNetworkFailure(gaveUp + last))
        }
    }

    @Test
    fun `connection failures are reported as connection failures`() {
        assertEquals(
            expected(R.string.error_offline),
            describe("ERROR: unable to download video data: <urlopen error timed out>"),
        )
    }

    @Test
    fun `a full disk is not reported as a network problem`() {
        assertEquals(
            expected(R.string.error_no_space),
            describe("ERROR: unable to write data: No space left on device"),
        )
    }

    /**
     * 403 is a site problem with a completely different fix from a dropped connection, so
     * it has to win when a message mentions both.
     */
    @Test
    fun `403 is matched before the generic network rules`() {
        assertEquals(
            expected(R.string.error_forbidden),
            DownloadError.describe(
                context,
                "ERROR: HTTP Error 403: Forbidden (connection reset)",
                engineIsCurrent = false,
            ),
        )
    }

    /** A sign-in demand that arrives as a 403 is still a sign-in problem. */
    @Test
    fun `a sign-in message wins over the 403 it came with`() {
        assertEquals(
            expected(R.string.error_needs_sign_in),
            describe("ERROR: HTTP Error 403: Sign in to confirm you're not a bot"),
        )
    }

    /**
     * Replacing an unrecognised failure with a generic apology would throw away the only
     * clue a bug report carries, so the real text has to survive.
     */
    @Test
    fun `an unrecognised failure keeps yt-dlp's own words`() {
        val result = describe("ERROR: something entirely new went wrong in the extractor")
        assertTrue(result, result.contains("something entirely new went wrong"))
    }

    @Test
    fun `the ERROR line is preferred over surrounding noise`() {
        val result = describe(
            """
            Traceback (most recent call last):
              File "yt_dlp/extractor.py", line 1
            ERROR: the line that actually matters
            some trailing noise
            """.trimIndent()
        )
        assertEquals("the line that actually matters", result)
    }

    @Test
    fun `empty and null input fall back to the generic message`() {
        assertEquals(expected(R.string.error_generic), describe(""))
        assertEquals(expected(R.string.error_generic), DownloadError.describe(context, null))
    }

    @Test
    fun `matching ignores case`() {
        assertEquals(
            expected(R.string.error_video_gone),
            describe("error: THIS VIDEO IS UNAVAILABLE"),
        )
    }

    // ---- what is worth trying again by itself ----

    @Test
    fun `connection failures are network failures`() {
        listOf(
            "ERROR: unable to download video data: <urlopen error [Errno 101] Network is unreachable>",
            "ERROR: <urlopen error [Errno 7] No address associated with hostname>",
            "ERROR: [Errno -3] Temporary failure in name resolution",
            "ERROR: unable to download video data: The read operation timed out",
            "ERROR: [Errno 104] Connection reset by peer",
            "ERROR: [Errno 103] Software caused connection abort",
            "ERROR: Remote end closed connection without response",
            "ERROR: IncompleteRead(1048576 bytes read, 2097152 more expected)",
            "ERROR: Unable to connect to proxy",
            "[download] Got error: Downloaded 106596 bytes, expected 213192 bytes. Giving up after 10 retries\n" +
                "ERROR: fragment 11 not found, unable to continue",
        ).forEach { raw ->
            assertTrue(raw, DownloadError.isNetworkFailure(raw))
            assertEquals(raw, expected(R.string.error_offline), describe(raw))
        }
    }

    @Test
    fun `everything else, and the more specific, is not`() {
        listOf(
            "ERROR: unable to download video data: HTTP Error 403: Forbidden",
            "ERROR: HTTP Error 403: Forbidden (read timed out)",
            "ERROR: [youtube] abc: Video unavailable",
            "ERROR: Sign in to confirm you're not a bot",
            "ERROR: unable to write data: [Errno 28] No space left on device",
            "ERROR: HTTP Error 429: Too Many Requests",
            "ERROR: Unsupported URL: https://example.test",
            "ERROR: something nobody has seen before",
            "",
        ).forEach { raw -> assertFalse(raw, DownloadError.isNetworkFailure(raw)) }
        assertFalse(DownloadError.isNetworkFailure(null))
    }
}
