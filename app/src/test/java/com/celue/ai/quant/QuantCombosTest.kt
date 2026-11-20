package com.celue.ai.quant

import com.celue.ai.i18n.Lang
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** 纯组合统计：pureCondition / pureCooccur / pureLianMa / pureLianXiao。 */
class QuantCombosTest {
    private val catalog = Catalog(TestData.rules)
    private val combos = QuantCombos(catalog)

    private fun series(periods: List<IntArray>, zodiacRows: List<Array<String>>? = null): DrawSeries {
        val start = LocalDate.of(2026, 1, 1)
        val draws = periods.mapIndexed { i, nums ->
            val issue = Issue("2026${(i + 1).toString().padStart(3, '0')}", Lottery.XINAO)
            val z = zodiacRows?.get(i) ?: Array(7) { NumberRules.zodiacOf(nums[it], 2026) }
            SDraw(issue, start.plusDays(i.toLong()), nums, z)
        }
        return DrawSeries(Lottery.XINAO, draws, emptyList())
    }

    private val p0 = intArrayOf(1, 2, 3, 4, 5, 6, 7)
    private val p1 = intArrayOf(2, 3, 4, 5, 6, 7, 8)
    private val p2 = intArrayOf(1, 2, 3, 4, 5, 6, 9)

    @Test
    fun pureCooccurCountsPeriodsWhereAllObjectsPresent() {
        val s = series(listOf(p0, p1, p2))
        val cut = Cut(s, s.draws.size)
        val r = combos.pureCooccur(cut, listOf(Subject.Num(1), Subject.Num(2)), listOf(Pos.ALL), 3)
        assertEquals(2, r.periods)
        assertEquals(2, r.allPeriods)
        assertEquals(0, r.currentMiss)
        assertEquals(1, r.streak)
    }

    @Test
    fun pureConditionReportsNumbersAndStatsInBothLangs() {
        val s = series(listOf(intArrayOf(1, 4, 5, 6, 7, 8, 1), intArrayOf(2, 4, 5, 6, 7, 8, 2), intArrayOf(3, 4, 5, 6, 7, 8, 3)))
        val cut = Cut(s, s.draws.size)
        val r = combos.pureCondition(cut, listOf(listOf(PureCondRef("单", false))), Pos.SPECIAL, 3)
        assertEquals(25, r.numbers.size)
        assertEquals(3, r.windowSpan)
        assertEquals(2, r.windowPeriods)
        assertEquals(2, r.windowCount)
        assertEquals(0, r.currentMiss)
        assertEquals(1, r.streak)

        val en = combos.pureCondition(cut, listOf(listOf(PureCondRef("红波"), PureCondRef("蓝波"))), Pos.SPECIAL, 3, Lang.EN)
        assertEquals("[红波 OR 蓝波]", en.steps.single().first)
    }

    @Test
    fun pureLianXiaoUsesAllSevenBallsAndLunarLabels() {
        val z0 = arrayOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马")
        val z1 = arrayOf("鼠", "虎", "猴", "鸡", "狗", "猪", "鼠")
        val s = series(listOf(p0, intArrayOf(8, 9, 10, 11, 12, 13, 14), p2), listOf(z0, z1, z0))
        val cut = Cut(s, s.draws.size)
        val xiao = combos.pureLianXiao(cut, listOf("鼠", "牛"), 3)
        assertEquals(2, xiao.periods)
        assertEquals(0, xiao.currentMiss)
        assertEquals(1, xiao.maxMissInWindow)
    }

    @Test
    fun pureLianMaOnlyUsesFirstSixBalls() {
        val s = series(listOf(intArrayOf(1, 2, 3, 4, 5, 6, 7)))
        val cut = Cut(s, s.draws.size)
        // 7 在特码，不算平码
        assertEquals(1, combos.pureLianMa(cut, listOf(1, 2), 1).periods)
        assertEquals(0, combos.pureLianMa(cut, listOf(1, 7), 1).periods)
    }
}
