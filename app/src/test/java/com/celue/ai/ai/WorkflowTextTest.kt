package com.celue.ai.ai

import com.celue.ai.ai.tools.WorkflowText
import com.celue.ai.data.StrategyRow
import com.celue.ai.data.StrategyVersionEntity
import com.celue.ai.i18n.Lang
import com.celue.ai.workflow.Picks
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowTextTest {

    @Test
    fun strategyListShowsStrategyInfo() {
        val row = StrategyRow(
            id = 1,
            name = "追热策略",
            lottery = "xinao",
            source = "ai",
            currentVersion = 2,
            disabled = false,
            updatedAt = System.currentTimeMillis(),
            summary = "追热",
            method = "做法说明",
        )

        val text = WorkflowText.strategyList(listOf(row), Lang.ZH)
        assertTrue("列表应包含策略名称", text.contains("追热策略"))
        assertTrue("列表应显示版本号", text.contains("2"))

        val lockedRow = row.copy(id = 2, name = "锁定策略", status = "locked")
        val lockedTextZh = WorkflowText.strategyList(listOf(lockedRow), Lang.ZH)
        val lockedTextEn = WorkflowText.strategyList(listOf(lockedRow), Lang.EN)
        assertTrue("locked 策略在中文列表必须显式标出已锁定(旧)", lockedTextZh.contains("已锁定(旧)"))
        assertTrue("locked 策略在英文列表必须显式标出 locked (legacy)", lockedTextEn.contains("locked (legacy)"))
    }

    @Test
    fun strategyViewShowsFourPieceShape() {
        val row = StrategyRow(
            id = 1,
            name = "追热策略",
            lottery = "xinao",
            source = "ai",
            currentVersion = 1,
            disabled = false,
            updatedAt = System.currentTimeMillis(),
            summary = "追热",
            method = "统计30期特码遗漏",
        )
        val version = StrategyVersionEntity(
            strategyId = 1,
            version = 1,
            summary = "追热",
            method = "统计30期特码遗漏",
            ruleHash = "hash123",
            author = "ai:test",
            createdAt = System.currentTimeMillis(),
            mergeMode = "overlap",
        )
        val text = WorkflowText.strategyView(row, listOf(version), Lang.ZH)
        assertTrue("详情应包含做法正文", text.contains("统计30期特码遗漏"))
        assertTrue("详情应包含版本来源", text.contains("ai:test"))
        assertTrue("详情应包含简介", text.contains("追热"))
    }

    @Test
    fun reviewSavedSummary() {
        val text = WorkflowText.reviewSaved(
            reviewId = 101L,
            predictionId = 202L,
            lessonsAdded = 2,
            lessonsDeleted = 1,
            lang = Lang.ZH,
        )
        assertTrue("复盘摘要应包含复盘编号", text.contains("101"))
        assertTrue("复盘摘要应包含预测单编号", text.contains("202"))
        assertTrue("复盘摘要应包含新增经验条数", text.contains("2"))
        assertTrue("复盘摘要应包含废弃经验条数", text.contains("1"))
    }

    @Test
    fun recordSavedFirstLine() {
        val text = WorkflowText.recordSaved(
            id = 88L,
            lottery = "新澳",
            expect = "2026045",
            strategyId = 1L,
            version = 1,
            name = "追热",
            picks = Picks(special = listOf(1, 2, 3)),
            lang = Lang.ZH,
        )
        val firstLine = text.lines().firstOrNull().orEmpty()
        assertTrue("第一行必须严格符合格式：预测单 #{id} 已存：{彩种} {期号}", firstLine.startsWith("预测单 #88 已存：新澳 2026045"))
    }
}
