package com.abdullah.snapgrab.core

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.download.DownloadService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The language picked for the app reaches the strings the download service writes, even
 * when the service's own resources are in the phone's language (as seen on an Android 14
 * phone). The test runs with the phone in English.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLocaleTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    private fun pick(tags: String) {
        app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tags)
    }

    @After
    fun followThePhone() {
        if (android.os.Build.VERSION.SDK_INT >= 33) pick("")
    }

    /** Resources in the phone's language, standing in for a service that lost the app's. */
    private fun english(): Resources {
        val config = Configuration(app.resources.configuration).apply { setLocales(LocaleList.forLanguageTags("en")) }
        return app.createConfigurationContext(config).resources
    }

    @Test
    fun `the picked language wins over resources in the phone's language`() {
        pick("bn")
        assertEquals("ডাউনলোড হচ্ছে…", AppLocale.resources(app, english()).getString(R.string.status_downloading))
    }

    @Test
    fun `with no language picked the phone's language stays`() {
        val english = english()
        assertSame(english, AppLocale.resources(app, english))
    }

    @Test
    fun `resources already in the picked language are used as they are`() {
        pick("en")
        val english = english()
        assertSame(english, AppLocale.resources(app, english))
    }

    @Test
    fun `the download service writes in the picked language`() {
        pick("bn")
        val service = Robolectric.buildService(DownloadService::class.java).get()
        assertEquals("ডাউনলোড হচ্ছে…", service.getString(R.string.status_downloading))
        assertEquals("Movies/AHGrab-এ সেভ হয়েছে", service.getString(R.string.status_saved_to, "Movies/AHGrab"))
    }

    @Test
    fun `the download service follows the phone when nothing is picked`() {
        val service = Robolectric.buildService(DownloadService::class.java).get()
        assertEquals("Downloading…", service.getString(R.string.status_downloading))
    }

    /** No per-app language before Android 13: the phone's language is the app's. */
    @Test
    @Config(sdk = [30])
    fun `below Android 13 the phone's language is used`() {
        val english = english()
        assertSame(english, AppLocale.resources(app, english))
        assertEquals(null, AppLocale.picked(app))
    }
}
