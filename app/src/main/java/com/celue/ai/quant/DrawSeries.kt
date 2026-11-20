package com.celue.ai.quant

import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import java.security.MessageDigest
import java.time.LocalDate

/**
 * 期号。日开奖（新澳、澳门）是「年 + 一年第几天」，三分彩是「yyyyMMdd + 当天第几期」，末尾都是 3 位序号。
 * 按日历比较，不按字符串。
 */
class Issue(val text: String, val lottery: Lottery) : Comparable<Issue> {
    val prefix: Int = text.dropLast(3).toInt()
    val seq: Int = text.takeLast(3).toInt()

    fun next(): Issue = if (lottery.isDaily) {
        if (seq >= LocalDate.of(prefix, 12, 31).dayOfYear) Issue("${prefix + 1}001", lottery)
        else Issue("$prefix${pad3(seq + 1)}", lottery)
    } else {
        if (seq >= 24 * 60 / lottery.intervalMinutes) {
            val d = prefixDate().plusDays(1)
            Issue("%04d%02d%02d001".format(d.year, d.monthValue, d.dayOfMonth), lottery)
        } else Issue("$prefix${pad3(seq + 1)}", lottery)
    }

    fun isNextOf(prev: Issue): Boolean = prev.next().text == text

    /** 三分彩期号里的日期。 */
    fun prefixDate(): LocalDate = LocalDate.of(prefix / 10000, prefix / 100 % 100, prefix % 100)

    override fun compareTo(other: Issue): Int = compareValuesBy(this, other, { it.prefix }, { it.seq })
    override fun equals(other: Any?): Boolean = other is Issue && other.text == text && other.lottery == lottery
    override fun hashCode(): Int = text.hashCode()
    override fun toString(): String = text

    companion object {
        /** 格式不对返回 null。 */
        fun parse(text: String, lottery: Lottery): Issue? {
            val t = text.trim()
            val len = if (lottery.isDaily) 7 else 11
            if (t.length != len || !t.all { it.isDigit() } || t.takeLast(3).toInt() == 0) return null
            return runCatching { Issue(t, lottery).also { if (!lottery.isDaily) it.prefixDate() } }.getOrNull()
        }

        private fun pad3(n: Int) = n.toString().padStart(3, '0')
    }
}

/** 清洗后的一期开奖。zodiacs 是接口给的生肖（已转简体），缺了就按开奖日期的农历年推算。 */
class SDraw(val issue: Issue, val date: LocalDate, val numbers: IntArray, val zodiacs: Array<String>) {
    val special: Int get() = numbers[6]
    val lunarYear: Int = NumberRules.lunarYear(date)
}

/** kind：不完整、期号与日期不符、生肖不符、重复、冲突、缺期。 */
data class SeriesProblem(val kind: String, val detail: String)

/** 一个彩种按期号排好的开奖序列，以及清洗时发现的问题。 */
class DrawSeries(val lottery: Lottery, val draws: List<SDraw>, val problems: List<SeriesProblem>) {
    private val index: Map<String, Int> = draws.withIndex().associate { it.value.issue.text to it.index }
    private val gap = BooleanArray(draws.size) { i -> i > 0 && !draws[i].issue.isNextOf(draws[i - 1].issue) }
    private val run = IntArray(draws.size).also { r -> for (i in 1 until draws.size) r[i] = r[i - 1] + if (gap[i]) 1 else 0 }

    fun indexOf(issue: String): Int = index[issue] ?: -1

    /** 第 i 期和上一期之间缺了期。 */
    fun gapBefore(i: Int): Boolean = gap[i]

    /** 第 i 期到第 j 期之间没有缺期。 */
    fun sameRun(i: Int, j: Int): Boolean = run[i] == run[j]

    /** 前 end 期数据的版本：彩种 + 每期期号、开奖日期、号码、生肖的 sha256 前 12 位。日期影响农历年和五行分类，必须进哈希。 */
    fun dataVersion(end: Int): String = versions[end]

    /**
     * 每个前缀的数据版本（下标 = end，0..size）：一次顺序扫完，逐前缀克隆摘要状态取哈希，和逐个从头算逐位一致。
     * 组合推演每次都要带数据版本，回测里 200 期 × 几套规则，原来每次从头算，三分彩 3000 期时占了一半时间。
     */
    private val versions: Array<String> by lazy {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(lottery.code.toByteArray())
        Array(draws.size + 1) { end ->
            if (end > 0) {
                val d = draws[end - 1]
                md.update("|${d.issue.text}:${d.date}:${d.numbers.joinToString(",")}:${d.zodiacs.joinToString(",")}".toByteArray())
            }
            hex6((md.clone() as MessageDigest).digest())
        }
    }

