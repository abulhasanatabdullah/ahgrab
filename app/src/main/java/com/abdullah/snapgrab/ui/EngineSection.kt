package com.abdullah.snapgrab.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.EnginePrefs
import com.abdullah.snapgrab.core.EngineUpdater
import com.abdullah.snapgrab.work.EngineUpdateScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * yt-dlp's version, when it was last checked, and the button to check now, on a card
 * of its own in Settings: the engine is what keeps downloads working, so it gets the weight.
 */
@Composable
fun EngineSection() {
    val context = LocalContext.current

    val updates by remember { EngineUpdateScheduler.observeUpdates(context) }
        .collectAsStateWithLifecycle(emptyList())

    val isUpdating = updates.any {
        it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
    }

    // Read from the engine file itself, so it is right whether the bundled copy or an
    // updated one is installed. That means scanning a zip, so never on the main thread.
    // Until the read finishes the card says so, rather than flashing "unknown".
    val engineVersion by produceState<EngineVersion>(EngineVersion.Reading, updates) {
        value = withContext(Dispatchers.IO) {
            EngineUpdater.installedVersion(context)?.let(EngineVersion::Known) ?: EngineVersion.Unknown
        }
    }
    val lastCheckedAt = remember(updates) { EnginePrefs.lastUpdateAt(context) }

    val extra = MaterialTheme.extraColors
    // A card like the others, its icon on the sky tile.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardSurface()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(extra.tile),
                contentAlignment = Alignment.Center,
            ) {
                if (isUpdating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = extra.onHero,
                    )
                } else {
                    Icon(
                        painterResource(R.drawable.ic_refresh),
                        contentDescription = null,
                        tint = extra.onHero,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = engineStatusText(engineVersion, lastCheckedAt),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = stringResource(R.string.engine_auto_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        VoltButton(
            text = stringResource(if (isUpdating) R.string.status_updating else R.string.home_update_engine),
            onClick = { EngineUpdateScheduler.updateNow(context) },
            enabled = !isUpdating,
            icon = null,
            height = 48.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** What is known about the installed yt-dlp: still being read, not readable, or its version. */
private sealed interface EngineVersion {
    data object Reading : EngineVersion
    /** No engine file yet (it is unpacked on first use), or one whose version cannot be read. */
    data object Unknown : EngineVersion
    data class Known(val version: String) : EngineVersion
}

@Composable
private fun engineStatusText(version: EngineVersion, lastCheckedAt: Long): String = when (version) {
    EngineVersion.Reading -> stringResource(R.string.engine_reading_version)
    EngineVersion.Unknown -> stringResource(R.string.engine_version_unknown)
    is EngineVersion.Known -> if (lastCheckedAt <= 0L) {
        stringResource(R.string.engine_bundled, version.version)
    } else {
        val relative = DateUtils.getRelativeTimeSpanString(
            lastCheckedAt,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS,
        )
        stringResource(R.string.engine_status, version.version, relative.toString())
    }
}
