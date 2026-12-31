package com.abdullah.snapgrab.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What Back does once the browser's history and any dialog have had their turn. Those two
 * are handled before this (a later-registered BackHandler, and dialog windows), so they
 * are not part of the decision.
 */
class BackStepTest {

    @Test
    fun `a screen inside Home goes back to Home's main screen`() {
        assertEquals(BackStep.ToHomeMain, backStep(Tab.Home, HomePage.Settings, videoFullscreen = false))
    }

    @Test
    fun `another tab goes back to Home`() {
        assertEquals(BackStep.ToHomeTab, backStep(Tab.Browse, HomePage.Main, videoFullscreen = false))
        assertEquals(BackStep.ToHomeTab, backStep(Tab.Downloads, HomePage.Main, videoFullscreen = false))
    }

    /** Settings stays open underneath; coming back to Home shows it again. */
    @Test
    fun `another tab goes to Home even when Home was left on a sub-screen`() {
        assertEquals(BackStep.ToHomeTab, backStep(Tab.Downloads, HomePage.Settings, videoFullscreen = false))
    }

    @Test
    fun `Home's main screen asks before leaving the app`() {
        assertEquals(BackStep.ConfirmExit, backStep(Tab.Home, HomePage.Main, videoFullscreen = false))
    }

    /** The browser's own history handler stands aside while fullscreen, so this decides. */
    @Test
    fun `a fullscreen video is left before anything else`() {
        assertEquals(BackStep.ExitFullscreen, backStep(Tab.Browse, HomePage.Main, videoFullscreen = true))
        assertEquals(BackStep.ExitFullscreen, backStep(Tab.Browse, HomePage.Settings, videoFullscreen = true))
    }
}
