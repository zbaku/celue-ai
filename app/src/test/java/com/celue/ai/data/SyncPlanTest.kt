package com.celue.ai.data

import com.celue.ai.lottery.DrawParsing
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.SeriesProblem
import com.celue.ai.quant.TestData
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SyncPlanTest {
    @Test fun drawDueOnlyAfterNextDrawTime() {
        val now = java.time.LocalDateTime.parse("2026-11-12T21:33:00")
        org.junit.Assert.assertFalse(SyncPlanner.drawDue(java.time.LocalDateTime.parse("2026-11-12T22:32:00"), now))
        org.junit.Assert.assertTrue(SyncPlanner.drawDue(java.time.LocalDateTime.parse("2026-11-12T21:32:00"), now))
        org.junit.Assert.assertTrue(SyncPlanner.drawDue(now, now))
        org.junit.Assert.assertTrue(SyncPlanner.drawDue(null, now)) // 本地没有开奖记录，先拉一次
    }

    @Test fun historyDueFollowsGapAndSurvivesRestart() {
        val h = 3_600_000L
        val now = 100 * h
        // 日开奖 6 小时一次、三分彩 10 分钟一次；上次时间来自持久化记录，冷启动也照算
        org.junit.Assert.assertFalse(SyncPlanner.historyDue(Lottery.XINAO, now, now - 5 * h, hasData = true, force = false))
        org.junit.Assert.assertTrue(SyncPlanner.historyDue(Lottery.XINAO, now, now - 7 * h, hasData = true, force = false))
        org.junit.Assert.assertFalse(SyncPlanner.historyDue(Lottery.SANFEN, now, now - 9 * 60_000L, hasData = true, force = false))
        org.junit.Assert.assertTrue(SyncPlanner.historyDue(Lottery.SANFEN, now, now - 11 * 60_000L, hasData = true, force = false))
        org.junit.Assert.assertTrue(SyncPlanner.historyDue(Lottery.XINAO, now, 0, hasData = true, force = false))
        org.junit.Assert.assertTrue(SyncPlanner.historyDue(Lottery.XINAO, now, now - 60_000L, hasData = true, force = true))
        // 本地没有数据（比如库被清过）就不管节流
        org.junit.Assert.assertTrue(SyncPlanner.historyDue(Lottery.XINAO, now, now - 60_000L, hasData = false, force = false))
        // 记录的时间在未来（改过系统时间）也要补
        org.junit.Assert.assertTrue(SyncPlanner.historyDue(Lottery.XINAO, now, now + h, hasData = true, force = false))
    }

    private val today = LocalDate.parse("2026-11-12")

    @Test fun parsesRecordsWrapper() {
        val body = """{"code":"S00000","msg":"处理成功","data":{"records":[
            {"expect":"20261111480","openTime":"2026-11-11 23:57:00","openCode":"38,11,21,04,08,22,17","wave":"green,green,green,blue,red,green,green","zodiac":"蛇,猴,狗,兔,豬,雞,虎"},
            {"expect":"20261111479","openTime":"2026-11-11 23:54:00","openCode":"01,02,03,04,05,06,07","wave":"red,red,blue,blue,green,green,red","zodiac":"馬,蛇,龍,兔,虎,牛,鼠"}
        ],"total":0,"size":10,"current":1,"pages":0}}"""
        val list = DrawParsing.parseList(Lottery.SANFEN, body, TestData.rules)
        assertEquals(listOf("20261111480", "20261111479"), list.map { it.expect })
        assertEquals(listOf(38, 11, 21, 4, 8, 22, 17), list[0].numbers)
        assertEquals(listOf("蛇", "猴", "狗", "兔", "猪", "鸡", "虎"), list[0].zodiacs)
        assertEquals(17, list[0].special)
    }

    @Test fun dailyFullWhenEmpty() {
        val p = SyncPlanner.plan(Lottery.XINAO, today, null, null)
        assertEquals((2024..2026).map { "https://history.macaumarksix.com/history/macaujc2/y/$it" }, p.calls.map { it.url })
        p.calls.forEach { assertNull(it.postJson) }
        assertEquals("2024-11-13 00:00:00", p.pruneBefore)
    }

    @Test fun dailyOnlyCurrentYearWhenFull() {
        val p = SyncPlanner.plan(Lottery.AOMEN, today, LocalDate.parse("2024-11-13"), LocalDate.parse("2026-11-11"))
        assertEquals(listOf("https://history.macaumarksix.com/history/macaujc/y/2026"), p.calls.map { it.url })
        // 窗口起点按缓存里最新一期往前两年
        assertEquals("2024-11-12 00:00:00", p.pruneBefore)
    }

    @Test fun dailyRefetchesWhenStartMissing() {
        val p = SyncPlanner.plan(Lottery.XINAO, today, LocalDate.parse("2025-03-01"), LocalDate.parse("2026-11-11"))
        assertEquals(listOf(2024, 2025, 2026), p.calls.map { it.url.takeLast(4).toInt() })
    }

    @Test fun sanfenPlanByDate() {
        val empty = SyncPlanner.plan(Lottery.SANFEN, today, null, null)
        assertEquals(3, empty.calls.size)
        for ((call, date) in empty.calls.zip(listOf("2026-11-10", "2026-11-11", "2026-11-12"))) {
            assertEquals("https://history.macaumarksix.com/history/macaujc3", call.url)
            val body = JSONObject(call.postJson!!)
            assertEquals(date, body.getString("date"))
            assertEquals(1, body.getInt("pageNo"))
            assertEquals(500, body.getInt("pageSize"))
        }
        assertEquals("2025-11-12 00:00:00", empty.pruneBefore)
        val fresh = SyncPlanner.plan(Lottery.SANFEN, today, LocalDate.parse("2026-11-01"), today)
        assertEquals(listOf("2026-11-12"), fresh.calls.map { JSONObject(it.postJson!!).getString("date") })
        val yesterday = SyncPlanner.plan(Lottery.SANFEN, today, LocalDate.parse("2026-11-01"), today.minusDays(1))
        assertEquals(listOf("2026-11-11", "2026-11-12"), yesterday.calls.map { JSONObject(it.postJson!!).getString("date") })
        // 缓存里只有今天零星几期（第 1 版攒下的）：最早一期没覆盖到 3 天前，也要补满 3 天
        val sparse = SyncPlanner.plan(Lottery.SANFEN, today, today, today)
        assertEquals(listOf("2026-11-10", "2026-11-11", "2026-11-12"), sparse.calls.map { JSONObject(it.postJson!!).getString("date") })
        // 隔了一周没开：只补最近 3 天
        val stale = SyncPlanner.plan(Lottery.SANFEN, today, LocalDate.parse("2026-10-01"), today.minusDays(7))
        assertEquals(listOf("2026-11-10", "2026-11-11", "2026-11-12"), stale.calls.map { JSONObject(it.postJson!!).getString("date") })
    }

    @Test fun gapCallsTargetMissingSanfenDatesAndDailyYears() {
        val sanfenGaps = listOf(
            SeriesProblem("缺期", "20261110109–20261110403，共 295 期"),
            SeriesProblem("重复", "20261112001 出现 2 次"),
            SeriesProblem("缺期", "20261111480–20261112002，共 3 期"),
            // 超过近 7 天窗口的旧缺期不触发无限回溯
            SeriesProblem("缺期", "20261001001–20261001010，共 10 期"),
        )
        val sanfenCalls = SyncPlanner.gapCalls(Lottery.SANFEN, sanfenGaps, today)
        assertEquals(
            listOf("2026-11-10", "2026-11-11", "2026-11-12"),
            sanfenCalls.map { JSONObject(it.postJson!!).getString("date") },
        )

        val dailyGaps = listOf(
            SeriesProblem("缺期", "2025300"),
            SeriesProblem("缺期", "2026001–2026003，共 3 期"),
        )
        val dailyCalls = SyncPlanner.gapCalls(Lottery.XINAO, dailyGaps, today)
        assertEquals(
            listOf(
                "https://history.macaumarksix.com/history/macaujc2/y/2025",
                "https://history.macaumarksix.com/history/macaujc2/y/2026",
            ),
            dailyCalls.map { it.url },
        )
    }

    @Test fun fallbackYearNeededOnlyForPastYearsLackingRemoteCoverage() {
        fun sampleDraw(expect: String) = Draw(
            lottery = Lottery.XINAO,
            expect = expect,
            openTime = "${expect.take(4)}-01-01 21:32:32",
            numbers = listOf(1, 2, 3, 4, 5, 6, 7),
            zodiacs = listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马"),
            waves = listOf("红", "红", "蓝", "蓝", "绿", "绿", "红"),
        )
        val call2025 = Lottery.XINAO.historyCall(2025)
        val call2026 = Lottery.XINAO.historyCall(2026)

        // 远端 2025 接口只返回 2024+2026 数据时触发 2025 兜底
        val brokenRemote = listOf(sampleDraw("2024366"), sampleDraw("2026001"))
        assertEquals(2025, SyncPlanner.fallbackYearNeeded(Lottery.XINAO, call2025, today, brokenRemote))
        assertEquals(2025, SyncPlanner.fallbackYearNeeded(Lottery.XINAO, call2025, today, null))

        // 远端已完整返回 2025 数据时不触发兜底
        val fullRemote = (1..365).map { sampleDraw("2025" + it.toString().padStart(3, '0')) }
        assertEquals(null, SyncPlanner.fallbackYearNeeded(Lottery.XINAO, call2025, today, fullRemote))

        // 当年（2026）或三分彩永不触发历史归档兜底
        assertEquals(null, SyncPlanner.fallbackYearNeeded(Lottery.XINAO, call2026, today, emptyList()))
        assertEquals(null, SyncPlanner.fallbackYearNeeded(Lottery.SANFEN, Lottery.SANFEN.historyCall(today), today, emptyList()))
    }
}
