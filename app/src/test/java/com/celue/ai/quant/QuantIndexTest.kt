package com.celue.ai.quant

import com.celue.ai.lottery.NumberRules
import org.junit.Assert.assertEquals
import org.junit.Test

/** 索引与现有暴力 Stats 逐值对拍：118 对象（49 号码 + 52 分类 + 12 生肖 + 5 五行）× 位置 × 指标 × 窗口。 */
class QuantIndexTest {
    private val catalog = Catalog(TestData.rules)
    private val brute = BruteMetrics(catalog)

    private val subjects: List<Subject> = run {
        val cats = catalog.fixedCategoryNames
        check(cats.size == 52) { "52 类，实际 ${cats.size}" }
        (1..49).map { Subject.Num(it) } +
            cats.map { Subject.Cat(it) } +
            NumberRules.ZODIACS.map { Subject.Zod(it) } +
            Catalog.WUXING.map { Subject.Cat(it) }
    }

    @Test
    fun indexCovers118Objects() {
        assertEquals(118, subjects.size)
    }

    @Test
    fun atomicPositionsMatchBruteForceForAllObjectsMetricsAndWindows() {
        val s = TestData.xinao()
        val index = QuantIndex.build(s, catalog)
        val cut = Cut(s, s.draws.size)
        val positions = Pos.entries.filter { it.single }
        val windows = listOf<Int?>(null, 10, 30, 100)
        var n = 0
        for (subject in subjects) for (pos in positions) for (metric in Metric.entries) for (w in windows) {
            assertEquals(
                "$subject $pos ${metric.label} window=$w",
                brute.metric(cut, subject, pos, metric, w),
                index.metric(cut.end, subject, pos, metric, w),
            )
            n++
        }
        assertEquals(118 * 7 * Metric.entries.size * windows.size, n)
    }

    @Test
    fun aggregatePositionsMatchBruteForce() {
        val s = TestData.xinao()
        val index = QuantIndex.build(s, catalog)
        val cut = Cut(s, s.draws.size)
        val metrics = listOf(Metric.PERIODS, Metric.COUNT, Metric.MISS, Metric.STREAK, Metric.MAX_MISS)
        for (subject in subjects) for (pos in listOf(Pos.NORMAL, Pos.ALL)) for (metric in metrics) for (w in listOf<Int?>(null, 30)) {
            assertEquals(
                "$subject $pos ${metric.label} window=$w",
                brute.metric(cut, subject, pos, metric, w),
                index.metric(cut.end, subject, pos, metric, w),
            )
        }
    }

    @Test
    fun prefixSliceMatchesOlderCutoff() {
        val s = TestData.xinao()
        val index = QuantIndex.build(s, catalog)
        val end = s.draws.size - 37
        val cut = Cut(s, end)
        val sample = subjects.filterIndexed { i, _ -> i % 7 == 0 }
        for (subject in sample) for (pos in Pos.entries) for (metric in Metric.entries) {
            assertEquals(
                "$subject $pos ${metric.label}",
                brute.metric(cut, subject, pos, metric, 30),
                index.metric(end, subject, pos, metric, 30),
            )
        }
    }
}
