package com.abdullah.snapgrab.night

import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * The hours of the night data pack, in the phone's local time. Pure, so every edge
 * (midnight, an end before the start, time zones, DST) is unit-tested.
 *
 * [startMinute] and [endMinute] are minutes after local midnight. A window whose end is
 * earlier than its start crosses midnight (23:00 to 06:00); one whose end is later does
 * not (01:00 to 07:00). No end ([endMinute] null) means downloads are never stopped, and
 * the night is taken to last [NO_END_HOURS] hours for one purpose only: deciding whether a
 * download picked for the night pack just after the start time should start at once
 * rather than wait almost a day.
 *
 * Times are compared as *local* wall-clock minutes, so a DST change needs nothing
 * special: 01:00 is 01:00 on both sides of it. When the start falls in a DST gap (02:30
 * on a spring-forward night does not exist) [nextStart] lands on the first instant after
 * the gap, which is how `ZonedDateTime.of` resolves it.
 */
data class NightWindow(val startMinute: Int, val endMinute: Int?) {

    init {
        require(startMinute in 0 until MINUTES_PER_DAY) { "start $startMinute out of range" }
        require(endMinute == null || endMinute in 0 until MINUTES_PER_DAY) { "end $endMinute out of range" }
    }

    /** An end equal to the start would be an empty night; it counts as no end at all. */
    val effectiveEnd: Int? get() = endMinute?.takeIf { it != startMinute }

    /** How long the night lasts, in minutes. */
    val lengthMinutes: Int
        get() = effectiveEnd?.let { (it - startMinute).mod(MINUTES_PER_DAY) } ?: (NO_END_HOURS * 60)

    /** Whether [now] is inside the night: from the start (inclusive) to the end (exclusive). */
    fun isInside(now: ZonedDateTime): Boolean {
        val minute = now.hour * 60 + now.minute
        return (minute - startMinute).mod(MINUTES_PER_DAY) < lengthMinutes
    }

    /** The first start strictly after [now]. A night that is under way starts again tomorrow. */
    fun nextStart(now: ZonedDateTime): ZonedDateTime = nextAt(now, startMinute)

    /** The first end strictly after [now], or null when there is no end. */
    fun nextEnd(now: ZonedDateTime): ZonedDateTime? = effectiveEnd?.let { nextAt(now, it) }

    private fun nextAt(now: ZonedDateTime, minute: Int): ZonedDateTime {
        val time = LocalTime.of(minute / 60, minute % 60)
        var date = now.toLocalDate()
        // Two days at most: today's has passed, so tomorrow's. The loop also covers a day
        // whose instant at that wall-clock time resolves to before now (a DST overlap).
        repeat(3) {
            val candidate = ZonedDateTime.of(date, time, now.zone)
            if (candidate.isAfter(now)) return candidate
            date = date.plusDays(1)
        }
        return ZonedDateTime.of(date, time, now.zone)
    }

    companion object {
        const val MINUTES_PER_DAY = 24 * 60

        /** See the class comment: only for a download picked after the start, with no end. */
        const val NO_END_HOURS = 6

        /** 1:00 AM to 7:00 AM: what Bangladeshi operators' night packs usually cover. */
        const val DEFAULT_START = 60
        const val DEFAULT_END = 7 * 60
    }
}
