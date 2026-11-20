package com.celue.ai.quant

/**
 * 暴力实现：每个指标按查询现算。三分彩不建索引继续走这里；单测用它和 [QuantIndex] 逐值对拍。
 * 口径与 [Stats] 完全一致，改这里必须同时改索引和参照实现。
 */
internal class BruteMetrics(private val catalog: Catalog) {

    /** 第 i 期在这些位置上匹配的球数。 */
    fun hits(cut: Cut, s: Subject, pos: Pos, i: Int): Int {
        val d = cut.series.draws[i]
        var c = 0
        for (k in pos.idx) if (matches(s, d, k)) c++
        return c
    }

    fun metric(cut: Cut, s: Subject, pos: Pos, m: Metric, window: Int?): Double? {
        val n = span(cut, window)
        val from = cut.end - n
        return when (m) {
            Metric.PERIODS -> periods(cut, s, pos, from).toDouble()
            Metric.COUNT -> (from until cut.end).sumOf { hits(cut, s, pos, it) }.toDouble()
            Metric.MISS -> tailRun(cut, s, pos, from, present = false).toDouble()
            Metric.STREAK -> tailRun(cut, s, pos, from, present = true).toDouble()
            Metric.MAX_MISS -> {
                var best = 0
                var run = 0
                for (i in from until cut.end) {
                    if (hits(cut, s, pos, i) > 0) run = 0 else {
                        run++
                        if (run > best) best = run
                    }
                }
                best.toDouble()
            }
            Metric.AVG_MISS -> avgMiss(n, periods(cut, s, pos, from))
        }
    }

    fun span(cut: Cut, window: Int?): Int = if (window == null || window == 0) cut.end else minOf(window, cut.end)

    private fun periods(cut: Cut, s: Subject, pos: Pos, from: Int): Int =
        (from until cut.end).count { hits(cut, s, pos, it) > 0 }

    private fun tailRun(cut: Cut, s: Subject, pos: Pos, from: Int, present: Boolean): Int {
        var c = 0
        for (i in cut.end - 1 downTo from) {
            if ((hits(cut, s, pos, i) > 0) != present) break
            c++
        }
        return c
    }

    private fun avgMiss(n: Int, periods: Int): Double = (n - periods).toDouble() / (periods + 1)

    private fun matches(s: Subject, d: SDraw, k: Int): Boolean = when (s) {
        is Subject.Num -> d.numbers[k] == s.n
        is Subject.Zod -> d.zodiacs[k] == s.z
        is Subject.Cat -> catalog.ballIn(s.name, d.numbers[k], d.zodiacs[k], d.lunarYear)
    }
}
