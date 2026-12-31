package com.abdullah.snapgrab.core

import android.content.Context
import java.io.File

/**
 * Keeps the last crash on the phone until the user decides whether to send it.
 *
 * A crash is written down as the process dies, and nothing more: sending it then would
 * be both unreliable and unasked. The next time the app opens it asks, and the file goes
 * either way, so the question comes once per crash.
 */
internal object CrashLog {

    /** Enough of the trace to find the fault; the rest is framework frames. */
    private const val MAX_LINES = 40

    fun file(context: Context): File = File(context.filesDir, "crash/last.txt")

    /** Chains in front of whatever handler is there, so the crash still ends the process. */
    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                file(app).apply { parentFile?.mkdirs() }.writeText(format(thread.name, error))
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The waiting report, if the app crashed since it last asked. */
    fun pending(context: Context): String? =
        runCatching { file(context).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() } }.getOrNull()

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    /**
     * The trace as it will be sent: each line redacted, since a message can quote the
     * link being downloaded, and cut to [MAX_LINES].
     */
    internal fun format(threadName: String, error: Throwable): String {
        val lines = error.stackTraceToString().lines().filter { it.isNotBlank() }
        val kept = lines.take(MAX_LINES).map { SensitiveDataRedactor.redact(it.trim()) }
        val cut = if (lines.size > MAX_LINES) listOf("… ${lines.size - MAX_LINES} more") else emptyList()
        return (listOf("thread: $threadName") + kept + cut).joinToString("\n")
    }
}
