package com.abdullah.snapgrab.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the bottom bar keeps every tab's label, and when it drops the labels of the tabs
 * that are not open. Label widths are roughly what "Home", "Browse" and "Downloads"
 * measure at the default font size.
 */
class NavLabelsFitTest {

    private val labels = listOf(40f, 52f, 76f)
    private val homeOpen = listOf(true, false, false)
    private val noBadges = listOf(false, false, false)

    /** The bar's room on a phone of [screenDp]: 16dp margins and 10dp padding a side. */
    private fun room(screenDp: Float) = screenDp - 2 * 16f - 2 * 10f

    @Test
    fun `a 411dp phone keeps every label`() {
        assertTrue(navLabelsFit(room(411f), labels, homeOpen, noBadges))
    }

    /** The realme RMX3395 case: "Downloads" was cut to "Downloa…" here. */
    @Test
    fun `a 360dp phone drops the labels of the closed tabs`() {
        assertFalse(navLabelsFit(room(360f), labels, homeOpen, noBadges))
    }

    @Test
    fun `a badge needs a little more room`() {
        val justFits = (40f + 2 * 16 + 20 + 6) + (52f + 2 * 12 + 20 + 6) + (76f + 2 * 12 + 20 + 6)
        assertTrue(navLabelsFit(justFits, labels, homeOpen, noBadges))
        assertFalse(navLabelsFit(justFits, labels, homeOpen, listOf(false, false, true)))
    }

    @Test
    fun `shorter labels fit where longer ones do not`() {
        // Bengali: হোম, ব্রাউজ, ডাউনলোড are narrower than the English labels.
        assertTrue(navLabelsFit(room(360f), listOf(28f, 40f, 56f), homeOpen, noBadges))
    }
}
