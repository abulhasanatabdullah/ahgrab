package com.abdullah.snapgrab.core

import android.os.Build
import com.abdullah.snapgrab.BuildConfig
import java.net.HttpURLConnection
import java.net.URL

internal enum class FeedbackKind(val label: String) {
    Opinion("মতামত"),
    Problem("সমস্যা"),
    Crash("crash"),
}

/**
 * What the user chose to send. Only [error] is filled in by the app, and it is redacted.
 * [stars] is the Play Store style rating, 1 to [MAX_STARS], or null when none was given.
 */
internal data class Feedback(
    val kind: FeedbackKind,
    val stars: Int? = null,
    val message: String = "",
    val contact: String = "",
    val error: String? = null,
) {
    init {
        require(stars == null || stars in 1..MAX_STARS) { "stars must be 1..$MAX_STARS, was $stars" }
    }

    companion object {
        const val MAX_STARS = 5
    }
}

/** The few facts about the phone that make a report usable. Nothing that names the user. */
internal data class DeviceFacts(val appVersion: String, val android: String, val phone: String) {
    companion object {
        fun current() = DeviceFacts(
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            phone = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
        )
    }
}

/**
 * What a failed download's "Report problem" sends: the message the user saw, the site and
 * the quality. The site is the host alone (`m.facebook.com`), never the link itself.
 */
internal fun problemReport(errorMessage: String?, url: String, qualityLabel: String): String {
    val host = runCatching { java.net.URI(url.trim()).host }.getOrNull()?.removePrefix("www.")
    return listOfNotNull(
        SensitiveDataRedactor.redact(errorMessage).takeIf { it.isNotEmpty() },
        host?.let { "সাইট: $it" },
        qualityLabel.takeIf { it.isNotBlank() }?.let { "quality: $it" },
    ).joinToString(" | ")
}

/**
 * Sends feedback and crash reports to the developer's Google Form (see [GoogleForm]),
 * which collects them in a Google Sheet, one column per question.
 *
 * Nothing is sent unless the user presses Send, and never a video link: whatever the app
 * adds on its own (an error, a stack trace) goes through [SensitiveDataRedactor] first.
 */
internal object FeedbackForm {

    const val SUBMIT_URL =
        "https://docs.google.com/forms/d/e/1FAIpQLScIwItpE2uHCkzW0eGqV82GTD8HKDEC0EPx_y6uR4UqaT_4yQ/formResponse"

    /** The form's questions, by the id Google gave each (read from the public form page). */
    object Entry {
        const val KIND = "entry.769431106"
        const val RATING = "entry.2052523035"
        const val MESSAGE = "entry.1901771232"
        const val CONTACT = "entry.1358850803"
        const val APP_VERSION = "entry.1274727151"
        const val ANDROID = "entry.698613210"
        const val PHONE = "entry.1250093551"
        const val ERROR = "entry.995439539"
    }

    /** Long enough for a stack trace's useful top, short enough for a Sheet cell. */
    const val MAX_CHARS = 6000

    /** Question → answer, with empty answers left out. */
    fun fields(feedback: Feedback, device: DeviceFacts): List<Pair<String, String>> = listOfNotNull(
        Entry.KIND to feedback.kind.label,
        // A bare number, so the Sheet can average the column.
        feedback.stars?.let { Entry.RATING to it.toString() },
        feedback.message.trim().takeIf { it.isNotEmpty() }?.let { Entry.MESSAGE to it },
        feedback.contact.trim().takeIf { it.isNotEmpty() }?.let { Entry.CONTACT to it },
        Entry.APP_VERSION to device.appVersion,
        Entry.ANDROID to device.android,
        Entry.PHONE to device.phone,
        feedback.error?.trim()?.takeIf { it.isNotEmpty() }?.let { Entry.ERROR to it },
    ).map { (entry, value) -> entry to value.take(MAX_CHARS) }

    /** The form's POST body. */
    fun body(fields: List<Pair<String, String>>): String = GoogleForm.body(fields)

    /**
     * Posts to the form. Blocking; call it off the main thread. True only when the form
     * answered 200: a redirect means it now wants a sign-in, and the entry was lost.
     */
    fun send(
        fields: List<Pair<String, String>>,
        open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    ): Boolean = GoogleForm.post(SUBMIT_URL, fields, open)
}
