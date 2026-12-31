package com.abdullah.snapgrab.ui

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The per-sheet stores: a sheet's ViewModel must outlive its activity being recreated,
 * and die with the sheet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SheetStoresTest {

    private val activityStore = ViewModelStore()
    private val stores = activityStore.obtain { SheetStores() }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        activityStore.clear()
        Dispatchers.resetMain()
    }

    private fun resolvingIn(id: String): FakeResolveSource {
        val source = FakeResolveSource()
        stores.storeFor(id).obtain { ShareSheetViewModel("https://youtu.be/aaaaaaaaaaa", emptyMap(), source) }
        return source
    }

    /** What the recreated sheet does with its saved id. */
    @Test
    fun `the same id gets the same store and ViewModel back`() {
        val first = stores.storeFor("sheet-1").obtain { ShareSheetViewModel("u", emptyMap(), FakeResolveSource()) }
        val again = stores.storeFor("sheet-1").obtain { ShareSheetViewModel("u", emptyMap(), FakeResolveSource()) }
        assertSame(first, again)
    }

    @Test
    fun `releasing a closed sheet cancels its resolve`() {
        val source = resolvingIn("sheet-1")
        stores.release("sheet-1")
        assertTrue(source.fetchCancelled)
    }

    @Test
    fun `releasing one sheet leaves another running`() {
        val closed = resolvingIn("sheet-1")
        val open = resolvingIn("sheet-2")

        stores.release("sheet-1")

        assertTrue(closed.fetchCancelled)
        assertFalse(open.fetchCancelled)
    }

    @Test
    fun `a released id starts afresh`() {
        val before = stores.storeFor("sheet-1")
        stores.release("sheet-1")
        assertNotSame(before, stores.storeFor("sheet-1"))
    }

    @Test
    fun `the activity finishing clears every sheet`() {
        val one = resolvingIn("sheet-1")
        val two = resolvingIn("sheet-2")

        activityStore.clear()

        assertTrue(one.fetchCancelled)
        assertTrue(two.fetchCancelled)
    }
}
