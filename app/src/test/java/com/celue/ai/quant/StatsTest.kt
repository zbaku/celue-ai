package com.celue.ai.quant

import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.Metric.AVG_MISS
import com.celue.ai.quant.Metric.COUNT
import com.celue.ai.quant.Metric.MAX_MISS
import com.celue.ai.quant.Metric.MISS
import com.celue.ai.quant.Metric.PERIODS
import com.celue.ai.quant.Metric.STREAK
import com.celue.ai.quant.Subject.Cat
import com.celue.ai.quant.Subject.Num
import com.celue.ai.quant.Subject.Zod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatsTest {
    private val stats = Stats(Catalog(TestData.rules))

    /** 基础序列：特码依次 1,1,2,1,3,3,1。 */
    private val base = TestData.specials(1, 1, 2, 1, 3, 3, 1)
    private val cut = Cut(base, base.draws.size)

    @Test fun missOfTwo() {
        assertEquals(1.0, stats.metric(cut, Num(2), Pos.SPECIAL, PERIODS, 7))
        assertEquals(4.0, stats.metric(cut, Num(2), Pos.SPECIAL, MISS, null))
        assertEquals(4.0, stats.metric(cut, Num(2), Pos.SPECIAL, MAX_MISS, 7))
        assertEquals(0.0, stats.metric(cut, Num(1), Pos.SPECIAL, MISS, null))
        assertEquals(1.0, stats.metric(cut, Num(1), Pos.SPECIAL, STREAK, null))
    }

    @Test fun neverSeen() {
        assertEquals(0.0, stats.metric(cut, Num(4), Pos.SPECIAL, PERIODS, 7))
        assertEquals(7.0, stats.metric(cut, Num(4), Pos.SPECIAL, MISS, null))
        assertEquals(7.0, stats.metric(cut, Num(4), Pos.SPECIAL, MAX_MISS, 7))
        assertEquals(7.0, stats.metric(cut, Num(4), Pos.SPECIAL, AVG_MISS, 7))
    }

    @Test fun switchesCount() {
        val r = stats.switches(cut, listOf(Num(1), Num(2), Num(3)), Pos.SPECIAL, 7)!!
        assertEquals(4, r.total)
        // 状态序列 1,1,2,1,3,3,1：2 被切进 1 次，1 被切进 2 次，3 被切进 1 次
        assertEquals(1, r.byState[Num(2)])
        assertEquals(2, r.byState[Num(1)])
        assertEquals(1, r.byState[Num(3)])
        assertNull(stats.switches(cut, listOf(Cat("单"), Cat("双")), Pos.ALL, 7))
    }

    @Test fun zeroWindowMeansAllHistory() {
        assertEquals(7, stats.span(cut, 0))
        for (m in listOf(PERIODS, COUNT, MISS, MAX_MISS, AVG_MISS, STREAK)) {
            assertEquals(m.name, stats.metric(cut, Num(2), Pos.SPECIAL, m, null), stats.metric(cut, Num(2), Pos.SPECIAL, m, 0))
        }
    }

    @Test fun avgMissIsZeroWhenAlwaysPresent() {
        // 合成序列每期平码都含 40
        assertEquals(7.0, stats.metric(cut, Num(40), Pos.NORMAL, PERIODS, 7))
        assertEquals(0.0, stats.metric(cut, Num(40), Pos.NORMAL, AVG_MISS, 7))
        assertEquals(7.0, stats.metric(cut, Num(40), Pos.NORMAL, STREAK, null))
    }

    @Test fun windowLongerThanHistory() {
        assertEquals(7, stats.span(cut, 100))
        assertEquals(1.0, stats.metric(cut, Num(2), Pos.SPECIAL, PERIODS, 100))
        assertEquals(3.0, stats.metric(cut, Num(2), Pos.SPECIAL, AVG_MISS, 100))
    }

    @Test fun samePeriodCountsOncePeriodsVsCount() {
        // 2026 年 7、19 都是鼠
        val s = DrawSeries.build(Lottery.XINAO, listOf(TestData.draw("2026100", "2026-04-10", 7, 19, 1, 2, 3, 4, 5)))
        val c = Cut(s, 1)
        assertEquals(1.0, stats.metric(c, Zod("鼠"), Pos.ALL, PERIODS, 10))
        assertEquals(2.0, stats.metric(c, Zod("鼠"), Pos.ALL, COUNT, 10))
        assertEquals(2, stats.hits(c, Zod("鼠"), Pos.ALL, 0))
    }

    @Test fun tableListsZerosInNaturalInputOrder() {
        val subjects = (1..49).map { Num(it) }
        val rows = stats.table(cut, subjects, Pos.SPECIAL, listOf(7))
        assertEquals(49, rows.size)
        assertEquals(subjects, rows.map { it.subject })
        val byNum = rows.associateBy { (it.subject as Num).n }
        assertEquals(4.0, byNum[1]!!.values[PERIODS to 7])
        assertEquals(0.0, byNum[30]!!.values[PERIODS to 7])
    }

    @Test fun realSpotChecks() {
        val s = TestData.xinao()
        // 2026315 期开奖前（截止 2026314）
        val before315 = Cut(s, s.indexOf("2026314") + 1)
        assertEquals(22.0, stats.metric(before315, Zod("羊"), Pos.SPECIAL, MISS, null))
        assertEquals(62.0, stats.metric(before315, Zod("马"), Pos.ALL, PERIODS, 100))
        // 2026315 开出 48 羊，截止 2026315 时羊特码遗漏归零
        assertEquals(0.0, stats.metric(Cut(s, s.draws.size), Zod("羊"), Pos.SPECIAL, MISS, null))
    }

    @Test fun realInvariants() {
        val s = TestData.xinao()
        val c = Cut(s, s.draws.size)
        fun p(name: String, pos: Pos) = stats.metric(c, Cat(name), pos, PERIODS, 100)!!
        fun n(name: String, pos: Pos) = stats.metric(c, Cat(name), pos, COUNT, 100)!!
        assertEquals(100.0, p("单", Pos.SPECIAL) + p("双", Pos.SPECIAL), 0.0)
        assertEquals(100.0, p("大", Pos.SPECIAL) + p("小", Pos.SPECIAL), 0.0)
        assertEquals(700.0, n("单", Pos.ALL) + n("双", Pos.ALL), 0.0)
        assertEquals(600.0, n("大", Pos.NORMAL) + n("小", Pos.NORMAL), 0.0)
        val zodiacCount = listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马", "羊", "猴", "鸡", "狗", "猪")
            .sumOf { stats.metric(c, Zod(it), Pos.ALL, COUNT, 100)!! }
        assertEquals(700.0, zodiacCount, 0.0)
    }
}
