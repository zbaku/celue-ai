package com.celue.ai.quant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** 增量更新（追加 / 修正 / 改日期 / 保留期变化）必须和整份重建逐值一致。 */
class QuantIndexUpdateTest {
    private val catalog = Catalog(TestData.rules)
    private val full = TestData.xinao()

    private fun subjects(): List<Subject> {
        val cats = catalog.groups.take(12).flatMap { it.second }
        return (1..49).map { Subject.Num(it) } + cats.map { Subject.Cat(it) } +
            com.celue.ai.lottery.NumberRules.ZODIACS.map { Subject.Zod(it) } + Catalog.WUXING.map { Subject.Cat(it) }
    }

    private fun assertSameMetrics(series: DrawSeries, a: QuantIndex, b: QuantIndex, end: Int = series.draws.size) {
        for (subject in subjects().filterIndexed { i, _ -> i % 5 == 0 }) {
            for (pos in Pos.entries) for (metric in Metric.entries) for (w in listOf<Int?>(null, 30)) {
                assertEquals(
                    "$subject $pos ${metric.label} window=$w end=$end",
                    b.metric(end, subject, pos, metric, w),
                    a.metric(end, subject, pos, metric, w),
                )
            }
        }
    }

    @Test
    fun appendMatchesFullBuild() {
        val old = DrawSeries(com.celue.ai.lottery.Lottery.XINAO, full.draws.take(600), emptyList())
        val index = QuantIndex.build(old, catalog)
        val updated = index.update(full)
        val fresh = QuantIndex.build(full, catalog)
        assertNotSame(index, updated)
        assertSameMetrics(full, updated, fresh)
        // 追加后旧截止期的结果不变。
        assertSameMetrics(full, updated, index, end = 600)
    }

    @Test
    fun numberCorrectionMatchesFullBuild() {
        val changed = full.draws.toMutableList()
        val i = 500
        val d = changed[i]
        val replacement = (1..49).first { it !in d.numbers }
        changed[i] = SDraw(d.issue, d.date, d.numbers.copyOf().also { it[2] = replacement }, d.zodiacs)
        val series = DrawSeries(com.celue.ai.lottery.Lottery.XINAO, changed, emptyList())
        val updated = QuantIndex.build(full, catalog).update(series)
        assertSameMetrics(series, updated, QuantIndex.build(series, catalog))
    }

    @Test
    fun dateChangeMatchesFullBuild() {
        val changed = full.draws.toMutableList()
        val i = 500
        val d = changed[i]
        changed[i] = SDraw(d.issue, d.date.minusDays(1), d.numbers, d.zodiacs)
        val series = DrawSeries(com.celue.ai.lottery.Lottery.XINAO, changed, emptyList())
        val updated = QuantIndex.build(full, catalog).update(series)
        assertSameMetrics(series, updated, QuantIndex.build(series, catalog))
    }

    @Test
    fun retentionDropOfOldestRebuildsWhole() {
        val series = DrawSeries(com.celue.ai.lottery.Lottery.XINAO, full.draws.drop(3), emptyList())
        val updated = QuantIndex.build(full, catalog).update(series)
        assertSameMetrics(series, updated, QuantIndex.build(series, catalog))
    }

    @Test
    fun unchangedSeriesReturnsSameIndex() {
        val index = QuantIndex.build(full, catalog)
        assertSame(index, index.update(full))
        val sameContent = DrawSeries(com.celue.ai.lottery.Lottery.XINAO, full.draws.toList(), emptyList())
        assertSame(index, index.update(sameContent))
    }
}
