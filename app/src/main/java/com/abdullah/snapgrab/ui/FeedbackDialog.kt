package com.abdullah.snapgrab.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.CrashLog
import com.abdullah.snapgrab.core.DeviceFacts
import com.abdullah.snapgrab.core.Feedback
import com.abdullah.snapgrab.core.FeedbackForm
import com.abdullah.snapgrab.core.FeedbackKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Send feedback" (from Settings) or "Report problem" (from a failed download). Says what
 * goes with the message, and sends only when the user presses Send.
 *
 * [error] is the app's own part of a problem report, already redacted; it is shown so the
 * user sees exactly what leaves the phone.
 */
@Composable
internal fun FeedbackDialog(kind: FeedbackKind, onDismiss: () -> Unit, error: String? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stars by rememberSaveable { mutableStateOf<Int?>(null) }
    var message by rememberSaveable { mutableStateOf("") }
    var contact by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val canSend = !sending && (message.isNotBlank() || stars != null || error != null)

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (kind == FeedbackKind.Problem) R.string.feedback_report_problem else R.string.feedback_give,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (kind == FeedbackKind.Opinion) {
                    Text(
                        text = stringResource(R.string.feedback_rating_label),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    StarRating(stars = stars, onChange = { stars = it })
                }
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it.take(FeedbackForm.MAX_CHARS) },
                    label = { Text(stringResource(R.string.feedback_message_hint)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = contact,
                    onValueChange = { contact = it.take(200) },
                    label = { Text(stringResource(R.string.feedback_contact_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        text = stringResource(R.string.feedback_error_label),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.feedback_privacy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSend,
                onClick = {
                    sending = true
                    val feedback = Feedback(kind, stars, message, contact, error)
                    scope.launch {
                        val sent = sendFeedback(feedback)
                        sending = false
                        Toast.makeText(
                            context,
                            if (sent) R.string.feedback_sent else R.string.feedback_failed,
                            Toast.LENGTH_LONG,
                        ).show()
                        // A failed send keeps what was written, to try again.
                        if (sent) onDismiss()
                    }
                },
            ) { Text(stringResource(R.string.feedback_send)) }
        },
        dismissButton = {
            TextButton(enabled = !sending, onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * Play Store style: tap a star to give that many, tap the same star again to take the
 * rating back. Each star is a 48dp target that reads out as "4 of 5 stars".
 */
@Composable
private fun StarRating(stars: Int?, onChange: (Int?) -> Unit) {
    Row(modifier = Modifier.selectableGroup()) {
        for (star in 1..Feedback.MAX_STARS) {
            val lit = stars != null && star <= stars
            val description = stringResource(R.string.feedback_star, star)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .selectable(
                        selected = stars == star,
                        role = Role.RadioButton,
                        onClick = { onChange(star.takeUnless { stars == it }) },
                    )
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (lit) "★" else "☆",
                    fontSize = 32.sp,
                    color = if (lit) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    // The star's description says it all; TalkBack would add "white star".
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
    }
}

/**
 * After a crash, asks once whether to send what was written down. The report goes either
 * way, so the question never comes back for the same crash.
 */
@Composable
internal fun CrashReportPrompt() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf(CrashLog.pending(context)) }
    val pending = report ?: return

    fun close() {
        CrashLog.clear(context)
        report = null
    }

    AlertDialog(
        onDismissRequest = ::close,
        title = { Text(stringResource(R.string.crash_prompt_title)) },
        text = { Text(stringResource(R.string.crash_prompt_message)) },
        confirmButton = {
            TextButton(onClick = {
                close()
                scope.launch {
                    val sent = sendFeedback(Feedback(FeedbackKind.Crash, error = pending))
                    Toast.makeText(
                        context,
                        if (sent) R.string.feedback_sent else R.string.feedback_failed,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }) { Text(stringResource(R.string.feedback_send)) }
        },
        dismissButton = {
            TextButton(onClick = ::close) { Text(stringResource(R.string.crash_prompt_dont)) }
        },
    )
}

private suspend fun sendFeedback(feedback: Feedback): Boolean = withContext(Dispatchers.IO) {
    FeedbackForm.send(FeedbackForm.fields(feedback, DeviceFacts.current()))
}
