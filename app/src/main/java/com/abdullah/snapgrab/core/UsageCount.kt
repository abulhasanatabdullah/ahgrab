package com.abdullah.snapgrab.core

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.abdullah.snapgrab.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * How many people use the app: on a day the app is opened (or a link is shared to it),
 * one row goes to the developer's usage form with a random id made on this phone, the
 * app version and the Android version. Counting distinct ids per day or month gives the
 * number of people; nothing in a row says who they are.
 *
 * On by default, off with one switch in Settings, and never from a debug build, so
 * development does not count as use.
 */
internal object UsageForm {

    const val SUBMIT_URL =
        "https://docs.google.com/forms/d/e/1FAIpQLSeUEYUQk4XSGaj8FEtp-KDv8ENAVx3dMNfGF49eu1dspC7Ahg/formResponse"

    /** The form's questions, by the id Google gave each (read from the public form page). */
    object Entry {
        const val ID = "entry.658581386"
        const val APP_VERSION = "entry.742627302"
        const val ANDROID = "entry.1822327763"
    }

    fun fields(installId: String, device: DeviceFacts): List<Pair<String, String>> = listOf(
        Entry.ID to installId,
        Entry.APP_VERSION to device.appVersion,
        Entry.ANDROID to device.android,
    )
}

/**
 * The switch, the random id and the day of the last row, kept in SharedPreferences.
 * App backup is off, so the id never follows the user to another phone.
 */
object UsagePrefs {

    private const val FILE = "usage_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_INSTALL_ID = "install_id"
    private const val KEY_LAST_SENT_DAY = "last_sent_day"

    @Volatile
    private var state: MutableStateFlow<Boolean>? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun enabled(context: Context): StateFlow<Boolean> = flow(context).asStateFlow()

    fun isEnabled(context: Context): Boolean = flow(context).value

    /** Turning it off also drops a row still waiting for a network: see [UsageCount.setEnabled]. */
    internal fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_ENABLED, enabled) }
        flow(context).value = enabled
    }

    /** Made once, the first time it is needed: random, so it names no one. */
    @Synchronized
    internal fun installId(context: Context): String {
        val prefs = prefs(context)
        prefs.getString(KEY_INSTALL_ID, null)?.let { return it }
        return UUID.randomUUID().toString().also { prefs.edit { putString(KEY_INSTALL_ID, it) } }
    }

    internal fun lastSentDay(context: Context): String? = prefs(context).getString(KEY_LAST_SENT_DAY, null)

    internal fun markSent(context: Context, day: String) {
        prefs(context).edit { putString(KEY_LAST_SENT_DAY, day) }
    }

    private fun flow(context: Context): MutableStateFlow<Boolean> =
        state ?: synchronized(this) {
            state ?: MutableStateFlow(prefs(context).getBoolean(KEY_ENABLED, true)).also { state = it }
        }

    /** Tests only: forget the in-memory copy so the next read goes back to the file. */
    internal fun resetForTest() {
        state = null
    }
}

internal object UsageCount {

    private const val WORK_NAME = "usage-count"

    /** At most one row a day, only when the user allows it, and never from a debug build. */
    fun shouldSend(enabled: Boolean, release: Boolean, lastSentDay: String?, today: String): Boolean =
        enabled && release && lastSentDay != today

    fun today(): String = LocalDate.now().toString()

    /**
     * Called when the user opens the app or shares a link to it. Cheap: two
     * SharedPreferences reads, and the work is queued only on the first use of the day.
     * WorkManager holds it until there is a network.
     */
    fun noteAppUsed(context: Context) {
        val app = context.applicationContext
        if (!shouldSend(UsagePrefs.isEnabled(app), !BuildConfig.DEBUG, UsagePrefs.lastSentDay(app), today())) return
        WorkManager.getInstance(app).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<UsageCountWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build(),
        )
    }

    /** The Settings switch. Off also drops a queued row; the worker checks the switch too. */
    fun setEnabled(context: Context, enabled: Boolean) {
        UsagePrefs.setEnabled(context, enabled)
        if (!enabled) WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    /**
     * Sends today's row unless it went already or the switch was turned off meanwhile.
     * [post] is the form call, swapped out in tests.
     */
    suspend fun sendIfDue(
        context: Context,
        today: String = today(),
        release: Boolean = !BuildConfig.DEBUG,
        post: (List<Pair<String, String>>) -> Boolean = { GoogleForm.post(UsageForm.SUBMIT_URL, it) },
    ): SendOutcome = withContext(Dispatchers.IO) {
        if (!shouldSend(UsagePrefs.isEnabled(context), release, UsagePrefs.lastSentDay(context), today)) {
            return@withContext SendOutcome.NotDue
        }
        val fields = UsageForm.fields(UsagePrefs.installId(context), DeviceFacts.current())
        if (post(fields)) {
            UsagePrefs.markSent(context, today)
            SendOutcome.Sent
        } else {
            SendOutcome.Failed
        }
    }

    enum class SendOutcome { Sent, NotDue, Failed }
}

class UsageCountWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when (UsageCount.sendIfDue(applicationContext)) {
        UsageCount.SendOutcome.Sent, UsageCount.SendOutcome.NotDue -> Result.success()
        // A few tries, then give up until the next time the app is opened.
        UsageCount.SendOutcome.Failed -> {
            Log.w("UsageCount", "usage row not accepted")
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }
}
