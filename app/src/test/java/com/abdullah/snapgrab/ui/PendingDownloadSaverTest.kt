package com.abdullah.snapgrab.ui

import androidx.compose.runtime.saveable.SaverScope
import com.abdullah.snapgrab.browser.CandidateKind
import com.abdullah.snapgrab.browser.MediaCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The browser's open download sheet survives a theme or language change only if its
 * candidate, headers included, round-trips through the saved state.
 */
class PendingDownloadSaverTest {

    private val scope = SaverScope { true }

    @Test
    fun `a candidate comes back whole, headers included`() {
        val candidate = MediaCandidate(
            url = "https://cdn.example.test/v/master.m3u8",
            label = "Video",
            detail = "1080p",
            kind = CandidateKind.MANIFEST,
            headers = mapOf("Referer" to "https://example.test/watch", "User-Agent" to "UA"),
        )
        val saved = with(PendingDownloadSaver) { scope.save(candidate) }!!
        assertEquals(candidate, PendingDownloadSaver.restore(saved))
    }

    @Test
    fun `no open sheet saves nothing`() {
        assertNull(with(PendingDownloadSaver) { scope.save(null) })
    }
}
