package com.abdullah.snapgrab.ui

import android.content.Context
import com.abdullah.snapgrab.core.SizeEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** Sizes as the picker writes them, in English and in Bengali. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SizeTextTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun locale(): Locale = context.resources.configuration.locales[0]

    private fun size(bytes: Long) = formatSize(bytes, context.resources, locale())

    @Test
    fun `sizes use decimal units at a sensible precision`() {
        assertEquals("245 MB", size(245_000_000))
        assertEquals("24 MB", size(24_400_000))
        assertEquals("3.2 GB", size(3_200_000_000))
        assertEquals("8.5 MB", size(8_500_000))
        assertEquals("500 KB", size(500_000))
        assertEquals("12 GB", size(12_000_000_000))
    }

    @Test
    fun `a size that rounds up to the next unit is written in it`() {
        assertEquals("1.0 GB", size(999_600_000))
        assertEquals("1.0 MB", size(999_700))
        assertEquals("10 MB", size(9_960_000))
    }

    @Test
    fun `the smallest unit is KB`() {
        assertEquals("0.1 KB", size(1))
        assertEquals("1.0 KB", size(1_000))
    }

    @Test
    fun `an estimate is marked, a reported size is not`() {
        val resources = context.resources
        assertEquals("≈ 245 MB", SizeEstimate(245_000_000, approximate = true).text(resources, locale()))
        assertEquals("245 MB", SizeEstimate(245_000_000, approximate = false).text(resources, locale()))
        assertEquals("about 245 MB", SizeEstimate(245_000_000, approximate = true).spokenText(resources, locale()))
    }

    @Test
    @Config(qualifiers = "bn")
    fun `bengali sizes use bengali units and the strings' own digits`() {
        val two = formatNumber(2, locale())
        val four = formatNumber(4, locale())
        val five = formatNumber(5, locale())

        assertEquals("$two$four$five এমবি", size(245_000_000))
        assertTrue(size(3_200_000_000).endsWith(" জিবি"))
        assertTrue(size(500_000).endsWith(" কেবি"))
        assertEquals(
            "প্রায় $two$four$five এমবি",
            SizeEstimate(245_000_000, approximate = true).spokenText(context.resources, locale()),
        )
    }

    /** The rounding edges, where a unit or a decimal place changes, in Bengali digits. */
    @Test
    @Config(qualifiers = "bn")
    fun `bengali decimals round like english ones`() {
        fun d(n: Int) = formatNumber(n, locale())

        assertEquals("${d(9)}.${d(9)} এমবি", size(9_940_000))
        assertEquals("${d(1)}${d(0)} এমবি", size(9_960_000))
        assertEquals("${d(1)}.${d(0)} জিবি", size(999_600_000))
        assertEquals("${d(9)}${d(9)}${d(9)} এমবি", size(999_400_000))
        assertEquals("${d(3)}.${d(2)} জিবি", size(3_200_000_000))
    }

    @Test
    @Config(qualifiers = "bn")
    fun `free space reads in bengali`() {
        val text = context.getString(com.abdullah.snapgrab.R.string.storage_free, size(3_200_000_000))

        assertTrue(text, text.startsWith("ফোনে খালি আছে: "))
        assertTrue(text, text.endsWith(" জিবি"))
    }
}
