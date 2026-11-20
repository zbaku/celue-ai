package com.celue.ai.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptV2Test {
    private val text = SystemPromptV2.TEXT

    @Test
    fun noOldWorkflowOrFinancialTalk() {
        val forbidden = listOf(
            "量化回测", "backtest", "quant(", "evaluate", "候选池", "TurnTrace",
            "凯利", "仓位", "下注", "投资", "金融",
        )
        for (term in forbidden) {
            assertFalse("不应包含已废除或禁用词汇: $term", text.contains(term, ignoreCase = true))
        }
    }

    @Test
    fun requiredSectionsPresent() {
        val required = listOf(
            "## 核心分工",
            "## 数据真实性底线",
            "## 推演工作流",
            "## 底层辅助工具",
            "## 推演回复格式",
            "lottery_stats",
            "search_memory",
            "read_tool_output",
            "record_prediction",
        )
        for (term in required) {
            assertTrue("缺少关键章节或工具名: $term", text.contains(term))
        }
    }

    @Test
    fun promptVersionIs6() {
        assertEquals(6, SystemPromptV2.PROMPT_VERSION)
    }

    @Test
    fun lengthIsBounded() {
        assertTrue("v6 长度 ${text.length} 应精简在 500..2500 内", text.length in 500..2_500)
    }
}
