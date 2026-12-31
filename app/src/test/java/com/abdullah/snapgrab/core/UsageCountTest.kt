package com.abdullah.snapgrab.core

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UsageCountTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    // The switch's flow is a process-wide singleton; each test starts from the file.
    @Before
    @After
    fun reset() = UsagePrefs.resetForTest()

    private val posted = mutableListOf<List<Pair<String, String>>>()

    private fun send(today: String, accepted: Boolean = true, release: Boolean = true) = runBlocking {
        UsageCount.sendIfDue(context, today = today, release = release) { posted += it; accepted }
    }

    @Test
    fun `one row on the first use of a day, none for the rest of it`() {
        assertEquals(UsageCount.SendOutcome.Sent, send("2026-11-15"))
        assertEquals(UsageCount.SendOutcome.NotDue, send("2026-11-15"))
        assertEquals(1, posted.size)

        assertEquals("a new day counts again", UsageCount.SendOutcome.Sent, send("2026-11-16"))
        assertEquals(2, posted.size)
    }

    @Test
    fun `the row holds the random id and the versions, nothing else`() {
        send("2026-11-15")

        val row = posted.single().toMap()
        assertEquals(setOf(UsageForm.Entry.ID, UsageForm.Entry.APP_VERSION, UsageForm.Entry.ANDROID), row.keys)
        assertTrue(
            "the id is a random UUID",
            Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
                .matches(row.getValue(UsageForm.Entry.ID)),
        )
    }

    @Test
    fun `the id stays the same from day to day`() {
        send("2026-11-15")
        send("2026-11-16")

        assertEquals(posted[0].toMap()[UsageForm.Entry.ID], posted[1].toMap()[UsageForm.Entry.ID])
    }

    @Test
    fun `a row the form did not take is tried again the same day`() {
        assertEquals(UsageCount.SendOutcome.Failed, send("2026-11-15", accepted = false))
        assertEquals(UsageCount.SendOutcome.Sent, send("2026-11-15"))
        assertEquals(2, posted.size)
    }

    @Test
    fun `nothing is sent once the switch is off`() {
        assertTrue("on by default", UsagePrefs.isEnabled(context))
        UsagePrefs.setEnabled(context, false)
        UsagePrefs.resetForTest()

        assertFalse("the choice is kept", UsagePrefs.isEnabled(context))
        assertEquals(UsageCount.SendOutcome.NotDue, send("2026-11-15"))
        assertTrue(posted.isEmpty())
    }

    @Test
    fun `a debug build never counts`() {
        assertEquals(UsageCount.SendOutcome.NotDue, send("2026-11-15", release = false))
        assertTrue(posted.isEmpty())
    }

    @Test
    fun `due only when allowed, from a release build, and not yet sent today`() {
        assertTrue(UsageCount.shouldSend(enabled = true, release = true, lastSentDay = null, today = "2026-11-15"))
        assertTrue(UsageCount.shouldSend(enabled = true, release = true, lastSentDay = "2026-11-14", today = "2026-11-15"))
        assertFalse(UsageCount.shouldSend(enabled = true, release = true, lastSentDay = "2026-11-15", today = "2026-11-15"))
        assertFalse(UsageCount.shouldSend(enabled = false, release = true, lastSentDay = null, today = "2026-11-15"))
        assertFalse(UsageCount.shouldSend(enabled = true, release = false, lastSentDay = null, today = "2026-11-15"))
    }

    @Test
    fun `today is an ISO date`() {
        assertTrue(Regex("\\d{4}-\\d{2}-\\d{2}").matches(UsageCount.today()))
        assertNotEquals("", UsageCount.today())
    }
}
