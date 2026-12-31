package com.abdullah.snapgrab.update

import android.content.Context
import com.abdullah.snapgrab.BuildConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Telling people about a newer SnapGrab on the quality sheet, Home and the notice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatePromptTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun reset() = UpdatePrompt.resetForTest(context)

    private fun manifest(versionCode: Int = BuildConfig.VERSION_CODE + 1) = UpdateManifest(
        versionCode = versionCode,
        versionName = "9.9.9",
        abi = "arm64-v8a",
        apkUrl = "https://github.com/abulhasanatabdullah/ahgrab-releases/releases/download/v9.9.9/AHGrab.apk",
        notes = "notes",
        sha256 = "a".repeat(64),
        sizeBytes = 68_000_000,
    )

    @Test
    fun `a newer release found is offered, and kept across a restart`() {
        UpdatePrompt.remember(context, manifest())
        assertEquals(manifest(), UpdatePrompt.available(context).value)

        // A new process reads it back from the file.
        val saved = context.getSharedPreferences("update_prompt", Context.MODE_PRIVATE).getString("manifest", null)
        assertEquals(manifest(), UpdatePrompt.fromJson(saved!!))
    }

    @Test
    fun `nothing is offered when there is no newer release`() {
        UpdatePrompt.remember(context, manifest())
        UpdatePrompt.remember(context, null)
        assertNull(UpdatePrompt.available(context).value)

        UpdatePrompt.remember(context, manifest(versionCode = BuildConfig.VERSION_CODE))
        assertNull("the version already installed is not an update", UpdatePrompt.available(context).value)
    }

    @Test
    fun `a saved update is dropped once this version has caught up`() {
        context.getSharedPreferences("update_prompt", Context.MODE_PRIVATE).edit()
            .putString("manifest", UpdatePrompt.toJson(manifest(versionCode = BuildConfig.VERSION_CODE))).commit()

        assertNull(UpdatePrompt.available(context).value)
    }

    @Test
    fun `opening the app or sharing asks the server at most every six hours`() = runBlocking {
        val calls = AtomicInteger()
        val check: suspend () -> Result<UpdateManifest?> = { calls.incrementAndGet(); Result.success(manifest()) }
        val start = 1_000_000_000L

        UpdatePrompt.refreshIfDue(context, now = start, check = check)?.join()
        assertEquals(1, calls.get())
        assertEquals(manifest(), UpdatePrompt.available(context).value)

        assertNull(UpdatePrompt.refreshIfDue(context, now = start + TimeUnit.HOURS.toMillis(5), check = check))
        UpdatePrompt.refreshIfDue(context, now = start + TimeUnit.HOURS.toMillis(6), check = check)?.join()
        assertEquals(2, calls.get())
    }

    @Test
    fun `a failed check keeps what was known and never throws`() = runBlocking {
        UpdatePrompt.remember(context, manifest())
        UpdatePrompt.refreshIfDue(context, check = { Result.failure(java.io.IOException("offline")) })?.join()
        assertEquals(manifest(), UpdatePrompt.available(context).value)
    }

    @Test
    fun `later hides the Home card for three days`() {
        val now = 2_000_000_000L
        UpdatePrompt.snooze(context, now)
        val until = UpdatePrompt.snoozedUntil(context).value

        assertFalse(UpdatePrompt.showOnHome(manifest(), until, now + TimeUnit.DAYS.toMillis(2)))
        assertTrue(UpdatePrompt.showOnHome(manifest(), until, now + TimeUnit.DAYS.toMillis(3)))
        assertFalse("no update, no card", UpdatePrompt.showOnHome(null, 0L, now))
    }

    @Test
    fun `update with no install permission asks for it instead of downloading`() {
        UpdatePrompt.remember(context, manifest())
        // Robolectric's package manager does not allow installing other apps by default.
        UpdatePrompt.start(context)
        assertEquals(UpdatePrompt.Download.NeedsPermission, UpdatePrompt.download().value)

        UpdatePrompt.acknowledge()
        assertEquals(UpdatePrompt.Download.Idle, UpdatePrompt.download().value)
    }

    @Test
    fun `the notice's update tap is recognised`() {
        assertTrue(UpdateNotice.isStartUpdate(UpdateNotice.startUpdateIntent(context)))
        assertFalse(UpdateNotice.isStartUpdate(null))
    }
}
