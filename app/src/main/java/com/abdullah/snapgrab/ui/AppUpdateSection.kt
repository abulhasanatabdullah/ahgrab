package com.abdullah.snapgrab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdullah.snapgrab.BuildConfig
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.update.UpdateChecker
import com.abdullah.snapgrab.update.UpdateManifest
import com.abdullah.snapgrab.update.UpdatePrompt
import kotlinx.coroutines.launch

private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Failed(val message: String) : UpdateUi
    data class Available(val manifest: UpdateManifest) : UpdateUi
}

/**
 * "Is there a newer SnapGrab?" — the store's job, done in-app because there is no store.
 */
@Composable
fun AppUpdateSection() {
    val context = LocalContext.current
    // Strings for state built outside composition (coroutines, callbacks). Read via
    // LocalResources so they follow a configuration change, which a Context captured
    // from LocalContext does not promise.
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }
    // The download is UpdatePrompt's, not this screen's: it goes on when Settings is left,
    // and there is only ever one, whether it was started here, on Home or on the sheet.
    val download by UpdatePrompt.download().collectAsStateWithLifecycle()
    val running = download as? UpdatePrompt.Download.Running

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(
                R.string.app_version,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
            ),
            style = MaterialTheme.typography.titleSmall,
        )

        when (val current = state) {
            UpdateUi.UpToDate -> StatusLine(stringResource(R.string.update_none))
            is UpdateUi.Failed -> StatusLine(current.message, isError = true)
            else -> Unit
        }

        running?.let {
            Spacer(Modifier.height(4.dp))
            if (it.percent >= 0) {
                LinearProgressIndicator(
                    progress = { it.percent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            StatusLine(stringResource(R.string.update_downloading, it.percent.coerceAtLeast(0)))
        }

        Spacer(Modifier.height(4.dp))

        SoftPillButton(
            text = stringResource(
                if (state is UpdateUi.Checking) R.string.update_checking else R.string.update_check
            ),
            leading = if (state is UpdateUi.Checking) {
                {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
            } else {
                null
            },
            onClick = {
                state = UpdateUi.Checking
                scope.launch {
                    val result = UpdateChecker.check()
                    state = result.fold(
                        onSuccess = { manifest ->
                            if (manifest == null) UpdateUi.UpToDate
                            else UpdateUi.Available(manifest)
                        },
                        onFailure = {
                            UpdateUi.Failed(resources.getString(R.string.update_check_failed))
                        },
                    )
                }
            },
            enabled = state !is UpdateUi.Checking && running == null,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    (state as? UpdateUi.Available)?.let { available ->
        val manifest = available.manifest
        AlertDialog(
            onDismissRequest = { state = UpdateUi.Idle },
            title = { Text(stringResource(R.string.update_available_title, manifest.versionName)) },
            text = {
                Column {
                    if (manifest.sizeBytes > 0) {
                        Text(
                            text = formatSize(manifest.sizeBytes, resources, currentLocale),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        text = manifest.notes.ifBlank { stringResource(R.string.update_no_notes) },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    UpdatePrompt.remember(context, manifest)
                    UpdatePrompt.start(context)
                    state = UpdateUi.Idle
                }) {
                    Text(stringResource(R.string.update_install))
                }
            },
            dismissButton = {
                TextButton(onClick = { state = UpdateUi.Idle }) {
                    Text(stringResource(R.string.update_later))
                }
            },
        )
    }
}

@Composable
private fun StatusLine(text: String, isError: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
