package com.abdullah.snapgrab.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.update.ApkInstaller
import com.abdullah.snapgrab.update.UpdatePrompt

/**
 * The one line on the quality sheet: "A new version is here" and Update. People who only
 * ever share links to SnapGrab see this sheet and nothing else of the app.
 */
@Composable
fun UpdateSheetBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val manifest by UpdatePrompt.available(context).collectAsStateWithLifecycle()
    val download by UpdatePrompt.download().collectAsStateWithLifecycle()
    if (manifest == null) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.extraColors.pill)
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.update_prompt_short),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.extraColors.onPill,
                modifier = Modifier.weight(1f),
            )
            UpdateButton(
                text = stringResource(R.string.update_prompt_action_short),
                running = download is UpdatePrompt.Download.Running,
                onClick = { UpdatePrompt.start(context) },
            )
        }
        DownloadProgress(download)
    }
}

/** The card under the link box on Home, with Update and Later. */
@Composable
fun UpdateHomeCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val manifest by UpdatePrompt.available(context).collectAsStateWithLifecycle()
    val snoozedUntil by UpdatePrompt.snoozedUntil(context).collectAsStateWithLifecycle()
    val download by UpdatePrompt.download().collectAsStateWithLifecycle()
    val running = download is UpdatePrompt.Download.Running
    // A download already under way keeps its card, even after Later was tapped elsewhere.
    if (!running && !UpdatePrompt.showOnHome(manifest, snoozedUntil, System.currentTimeMillis())) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.extraColors.pill)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.update_prompt_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.extraColors.onPill,
        )
        Text(
            text = stringResource(R.string.update_prompt_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.extraColors.onPill.copy(alpha = 0.9f),
        )
        DownloadProgress(download)
        Row(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            UpdateButton(
                text = stringResource(R.string.update_prompt_action),
                running = running,
                onClick = { UpdatePrompt.start(context) },
                modifier = Modifier.weight(1f),
            )
            if (!running) {
                OutlinedButton(
                    onClick = { UpdatePrompt.snooze(context) },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.extraColors.onPill.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.extraColors.onPill),
                ) {
                    Text(stringResource(R.string.update_later))
                }
            }
        }
    }
}

/**
 * What a tap on Update can lead to besides the installer: Android's "install unknown
 * apps" switch being off, or a failed download. Placed once per activity, so the sheet
 * and the Home card never both show it.
 */
@Composable
fun UpdatePromptDialogs() {
    val context = LocalContext.current
    val download by UpdatePrompt.download().collectAsStateWithLifecycle()
    when (download) {
        UpdatePrompt.Download.NeedsPermission -> AlertDialog(
            onDismissRequest = { UpdatePrompt.acknowledge() },
            title = { Text(stringResource(R.string.update_permission_title)) },
            text = { Text(stringResource(R.string.update_permission_text)) },
            confirmButton = {
                TextButton(onClick = {
                    UpdatePrompt.acknowledge()
                    runCatching {
                        context.startActivity(
                            ApkInstaller.installPermissionIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }) { Text(stringResource(R.string.update_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { UpdatePrompt.acknowledge() }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )

        UpdatePrompt.Download.Failed -> LaunchedEffect(Unit) {
            Toast.makeText(context, R.string.update_download_failed, Toast.LENGTH_LONG).show()
            UpdatePrompt.acknowledge()
        }

        else -> Unit
    }
}

@Composable
private fun UpdateButton(
    text: String,
    running: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = !running,
        modifier = modifier,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.tertiary,
            contentColor = MaterialTheme.colorScheme.onTertiary,
            disabledContainerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f),
            disabledContentColor = MaterialTheme.colorScheme.onTertiary.copy(alpha = 0.7f),
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Text(text)
    }
}

@Composable
private fun DownloadProgress(download: UpdatePrompt.Download) {
    val running = download as? UpdatePrompt.Download.Running ?: return
    Column(Modifier.padding(top = 6.dp)) {
        if (running.percent >= 0) {
            LinearProgressIndicator(
                progress = { running.percent / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.tertiary,
                trackColor = MaterialTheme.extraColors.onPill.copy(alpha = 0.25f),
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.tertiary,
                trackColor = MaterialTheme.extraColors.onPill.copy(alpha = 0.25f),
            )
        }
        Text(
            text = stringResource(R.string.update_downloading, running.percent.coerceAtLeast(0)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.extraColors.onPill,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
