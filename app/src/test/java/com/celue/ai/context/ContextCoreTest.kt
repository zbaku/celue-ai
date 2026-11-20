package com.celue.ai.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextCoreTest {

    @Test
    fun clampDefaultDoesNotTruncateLongOutput() {
        val long = "x".repeat(5_000)
        val out = ToolOutputClamp.clamp(long, outputId = 7) { error("不应保存") }
        assertEquals(long, out.text)
        assertFalse(out.truncated)
        assertNull(out.filePath)
        assertEquals(7L, out.outputId)
        assertEquals(5_000, out.originalChars)
    }

    @Test
    fun clampKeepsShortOutputAndSavesLongOneWithExplicitLimit() {
        val short = ToolOutputClamp.clamp("ok", 3_000) { error("不应保存") }
        assertEquals("ok", short.text)
        assertFalse(short.truncated)
        assertNull(short.filePath)

        var saved: String? = null
        val long = "x".repeat(5_000)
        val out = ToolOutputClamp.clamp(long, 3_000, outputId = 7) { saved = it; "/tmp/out-7.txt" }
        assertEquals(long, saved)
        assertTrue(out.truncated)
        assertEquals(5_000, out.originalChars)
        assertEquals("/tmp/out-7.txt", out.filePath)
        assertTrue(out.text.startsWith("x".repeat(1_000)))
        assertTrue(out.text.endsWith("x".repeat(1_000)))
        assertTrue(out.text.contains("/tmp/out-7.txt") && out.text.contains("outputId=7"))
    }

    @Test
    fun clampExactlyAtThresholdDoesNotTruncate() {
        val out = ToolOutputClamp.clamp("x".repeat(3_000), 3_000) { error("不应保存") }
        assertFalse(out.truncated)
        assertEquals(3_000, out.text.length)
    }

    @Test
    fun summaryTriggersAtFiveRoundsOrSeventyPercentOrForce() {
        assertFalse(SummaryPolicy.shouldSummarize(4, 1_000, 32_000))
        assertTrue(SummaryPolicy.shouldSummarize(5, 1_000, 32_000))
        assertTrue(SummaryPolicy.shouldSummarize(0, 22_400, 32_000)) // 70%
        assertFalse(SummaryPolicy.shouldSummarize(0, 22_399, 32_000))
        assertTrue(SummaryPolicy.shouldSummarize(0, 0, 32_000, force = true))
    }

    @Test
    fun stateBlockHasAllFixedFieldsInOrder() {
        val s = StateBlock.render(
            StateInput(
                lottery = "新澳", cutoff = "2026315", strategyId = 12, strategyVersion = 3, k = 10,
                unresolved = "r7 待改版",
            ),
        )
        for (part in listOf(
            "[STATE] lottery=新澳", "cutoff=2026315", "strategy=#12 v3", "k=10", "未解决=r7 待改版",
        )) {
            assertTrue("缺 $part：\n$s", s.contains(part))
        }
        for (forbidden in listOf("breaker", "gate", "maxDD", "EV=", "连败2")) {
            assertFalse("不应包含 $forbidden：\n$s", s.contains(forbidden))
        }
        val empty = StateBlock.render(StateInput("新澳", "2026315", null, null, null, null))
        assertTrue(empty.contains("strategy=—") && empty.contains("k=—") && empty.contains("未解决=—"))
    }

    @Test
    fun assemblerDropsOldestRecentThenMemoriesButKeepsStateAndSummary() {
        val budget = TokenBudget(maxInputTokens = 100, reserveOutputTokens = 0) // 100 tokens ≈ 400 chars
        val bundle = ContextAssembler.assemble(
            systemPrompt = "s".repeat(100),
            rollingSummary = "summary",
            stateBlock = StateBlock.render(StateInput("新澳", "2026315", 1, 1, 10, null)),
            recentMessages = listOf("a".repeat(100), "b".repeat(100), "c".repeat(100)),
            memories = listOf("m".repeat(100)),
            toolDefs = listOf("t".repeat(50)),
            budget = budget,
        )
        assertTrue(bundle.estimatedInputTokens <= 100)
        assertEquals("summary", bundle.rollingSummary)
        assertTrue(bundle.stateBlock.startsWith("[STATE]"))
        assertTrue(bundle.droppedRecent > 0)
        // 最近的消息保留在后面
        if (bundle.recentMessages.isNotEmpty()) assertTrue(bundle.recentMessages.last().startsWith("c"))
    }

    @Test
    fun assemblerKeepsEverythingWhenUnderBudget() {
        val recent = listOf("a", "b", "c")
        val mems = listOf("m1", "m2")
        val bundle = ContextAssembler.assemble("sys", "sum", "[STATE] x", recent, mems, listOf("tool"), TokenBudget())
        assertEquals(recent, bundle.recentMessages)
        assertEquals(mems, bundle.memories)
        assertEquals(0, bundle.droppedRecent)
        assertEquals(0, bundle.droppedMemories)
    }
}
