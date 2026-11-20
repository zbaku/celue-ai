package com.celue.ai.quant

import com.celue.ai.lottery.NumberRules

/**
 * 按开奖序列建的不可变快照索引：9 个位置（7 原子 + 平码 + 7码）× 118 对象（49 号码 + 52 分类 + 12 生肖 + 5 五行）。
 * 任意截止期 end 用前缀偏移取数；日开彩种（新澳、澳门）建索引，三分彩继续走暴力路径。
 *
 * 每个原子位置每期存「期数前缀」和「球数前缀」；平码/7码在建索引时就把 6/7 个原子位置聚合成独立位置，
 * 查询直接相减，O(1)。最大遗漏、遗漏、连开在时间轴上扫，730 期量级足够快。
 */
class QuantIndex private constructor(
    private val series: DrawSeries,
    private val catalog: Catalog,
    startIndex: Int = 0,
    seed: QuantIndex? = null,
) {

    private val n = series.draws.size
    private val posList = Pos.entries
    private val objectCount = 118

    private val catNames = catalog.fixedCategoryNames
    private val zodiacNames = NumberRules.ZODIACS.toList()
    private val elementNames = Catalog.WUXING

    private val catOffset = 49
    private val zodOffset = catOffset + catNames.size
    private val elemOffset = zodOffset + zodiacNames.size

    private val catIndex: Map<String, Int> = catNames.withIndex().associate { it.value to catOffset + it.index }
    private val zodIndex: Map<String, Int> = zodiacNames.withIndex().associate { it.value to zodOffset + it.index }
    private val elemIndex: Map<String, Int> = elementNames.withIndex().associate { it.value to elemOffset + it.index }

    /** [end][pos.ordinal × 118 + object] = 前 end 期出现过的期数。 */
    private val periodPrefix: Array<IntArray>

    /** [end][pos.ordinal × 118 + object] = 前 end 期出现的球数。 */
    private val ballPrefix: Array<IntArray>

    init {
        require(series.lottery.isDaily) { "三分彩本期不建索引" }
        require(startIndex in 0..n) { "重建起点 $startIndex 超出范围（共 $n 期）" }
        require(seed == null || startIndex <= seed.n) { "种子索引太短" }
        periodPrefix = Array(n + 1) { IntArray(posList.size * objectCount) }
        ballPrefix = Array(n + 1) { IntArray(posList.size * objectCount) }

        // 差异点之前的前缀和旧索引逐行共享（数组构建后不再修改，共享安全）。
        if (seed != null && startIndex > 0) {
            for (i in 0..startIndex) {
                periodPrefix[i] = seed.periodPrefix[i]
                ballPrefix[i] = seed.ballPrefix[i]
            }
        }

        var prevPeriod = periodPrefix[startIndex]
        var prevBall = ballPrefix[startIndex]
        val counts = IntArray(objectCount)
        for (t in startIndex until n) {
            val memberships = Array(7) { k -> membership(t, k) }
            val curPeriod = prevPeriod.copyOf()
            val curBall = prevBall.copyOf()
            for (p in posList.indices) {
                val pos = posList[p]
                val base = p * objectCount
                counts.fill(0)
                for (k in pos.idx) for (o in memberships[k]) counts[o]++
                for (o in 0 until objectCount) {
                    val c = counts[o]
                    if (c > 0) curPeriod[base + o]++
                    curBall[base + o] += c
                }
            }
            periodPrefix[t + 1] = curPeriod
            ballPrefix[t + 1] = curBall
            prevPeriod = curPeriod
            prevBall = curBall
        }
    }

    val size: Int get() = n

    /**
     * 用新序列更新：前缀逐项比较（期号、开奖日期、号码、生肖）。
     * 全相同返回自己；差异点在后半段就复用前缀、只重放后缀；差异在前半段或整份结构变化就整份重建。
     */
    fun update(next: DrawSeries): QuantIndex {
        if (next === series) return this
        if (next.lottery != series.lottery) return build(next, catalog)
        val common = minOf(n, next.draws.size)
        var d = 0
        while (d < common) {
            val a = series.draws[d]
            val b = next.draws[d]
            if (a.issue.text != b.issue.text || a.date != b.date ||
                !a.numbers.contentEquals(b.numbers) || !a.zodiacs.contentEquals(b.zodiacs)
            ) break
            d++
        }
        if (d == n && d == next.draws.size) return this
        val fullRebuild = d < n / 2
        return QuantIndex(
            next, catalog,
            startIndex = if (fullRebuild) 0 else d,
            seed = if (fullRebuild) null else this,
        )
    }

    fun metric(end: Int, subject: Subject, pos: Pos, metric: Metric, window: Int?): Double? {
        require(end in 0..n) { "截止位置 $end 超出范围（共 $n 期）" }
        val o = objectOf(subject)
        val span = if (window == null || window == 0) end else minOf(window, end)
        val from = end - span
        val base = pos.ordinal * objectCount

        fun present(t: Int): Boolean =
            o >= 0 && periodPrefix[t + 1][base + o] > periodPrefix[t][base + o]

        fun periods(): Int = if (o < 0) 0 else periodPrefix[end][base + o] - periodPrefix[from][base + o]
        fun balls(): Int = if (o < 0) 0 else ballPrefix[end][base + o] - ballPrefix[from][base + o]
        fun tail(want: Boolean): Int {
            var c = 0
            for (t in end - 1 downTo from) {
                if (present(t) != want) break
                c++
            }
            return c
        }

        return when (metric) {
            Metric.PERIODS -> periods().toDouble()
            Metric.COUNT -> balls().toDouble()
            Metric.MISS -> tail(false).toDouble()
            Metric.STREAK -> tail(true).toDouble()
            Metric.MAX_MISS -> {
                var best = 0
                var run = 0
                for (t in from until end) {
                    if (present(t)) run = 0 else {
                        run++
                        if (run > best) best = run
                    }
                }
                best.toDouble()
            }
            Metric.AVG_MISS -> avgMiss(span, periods())
        }
    }

    private fun objectOf(s: Subject): Int = when (s) {
        is Subject.Num -> if (s.n in 1..49) s.n - 1 else -1
        is Subject.Zod -> zodIndex[s.z] ?: -1
        is Subject.Cat -> catIndex[s.name] ?: zodIndex[s.name] ?: elemIndex[s.name] ?: -1
    }

    /** 一个球属于哪些索引对象：号码本身 + 52 分类 + 生肖（接口标签）+ 五行。 */
    private fun membership(t: Int, k: Int): IntArray {
        val d = series.draws[t]
        val number = d.numbers[k]
        val zodiac = d.zodiacs[k]
        val out = IntArray(1 + catNames.size + 1 + elementNames.size)
        var w = 0
        out[w++] = number - 1
        for (ci in catNames.indices) {
            if (catalog.ballIn(catNames[ci], number, zodiac, d.lunarYear)) out[w++] = catOffset + ci
        }
        zodIndex[zodiac]?.let { out[w++] = it }
        for (ei in elementNames.indices) {
            if (catalog.ballIn(elementNames[ei], number, zodiac, d.lunarYear)) out[w++] = elemOffset + ei
        }
        return out.copyOf(w)
    }

    private fun avgMiss(n: Int, periods: Int): Double = (n - periods).toDouble() / (periods + 1)

    companion object {
        fun build(series: DrawSeries, catalog: Catalog): QuantIndex = QuantIndex(series, catalog)
    }
}
