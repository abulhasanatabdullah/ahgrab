package com.abdullah.snapgrab.ui

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The SDK level is passed in, so this runs as a plain JVM test. */
class StartupPermissionsTest {

    @Test
    fun `android 8 and 9 ask for storage so finished downloads can be saved`() {
        listOf(26, 27, 28).forEach { sdk ->
            assertEquals(
                listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                startupPermissions(sdk).toList(),
            )
        }
    }

    @Test
    fun `android 10 to 12 ask for nothing`() {
        listOf(29, 30, 31, 32).forEach { sdk ->
            assertEquals(emptyList<String>(), startupPermissions(sdk).toList())
        }
    }

    @Test
    fun `android 13 and later ask only for notifications`() {
        listOf(33, 34, 36).forEach { sdk ->
            assertEquals(
                listOf(Manifest.permission.POST_NOTIFICATIONS),
                startupPermissions(sdk).toList(),
            )
        }
    }
}
