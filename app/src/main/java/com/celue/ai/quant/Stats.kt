package com.celue.ai.quant

/** 统计对象：号码、生肖（历史按接口标签）、分类（组合分类目录里的名字）。 */
sealed interface Subject {
    val label: String

    data class Num(val n: Int) : Subject {
        override val label: String get() = n.toString().padStart(2, '0')
    }

    data class Zod(val z: String) : Subject {
        override val label: String get() = z
    }

    data class Cat(val name: String) : Subject {
        override val label: String get() = name
    }
}

enum class Metric(val label: String) {
    PERIODS("期数"),
    COUNT("个数"),
    MISS("遗漏"),
    MAX_MISS("最大遗漏"),
    AVG_MISS("平均遗漏"),
    STREAK("连开");

    companion object {
        fun of(label: String?): Metric? = entries.firstOrNull { it.label == label }
    }
}

/**
 * 下期跟随：a 出现后隔 k 期 b 也出现的次数（joint）；可配对的 a 出现次数（condition，要求之后隔 k 期已开奖且不跨缺期）；
 * a 在窗口内实际出现的次数（appearances，含最新一期这种还没法配对的）。
 */
data class Follow(val joint: Int, val condition: Int, val appearances: Int = condition)

/** 走势的一行（最新在前）。numbers / zodiacs 按位置顺序；attrs 的值按球用逗号连接。 */
data class TrendRow(val issue: String, val numbers: List<Int>, val zodiacs: List<String>, val attrs: Map<String, String>)

/** 切换结果：总次数 + 每个状态作为「新状态」被切进来的次数（从别的状态切到它）。 */
data class SwitchResult(val total: Int, val byState: Map<Subject, Int>)

/** 全表统计的一行。values 的键是 (指标, 窗口)，窗口为 null 表示全部历史。 */
data class StatRow(val subject: Subject, val values: Map<Pair<Metric, Int?>, Double?>)

/**
 * 纯统计指标。窗口 = 截止期往前 window 期（不够就按实际期数，见 span）；window 为 null 表示截止期以前的全部历史。
 * 缺期不当作没出现：窗口按实际开奖期数数；隔期配对只在同一连续段内算。
 *
 * 日开彩种（新澳、澳门）的指标走 [QuantIndex] 前缀索引；三分彩继续用 [BruteMetrics] 现算。
 * 结果口径完全一致，[QuantIndexTest] 逐值对拍。
 */
class Stats(private val catalog: Catalog) {

    private val brute = BruteMetrics(catalog)
    private val indexLock = Any()
    @Volatile private var indexedSeries: DrawSeries? = null
    @Volatile private var indexed: QuantIndex? = null

    /** table 结果按行数计权重；上限约 2 万行，足够最近的几个截止期。 */
    private val tableCache = LruCache<QuantKey, List<StatRow>>(20_000L) { it.size.toLong() }

    /** 第 i 期在这些位置上匹配的球数。 */
    fun hits(cut: Cut, s: Subject, pos: Pos, i: Int): Int = brute.hits(cut, s, pos, i)

    /** 实际用到的期数。window 为 null 或 0 表示全部历史。 */
    fun span(cut: Cut, window: Int?): Int = brute.span(cut, window)

    fun metric(cut: Cut, s: Subject, pos: Pos, m: Metric, window: Int?): Double? =
        if (cut.series.lottery.isDaily) indexFor(cut.series).metric(cut.end, s, pos, m, window)
        else brute.metric(cut, s, pos, m, window)

    /**
     * 切换：把 subjects 当作互斥状态（一期的状态 = 第一个匹配的对象，都不匹配算一种状态），
     * 窗口内相邻两期状态不同的次数，跨缺期的不算。多球位置返回 null。
     */
    fun switches(cut: Cut, subjects: List<Subject>, pos: Pos, window: Int): SwitchResult? {
        if (!pos.single) return null
        val from = cut.end - span(cut, window)
        fun state(i: Int): Int = subjects.indexOfFirst { hits(cut, it, pos, i) > 0 }
        var total = 0
        val by = LinkedHashMap<Subject, Int>().apply { subjects.forEach { put(it, 0) } }
        for (t in from + 1 until cut.end) {
            if (!cut.series.sameRun(t - 1, t)) continue
            val a = state(t - 1)
            val b = state(t)
            if (a == b) continue
            total++
            if (b >= 0) by[subjects[b]] = by.getValue(subjects[b]) + 1
        }
        return SwitchResult(total, by)
    }

    /** 全表（保留自然对象输入顺序，避免按热门频次排序诱导追热）。 */
    fun tableNatural(cut: Cut, subjects: List<Subject>, pos: Pos, windows: List<Int>): List<StatRow> =
        table(cut, subjects, pos, windows)

