package com.celue.ai.data

import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.Issue
import com.celue.ai.quant.SeriesProblem
import org.json.JSONObject
import java.time.LocalDate

/** 一次历史请求；postJson 为 null 时用 GET。 */
data class HistoryCall(val url: String, val postJson: String?)

/** 日开奖按年取：GET .../history/<key>/y/<year>。 */
fun Lottery.historyCall(year: Int): HistoryCall =
    HistoryCall("https://history.macaumarksix.com/history/$historyKey/y/$year", null)

/** 三分彩按日取：POST，一次一整天（每天 480 期，pageSize 500 一页取完；接口的翻页参数不起作用）。 */
fun Lottery.historyCall(date: LocalDate): HistoryCall = HistoryCall(
    "https://history.macaumarksix.com/history/$historyKey",
    JSONObject().put("pageNo", 1).put("pageSize", 500).put("date", date.toString()).toString(),
)

/** 同步计划：要发哪些历史请求，以及开奖时间早于 pruneBefore（`yyyy-MM-dd 00:00:00`）的缓存删掉。 */
data class SyncPlan(val calls: List<HistoryCall>, val pruneBefore: String?)

/**
 * 新澳、澳门只用最近两年（最新一期往前两年）；三分彩本机保留一年，每次最多补最近 3 天。
 * today 是北京时间的今天（有缓存时取最新一期的开奖日期）；earliest、latest 是缓存里最早、最新一期的开奖日期。
 */
object SyncPlanner {
    /** 待开奖预测那一期到点没有：[next] 是缓存里最新一期往后推的下一期开奖时间（没有缓存为 null，先拉一次）。 */
    fun drawDue(next: java.time.LocalDateTime?, now: java.time.LocalDateTime): Boolean = next == null || !next.isAfter(now)

    /**
     * 该不该补历史：日开奖 6 小时、三分彩 10 分钟内不重复拉。[last] 是上次补成功的时间（存在设置里，冷启动也算数）；
     * 本地没有这个彩种的数据、记录的时间比现在还晚、或 [force] 时一律补。
     */
    fun historyDue(l: Lottery, now: Long, last: Long, hasData: Boolean, force: Boolean): Boolean {
        if (force || !hasData || last > now) return true
        val minGap = if (l.isDaily) 6 * 3600_000L else 10 * 60_000L
        return now - last >= minGap
    }

    private const val SANFEN_DAYS = 3L
    private const val SANFEN_GAP_DAYS = 7L
    private const val MIN_FULL_DAILY_YEAR_DRAWS = 300
    private val GAP_RANGE = Regex("""(\d{7,11})(?:[–-](\d{7,11}))?""")

    fun dailyCallYear(l: Lottery, call: HistoryCall): Int? =
        if (l.isDaily) call.url.substringAfterLast("/y/", "").toIntOrNull() else null

    /**
     * 仅对已完整过去的年份，且远端未正常返回该年份开奖记录（如上游接口漏掉 2025 年）时，
     * 允许由只读内置历史归档补齐缺期；远端已覆盖该年份时绝不触发。
     */
    fun fallbackYearNeeded(l: Lottery, call: HistoryCall, today: LocalDate, remote: List<Draw>?): Int? {
        val year = dailyCallYear(l, call) ?: return null
        if (year >= today.year) return null
        val prefix = year.toString()
        val yearCount = remote?.count { it.expect.startsWith(prefix) } ?: 0
        return if (yearCount < MIN_FULL_DAILY_YEAR_DRAWS) year else null
    }

    fun plan(l: Lottery, today: LocalDate, earliest: LocalDate?, latest: LocalDate?): SyncPlan {
        if (l.isDaily) {
            val start = (latest ?: today).minusYears(2).plusDays(1)
            val full = earliest == null || earliest.isAfter(start.plusDays(7))
            val years = if (full) start.year..today.year else (latest ?: today).year..today.year
            return SyncPlan(years.map { l.historyCall(it) }, "$start 00:00:00")
        }
        // 缓存没覆盖到 3 天前（空、零星几期、或太久没开）就补满 3 天；否则从缓存最新一期那天补到今天。
        // 注意：date 填当天时接口返回的是最近 24 小时，不是当天 0 点起。
        val start = today.minusDays(SANFEN_DAYS - 1)
        val from = if (earliest == null || latest == null || earliest.isAfter(start) || latest.isBefore(start)) start else latest
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.toList()
        return SyncPlan(days.map { l.historyCall(it) }, "${today.minusDays(365)} 00:00:00")
    }

    /** 根据 [DrawSeries.problems] 里的「缺期」记录反推需要回补的日期（三分彩）或年份（日开奖）请求。 */
    fun gapCalls(l: Lottery, problems: List<SeriesProblem>, today: LocalDate): List<HistoryCall> {
        val gapProblems = problems.filter { it.kind == "缺期" }
        if (gapProblems.isEmpty()) return emptyList()

        val calls = LinkedHashSet<HistoryCall>()
        val minYear = today.minusYears(2).plusDays(1).year
        val minDate = today.minusDays(SANFEN_GAP_DAYS - 1)

        for (p in gapProblems) {
            val m = GAP_RANGE.find(p.detail) ?: continue
            val start = Issue.parse(m.groupValues[1], l) ?: continue
            val end = m.groupValues[2].takeIf { it.isNotEmpty() }?.let { Issue.parse(it, l) } ?: start
            if (l.isDaily) {
                val y0 = maxOf(start.prefix, minYear)
                val y1 = minOf(end.prefix, today.year)
                for (y in y0..y1) calls += l.historyCall(y)
            } else {
                val d0 = maxOf(start.prefixDate(), minDate)
                val d1 = minOf(end.prefixDate(), today)
                if (!d0.isAfter(d1)) {
                    var cur = d0
                    while (!cur.isAfter(d1)) {
                        calls += l.historyCall(cur)
                        cur = cur.plusDays(1)
                    }
                }
            }
        }
        return calls.toList()
    }
}
