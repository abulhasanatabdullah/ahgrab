package com.abdullah.snapgrab.browser

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import java.io.File

/**
 * Each open tab's page state ([android.webkit.WebView.saveState]: its Back and Forward
 * history and where it was scrolled to) kept as a file of its own, so a tab comes back
 * as it was after Android stopped the app, or after the tab's WebView was let go to save
 * memory, and not just as an address that loads from the top.
 *
 * Private tabs are never given a file: the caller leaves them out. A file that is too big,
 * cut short or from another WebView version is simply not used; the tab then loads its
 * address as before.
 */
class TabStateStore(private val dir: File) {

    /** Keeps [bytes] for the tab [key]. False, and nothing kept, when they are too big. */
    fun write(key: String, bytes: ByteArray): Boolean {
        if (!validKey(key)) return false
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) {
            delete(key)
            return false
        }
        return runCatching {
            dir.mkdirs()
            // Written beside, then renamed over: a kill half-way leaves the old file, not
            // half of a new one.
            val partial = File(dir, "$key$PARTIAL")
            partial.writeBytes(bytes)
            val target = File(dir, key + SUFFIX)
            if (!partial.renameTo(target)) {
                target.delete()
                if (!partial.renameTo(target)) {
                    partial.delete()
                    error("could not move the tab state into place")
                }
            }
            true
        }.getOrDefault(false)
    }

    /** The bytes kept for [key], or null when there are none (or they cannot be read). */
    fun read(key: String): ByteArray? {
        if (!validKey(key)) return null
        return runCatching {
            val file = File(dir, key + SUFFIX)
            if (!file.isFile || file.length() > MAX_BYTES) null else file.readBytes()
        }.getOrNull()
    }

    fun delete(key: String) {
        if (!validKey(key)) return
        runCatching {
            File(dir, key + SUFFIX).delete()
            File(dir, "$key$PARTIAL").delete()
        }
    }

    /** Removes every file whose tab is not in [keep]: a tab closed, or an old run's. */
    fun prune(keep: Set<String>) {
        runCatching {
            dir.listFiles()?.forEach { file ->
                val key = file.name.removeSuffix(SUFFIX).removeSuffix(PARTIAL)
                if (key !in keep) file.delete()
            }
        }
    }

    companion object {
        /** More than this and a tab's history is not worth the room: it loads from its address. */
        const val MAX_BYTES = 2 * 1024 * 1024

        private const val SUFFIX = ".state"
        private const val PARTIAL = ".state.part"
        private val KEY = Regex("[A-Za-z0-9]{8,64}")

        /** A tab's key becomes a file name: only letters and digits, never a path. */
        fun validKey(key: String): Boolean = KEY.matches(key)

        fun of(context: Context) = TabStateStore(File(context.applicationContext.noBackupFilesDir, "tab_state"))

        /** A new, random tab key. */
        fun newKey(): String = java.util.UUID.randomUUID().toString().replace("-", "")

        /** [state] as bytes; null for an empty one. */
        fun toBytes(state: Bundle): ByteArray? {
            val parcel = Parcel.obtain()
            return try {
                parcel.writeBundle(state)
                parcel.marshall().takeIf { it.isNotEmpty() }
            } catch (_: Throwable) {
                null
            } finally {
                parcel.recycle()
            }
        }

        /**
         * The bundle [toBytes] made, or null when [bytes] are not one. An empty bundle is no
         * page state either (a WebView's is never empty), so it counts as none.
         */
        fun toBundle(bytes: ByteArray): Bundle? {
            if (bytes.isEmpty()) return null
            val parcel = Parcel.obtain()
            return try {
                parcel.unmarshall(bytes, 0, bytes.size)
                parcel.setDataPosition(0)
                parcel.readBundle(TabStateStore::class.java.classLoader)?.takeUnless { it.isEmpty }
            } catch (_: Throwable) {
                null
            } finally {
                parcel.recycle()
            }
        }
    }
}
