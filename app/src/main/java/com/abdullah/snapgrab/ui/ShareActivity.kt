package com.abdullah.snapgrab.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.LinkList
import com.abdullah.snapgrab.core.UsageCount
import com.abdullah.snapgrab.update.UpdatePrompt

/**
 * The share-sheet entry point.
 *
 * YouTube, Facebook, Instagram, TikTok and X all put the video link into
 * [Intent.EXTRA_TEXT] when the user taps Share, usually alongside some marketing
 * copy ("Watch this on ...!"), so the URL has to be pulled out of the text rather
 * than read directly.
 */
class ShareActivity : ComponentActivity() {

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private val sharedUrl = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val url = extractUrl(intent)
        if (url == null) {
            Toast.makeText(this, R.string.error_no_link, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        // Sharing a link to the app is using it, even if the app itself is never opened.
        UsageCount.noteAppUsed(this)
        // People who only ever share links to the app hear about updates here.
        UpdatePrompt.refreshIfDue(this)
        sharedUrl.value = url

        startupPermissions().takeIf { it.isNotEmpty() }?.let { permissions.launch(it) }

        setContent {
            SnapGrabTheme {
                UpdatePromptDialogs()
                sharedUrl.value?.let { current ->
                    // Several links shared as one text get the list picker.
                    val found = remember(current) { LinkList.find(current) }
                    if (found.isList) {
                        LinkListSheet(found = found, onDismiss = { finish() })
                    } else {
                        ShareSheet(
                            url = current,
                            onDismiss = { finish() },
                        )
                    }
                }
            }
        }
    }

    /**
     * This activity is singleTask, so sharing a second link while it is open delivers
     * a new intent rather than creating a new instance. Without this the sheet would
     * keep showing the previous link.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val url = extractUrl(intent)
        if (url == null) {
            Toast.makeText(this, R.string.error_no_link, Toast.LENGTH_LONG).show()
            finish()
        } else {
            sharedUrl.value = url
        }
    }

    private fun extractUrl(intent: Intent?): String? {
        if (intent == null) return null

        val candidates = buildList {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let(::add)
            intent.dataString?.let(::add)
            intent.getStringExtra(Intent.EXTRA_SUBJECT)?.let(::add)
        }

        return candidates.firstNotNullOfOrNull { text ->
            // The whole text is handed on when it holds several links.
            val found = LinkList.find(text)
            if (found.isList) text else found.links.firstOrNull()
        }
    }
}
