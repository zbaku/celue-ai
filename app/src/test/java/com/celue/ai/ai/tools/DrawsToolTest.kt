package com.celue.ai.ai.tools

import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import com.celue.ai.quant.TestData
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawsToolTest {

    @Test
    fun drawsReturnsPureHistoricalTableAndTargetWithoutWorkflowNoise() {
        val xinao = TestData.xinao()
        val cutoff = xinao.draws.last().issue.text
        val text = DrawsTool.text(xinao, cutoff, 5, null, null, Lang.ZH)

        assertTrue(text.contains("历史开奖记录（近 5 期）"))
        assertTrue(text.contains("| 期号 | 日期 | 平1-6 + 特码 | 7码生肖 | 特码属性 |"))
        assertTrue(text.contains(cutoff))
        assertTrue(text.contains(xinao.draws.last().issue.next().text))

        // 纯净 draws 不应混入预测/连黑/复盘提示或旧版诊断文案
        assertFalse(text.contains("我的预测"))
        assertFalse(text.contains("连黑"))
        assertFalse(text.contains("未复盘"))
        assertFalse(text.contains("8 维"))
        assertFalse(text.contains("开奖数据异常警告"))
    }

    @Test
    fun cutoffHidesFutureDrawsAndTargetMatchesCutoffNextIssue() {
        val xinao = TestData.xinao()
        val cutoffIdx = xinao.draws.size - 5
        val cutoffIssue = xinao.draws[cutoffIdx].issue.text
        val futureIssue = xinao.draws.last().issue.text
        val expectedTarget = xinao.draws[cutoffIdx].issue.next().text

        val text = DrawsTool.text(xinao, cutoffIssue, 10, null, null, Lang.ZH)
        assertTrue(text.contains(cutoffIssue))
        assertTrue(text.contains(expectedTarget))
        assertFalse("截止期之后的开奖不应暴露", text.contains(futureIssue))
    }

    @Test
    fun rangeFilterLimitsOutputBetweenFromAndTo() {
        val xinao = TestData.xinao()
        val from = xinao.draws[xinao.draws.size - 6].issue.text
        val to = xinao.draws[xinao.draws.size - 4].issue.text
        val skippedBetweenToAndCutoff = xinao.draws[xinao.draws.size - 2].issue.text

        val text = DrawsTool.text(xinao, xinao.draws.last().issue.text, null, from, to, Lang.EN)
        assertTrue(text.contains("Historical Draws (Past 3 Draws)"))
        assertTrue(text.contains("| Issue | Date | Flat 1-6 + Special | Zodiacs | Special Attrs |"))
        assertTrue(text.contains(from))
        assertTrue(text.contains(to))
        assertFalse(text.contains(skippedBetweenToAndCutoff))
    }

    @Test
    fun emptyBelowCutoffReturnsNoneMessage() {
        val xinao = TestData.xinao()
        val text = DrawsTool.text(xinao, "1999001", 10, null, null, Lang.ZH)
        assertTrue(text.contains(Msg.t(Lang.ZH, "draws.none", "1999001")))
    }
}