    /** 全表：每个对象都列出（含 0 次的），每个窗口给期数、个数、最大遗漏、平均遗漏，另给当前遗漏和连开，保持输入顺序。 */
    fun table(cut: Cut, subjects: List<Subject>, pos: Pos, windows: List<Int>): List<StatRow> {
        val params = buildString {
            append(pos.name).append('|').append(windows.joinToString(",")).append('|')
            for (s in subjects) append(s).append(',')
        }
        return tableCache.getOrPut(QuantKeys.of(cut.series, cut.end, "table", params)) {
            computeTable(cut, subjects, pos, windows)
        }
    }

    private fun computeTable(cut: Cut, subjects: List<Subject>, pos: Pos, windows: List<Int>): List<StatRow> =
        subjects.map { s ->
            val v = LinkedHashMap<Pair<Metric, Int?>, Double?>()
            for (w in windows) for (m in listOf(Metric.PERIODS, Metric.COUNT, Metric.MAX_MISS, Metric.AVG_MISS)) {
                v[m to w] = metric(cut, s, pos, m, w)
            }
            v[Metric.MISS to null] = metric(cut, s, pos, Metric.MISS, null)
            v[Metric.STREAK to null] = metric(cut, s, pos, Metric.STREAK, null)
            StatRow(s, v)
        }

    /** 下期跟随：只数窗口内出现了 a、第 t+k 期在截止期以内、两期之间没有缺期的 t；condition 是可配对数，appearances 含没法配对的最新几期。 */
    fun follow(cut: Cut, a: Subject, b: Subject, pos: Pos, posB: Pos, window: Int, k: Int): Follow {
        val from = cut.end - span(cut, window)
        var joint = 0
        var condition = 0
        var appearances = 0
        for (t in from until cut.end) {
            if (hits(cut, a, pos, t) == 0) continue
            appearances++
            if (t >= cut.end - k || !cut.series.sameRun(t, t + k)) continue
            condition++
            if (hits(cut, b, posB, t + k) > 0) joint++
        }
        return Follow(joint, condition, appearances)
    }

    /** 同一个位置上的跟随（旧签名，pos_b 不写时用）。 */
    fun follow(cut: Cut, a: Subject, b: Subject, pos: Pos, window: Int, k: Int): Follow = follow(cut, a, b, pos, pos, window, k)

    /** 同期共现：窗口内同一期里 a、b 都出现的期数（可以是不同的球，a 按 pos、b 按 posB）。 */
    fun coOccur(cut: Cut, a: Subject, b: Subject, pos: Pos, posB: Pos, window: Int): Int {
        val from = cut.end - span(cut, window)
        return (from until cut.end).count { hits(cut, a, pos, it) > 0 && hits(cut, b, posB, it) > 0 }
    }

    fun coOccur(cut: Cut, a: Subject, b: Subject, pos: Pos, window: Int): Int = coOccur(cut, a, b, pos, pos, window)

    /** 走势：最近 n 期（最新在前）在这些位置上的号码、生肖和常用属性。 */
    fun trend(cut: Cut, pos: Pos, n: Int): List<TrendRow> {
        val from = maxOf(0, cut.end - n)
        return (cut.end - 1 downTo from).map { i ->
            val d = cut.series.draws[i]
            val attrs = LinkedHashMap<String, String>()
            for ((label, names) in TREND_ATTRS) {
                attrs[label] = pos.idx.joinToString(",") { k ->
                    val hit = names.firstOrNull { catalog.ballIn(it, d.numbers[k], d.zodiacs[k], d.lunarYear) } ?: ""
                    if (label == "波色") hit.removeSuffix("波") else hit
                }
            }
            TrendRow(d.issue.text, pos.idx.map { d.numbers[it] }, pos.idx.map { d.zodiacs[it] }, attrs)
        }
    }

    /** 每个彩种缓存一份索引；同一彩种换序列时走增量更新，换彩种才整份重建。 */
    private fun indexFor(series: DrawSeries): QuantIndex {
        val fast = indexed
        if (fast != null && indexedSeries === series) return fast
        return synchronized(indexLock) {
            val current = indexed
            val next = if (current != null && indexedSeries?.lottery == series.lottery) {
                current.update(series)
            } else {
                QuantIndex.build(series, catalog)
            }
            indexed = next
            indexedSeries = series
            next
        }
    }

    private companion object {
        /** 走势里的属性：显示名 → 依次判断的分类（取第一个属于的）。显示时去掉「波」字。 */
        val TREND_ATTRS: List<Pair<String, List<String>>> = listOf(
            "波色" to listOf("红波", "蓝波", "绿波"),
            "单双" to listOf("单", "双"),
            "大小" to listOf("大", "小"),
            "尾数" to (0..9).map { "${it}尾" },
            "头数" to (0..4).map { "${it}头" },
            "合单双" to listOf("合单", "合双"),
            "五行" to Catalog.WUXING,
            "家禽野兽" to listOf("家禽", "野兽"),
        )
    }
}
