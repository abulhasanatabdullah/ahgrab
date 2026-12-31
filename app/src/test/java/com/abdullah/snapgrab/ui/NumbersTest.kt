package com.abdullah.snapgrab.ui

import android.content.Context
import com.abdullah.snapgrab.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * Numbers written in code must use the same digits as the `%d` in the app's strings, so a
 * badge and the chip beside it never mix "3" and "৩".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NumbersTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun locale(): Locale = context.resources.configuration.locales[0]

    @Test
    @Config(qualifiers = "bn")
    fun `bengali numbers match the bengali strings`() = assertMatchesStrings()

    @Test
    fun `english numbers match the english strings`() = assertMatchesStrings()

    private fun assertMatchesStrings() {
        listOf(0, 3, 7, 10).forEach { n ->
            val fromStrings = context.getString(R.string.tab_downloads_active, n)
            val written = formatNumber(n, locale())
            assertTrue("\"$fromStrings\" should contain \"$written\"", fromStrings.contains(written))
        }
    }

    @Test
    fun `a badge count stops at its cap`() {
        assertEquals("4", formatCapped(4, 9, Locale.ENGLISH))
        assertEquals("9", formatCapped(9, 9, Locale.ENGLISH))
        assertEquals("9+", formatCapped(12, 9, Locale.ENGLISH))
    }

    @Test
    fun `durations are minutes and seconds, with hours only when needed`() {
        assertEquals("0:07", formatDuration(7, Locale.ENGLISH))
        assertEquals("4:05", formatDuration(245, Locale.ENGLISH))
        assertEquals("1:02:03", formatDuration(3723, Locale.ENGLISH))
    }

    @Test
    @Config(qualifiers = "bn")
    fun `durations use the same digits as the strings`() {
        val five = formatNumber(5, locale())
        assertTrue(formatDuration(245, locale()).endsWith("$five"))
    }
}
