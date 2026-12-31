package com.abdullah.snapgrab.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import java.util.UUID

/**
 * One [ViewModelStore] per open sheet, held by the activity's own store.
 *
 * The pickers are shown by several activities, and closing one does not end its
 * activity: a ViewModel scoped to the activity would go on resolving a link nobody is
 * looking at any more. Scoped here instead, it survives the activity being recreated —
 * a turned phone — and is cleared the moment its sheet leaves the screen for good.
 */
internal class SheetStores : ViewModel() {
    private val stores = HashMap<String, ViewModelStore>()

    fun storeFor(id: String): ViewModelStore = stores.getOrPut(id) { ViewModelStore() }

    /** Clears that sheet's ViewModels, which cancels whatever they still had running. */
    fun release(id: String) {
        stores.remove(id)?.clear()
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

/**
 * The owner for a sheet's ViewModels. A new [key] — another link in the same sheet — is
 * a new sheet, and releases the old one's.
 */
@Composable
internal fun rememberSheetViewModelStoreOwner(key: Any?): ViewModelStoreOwner {
    val stores = viewModel { SheetStores() }
    // Saved with the activity's state, so the recreated sheet finds the same store.
    val id = rememberSaveable(key) { "sheet-" + UUID.randomUUID() }
    val activity = LocalContext.current.findActivity()
    val owner = remember(stores, id) {
        val store = stores.storeFor(id)
        object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }
    DisposableEffect(stores, id) {
        onDispose {
            // Leaving composition because the activity is being recreated is not the
            // sheet closing; the new activity picks the same store back up.
            if (activity?.isChangingConfigurations != true) stores.release(id)
        }
    }
    return owner
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
