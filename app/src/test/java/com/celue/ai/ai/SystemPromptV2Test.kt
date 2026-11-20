package com.celue.ai.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SystemPromptV2 (v6) 与极简 8 工具 Schema 红线单元测试。
 */
class SystemPromptV2Test {
    private val text = SystemPromptV2.TEXT

    @Test
    fun promptVersionIs6AndStartsWithExactOpening() {
        assertEquals(6, SystemPromptV2.PROMPT_VERSION)
        assertTrue(
            "提示词首句必须精确为「你是 MarkSix 六合彩专业推演 AI 助手」",
            text.startsWith("你是 MarkSix 六合彩专业推演 AI 助手"),
        )
    }

    @Test
    fun promptEnforcesFiveStepWorkflowAndUserConfirmationGate() {
        assertTrue(
            "提示词必须明确未经用户明确确认严禁调用 record_prediction",
            text.contains("未经用户明确确认严禁调用 `record_prediction`"),
        )
        assertTrue("提示词必须要求结尾询问是否保存", text.contains("是否保存本期预测单？"))

        for (tool in listOf(
            "draws",
            "past_predictions",
            "reviews",
            "lottery_stats",
            "strategy",
            "record_prediction",
            "search_memory",
            "read_tool_output",
        )) {
            assertTrue("提示词缺少工具名 `$tool`", text.contains("`$tool`"))
        }

        for (action in listOf("catalog", "stats", "trend", "relation", "combos")) {
            assertTrue("提示词缺少 lottery_stats 动作 `$action`", text.contains("`$action`"))
        }

        assertTrue("提示词应说明特码最多 10 码", text.contains("10") && text.contains("特码"))
        assertTrue("提示词应说明连码最多 6 组", text.contains("6") && text.contains("连码"))
        assertTrue("提示词应说明连肖最多 6 组", text.contains("6") && text.contains("连肖"))
    }

    @Test
    fun promptContainsZeroLegacyBacktestOrQuantBureaucracyTerms() {
        val forbidden = listOf(
            "backtest",
            "回测",
            "回撤",
            "drawdown",
            "EV",
            "合流",
            "八维度",
            "十二项",
            "combination_id",
            "打分排名",
            "排行榜",
            "quant",
            "SaveGate",
            "evaluate",
            "P0-2",
            "P0-3",
            "MustSwitch",
            "HardRule",
            "实战账本",
            "资金曲线",
            "训练集",
            "验证集",
            "测试集",
            "过拟合",
        )
        for (term in forbidden) {
            val hit = if (term.all { it.code < 128 } && term.length <= 4 && term.all { it.isLetterOrDigit() }) {
                Regex("\\b${Regex.escape(term)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
            } else if (term.all { it.code < 128 }) {
                text.contains(term, ignoreCase = true)
            } else {
                text.contains(term)
            }
            assertFalse("系统提示词 v6 不得包含旧概念或禁词「$term」", hit)
        }
    }

    @Test
    fun aiToolsSpecsContainExactlyEightPureToolsWithMinimalDescriptions() {
        val specs = AiTools.SPECS
        assertEquals(8, specs.size)
        assertEquals(
            setOf(
                "draws",
                "past_predictions",
                "reviews",
                "lottery_stats",
                "strategy",
                "record_prediction",
                "search_memory",
                "read_tool_output",
            ),
            specs.map { it.name }.toSet(),
        )

        val allDescriptions = mutableListOf<Pair<String, String>>()
        fun collectDescriptions(prefix: String, node: Any?) {
            when (node) {
                is Map<*, *> -> {
                    val desc = node["description"] as? String
                    if (desc != null) allDescriptions += prefix to desc
                    node.forEach { (k, v) ->
                        if (k != "description") collectDescriptions("$prefix.$k", v)
                    }
                }
                is List<*> -> node.forEachIndexed { idx, v -> collectDescriptions("$prefix[$idx]", v) }
            }
        }
        specs.forEach { s ->
            allDescriptions += s.name to s.description
            collectDescriptions(s.name, s.properties)
        }

        val forbiddenInSpecs = listOf(
            "客观",
            "Pure objective",
            "严禁",
            "Never select",
            "Lift",
            "抬升度",
            "理论基准",
            "合流",
            "backtest",
            "回测",
            "combination_id",
            "排行榜",
            "打分",
        )
        for ((path, desc) in allDescriptions) {
            for (term in forbiddenInSpecs) {
                val hit = if (term.all { it.code < 128 }) desc.contains(term, ignoreCase = true) else desc.contains(term)
                assertFalse("工具 schema 描述 [$path] 不得包含冗余/说教词「$term」：$desc", hit)
            }
        }

        val recordProps = specs.first { it.name == "record_prediction" }.properties
        assertFalse("record_prediction 不得保留 combination_id", "combination_id" in recordProps)
        assertFalse("record_prediction 不得保留 decision", "decision" in recordProps)
        assertTrue("record_prediction 应包含 basis", "basis" in recordProps)

        val strategyProps = specs.first { it.name == "strategy" }.properties
        assertFalse("strategy 不得保留 rule", "rule" in strategyProps)
        assertFalse("strategy 不得保留 merge", "merge" in strategyProps)
        assertFalse("strategy 不得保留 evaluate", "evaluate" in strategyProps)
        @Suppress("UNCHECKED_CAST")
        val strategyActions = (strategyProps["action"] as Map<String, Any>)["enum"] as List<String>
        assertEquals(listOf("list", "view", "create", "revise"), strategyActions)

        val reviewProps = specs.first { it.name == "reviews" }.properties
        assertFalse("reviews 不得保留 decision", "decision" in reviewProps)
        assertFalse("reviews 不得保留 measures", "measures" in reviewProps)
        assertFalse("reviews 不得保留 lessons", "lessons" in reviewProps)
        assertTrue("reviews 应使用 reminders", "reminders" in reviewProps)
        assertTrue("reviews 应使用 delete_reminder_ids", "delete_reminder_ids" in reviewProps)

        val statsProps = specs.first { it.name == "lottery_stats" }.properties
        @Suppress("UNCHECKED_CAST")
        val statsActions = (statsProps["action"] as Map<String, Any>)["enum"] as List<String>
        assertEquals(listOf("catalog", "stats", "trend", "relation", "combos"), statsActions)

        val memProps = specs.first { it.name == "search_memory" }.properties
        assertTrue("search_memory 应支持 layer 参数", "layer" in memProps)
    }
}
