package com.abdullah.snapgrab.core

import java.util.concurrent.ConcurrentHashMap

/**
 * A map whose entries count only for [ttlMs] after they were stored.
 *
 * An expired entry is dropped when it is looked up, and every store sweeps out the rest,
 * so links resolved once and never reopened do not pile up for the life of the process.
 * Lookups and stores are safe from any thread.
 */
internal class ExpiringCache<K : Any, V : Any>(
    private val ttlMs: Long,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Entry<V>(val value: V, val storedAt: Long)

    private val entries = ConcurrentHashMap<K, Entry<V>>()

    private fun Entry<V>.isFresh(at: Long) = at - storedAt < ttlMs

    /** The value stored for [key], or null when there is none or it has expired. */
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (entry.isFresh(now())) return entry.value
        // Only this entry: a fresher one stored meanwhile by another thread stays.
        entries.remove(key, entry)
        return null
    }

    fun put(key: K, value: V) {
        val at = now()
        entries.values.removeIf { !it.isFresh(at) }
        entries[key] = Entry(value, at)
    }

    /** How many entries are held, expired or not. For tests. */
    val size: Int get() = entries.size
}
