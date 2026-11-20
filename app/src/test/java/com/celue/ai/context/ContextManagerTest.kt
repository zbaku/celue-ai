package com.celue.ai.context

import com.celue.ai.data.MemoryHit
import com.celue.ai.data.MemoryStore
import com.celue.ai.data.ToolOutputRecord
import com.celue.ai.data.ToolOutputStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextManagerTest {

    private class FakeMemory : MemoryStore {
        val rows = mutableListOf<MemoryHit>()
        var lastTags: List<String> = emptyList()
        override suspend fun addMemory(text: String, tags: List<String>, metadata: Map<String, String>): Long {
            val id = (rows.maxOfOrNull { it.id } ?: 0) + 1
            rows += MemoryHit(id, text, tags, 1.0, metadata["sessionId"]?.toLongOrNull(), id)
            return id
        }
        override suspend fun searchMemory(query: String, limit: Int, tags: List<String>): List<MemoryHit> {
            lastTags = tags
            return rows.filter { tags.isEmpty() || tags.all { t -> t in it.tags } }.take(limit)
        }
        override suspend fun deleteMemory(id: Long) { rows.removeAll { it.id == id } }
        override suspend fun rebuildIndex() {}
        override suspend fun latestSummary(sessionId: Long): MemoryHit? =
            rows.lastOrNull { "summary" in it.tags && "session:$sessionId" in it.tags }
    }

    private class FakeConversations(
        val msgs: List<SummaryMessage>,
        val state: StateInput? = null,
    ) : ConversationSource {
        override suspend fun messages(sessionId: Long): List<SummaryMessage> = msgs
        override suspend fun state(sessionId: Long): StateInput? = state
    }

    private fun conversation(userTurns: Int): List<SummaryMessage> =
        (1..userTurns * 2).map { i ->
            SummaryMessage(i.toLong(), if (i % 2 == 1) "user" else "assistant", "第${(i + 1) / 2}轮内容", i.toLong())
        }

    private class FakeOutputs : ToolOutputStore {
        val rows = mutableListOf<ToolOutputRecord>()
        override suspend fun save(sessionId: Long?, toolName: String, text: String): Long {
            val id = rows.size + 1L
            rows += ToolOutputRecord(id, sessionId, toolName, text, id)
            return id
        }
        override suspend fun get(id: Long): ToolOutputRecord? = rows.firstOrNull { it.id == id }
    }

    private val memory = FakeMemory()
    private val outputs = FakeOutputs()
    private val cm = ContextManager(memory, outputs)

    @Test fun shortOutputUntouched() = runBlocking {
        val out = cm.clampToolOutput(7, "quant", "短结果")
        assertEquals("短结果", out.text)
        assertFalse(out.truncated)
        assertNull(out.outputId)
        assertEquals(0, outputs.rows.size)
    }

    @Test fun longOutputNotClampedAndDeliveredInFull() = runBlocking {
        val body = buildString { repeat(1_000) { append("第").append(it).append("行 ") } }
        val out = cm.clampToolOutput(7, "backtest", body)
        assertFalse(out.truncated)
        assertEquals(body, out.text)
        assertEquals(body.length, out.originalChars)
        assertNull(out.outputId)
        assertEquals(0, outputs.rows.size)
    }

    @Test fun readOutputPages() = runBlocking {
        val body = (1..500).joinToString(",") { it.toString() }
        val id = outputs.save(null, "quant", body)
        val first = cm.readToolOutput(id, 0, 100)!!
        assertEquals(body.substring(0, 100), first.text)
        assertEquals(body.length, first.totalChars)
        assertTrue(first.hasMore)
        val mid = cm.readToolOutput(id, 100, 100)!!
        assertEquals(body.substring(100, 200), mid.text)
        val tail = cm.readToolOutput(id, body.length - 10, 100)!!
        assertEquals(10, tail.text.length)
        assertFalse(tail.hasMore)
        assertNull(cm.readToolOutput(999, 0, 100))
    }

    @Test fun saveAndSearchMemoryDelegate() = runBlocking {
        val id = cm.saveMemory("新澳 权重 调整后验证段转正", listOf("新澳", "策略"), sessionId = 3, predictionId = 9)
        assertEquals(1L, id)
        assertEquals(3L, memory.rows[0].sourceSessionId)
        val hits = cm.searchMemory("权重", 4, listOf("新澳"))
        assertEquals(listOf("新澳"), memory.lastTags)
        assertEquals(1, hits.size)
    }

    @Test fun noSummaryBeforeFiveUserTurns() = runBlocking {
        val cm = ContextManager(memory, outputs, FakeConversations(conversation(4)))
        assertNull(cm.summarizeIfNeeded(7))
        assertTrue(memory.rows.isEmpty())
    }

    @Test fun summaryAfterFiveTurnsKeepsStateBlockAndBoundary() = runBlocking {
        val state = StateInput("xinao", "2026315", 12, 3, 10, "预测 #4 未复盘")
        val cm = ContextManager(memory, outputs, FakeConversations(conversation(5), state))
        val out = cm.summarizeIfNeeded(7)!!
        assertEquals(1L, out.memoryId)
        assertEquals(1L, out.coveredFromMessageId)
        assertEquals(10L, out.coveredToMessageId)
        assertTrue(out.summary.contains("[STATE] lottery=xinao; cutoff=2026315; strategy=#12 v3; k=10"))
        assertTrue(out.summary.contains("未解决=预测 #4 未复盘"))
        assertTrue(out.summary.length <= 400)
        val tags = memory.rows[0].tags
        assertTrue(tags.toString(), "summary" in tags && "session:7" in tags && "to:10" in tags && "rounds:5" in tags)

        // 边界之后的用户轮次还没到 5，不重复摘要。
        assertNull(cm.summarizeIfNeeded(7))
        assertTrue(cm.latestSummaryText(7)!!.contains("[STATE]"))
    }

    @Test fun forceSummarizesWithFewTurns() = runBlocking {
        val cm = ContextManager(memory, outputs, FakeConversations(conversation(2), StateInput("aomen", "2026315", null, null, null, null)))
        val out = cm.summarizeIfNeeded(7, force = true)!!
        assertEquals(4L, out.coveredToMessageId)
        assertTrue(out.summary.contains("lottery=aomen"))
    }

    @Test fun noSourceMeansNoSummary() = runBlocking {
        assertNull(ContextManager(memory, outputs).summarizeIfNeeded(7, force = true))
    }

    @Test fun prepareToolOutputPersistsLargeNonErrorAndSkipsError() = runBlocking {
        val large = "A".repeat(600)
        val prepared = cm.prepareToolOutput(7, "quant", large, isError = false)
        assertFalse(prepared.truncated)
        assertEquals(large, prepared.text)
        assertEquals(1L, prepared.outputId)
        assertEquals(large, outputs.get(1L)?.text)

        val errOut = cm.prepareToolOutput(7, "quant", large, isError = true)
        assertNull(errOut.outputId)
        assertEquals(1, outputs.rows.size)
    }

    @Test fun clampToolOutputPersistsOverLimitAndNeverTruncatesOnSaveFailure() = runBlocking {
        val body = "B".repeat(3_500)
        val clamped = cm.clampToolOutput(7, "backtest", body, maxChars = 2_500)
        assertTrue(clamped.truncated)
        assertEquals(1L, clamped.outputId)
        assertTrue(clamped.text.contains("outputId=1"))
        assertEquals(body, outputs.get(1L)?.text)

        val failingStore = object : ToolOutputStore {
            override suspend fun save(sessionId: Long?, toolName: String, text: String): Long =
                throw IllegalStateException("db write error")
            override suspend fun get(id: Long): ToolOutputRecord? = null
        }
        val failingCm = ContextManager(memory, failingStore)
        val fallback = failingCm.clampToolOutput(7, "backtest", body, maxChars = 2_500)
        assertFalse(fallback.truncated)
        assertNull(fallback.outputId)
        assertEquals(body, fallback.text)
    }

    @Test fun readOutputHandlesInvalidIdOverflowAndBounds() = runBlocking {
        val body = "0123456789".repeat(10)
        val id = outputs.save(7, "quant", body)
        assertNull(cm.readToolOutput(0L))
        assertNull(cm.readToolOutput(-5L))
        val beyond = cm.readToolOutput(id, offset = Int.MAX_VALUE, limit = 1_000)!!
        assertEquals("", beyond.text)
        assertEquals(body.length, beyond.offset)
        assertFalse(beyond.hasMore)
        val negative = cm.readToolOutput(id, offset = -10, limit = 5)!!
        assertEquals("01234", negative.text)
        assertEquals(0, negative.offset)
        assertTrue(negative.hasMore)
    }
}