    /** 摘要前 6 个字节的小写十六进制（= 完整十六进制的前 12 位）。 */
    private fun hex6(b: ByteArray): String {
        val hex = "0123456789abcdef"
        val sb = StringBuilder(12)
        for (i in 0 until 6) { val v = b[i].toInt() and 0xff; sb.append(hex[v ushr 4]).append(hex[v and 0xf]) }
        return sb.toString()
    }

    companion object {
        fun build(lottery: Lottery, raw: List<Draw>): DrawSeries {
            val problems = ArrayList<SeriesProblem>()
            val valid = ArrayList<SDraw>()
            for (d in raw) {
                val issue = Issue.parse(d.expect, lottery)
                val time = NumberRules.parseTime(d.openTime)
                val nums = d.numbers
                when {
                    issue == null -> problems += SeriesProblem("不完整", "${d.expect}：期号格式不对")
                    time == null -> problems += SeriesProblem("不完整", "${d.expect}：开奖时间无法识别（${d.openTime}）")
                    nums.size != 7 || nums.any { it !in 1..49 } || nums.toSet().size != 7 ->
                        problems += SeriesProblem("不完整", "${d.expect}：号码不是 7 个不同的 1–49（${nums.joinToString(",")}）")
                    !issueMatchesDate(issue, time.toLocalDate()) ->
                        problems += SeriesProblem("期号与日期不符", "${d.expect} 标在 ${time.toLocalDate()}，已剔除")
                    else -> {
                        val date = time.toLocalDate()
                        val ly = NumberRules.lunarYear(date)
                        val byRule = nums.map { NumberRules.zodiacOf(it, ly) }
                        val z = Array(7) { i ->
                            d.zodiacs.getOrNull(i)?.let { NumberRules.simplify(it.trim()) }?.takeIf { it in NumberRules.ZODIACS } ?: byRule[i]
                        }
                        val diff = (0 until 7).filter { z[it] != byRule[it] }
                        if (diff.isNotEmpty()) problems += SeriesProblem(
                            "生肖不符",
                            "${d.expect}：" + diff.joinToString("，") { "${nums[it]} 接口给 ${z[it]}，按规则是 ${byRule[it]}" },
                        )
                        valid += SDraw(issue, date, nums.toIntArray(), z)
                    }
                }
            }
            val merged = ArrayList<SDraw>()
            for ((text, list) in valid.groupBy { it.issue.text }) {
                val first = list[0]
                when {
                    list.size == 1 -> merged += first
                    list.all { it.date == first.date && it.numbers.contentEquals(first.numbers) && it.zodiacs.contentEquals(first.zodiacs) } -> {
                        merged += first
                        problems += SeriesProblem("重复", "$text 出现 ${list.size} 次，内容相同，已合并")
                    }
                    else -> problems += SeriesProblem("冲突", "$text 有 ${list.size} 条内容不同的记录，已全部去掉")
                }
            }
            merged.sortWith(compareBy { it.issue })
            for (i in 1 until merged.size) {
                val prev = merged[i - 1].issue
                val cur = merged[i].issue
                if (cur.isNextOf(prev)) continue
                val first = prev.next()
                var last = first
                var count = 1
                while (!cur.isNextOf(last) && count < 1_000_000) { last = last.next(); count++ }
                problems += SeriesProblem("缺期", if (count == 1) first.text else "${first.text}–${last.text}，共 $count 期")
            }
            return DrawSeries(lottery, merged, problems)
        }

        /** 日开奖：期号年份要等于开奖日期的年份；三分彩：期号里的日期是开奖当天或前一天。 */
        private fun issueMatchesDate(issue: Issue, date: LocalDate): Boolean =
            if (issue.lottery.isDaily) issue.prefix == date.year
            else issue.prefixDate().let { it == date || it == date.minusDays(1) }
    }
}

/** 截止视图：历史 = 前 end 期，截止期 = 第 end 期，目标期 = 截止期的下一期。 */
class Cut(val series: DrawSeries, val end: Int) {
    init {
        require(end in 1..series.draws.size) { "截止位置 $end 超出范围（共 ${series.draws.size} 期）" }
    }

    val cutoff: SDraw get() = series.draws[end - 1]
    val targetIssue: String = series.draws[end - 1].issue.next().text
    val targetDate: LocalDate =
        if (series.lottery.isDaily) series.draws[end - 1].date.plusDays(1)
        else series.draws[end - 1].issue.next().prefixDate()
    val targetLunarYear: Int = NumberRules.lunarYear(targetDate)
}
