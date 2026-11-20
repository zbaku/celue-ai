package com.celue.ai.workflow

import com.celue.ai.ai.tools.DrawsTool
import com.celue.ai.ai.tools.StatsQueryTool
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.Catalog
import com.celue.ai.quant.Cut
import com.celue.ai.quant.DrawSeries
import com.celue.ai.quant.Stats
import com.celue.ai.quant.TestData
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowAnomalyTest {

    @Test
    fun checkDrawsIntegrityDetectsDuplicates() {
        val lottery = Lottery.XINAO
        val draws = listOf(
            Draw(lottery, "2026001", "2026-01-01 21:30:00", listOf(1, 2, 3, 4, 5, 6, 7), listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马"), emptyList()),
            Draw(lottery, "2026002", "2026-01-02 21:30:00", listOf(8, 9, 10, 11, 12, 13, 14), listOf("羊", "猴", "鸡", "狗", "猪", "鼠", "牛"), emptyList()),
            Draw(lottery, "2026002", "2026-01-02 21:30:00", listOf(8, 9, 10, 11, 12, 13, 14), listOf("羊", "猴", "鸡", "狗", "猪", "鼠", "牛"), emptyList()),
        )
        val anomaly = WorkflowAnomalyDetector.checkDrawsIntegrity(draws, lottery)
        assertNotNull("检测到重复期号应返回异常", anomaly)
        assertTrue("hasDuplicates 应为 true", anomaly!!.hasDuplicates)
        assertTrue("duplicateIssues 应包含 2026002", anomaly.duplicateIssues.contains("2026002"))
        assertTrue("必须禁止在此类数据上推演", anomaly.prohibitsInference)
        assertTrue("告警文本需提示重复期号并明确禁止推演", anomaly.warningText.contains("重复") && anomaly.warningText.contains("禁止"))
    }

    @Test
    fun checkDrawsIntegrityDetectsGaps() {
        val lottery = Lottery.XINAO
        val draws = listOf(
            Draw(lottery, "2026001", "2026-01-01 21:30:00", listOf(1, 2, 3, 4, 5, 6, 7), listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马"), emptyList()),
            Draw(lottery, "2026003", "2026-01-03 21:30:00", listOf(8, 9, 10, 11, 12, 13, 14), listOf("羊", "猴", "鸡", "狗", "猪", "鼠", "牛"), emptyList()),
        )
        val anomaly = WorkflowAnomalyDetector.checkDrawsIntegrity(draws, lottery)
        assertNotNull("检测到跳期缺期应返回异常", anomaly)
        assertTrue("hasGaps 应为 true", anomaly!!.hasGaps)
        assertFalse("gapDetails 不应为空", anomaly.gapDetails.isEmpty())
        assertTrue("必须禁止在此类数据上推演", anomaly.prohibitsInference)
        assertTrue("告警文本需提示跳期缺期", anomaly.warningText.contains("缺期") || anomaly.warningText.contains("跳期"))
    }

    @Test
    fun checkDrawsIntegrityDetectsIncomplete() {
        val lottery = Lottery.XINAO
        val draws = listOf(
            Draw(lottery, "2026001", "2026-01-01 21:30:00", listOf(1, 2, 3, 4, 5, 6), emptyList(), emptyList()),
        )
        val anomaly = WorkflowAnomalyDetector.checkDrawsIntegrity(draws, lottery)
        assertNotNull("检测到不完整开奖应返回异常", anomaly)
        assertTrue("hasIncomplete 应为 true", anomaly!!.hasIncomplete)
        assertFalse("incompleteDetails 不应为空", anomaly.incompleteDetails.isEmpty())
        assertTrue("必须禁止在此类数据上推演", anomaly.prohibitsInference)
    }

    @Test
    fun checkDrawsIntegrityPassesForValidSeries() {
        val lottery = Lottery.XINAO
        val draws = listOf(
            Draw(lottery, "2026001", "2026-01-01 21:30:00", listOf(1, 2, 3, 4, 5, 6, 7), listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马"), emptyList()),
            Draw(lottery, "2026002", "2026-01-02 21:30:00", listOf(8, 9, 10, 11, 12, 13, 14), listOf("羊", "猴", "鸡", "狗", "猪", "鼠", "牛"), emptyList()),
        )
        val anomaly = WorkflowAnomalyDetector.checkDrawsIntegrity(draws, lottery)
        assertNull("正常连续完整数据不应返回异常", anomaly)
    }

    @Test
    fun drawsToolIntegratesAnomalyDefenseBanner() {
        val xinao = TestData.xinao()
        val cleanText = DrawsTool.text(xinao, "2026315", 3, null, null)
        assertTrue("正常数据应包含截止期与目标期", cleanText.contains("2026315") && cleanText.contains("2026316"))
        assertTrue("正常数据不应出现异常警告横幅", !cleanText.contains("开奖数据异常警告"))

        val badDraws = listOf(
            Draw(Lottery.XINAO, "2026001", "2026-01-01 21:30:00", listOf(1, 2, 3, 4, 5, 6, 7), listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马"), emptyList()),
            Draw(Lottery.XINAO, "2026003", "2026-01-03 21:30:00", listOf(8, 9, 10, 11, 12, 13, 14), listOf("羊", "猴", "鸡", "狗", "猪", "鼠", "牛"), emptyList()),
        )
        val badSeries = DrawSeries.build(Lottery.XINAO, badDraws)
        val anomaly = WorkflowAnomalyDetector.checkDrawsIntegrity(badSeries)
        assertNotNull("基于 DrawSeries 探测器应检测出缺期异常", anomaly)
        assertTrue(anomaly!!.hasGaps)

        val badText = DrawsTool.text(badSeries, "2026003", 2, null, null)
        assertTrue("存在缺期异常应输出数据异常警告", badText.contains("开奖数据异常警告"))
        assertTrue("必须声明禁止在异常历史数据上继续推演", badText.contains("禁止在此类存在异常的历史数据上继续推演"))
    }

    @Test
    fun statsQueryToolHandlesSmallSampleWindowCleanly() {
        val xinao = TestData.xinao()
        val cutShort = Cut(xinao, 5)
        val catalog = Catalog(TestData.rules)
        val stats = Stats(catalog)
        val statsTool = StatsQueryTool(catalog, stats)

        val statsText = statsTool.stats(cutShort, JSONObject("""{"subjects":["01"], "pos":"特码", "windows":[5]}"""))
        assertTrue("stats 应输出实际 5 期统计而不阻断", statsText.contains("历史共 5 期"))
        assertFalse("纯净统计工具不应输出阈值警告", statsText.contains("量化数据样本提示"))
    }
}
