package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure map logic with a fake clock, so plain JUnit. */
class ExpiringCacheTest {

    private var now = 1_000L
    private val cache = ExpiringCache<String, String>(ttlMs = 100, now = { now })

    @Test
    fun `a fresh entry is returned`() {
        cache.put("a", "info")
        now += 99
        assertEquals("info", cache.get("a"))
    }

    /** Same window as before the cache was swept: fresh means strictly younger than the TTL. */
    @Test
    fun `an entry exactly as old as the TTL has expired`() {
        cache.put("a", "info")
        now += 100
        assertNull(cache.get("a"))
    }

    @Test
    fun `looking up an expired entry removes it`() {
        cache.put("a", "info")
        now += 500
        assertNull(cache.get("a"))
        assertEquals(0, cache.size)
    }

    @Test
    fun `storing sweeps out every expired entry`() {
        cache.put("a", "1")
        cache.put("b", "2")
        now += 150
        cache.put("c", "3")
        assertEquals(1, cache.size)
        assertEquals("3", cache.get("c"))
    }

    @Test
    fun `storing keeps entries that are still fresh`() {
        cache.put("a", "1")
        now += 50
        cache.put("b", "2")
        assertEquals(2, cache.size)
        assertEquals("1", cache.get("a"))
    }

    @Test
    fun `storing again restarts the clock`() {
        cache.put("a", "old")
        now += 80
        cache.put("a", "new")
        now += 80
        assertEquals("new", cache.get("a"))
    }

    @Test
    fun `a missing key is null`() {
        assertNull(cache.get("nothing"))
    }
}
