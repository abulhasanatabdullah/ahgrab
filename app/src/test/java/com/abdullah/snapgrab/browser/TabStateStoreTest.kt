package com.abdullah.snapgrab.browser

import android.os.Bundle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A tab's page state kept as a file: written whole, read back, or not used at all. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TabStateStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key = "abcdef0123456789abcdef0123456789"

    private fun store() = TabStateStore(File(folder.root, "tab_state"))

    @Test
    fun `what was written is read back`() {
        val store = store()
        assertTrue(store.write(key, byteArrayOf(1, 2, 3)))
        assertArrayEquals(byteArrayOf(1, 2, 3), store.read(key))
    }

    @Test
    fun `a newer write replaces the older one`() {
        val store = store()
        store.write(key, byteArrayOf(1))
        store.write(key, byteArrayOf(9, 9))
        assertArrayEquals(byteArrayOf(9, 9), store.read(key))
    }

    @Test
    fun `nothing kept reads as nothing`() {
        assertNull(store().read(key))
    }

    @Test
    fun `a state too big is not kept, and the old one goes`() {
        val store = store()
        store.write(key, byteArrayOf(1))
        assertFalse(store.write(key, ByteArray(TabStateStore.MAX_BYTES + 1)))
        assertNull(store.read(key))
    }

    @Test
    fun `an empty state keeps nothing`() {
        val store = store()
        store.write(key, byteArrayOf(1))
        assertFalse(store.write(key, ByteArray(0)))
        assertNull(store.read(key))
    }

    @Test
    fun `deleting a tab's state removes its file`() {
        val store = store()
        store.write(key, byteArrayOf(1))
        store.delete(key)
        assertNull(store.read(key))
    }

    @Test
    fun `pruning keeps only the tabs still open`() {
        val store = store()
        val other = "fedcba9876543210fedcba9876543210"
        store.write(key, byteArrayOf(1))
        store.write(other, byteArrayOf(2))
        store.prune(setOf(key))
        assertNotNull(store.read(key))
        assertNull(store.read(other))
    }

    @Test
    fun `a key that is not plain letters and digits is never a file name`() {
        val store = store()
        assertFalse(store.write("../escape", byteArrayOf(1)))
        assertFalse(store.write("short", byteArrayOf(1)))
        assertNull(store.read("../escape"))
        assertFalse(File(folder.root, "escape.state").exists())
        assertTrue(TabStateStore.validKey(TabStateStore.newKey()))
    }

    @Test
    fun `a bundle goes to bytes and comes back`() {
        val bundle = Bundle().apply {
            putByteArray("WEBVIEW_CHROMIUM_STATE", byteArrayOf(5, 6, 7))
            putString("title", "page")
        }
        val bytes = TabStateStore.toBytes(bundle)
        assertNotNull(bytes)
        val back = TabStateStore.toBundle(bytes!!)
        assertNotNull(back)
        assertArrayEquals(byteArrayOf(5, 6, 7), back!!.getByteArray("WEBVIEW_CHROMIUM_STATE"))
        assertEquals("page", back.getString("title"))
    }

    @Test
    fun `bytes that are not a bundle are no bundle, and do not crash`() {
        assertNull(TabStateStore.toBundle(byteArrayOf(1, 2, 3)))
        assertNull(TabStateStore.toBundle(ByteArray(0)))
    }

    @Test
    fun `a write that cannot be made is false, not a crash`() {
        // The folder's place is taken by a file.
        val blocker = folder.newFile("blocked")
        val store = TabStateStore(File(blocker, "inside"))
        assertFalse(store.write(key, byteArrayOf(1)))
    }
}
