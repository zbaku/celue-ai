package com.celue.ai.quant

import com.celue.ai.lottery.Lottery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class QuantCacheTest {
    private val full = TestData.xinao()

    @Test
    fun keyUsesPrefixDataVersion() {
        val old = DrawSeries(Lottery.XINAO, full.draws.take(600), emptyList())
        val changed = full.draws.toMutableList()
        val d = changed[500]
        changed[500] = SDraw(d.issue, d.date.minusDays(1), d.numbers, d.zodiacs)
        val corrected = DrawSeries(Lottery.XINAO, changed, emptyList())

        val kOld = QuantKeys.of(old, 600, "table", "p")
        assertEquals(kOld, QuantKeys.of(full, 600, "table", "p"))
        assertNotEquals(kOld, QuantKeys.of(corrected, 600, "table", "p"))
        assertEquals(
            QuantKeys.of(old, 500, "table", "p"),
            QuantKeys.of(corrected, 500, "table", "p"),
        )
    }

    @Test
    fun targetYearAndEngineVersionArePartOfKey() {
        val s = TestData.xinao()
        val base = QuantKeys.of(s, s.draws.size, "combine", "p")
        assertNotEquals(base, QuantKeys.of(s, s.draws.size, "combine", "p", targetLunarYear = 2025))
        assertNotEquals(base, QuantKeys.of(s, s.draws.size, "combine", "p", engineVersion = "999"))
        assertNotEquals(base, QuantKeys.of(s, s.draws.size, "other", "p"))
        assertNotEquals(base, QuantKeys.of(s, s.draws.size, "combine", "q"))
    }

    @Test
    fun lruEvictsLeastRecentlyUsed() {
        val cache = LruCache<String, Int>(3)
        cache.put("a", 1)
        cache.put("b", 2)
        cache.put("c", 3)
        assertEquals(1, cache.get("a"))
        cache.put("d", 4)
        assertNull(cache.get("b"))
        assertEquals(1, cache.get("a"))
        assertEquals(3, cache.get("c"))
        assertEquals(4, cache.get("d"))
    }

    @Test
    fun lruEvictsByWeight() {
        val cache = LruCache<String, Int>(5) { it.toLong() }
        cache.put("a", 2)
        cache.put("b", 2)
        cache.put("c", 2)
        assertNull(cache.get("a"))
        assertEquals(4L, cache.currentWeight)
        assertEquals(2, cache.size)
    }

    @Test
    fun getOrPutComputesOnce() {
        val cache = LruCache<String, String>(2)
        var calls = 0
        val a = cache.getOrPut("k") { calls++; "v" }
        val b = cache.getOrPut("k") { calls++; "x" }
        assertSame(a, b)
        assertEquals(1, calls)
    }
}
