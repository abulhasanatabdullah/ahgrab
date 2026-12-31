package com.abdullah.snapgrab

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Lint already fails CI on a string missing from values-bn. What it cannot see is
 * meaning: several messages tell the user which button to press, and a message that
 * names a button by anything other than its real label sends them looking for
 * something that is not on screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalizationTest {

    private fun context(): Context = RuntimeEnvironment.getApplication()

    @Test
    @Config(qualifiers = "bn")
    fun `bengali resources are picked up for a bengali locale`() {
        assertEquals("হোম", context().getString(R.string.tab_home))
        assertEquals("ডাউনলোড", context().getString(R.string.tab_downloads))
    }

    @Test
    fun `english stays the default`() {
        assertEquals("Home", context().getString(R.string.tab_home))
    }

    @Test
    @Config(qualifiers = "bn")
    fun `bengali messages name the buttons by their bengali labels`() {
        assertMessagesNameTheirButtons(context())
    }

    @Test
    fun `english messages name the buttons by their english labels`() {
        assertMessagesNameTheirButtons(context())
    }

    /** A link that arrives without a title is saved under a title in the user's language. */
    @Test
    @Config(qualifiers = "bn")
    fun `the fallback title for an untitled download is translated`() {
        assertEquals("ভিডিও", context().getString(R.string.download_untitled))
    }

    /** The brand stays as it is in every language. */
    @Test
    @Config(qualifiers = "bn")
    fun `the app name is not translated`() {
        assertEquals("AHGrab", context().getString(R.string.app_name))
    }

    private fun assertMessagesNameTheirButtons(context: Context) {
        val update = context.getString(R.string.home_update_engine)
        val retry = context.getString(R.string.action_retry)
        val resume = context.getString(R.string.action_resume)

        listOf(R.string.error_engine_stale, R.string.error_forbidden).forEach { id ->
            assertContains(context.getString(id), update)
        }
        listOf(
            R.string.error_save,
            R.string.error_storage_permission,
            R.string.error_folder_needs_permission,
            R.string.error_folder_and_default,
            R.string.error_mp3_no_space, R.string.error_mp3_save,
            R.string.error_mp3_folder_and_default,
        ).forEach { id ->
            assertContains(context.getString(id), retry)
        }

        // The picked-folder messages send the user to the screen where it is chosen.
        listOf(
            R.string.status_folder_fallback_permission,
            R.string.error_folder_needs_permission,
            R.string.file_no_access,
            R.string.mp3_started_folder,
        ).forEach { id ->
            assertContains(context.getString(id), context.getString(R.string.settings_title))
        }
        assertContains(context.getString(R.string.status_paused_time_limit), resume)

        // "Waiting for Wi-Fi" points at the setting by its title and its screen's title.
        val waiting = context.getString(R.string.status_waiting_wifi)
        assertContains(waiting, context.getString(R.string.settings_wifi_only))
        assertContains(waiting, context.getString(R.string.settings_title))

        // "Couldn't find this video's link" sends the user back to the browser's button.
        assertContains(
            context.getString(R.string.browser_playing_not_found_message),
            context.getString(R.string.browser_download),
        )

        // The space warning names the button that downloads despite it.
        assertContains(
            context.getString(R.string.low_space_message),
            context.getString(R.string.low_space_download_anyway),
        )

        // The opposite case: once the engine is current, updating cannot help, so that
        // message must not send anyone to the update button.
        val current = context.getString(R.string.error_forbidden_engine_current)
        assertTrue("\"$current\" should not mention \"$update\"", !current.contains(update))
    }

    private fun assertContains(message: String, label: String) =
        assertTrue("\"$message\" should name the button \"$label\"", message.contains(label))
}
