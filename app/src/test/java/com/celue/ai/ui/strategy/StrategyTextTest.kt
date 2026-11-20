package com.celue.ai.ui.strategy

import com.celue.ai.data.LessonEntity
import com.celue.ai.data.StrategyRow
import com.celue.ai.data.StrategyVersionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyTextTest {

    @Test
    fun methodSplitsNumberedLinesIntoItems() {
        val parts = parseMethod("生肖池取前五：\n1. 连开前二\n2、再加热肖\n3) 回补肖")
        assertEquals(
            listOf(MethodPart.Para("生肖池取前五："), MethodPart.Item(1, "连开前二"), MethodPart.Item(2, "再加热肖"), MethodPart.Item(3, "回补肖")),
            parts,
        )
    }

    @Test
    fun methodJoinsContinuationLineToItemAndBlankLineEndsIt() {
        val parts = parseMethod("1. 第一步\n  接着说明\n\n结尾一段\n第二行")
        assertEquals(listOf(MethodPart.Item(1, "第一步 接着说明"), MethodPart.Para("结尾一段\n第二行")), parts)
    }

    @Test
    fun methodDoesNotTreatDecimalsOrIssuesAsItems() {
        assertEquals(listOf(MethodPart.Para("10.5 分以上保留\n2026315 期以后")), parseMethod("10.5 分以上保留\n2026315 期以后"))
    }

    @Test
    fun methodStripsMarkdownMarksAndKeepsBullets() {
        val parts = parseMethod("### 做法\n- **特码池**取前 10\n* 号码池 14 个")
        assertEquals(listOf(MethodPart.Para("做法"), MethodPart.Item(null, "特码池取前 10"), MethodPart.Item(null, "号码池 14 个")), parts)
    }

    @Test
    fun cleanMethodTextStripsLeadingSectionHeading() {
        assertEquals("1. 看近30期波色切换\n2. 挑温码尾", cleanMethodText("### 做法\n1. 看近30期波色切换\n2. 挑温码尾"))
        assertEquals("1. 挑肖", cleanMethodText("  ## 简介与挑法打法\n1. 挑肖"))
        assertEquals("直接正文内容", cleanMethodText("直接正文内容"))
    }

    @Test
    fun canUseStrategyAllowsPureTextAndLegacyStrategies() {
        val pureText = StrategyRow(
            id = 1L,
            name = "波尾温码平衡打法",
            lottery = "xinao",
            source = "ai",
            currentVersion = 1,
            disabled = false,
            updatedAt = 0L,
            summary = "纯文字打法",
            method = "1. 看波色",
            status = "active",
            ruleJson = null,
            mergeMode = null,
        )
        val legacyWithRule = pureText.copy(
            id = 2L,
            ruleJson = """{"k":10}""",
            mergeMode = "overlap",
        )
        assertTrue(canUseStrategy(pureText))
        assertTrue(canUseStrategy(legacyWithRule))
    }

    @Test
    fun activeRemindersFiltersInactiveAndTreatsLegacyKindsAsPlainText() {
        val lessons = listOf(
            LessonEntity(id = 1L, lottery = "xinao", kind = "reminder", text = "保持奇偶尾均衡", active = true, createdReviewId = 10L, createdAt = 1L),
            LessonEntity(id = 2L, lottery = "xinao", kind = "hard", text = "同肖不超2个", active = true, createdReviewId = 10L, createdAt = 2L),
            LessonEntity(id = 3L, lottery = "xinao", kind = "reminder", text = "已停用提醒", active = false, createdReviewId = 11L, createdAt = 3L),
        )
        assertEquals(listOf(1L, 2L), activeReminders(lessons).map { it.id })
        assertEquals(listOf(1L, 2L), reviewRemindersFor(lessons, 10L).map { it.id })
        assertTrue(reviewRemindersFor(lessons, 11L).isEmpty())
    }

    @Test
    fun parseReviewMeasuresExtractsPlainContentIgnoringApprovalStatus() {
        val json = """[{"content":"维持奇偶尾3:3搭配","status":"已写入第 2 版"},{"content":"关注平码头数切换","status":"未采用"},{"content":"  ","status":"已写入"}]"""
        assertEquals(listOf("维持奇偶尾3:3搭配", "关注平码头数切换"), parseReviewMeasures(json))
        assertEquals(emptyList<String>(), parseReviewMeasures("[]"))
        assertEquals(emptyList<String>(), parseReviewMeasures("{bad"))
    }

    @Test
    fun changeSourceFollowsAuthorVersionAndReview() {
        fun v(version: Int, author: String, fromReview: Long? = null) =
            StrategyVersionEntity(strategyId = 1, version = version, summary = "", method = "", author = author, fromReviewId = fromReview, createdAt = 0)
        assertEquals(ChangeSource.AiNew, changeSource(v(1, "ai:anthropic/claude"), null))
        assertEquals(ChangeSource.AiReview("2026315"), changeSource(v(2, "ai:anthropic/claude", 9), "2026315"))
        assertEquals(ChangeSource.AiEdit, changeSource(v(2, "ai:anthropic/claude", 9), null))
        assertEquals(ChangeSource.AiEdit, changeSource(v(3, "ai:x/y"), null))
        assertEquals(ChangeSource.UserNew, changeSource(v(1, "user"), null))
        assertEquals(ChangeSource.UserEdit, changeSource(v(2, "user"), null))
    }
}
