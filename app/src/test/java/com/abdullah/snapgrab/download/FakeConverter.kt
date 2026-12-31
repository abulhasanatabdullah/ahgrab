package com.abdullah.snapgrab.download

import android.content.Context
import com.abdullah.snapgrab.core.AudioExtraction
import com.abdullah.snapgrab.core.AudioExtractionException
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Stands in for ffmpeg, the way [FakeEngine] stands in for yt-dlp: each [convert] blocks
 * until the test scripts what the "process" does next, and a [cancel] makes it fail the
 * way a killed ffmpeg does.
 */
internal class FakeConverter : AudioConverter {

    val started = CopyOnWriteArrayList<Run>()
    val cancels = CopyOnWriteArrayList<String>()
    private val running = ConcurrentHashMap<String, Run>()

    override fun convert(
        context: Context,
        job: ExtractionJob,
        isStopped: () -> Boolean,
        onProgress: (percent: Int) -> Unit,
    ): File {
        val run = Run(job)
        running[job.processId] = run
        started += run
        try {
            while (true) {
                val step = run.steps.poll(TIMEOUT_S, TimeUnit.SECONDS)
                    ?: throw AssertionError("conversion ${job.processId} was never told what to do")
                when (step) {
                    is Step.Progress -> onProgress(step.percent)
                    is Step.Write -> File(job.workDir, step.name).writeText(step.content)
                    is Step.Finish -> return File(job.workDir, step.name).apply { writeText(step.content) }
                    is Step.Fail -> throw AudioExtractionException(step.failure, step.detail)
                    Step.Killed -> throw AudioExtractionException(AudioExtraction.Failure.STOPPED)
                }
            }
        } finally {
            running.remove(job.processId, run)
        }
    }

    override fun cancel(processId: String): Boolean {
        cancels += processId
        val run = running[processId] ?: return false
        run.steps += Step.Killed
        return true
    }

    fun killAll() = running.values.forEach { it.steps += Step.Killed }

    fun awaitStarted(index: Int = 0): Run {
        val deadline = System.currentTimeMillis() + TIMEOUT_S * 1000
        while (System.currentTimeMillis() < deadline) {
            started.getOrNull(index)?.let { return it }
            Thread.sleep(5)
        }
        throw AssertionError("no conversion #$index was started")
    }

    class Run(val job: ExtractionJob) {
        internal val steps = LinkedBlockingQueue<Step>()

        val processId: String get() = job.processId

        fun progress(percent: Int) = apply { steps += Step.Progress(percent) }

        /** A file left in the work directory along the way: ffmpeg's half-written output. */
        fun write(name: String, content: String = "half") = apply { steps += Step.Write(name, content) }

        fun finish(name: String = "Video.mp3", content: String = "mp3 bytes") =
            apply { steps += Step.Finish(name, content) }

        fun fail(failure: AudioExtraction.Failure, detail: String? = null) =
            apply { steps += Step.Fail(failure, detail) }
    }

    sealed class Step {
        class Progress(val percent: Int) : Step()
        class Write(val name: String, val content: String) : Step()
        class Finish(val name: String, val content: String) : Step()
        class Fail(val failure: AudioExtraction.Failure, val detail: String?) : Step()
        data object Killed : Step()
    }

    private companion object {
        const val TIMEOUT_S = 10L
    }
}
