package com.celue.ai.quant

import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.Subject.Num
import com.celue.ai.quant.TestData.draw
import org.junit.Assert.assertEquals
import org.junit.Test

class RelationsTest {
    private val stats = Stats(Catalog(TestData.rules))
    private val base = TestData.specials(1, 1, 2, 1, 3, 3, 1)
    private val cut = Cut(base, base.draws.size)

    @Test fun followLag1() {
        assertEquals(Follow(joint = 1, condition = 3, appearances = 4), stats.follow(cut, Num(1), Num(2), Pos.SPECIAL, 7, 1))
    }

    @Test fun followLag2SameNumber() {
        assertEquals(Follow(joint = 1, condition = 3, appearances = 4), stats.follow(cut, Num(1), Num(1), Pos.SPECIAL, 7, 2))
    }

    @Test fun followNoCondition() {
        assertEquals(Follow(joint = 0, condition = 0, appearances = 0), stats.follow(cut, Num(9), Num(1), Pos.SPECIAL, 7, 1))
    }

    @Test fun followSkipsGap() {
        // 期号 1、3、4，特码 1、2、1：严格隔 1 期只有 3→4 一对有效
        val s = DrawSeries.build(
            Lottery.XINAO,
            listOf(
                draw("2026001", "2026-01-01", 40, 41, 42, 43, 44, 45, 1),
                draw("2026003", "2026-01-03", 40, 41, 42, 43, 44, 45, 2),
                draw("2026004", "2026-01-04", 40, 41, 42, 43, 44, 45, 1),
            ),
        )
        val c = Cut(s, 3)
        assertEquals(Follow(joint = 1, condition = 1, appearances = 1), stats.follow(c, Num(2), Num(1), Pos.SPECIAL, 10, 1))
        assertEquals(Follow(joint = 0, condition = 0, appearances = 2), stats.follow(c, Num(1), Num(2), Pos.SPECIAL, 10, 1))
    }

    /** 缺陷清单第 8 项：a 和 b 可以用不同位置（平码 → 下一期特码）。 */
    @Test fun followAcrossPositions() {
        val s = DrawSeries.build(
            Lottery.XINAO,
            listOf(
                draw("2026001", "2026-01-01", 7, 2, 30, 31, 32, 33, 34),
                draw("2026002", "2026-01-02", 8, 9, 30, 31, 32, 33, 7),
            ),
        )
        val c = Cut(s, 2)
        // 上期平1 的 7 → 下期特码 7：1 次
        assertEquals(1, stats.follow(c, Num(7), Num(7), Pos.of("平1")!!, Pos.SPECIAL, 10, 1).joint)
        // 同位置（特码）上 7 从没出现 → 没有可配对
        assertEquals(0, stats.follow(c, Num(7), Num(7), Pos.SPECIAL, Pos.SPECIAL, 10, 1).condition)
    }

    @Test fun coOccurDifferentBalls() {
        val s = DrawSeries.build(Lottery.XINAO, listOf(draw("2026010", "2026-01-10", 1, 2, 30, 31, 32, 33, 34)))
        val c = Cut(s, 1)
        assertEquals(1, stats.coOccur(c, Num(1), Num(2), Pos.ALL, 10))
        assertEquals(0, stats.coOccur(c, Num(1), Num(2), Pos.SPECIAL, 10))
    }

    @Test fun trendRows() {
        val s = TestData.xinao()
        val rows = stats.trend(Cut(s, s.draws.size), Pos.SPECIAL, 3)
        assertEquals(3, rows.size)
        val top = rows[0]
        assertEquals("2026315", top.issue)
        assertEquals(listOf(48), top.numbers)
        assertEquals(listOf("羊"), top.zodiacs)
        assertEquals("蓝", top.attrs["波色"])
        assertEquals("双", top.attrs["单双"])
        assertEquals("大", top.attrs["大小"])
        assertEquals("8尾", top.attrs["尾数"])
        assertEquals("4头", top.attrs["头数"])
        assertEquals("合双", top.attrs["合单双"])
        assertEquals("家禽", top.attrs["家禽野兽"])
        assertEquals("2026313", rows[2].issue)
    }
}
