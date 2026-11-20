package com.celue.ai.quant

import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.TestData.draw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SeriesTest {
    private fun xinao(vararg d: Draw) = DrawSeries.build(Lottery.XINAO, d.toList())

    @Test fun issueOrderIsCalendar() {
        val a = Issue("2026009", Lottery.XINAO)
        val b = Issue("2026010", Lottery.XINAO)
        val c = Issue("2027001", Lottery.XINAO)
        assertTrue(a < b && b < c)
        assertEquals("20261113001", Issue("20261112480", Lottery.SANFEN).next().text)
        assertEquals("2027001", Issue("2026365", Lottery.XINAO).next().text)
        assertEquals("2024366", Issue("2024365", Lottery.XINAO).next().text) // 2024 闰年
        assertTrue(Issue("2026010", Lottery.XINAO).isNextOf(a))
    }

    @Test fun incompleteDrawExcluded() {
        val s = xinao(draw("2026001", "2026-01-01", 1, 2, 3, 4, 5, 6, 7), draw("2026002", "2026-01-02", 1, 2, 3, 4, 5, 6))
        assertEquals(listOf("2026001"), s.draws.map { it.issue.text })
        assertTrue(s.problems.any { it.kind == "不完整" && "2026002" in it.detail })
    }

    @Test fun duplicateIdenticalMergedConflictReported() {
        val same = xinao(
            draw("2026001", "2026-01-01", 1, 2, 3, 4, 5, 6, 7),
            draw("2026001", "2026-01-01", 1, 2, 3, 4, 5, 6, 7),
        )
        assertEquals(1, same.draws.size)
        val conflict = xinao(
            draw("2026001", "2026-01-01", 1, 2, 3, 4, 5, 6, 7),
            draw("2026001", "2026-01-01", 1, 2, 3, 4, 5, 6, 8),
            draw("2026002", "2026-01-02", 1, 2, 3, 4, 5, 6, 9),
        )
        assertEquals(listOf("2026002"), conflict.draws.map { it.issue.text })
        assertTrue(conflict.problems.any { it.kind == "冲突" && "2026001" in it.detail })
    }

    @Test fun gapDetectedAndRunsSplit() {
        val s = xinao(
            draw("2026001", "2026-01-01", 1, 2, 3, 4, 5, 6, 7),
            draw("2026002", "2026-01-02", 1, 2, 3, 4, 5, 6, 8),
            draw("2026004", "2026-01-04", 1, 2, 3, 4, 5, 6, 9),
        )
        assertTrue(s.problems.any { it.kind == "缺期" && "2026003" in it.detail })
        assertFalse(s.gapBefore(1))
        assertTrue(s.gapBefore(2))
        assertTrue(s.sameRun(0, 1))
        assertFalse(s.sameRun(1, 2))
    }

    @Test fun mislabeledDuplicateDropped() {
        val s = xinao(
            draw("2023003", "2023-01-03", 1, 2, 3, 4, 5, 6, 7),
            draw("2023005", "2023-01-05", 1, 2, 3, 4, 5, 6, 8),
            draw("2023004", "2024-01-04", 39, 36, 28, 49, 12, 24, 40),
            draw("2024004", "2024-01-04", 39, 36, 28, 49, 12, 24, 40),
        )
        assertTrue(s.problems.any { it.kind == "期号与日期不符" && "2023004" in it.detail })
        assertEquals(-1, s.draws.indexOfFirst { it.issue.text == "2023004" })
        assertTrue(s.problems.any { it.kind == "缺期" && "2023004" in it.detail })
        assertEquals(listOf("2023003", "2023005", "2024004"), s.draws.map { it.issue.text })
    }

    @Test fun longGapReported() {
        val s = xinao(
            draw("2022365", "2022-12-31", 1, 2, 3, 4, 5, 6, 7),
            draw("2024001", "2024-01-01", 1, 2, 3, 4, 5, 6, 8),
        )
        val gaps = s.problems.filter { it.kind == "缺期" }
        assertEquals(1, gaps.size)
        assertTrue(gaps[0].detail, "2023001" in gaps[0].detail && "2023365" in gaps[0].detail && "365" in gaps[0].detail)
    }

    @Test fun realXinaoClean() {
        val s = TestData.xinao()
        assertEquals(emptyList<SeriesProblem>(), s.problems)
        assertEquals(730, s.draws.size)
        val last = s.draws.last()
        assertEquals("2026315", last.issue.text)
        assertEquals(listOf(6, 9, 25, 27, 33, 22, 48), last.numbers.toList())
        assertEquals(listOf("牛", "狗", "马", "龙", "狗", "鸡", "羊"), last.zodiacs.toList())
        assertEquals(48, last.special)
    }

    @Test fun cutTarget() {
        val s = TestData.xinao()
        val cut = Cut(s, s.draws.size)
        assertEquals("2026315", cut.cutoff.issue.text)
        assertEquals("2026316", cut.targetIssue)
        assertEquals(LocalDate.of(2026, 11, 12), cut.targetDate)
        assertEquals(2026, cut.targetLunarYear)
        val i = s.indexOf("2026047")
        assertEquals(LocalDate.of(2026, 2, 16), s.draws[i].date)
        assertEquals(2025, s.draws[i].lunarYear)
        assertEquals(2026, Cut(s, i + 1).targetLunarYear)
    }

    @Test fun dataVersionStable() {
        val a = TestData.xinao()
        val b = TestData.xinao()
        assertEquals(a.dataVersion(a.draws.size), b.dataVersion(b.draws.size))
        val raw = TestData.csv("xinao", Lottery.XINAO).toMutableList()
        val first = raw[0]
        raw[0] = first.copy(numbers = first.numbers.dropLast(1) + (1..49).first { it !in first.numbers })
        val c = DrawSeries.build(Lottery.XINAO, raw)
        assertNotEquals(a.dataVersion(a.draws.size), c.dataVersion(c.draws.size))
    }

    /** 日期进版本：只改开奖日期、号码和生肖都不变，也必须视为新数据（农历年、五行分类依赖日期）。 */
    @Test fun dataVersionIncludesDrawDate() {
        val a = TestData.xinao()
        val moved = a.draws.toMutableList()
        val i = a.indexOf("2026047")
        val d = moved[i]
        moved[i] = SDraw(d.issue, d.date.minusDays(1), d.numbers, d.zodiacs)
        val b = DrawSeries(Lottery.XINAO, moved, emptyList())
        assertNotEquals(a.dataVersion(a.draws.size), b.dataVersion(b.draws.size))
        // 只改日期的那一期之后版本都变，之前的不变。
        assertEquals(a.dataVersion(i), b.dataVersion(i))
        assertNotEquals(a.dataVersion(i + 1), b.dataVersion(i + 1))
    }

    /** 原来的写法：每次从头把前 end 期拼起来求 SHA-256。新写法（一次扫完、逐前缀取哈希）必须逐位一致，存下的组合、回测缓存键才不失效。 */
    private fun naiveVersion(s: DrawSeries, end: Int): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(s.lottery.code.toByteArray())
        for (i in 0 until end) {
            val d = s.draws[i]
            md.update("|${d.issue.text}:${d.date}:${d.numbers.joinToString(",")}:${d.zodiacs.joinToString(",")}".toByteArray())
        }
        return md.digest().joinToString("") { "%02x".format(it) }.take(12)
    }

    @Test fun dataVersionMatchesFullRehashAtEveryPrefix() {
        val s = TestData.xinao()
        for (end in listOf(0, 1, 2, 3, 100, 365, s.draws.size - 1, s.draws.size)) assertEquals("end=$end", naiveVersion(s, end), s.dataVersion(end))
    }

    @Test fun posLabels() {
        assertEquals(Pos.SPECIAL, Pos.of("特码"))
        assertEquals(Pos.N3, Pos.of("平3"))
        assertEquals(Pos.ALL, Pos.of("7码"))
        assertTrue(Pos.SPECIAL.single)
        assertFalse(Pos.NORMAL.single)
        assertEquals(null, Pos.of("平7"))
    }
}
