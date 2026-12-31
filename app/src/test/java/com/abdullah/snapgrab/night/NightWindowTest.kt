package com.abdullah.snapgrab.night

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** When the night is, and when it next starts and ends. Pure java.time, no Android. */
class NightWindowTest {

    private val dhaka = ZoneId.of("Asia/Dhaka")

    private fun at(date: String, time: String, zone: ZoneId = dhaka): ZonedDateTime =
        LocalDateTime.parse("${date}T$time:00").atZone(zone)

    private fun minute(h: Int, m: Int = 0) = h * 60 + m

    private val oneToSeven = NightWindow(minute(1), minute(7))

    @Test
    fun `the default night is 1 AM to 7 AM`() {
        assertEquals(oneToSeven, NightWindow(NightWindow.DEFAULT_START, NightWindow.DEFAULT_END))
    }

    @Test
    fun `inside from the start to just before the end`() {
        assertFalse(oneToSeven.isInside(at("2026-11-15", "00:59")))
        assertTrue(oneToSeven.isInside(at("2026-11-15", "01:00")))
        assertTrue(oneToSeven.isInside(at("2026-11-15", "06:59")))
        assertFalse(oneToSeven.isInside(at("2026-11-15", "07:00")))
        assertFalse(oneToSeven.isInside(at("2026-11-15", "23:30")))
    }

    @Test
    fun `picked in the evening, it starts after midnight on the next date`() {
        val now = at("2026-11-15", "21:00")
        assertEquals(at("2026-11-16", "01:00"), oneToSeven.nextStart(now))
        assertEquals(at("2026-11-16", "07:00"), oneToSeven.nextEnd(now))
    }

    @Test
    fun `picked after midnight but before the start, it starts the same date`() {
        val now = at("2026-11-16", "00:30")
        assertEquals(at("2026-11-16", "01:00"), oneToSeven.nextStart(now))
        assertEquals(at("2026-11-16", "07:00"), oneToSeven.nextEnd(now))
    }

    @Test
    fun `during the night the next start is tomorrow and the end is this morning`() {
        val now = at("2026-11-16", "03:00")
        assertEquals(at("2026-11-17", "01:00"), oneToSeven.nextStart(now))
        assertEquals(at("2026-11-16", "07:00"), oneToSeven.nextEnd(now))
    }

    @Test
    fun `at the start itself the next start is the following day`() {
        // The alarm that fired at 01:00 sets the next one for tomorrow, not for now.
        val now = at("2026-11-16", "01:00")
        assertEquals(at("2026-11-17", "01:00"), oneToSeven.nextStart(now))
    }

    @Test
    fun `an end earlier than the start crosses midnight`() {
        val night = NightWindow(minute(23), minute(6))
        assertTrue(night.isInside(at("2026-11-15", "23:00")))
        assertTrue(night.isInside(at("2026-11-16", "00:10")))
        assertTrue(night.isInside(at("2026-11-16", "05:59")))
        assertFalse(night.isInside(at("2026-11-16", "06:00")))
        assertFalse(night.isInside(at("2026-11-16", "22:59")))
        assertEquals(7 * 60, night.lengthMinutes)

        val evening = at("2026-11-15", "22:00")
        assertEquals(at("2026-11-15", "23:00"), night.nextStart(evening))
        assertEquals(at("2026-11-16", "06:00"), night.nextEnd(evening))
    }

    @Test
    fun `a start late at night with an early end works across the date line too`() {
        // 07:00 to 01:00: an eighteen-hour "night", taken at its word.
        val long = NightWindow(minute(7), minute(1))
        assertTrue(long.isInside(at("2026-11-15", "12:00")))
        assertTrue(long.isInside(at("2026-11-16", "00:59")))
        assertFalse(long.isInside(at("2026-11-16", "01:00")))
    }

    @Test
    fun `without an end nothing is ever stopped, and the six hours after the start count as night`() {
        val open = NightWindow(minute(1), null)
        assertNull(open.nextEnd(at("2026-11-15", "03:00")))
        assertTrue(open.isInside(at("2026-11-15", "01:00")))
        assertTrue(open.isInside(at("2026-11-15", "06:59")))
        assertFalse(open.isInside(at("2026-11-15", "07:00")))
        assertFalse(open.isInside(at("2026-11-15", "00:59")))
    }

    @Test
    fun `an end equal to the start counts as no end`() {
        val same = NightWindow(minute(1), minute(1))
        assertNull(same.effectiveEnd)
        assertNull(same.nextEnd(at("2026-11-15", "03:00")))
        assertTrue(same.isInside(at("2026-11-15", "02:00")))
    }

    @Test
    fun `minutes count, not just hours`() {
        val night = NightWindow(minute(0, 30), minute(6, 45))
        assertFalse(night.isInside(at("2026-11-15", "00:29")))
        assertTrue(night.isInside(at("2026-11-15", "00:30")))
        assertTrue(night.isInside(at("2026-11-15", "06:44")))
        assertFalse(night.isInside(at("2026-11-15", "06:45")))
        assertEquals(at("2026-11-15", "00:30"), night.nextStart(at("2026-11-14", "23:59")))
    }

    @Test
    fun `times are the phone's local time in whatever zone it is in`() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        val now = at("2026-11-15", "21:00", kolkata)
        val start = oneToSeven.nextStart(now)
        assertEquals(kolkata, start.zone)
        assertEquals(1, start.hour)
        // The same instant in Dhaka is 01:30 there, half an hour into Dhaka's night.
        assertTrue(oneToSeven.isInside(start.withZoneSameInstant(dhaka)))
        assertEquals(at("2026-11-16", "01:30"), start.withZoneSameInstant(dhaka))
    }

    @Test
    fun `a zone without DST keeps a fixed offset all year`() {
        // Bangladesh has had no DST since 2009: 1 AM is 19:00 UTC in January and in July.
        val january = oneToSeven.nextStart(at("2026-01-10", "12:00"))
        val july = oneToSeven.nextStart(at("2026-07-10", "12:00"))
        assertEquals(19, january.withZoneSameInstant(ZoneId.of("UTC")).hour)
        assertEquals(19, july.withZoneSameInstant(ZoneId.of("UTC")).hour)
    }

    @Test
    fun `a start in a DST gap lands just after the gap`() {
        // New York springs forward at 02:00 on 8 March 2026: 02:30 does not exist.
        val ny = ZoneId.of("America/New_York")
        val night = NightWindow(minute(2, 30), minute(7))
        val start = night.nextStart(at("2026-03-07", "22:00", ny))
        assertEquals(3, start.hour)
        assertEquals(30, start.minute)
        assertEquals(8, start.dayOfMonth)
        // And the night still ends at 07:00 local, now on summer time.
        assertEquals(at("2026-03-08", "07:00", ny), night.nextEnd(at("2026-03-07", "22:00", ny)))
    }

    @Test
    fun `across a DST fall-back the next start is still at 1 AM local`() {
        // New York falls back at 02:00 on 1 November 2026; 01:00 happens twice.
        val ny = ZoneId.of("America/New_York")
        val start = oneToSeven.nextStart(at("2026-10-31", "22:00", ny))
        assertEquals(1, start.hour)
        assertEquals(1, start.dayOfMonth)
        assertTrue(start.isAfter(at("2026-10-31", "22:00", ny)))
    }
}
