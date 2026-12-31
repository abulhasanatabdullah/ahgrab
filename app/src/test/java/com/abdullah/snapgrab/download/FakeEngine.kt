package com.abdullah.snapgrab.download

import android.content.Context
import com.abdullah.snapgrab.core.DownloadTarget
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Stands in for yt-dlp. Each [execute] blocks until the test scripts what the "process"
 * does next through its [Run], and a [cancel] makes it throw the way a killed process does.
 */
internal class FakeEngine : DownloadEngine {

    @Volatile
    var ready: Result<Unit> = Result.success(Unit)

    /** Every request handed to the engine, in order. */
    val started = CopyOnWriteArrayList<Run>()

    /** Every process id [cancel] was asked to kill, whether or not one was running. */
    val cancels = CopyOnWriteArrayList<String>()

    private val running = ConcurrentHashMap<String, Run>()

    override suspend fun ensureReady(context: Context): Result<Unit> = ready

    /** Links a download is redirected to, as a Facebook page link is in the real engine. */
    val targets = ConcurrentHashMap<String, DownloadTarget>()

    override suspend fun target(context: Context, url: String): DownloadTarget =
        targets[url] ?: DownloadTarget(url, useCookies = true)

    override fun execute(
        request: YoutubeDLRequest,
        processId: String,
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit,
    ): YoutubeDLResponse {
        val run = Run(processId, request)
        running[processId] = run
        started += run
        try {
            while (true) {
                val step = run.steps.poll(TIMEOUT_S, TimeUnit.SECONDS)
                    ?: throw AssertionError("process $processId was never told what to do")
                when (step) {
                    is Step.Progress -> onProgress(step.percent, 0, step.line)
                    is Step.Write -> File(run.workDir, step.name).writeText(step.content)
                    is Step.Exit -> return YoutubeDLResponse(request.buildCommand(), 0, 1, step.out, step.err)
                    is Step.Fail -> throw YoutubeDLException(step.message)
                    Step.Killed -> throw YoutubeDL.CanceledException()
                }
            }
        } finally {
            running.remove(processId, run)
        }
    }

    override fun cancel(processId: String): Boolean {
        cancels += processId
        val run = running[processId] ?: return false
        run.steps += Step.Killed
        return true
    }

    /** Ends every process still running, so no test leaves a worker thread blocked. */
    fun killAll() = running.values.forEach { it.steps += Step.Killed }

    fun runsFor(id: Long): List<Run> = started.filter { it.processId == id.toString() }

    /** Waits for the [index]th process started for row [id]. */
    fun awaitRun(id: Long, index: Int = 0): Run = await("no process #$index was started for row $id") {
        runsFor(id).getOrNull(index)
    }

    /** Waits for the [index]th process started for any row. */
    fun awaitStarted(index: Int = 0): Run = await("no process #$index was started") {
        started.getOrNull(index)
    }

    private fun await(message: String, find: () -> Run?): Run {
        val deadline = System.currentTimeMillis() + TIMEOUT_S * 1000
        while (System.currentTimeMillis() < deadline) {
            find()?.let { return it }
            Thread.sleep(5)
        }
        throw AssertionError(message)
    }

    class Run(val processId: String, val request: YoutubeDLRequest) {
        internal val steps = LinkedBlockingQueue<Step>()

        /** Where yt-dlp was told to write: the directory of the `-o` template. */
        val workDir: File = File(request.getOption("-o")!!).parentFile!!

        val command: List<String> get() = request.buildCommand()

        fun progress(percent: Float, line: String = "[download]  $percent% of 10.00MiB") =
            apply { steps += Step.Progress(percent, line) }

        fun write(name: String, content: String = "bytes") = apply { steps += Step.Write(name, content) }

        fun exit(out: String = "", err: String = "") = apply { steps += Step.Exit(out, err) }

        fun fail(message: String) = apply { steps += Step.Fail(message) }
    }

    sealed class Step {
        class Progress(val percent: Float, val line: String) : Step()
        class Write(val name: String, val content: String) : Step()
        class Exit(val out: String, val err: String) : Step()
        class Fail(val message: String) : Step()
        data object Killed : Step()
    }

    private companion object {
        const val TIMEOUT_S = 10L
    }
}
