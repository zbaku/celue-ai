package com.celue.ai.quant

import com.celue.ai.lottery.Lottery
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** 查询缓存按 dataVersion(end) 键控：追加不影响旧截止期；修正只失效被改位置之后的截止期。 */
class StatsCacheTest {
    private val catalog = Catalog(TestData.rules)
    private val full = TestData.xinao()
    private val subjects = (1..49).map { Subject.Num(it) }

    private fun table(stats: Stats, s: DrawSeries, end: Int): List<StatRow> =
        stats.table(Cut(s, end), subjects, Pos.SPECIAL, listOf(30))

    @Test
    fun appendKeepsOldCutoffCacheAndCorrectionInvalidates() {
        val stats = Stats(catalog)
        val old = DrawSeries(Lottery.XINAO, full.draws.take(600), emptyList())
        val a = table(stats, old, 600)
        // 追加到 730 期后，截止 600 的键没变，直接命中旧结果。
        assertSame(a, table(stats, full, 600))

        // 改第 500 期：截止 600 的版本变了，必须重算；截止 500 的版本没变，仍命中。
        val changed = full.draws.toMutableList()
        val d = changed[500]
        changed[500] = SDraw(d.issue, d.date.minusDays(1), d.numbers, d.zodiacs)
        val corrected = DrawSeries(Lottery.XINAO, changed, emptyList())
        assertNotSame(a, table(stats, corrected, 600))
        assertSame(table(stats, old, 500), table(stats, corrected, 500))
    }
}
