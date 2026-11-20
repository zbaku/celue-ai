package com.celue.ai.quant

import com.celue.ai.i18n.Lang
import com.celue.ai.lottery.NumberRules

/** 纯条件交集统计：按目标农历年解析出交集号码并统计历史出现与遗漏（不含理论基准或排名）。 */
data class PureConditionStats(
    val numbers: Set<Int>,
    val steps: List<Pair<String, Int>>,
    val windowSpan: Int,
    val totalDraws: Int,
    val windowPeriods: Int,
    val windowCount: Int,
    val allPeriods: Int,
    val currentMiss: Int,
    val maxMissInWindow: Int,
    val streak: Int,
)

/** 纯同期同出/连码/连肖统计（直接遍历开奖序列，不依赖索引、理论基准或排名）。 */
data class PureCooccurStats(
    val objects: List<Subject>,
    val positions: List<Pos>,
    val windowSpan: Int,
    val totalDraws: Int,
    val periods: Int,
    val allPeriods: Int,
    val currentMiss: Int,
    val maxMissInWindow: Int,
    val streak: Int,
)

/** 纯组合统计：纯条件交集 / 多对象同期同出 / 连码 / 连肖。直接遍历开奖序列，不碰数据库。 */
class QuantCombos(private val catalog: Catalog) {

    /** 纯组合条件统计：按目标期农历年解析交集号码并统计窗口/全历史出现与遗漏，不含理论基准或打分。 */
    fun pureCondition(
        cut: Cut,
        conditions: List<List<PureCondRef>>,
        pos: Pos = Pos.SPECIAL,
        window: Int = 100,
        lang: Lang = Lang.ZH,
    ): PureConditionStats {
        val cond = catalog.applyPure(conditions, cut.targetLunarYear, lang)
        val draws = cut.series.draws
        val s = scanDraws(cut, window) { t ->
            val d = draws[t]
            pos.idx.count { d.numbers[it] in cond.numbers }
        }
        return PureConditionStats(
            numbers = cond.numbers,
            steps = cond.steps,
            windowSpan = s.windowSpan,
            totalDraws = s.totalDraws,
            windowPeriods = s.windowPeriods,
            windowCount = s.windowCount,
            allPeriods = s.allPeriods,
            currentMiss = s.currentMiss,
            maxMissInWindow = s.maxMissInWindow,
            streak = s.streak,
        )
    }

    /** 纯多对象同期同出统计：直接遍历开奖序列，支持三分彩等无索引彩种。 */
    fun pureCooccur(
        cut: Cut,
        objects: List<Subject>,
        positions: List<Pos> = listOf(Pos.ALL),
        window: Int = 100,
    ): PureCooccurStats {
        require(objects.isNotEmpty()) { "组合对象不能为空" }
        val alignedPos = aligned(objects.size, positions)
        val draws = cut.series.draws
        val s = scanDraws(cut, window) { t ->
            val d = draws[t]
            if (objects.indices.all { i -> presentInDraw(d, objects[i], alignedPos[i]) }) 1 else 0
        }
        return PureCooccurStats(
            objects = objects,
            positions = alignedPos,
            windowSpan = s.windowSpan,
            totalDraws = s.totalDraws,
            periods = s.windowPeriods,
            allPeriods = s.allPeriods,
            currentMiss = s.currentMiss,
            maxMissInWindow = s.maxMissInWindow,
            streak = s.streak,
        )
    }

    /** 纯连码统计：指定 2–3 个不重复号码在平码（前 6 球）同期同出统计。 */
    fun pureLianMa(cut: Cut, numbers: List<Int>, window: Int = 100): PureCooccurStats {
        require(numbers.size in 2..3) { "连码必须指定 2–3 个号码，实际为 ${numbers.size}" }
        require(numbers.all { it in 1..49 }) { "连码号码必须在 1–49 之间：${numbers.joinToString(",")}" }
        require(numbers.distinct().size == numbers.size) { "连码号码不能重复：${numbers.joinToString(",")}" }
        return pureCooccur(cut, numbers.map { Subject.Num(it) }, listOf(Pos.NORMAL), window)
    }

    /** 纯连肖统计：指定 2–5 个不重复生肖在 7 码同期同出统计（按每期实际农历年生肖匹配）。 */
    fun pureLianXiao(cut: Cut, zodiacs: List<String>, window: Int = 100): PureCooccurStats {
        val normalized = zodiacs.map { NumberRules.simplify(it.trim()) }
        require(normalized.size in 2..5) { "连肖必须指定 2–5 个生肖，实际为 ${normalized.size}" }
        require(normalized.all { it in NumberRules.ZODIACS }) { "存在无效生肖：${normalized.joinToString(",")}" }
        require(normalized.distinct().size == normalized.size) { "连肖生肖不能重复：${normalized.joinToString(",")}" }
        return pureCooccur(cut, normalized.map { Subject.Zod(it) }, listOf(Pos.ALL), window)
    }

    private data class ScanStats(
        val windowSpan: Int,
        val totalDraws: Int,
        val windowPeriods: Int,
        val windowCount: Int,
        val allPeriods: Int,
        val currentMiss: Int,
        val maxMissInWindow: Int,
        val streak: Int,
    )

    private inline fun scanDraws(cut: Cut, window: Int, ballHitsAt: (Int) -> Int): ScanStats {
        require(window >= 0) { "窗口不能为负数：$window" }
        val end = cut.end
        val windowSpan = span(cut, window)
        val from = end - windowSpan
        var windowPeriods = 0
        var windowCount = 0
        var allPeriods = 0
        var maxMissInWindow = 0
        var missRun = 0
        var curHitRun = 0
        var curMissRun = 0
        for (t in 0 until end) {
            val hits = ballHitsAt(t)
            val present = hits > 0
            if (present) {
                allPeriods++
                curHitRun++
                curMissRun = 0
            } else {
                curHitRun = 0
                curMissRun++
            }
            if (t >= from) {
                if (present) {
                    windowPeriods++
                    windowCount += hits
                    missRun = 0
                } else {
                    missRun++
                    if (missRun > maxMissInWindow) maxMissInWindow = missRun
                }
            }
        }
        return ScanStats(windowSpan, end, windowPeriods, windowCount, allPeriods, curMissRun, maxMissInWindow, curHitRun)
    }

    private fun presentInDraw(d: SDraw, subject: Subject, pos: Pos): Boolean =
        pos.idx.any { k -> ballMatches(d, k, subject) }

    private fun ballMatches(d: SDraw, k: Int, subject: Subject): Boolean = when (subject) {
        is Subject.Num -> d.numbers[k] == subject.n
        is Subject.Zod -> d.zodiacs[k] == subject.z
        is Subject.Cat -> catalog.ballIn(subject.name, d.numbers[k], d.zodiacs[k], d.lunarYear)
    }

    private fun span(cut: Cut, window: Int): Int = if (window <= 0) cut.end else minOf(window, cut.end)

    private fun aligned(n: Int, positions: List<Pos>): List<Pos> {
        require(positions.isNotEmpty()) { "位置不能为空" }
        if (positions.size == n) return positions
        if (positions.size == 1) return List(n) { positions[0] }
        throw IllegalArgumentException("位置数（${positions.size}）必须和对象数（$n）一致")
    }
}
