package com.celue.ai.quant

import com.celue.ai.lottery.Lottery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** 三分彩本期不建索引；Stats 的日开彩种走索引、三分彩继续暴力路径。 */
class QuantRoutingTest {
    private val catalog = Catalog(TestData.rules)

    private fun sanfen(): DrawSeries {
        val raw = (1..3).map { i ->
            val sp = 10 + i
            val normals = (40..49).filter { it != sp }.take(6)
            TestData.draw("2026030${i}001", "2026-03-0$i", *(normals + sp).toIntArray(), lottery = Lottery.SANFEN)
        }
        return DrawSeries.build(Lottery.SANFEN, raw)
    }

    @Test
    fun sanfenDoesNotBuildIndex() {
        assertThrows(IllegalArgumentException::class.java) { QuantIndex.build(sanfen(), catalog) }
    }

    @Test
    fun sanfenStatsStillUseBrutePath() {
        val s = sanfen()
        val cut = Cut(s, s.draws.size)
        val last = s.draws.last().special
        assertEquals(1.0, Stats(catalog).metric(cut, Subject.Num(last), Pos.SPECIAL, Metric.PERIODS, null))
    }
}
