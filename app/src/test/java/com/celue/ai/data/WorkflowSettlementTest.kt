package com.celue.ai.data

import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.ui.strategy.ResultParse
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowSettlementTest {

    private fun draw(
        lottery: Lottery = Lottery.XINAO,
        expect: String = "2026316",
        codes: List<Int> = listOf(4, 5, 6, 7, 8, 9, 1),
        zodiacs: List<String> = listOf("牛", "虎", "兔", "龙", "蛇", "马", "羊"),
    ): Draw = Draw(
        lottery = lottery,
        expect = expect,
        openTime = "2026-11-16 21:32:32",
        numbers = codes,
        zodiacs = zodiacs,
        waves = listOf("红", "红", "蓝", "蓝", "绿", "绿", "红"),
    )

    private fun prediction(
        scheme: Int = 2,
        verdict: String? = null,
        result: String = "pending",
        status: String = "pending",
        lottery: String = "xinao",
        expect: String = "2026316",
        picks: Picks = Picks(
            special = listOf(1, 2),
            lianMa = listOf(listOf(4, 5)),
            lianXiao = listOf(listOf("牛", "虎")),
        ),
    ): PredictionEntity = PredictionEntity(
        id = 101,
        lottery = lottery,
        expect = expect,
        scheme = scheme,
        verdict = verdict,
        result = result,
        status = status,
        picksJson = PicksParser.toJson(picks),
        specialPool = picks.special.joinToString(","),
        createdAt = 1000L,
    )

    @Test fun rejectsScheme1() {
        val p = prediction(scheme = 1)
        val res = WorkflowSettlement.settle(p, draw(), 2000L)
        assertNull(res)
    }

    @Test fun rejectsAlreadyJudged() {
        val p = prediction(verdict = "reward")
        val res = WorkflowSettlement.settle(p, draw(), 2000L)
        assertNull(res)
    }

    @Test fun rejectsNotPending() {
        val p = prediction(result = "win", status = "hit")
        val res = WorkflowSettlement.settle(p, draw(), 2000L)
        assertNull(res)
    }

    @Test fun rejectsMismatchedLotteryOrExpect() {
        assertNull(WorkflowSettlement.settle(prediction(lottery = "aomen"), draw(lottery = Lottery.XINAO), 2000L))
        assertNull(WorkflowSettlement.settle(prediction(expect = "2026001"), draw(expect = "2026002"), 2000L))
    }

    @Test fun rejectsIncompleteDraw() {
        val incomplete = Draw(
            lottery = Lottery.XINAO,
            expect = "2026316",
            openTime = "2026-11-16 21:32:32",
            numbers = listOf(1, 2, 3),
            zodiacs = listOf("牛", "虎", "兔"),
            waves = listOf("红", "蓝", "绿"),
        )
        assertNull(WorkflowSettlement.settle(prediction(), incomplete, 2000L))
    }

    @Test fun settleReward() {
        val p = prediction()
        val d = draw()
        val res = WorkflowSettlement.settle(p, d, 2000L)
        assertNotNull(res)

        val settled = res!!.prediction
        assertEquals("hit", settled.verdict)
        assertEquals(true, settled.specialPass)
        assertEquals(true, settled.lianMaPass)
        assertEquals(true, settled.lianXiaoPass)
        assertEquals("win", settled.result)
        assertEquals("hit", settled.status)
        assertEquals(1, settled.actual)
        assertEquals(2000L, settled.settledAt)

        val plays = res.plays
        assertEquals(3, plays.size)
        val specialPlay = plays.first { it.play == "special" }
        assertEquals(101L, specialPlay.predictionId)
        assertEquals(0, specialPlay.level)
        assertEquals(1, specialPlay.lineCount)
        assertEquals(1, specialPlay.hitCount)

        val parsedView = ResultParse.parse(settled.resultsJson)
        assertNotNull(parsedView)
        assertEquals(0L, parsedView!!.netMilli)
        assertTrue(settled.resultsJson!!.contains("\"verdict\":\"hit\""))
    }

    @Test fun settleMissAndNotPlayed() {
        // 仅参与特码（未中），连码和连肖未参与（NOT_PLAYED）
        val p = prediction(
            picks = Picks(
                special = listOf(20, 21),
                lianMa = emptyList(),
                lianXiao = emptyList(),
            ),
        )
        val d = draw()
        val res = WorkflowSettlement.settle(p, d, 2000L)
        assertNotNull(res)

        val settled = res!!.prediction
        assertEquals("miss", settled.verdict)
        assertEquals(false, settled.specialPass)
        assertEquals(null, settled.lianMaPass)
        assertEquals(null, settled.lianXiaoPass)
        assertEquals("loss", settled.result)
        assertEquals("miss", settled.status)
        assertEquals(1, settled.actual)
        assertEquals(2000L, settled.settledAt)
        assertTrue(settled.resultsJson!!.contains("\"verdict\":\"miss\""))
        assertTrue(settled.resultsJson!!.contains("\"status\":\"not_played\""))
    }
}
