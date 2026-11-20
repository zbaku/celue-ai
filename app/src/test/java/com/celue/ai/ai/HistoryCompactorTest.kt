package com.celue.ai.ai

import com.celue.ai.data.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryCompactorTest {
    private var seq = 0L

    private fun userText(turnId: Long, text: String) = MessageEntity(
        id = ++seq, sessionId = 1, turnId = turnId, role = "user",
        blocksJson = Blocks.encode(listOf(SBlock.Text(text))),
        vendorId = "x", model = "m", createdAt = seq,
    )

    private fun assistantToolUse(turnId: Long, id: String, name: String = "quant") = MessageEntity(
        id = ++seq, sessionId = 1, turnId = turnId, role = "assistant",
        blocksJson = Blocks.encode(listOf(SBlock.ToolUse(id, name, "{}"))),
        vendorId = "x", model = "m", createdAt = seq,
    )

    private fun result(
        id: String,
        body: String,
        error: Boolean = false,
        outputId: Long? = null,
        turnId: Long = 1,
    ) = MessageEntity(
        id = ++seq, sessionId = 1, turnId = turnId, role = "user",
        blocksJson = Blocks.encode(listOf(SBlock.ToolResult(id, body, error, outputId))),
        vendorId = "x", model = "m", createdAt = seq,
    )

    private fun body(n: Int, tag: String = "") = tag + "x".repeat(n)

    @Test
    fun currentTurnWithThreeFiveAndTenToolsKeepsAllFullResults() {
        for (count in listOf(3, 5, 10)) {
            val rows = mutableListOf(userText(1L, "开始分析 $count"))
            val expected = mutableListOf<String>()
            for (i in 1..count) {
                val text = body(1_500, "stage-$i:")
                expected += text
                rows += assistantToolUse(1L, "t$i")
                rows += result("t$i", text, outputId = i.toLong(), turnId = 1L)
            }
            val out = HistoryCompactor.compact(rows)
            val actual = out.flatMap { Blocks.decode(it.blocksJson).filterIsInstance<SBlock.ToolResult>() }
                .map { it.content }
            assertEquals("同一回合连续 $count 次工具调用必须全部保留全文", expected, actual)
        }
    }

    @Test
    fun completedTurnWithOutputIdCompactsWhileCurrentTurnStaysFull() {
        val t1Body1 = body(1_200, "turn1-a:")
        val t1Body2 = body(1_200, "turn1-b:")
        val t2Body = body(1_200, "turn2-a:")
        val rows = listOf(
            userText(1L, "第一回合"),
            assistantToolUse(1L, "t1"),
            result("t1", t1Body1, outputId = 10L, turnId = 1L),
            assistantToolUse(1L, "t2"),
            result("t2", t1Body2, outputId = 11L, turnId = 1L),
            userText(2L, "第二回合"),
            assistantToolUse(2L, "t3"),
            result("t3", t2Body, outputId = 12L, turnId = 2L),
        )
        val out = HistoryCompactor.compact(rows)
        val results = out.flatMap { Blocks.decode(it.blocksJson).filterIsInstance<SBlock.ToolResult>() }
        assertEquals(3, results.size)
        assertTrue(results[0].content.contains("outputId=10"))
        assertEquals(10L, results[0].outputId)
        assertTrue(results[1].content.contains("outputId=11"))
        assertEquals(11L, results[1].outputId)
        // 当前回合全文保留
        assertEquals(t2Body, results[2].content)
        // 原始消息对象未被改写
        assertEquals(t1Body1, Blocks.decode(rows[2].blocksJson).filterIsInstance<SBlock.ToolResult>().single().content)
    }

    @Test
    fun legacyOutputWithoutOutputIdNeverCompactsOrGuessesFromContentString() {
        // 文本里即使带了伪造的 outputId=42，也不能仅靠字符串 find(content) 关联
        val fakeText = "log says outputId=42 inside text " + "z".repeat(800)
        val rows = listOf(
            userText(1L, "旧回合"),
            assistantToolUse(1L, "old1"),
            result("old1", fakeText, outputId = null, turnId = 1L),
            userText(2L, "新回合"),
        )
        val out = HistoryCompactor.compact(rows)
        val r = Blocks.decode(out[2].blocksJson).filterIsInstance<SBlock.ToolResult>().single()
        assertEquals(fakeText, r.content)
        assertFalse(r.content.startsWith("[tools output compacted"))
    }

    @Test
    fun identicalToolOutputsKeepDistinctOutputIds() {
        val identical = "identical-payload-with-fake-outputId=999-" + "y".repeat(600)
        val rows = listOf(
            userText(1L, "第一回合"),
            assistantToolUse(1L, "t1"),
            result("t1", identical, outputId = 101L, turnId = 1L),
            assistantToolUse(1L, "t2"),
            result("t2", identical, outputId = 102L, turnId = 1L),
            userText(2L, "第二回合"),
        )
        val out = HistoryCompactor.compact(rows)
        val results = out.flatMap { Blocks.decode(it.blocksJson).filterIsInstance<SBlock.ToolResult>() }
        assertEquals(101L, results[0].outputId)
        assertTrue(results[0].content.contains("outputId=101"))
        assertEquals(102L, results[1].outputId)
        assertTrue(results[1].content.contains("outputId=102"))
    }

    @Test
    fun smallAndErrorResultsStayFullEvenInCompletedTurns() {
        val rows = listOf(
            userText(1L, "第一回合"),
            result("t1", "short", outputId = 1L, turnId = 1L),
            result("t2", body(2_000), error = true, outputId = 2L, turnId = 1L),
            userText(2L, "第二回合"),
        )
        val out = HistoryCompactor.compact(rows)
        val results = out.flatMap { Blocks.decode(it.blocksJson).filterIsInstance<SBlock.ToolResult>() }
        assertEquals("short", results[0].content)
        assertTrue(results[1].content.contains("x".repeat(100)))
        assertFalse(results[1].content.startsWith("[tools output compacted"))
    }

    @Test
    fun noToolResultsUntouched() {
        val rows = listOf(userText(1L, "hi"))
        assertEquals(rows, HistoryCompactor.compact(rows))
    }

    @Test
    fun sameTurnIdWithMultipleUserTextsKeepsAllTurnToolResultsFull() {
        val t0Body = body(1_000, "prior:")
        val t1Body = body(1_000, "curr-1:")
        val t2Body = body(1_000, "curr-2:")
        val rows = listOf(
            userText(1L, "上一回合"),
            assistantToolUse(1L, "t0"),
            result("t0", t0Body, outputId = 1L, turnId = 1L),
            MessageEntity(
                id = ++seq, sessionId = 1, turnId = 1L, role = "assistant",
                blocksJson = Blocks.encode(listOf(SBlock.Text("上一回合完成"))),
                vendorId = "x", model = "m", createdAt = seq,
            ),
            userText(2L, "当前回合起始提问"),
            assistantToolUse(2L, "t1"),
            result("t1", t1Body, outputId = 2L, turnId = 2L),
            MessageEntity(
                id = ++seq, sessionId = 1, turnId = 2L, role = "assistant",
                blocksJson = Blocks.encode(listOf(SBlock.Text("阶段观察"))),
                vendorId = "x", model = "m", createdAt = seq,
            ),
            MessageEntity(
                id = ++seq, sessionId = 1, turnId = 2L, role = "user",
                blocksJson = Blocks.encode(listOf(SBlock.ToolResult("t2", t2Body, false, 3L), SBlock.Text("同回合补充文本"))),
                vendorId = "x", model = "m", createdAt = seq,
            ),
        )
        val out = HistoryCompactor.compact(rows)
        val results = out.flatMap { Blocks.decode(it.blocksJson).filterIsInstance<SBlock.ToolResult>() }
        assertEquals(3, results.size)
        assertTrue(results[0].content.contains("outputId=1"))
        assertEquals("同一 turnId 早期 ToolResult 不得被后面的 user Text 误压缩", t1Body, results[1].content)
        assertEquals(t2Body, results[2].content)
    }

    @Test
    fun retryAcrossTurnIdWithNullUserTextPreservesOriginalTurnContext() {
        val t0Body = body(1_000, "old:")
        val t1Body = body(1_000, "failed-turn:")
        val t2Body = body(1_000, "retry-turn:")
        val rows = listOf(
            userText(1L, "已完成旧回合"),
            assistantToolUse(1L, "t0"),
            result("t0", t0Body, outputId = 10L, turnId = 1L),
            userText(2L, "待重试问题"),
            assistantToolUse(2L, "t1"),
            result("t1", t1Body, outputId = 11L, turnId = 2L),
            // retry 续接：新 turnId = 3L，不插入新 user Text
            assistantToolUse(3L, "t2"),
            result("t2", t2Body, outputId = 12L, turnId = 3L),
        )
        val out = HistoryCompactor.compact(rows)
        val results = out.flatMap { Blocks.decode(it.blocksJson).filterIsInstance<SBlock.ToolResult>() }
        assertEquals(3, results.size)
        assertTrue(results[0].content.contains("outputId=10"))
        assertEquals(t1Body, results[1].content)
        assertEquals(t2Body, results[2].content)
    }

    @Test
    fun fallbackByTurnIdWhenNoUserTextExists() {
        val t1Body = body(1_000, "turn1-a:")
        val t2Body = body(1_000, "turn1-b:")
        val t3Body = body(1_000, "turn2-a:")
        val t4Body = body(1_000, "turn2-b:")
        val rows = listOf(
            assistantToolUse(1L, "t1"),
            result("t1", t1Body, outputId = 21L, turnId = 1L),
            result("t2", t2Body, outputId = 22L, turnId = 1L),
            assistantToolUse(2L, "t3"),
            result("t3", t3Body, outputId = 23L, turnId = 2L),
            result("t4", t4Body, outputId = 24L, turnId = 2L),
        )
        val out = HistoryCompactor.compact(rows)
        val results = out.flatMap { Blocks.decode(it.blocksJson).filterIsInstance<SBlock.ToolResult>() }
        assertEquals(4, results.size)
        assertTrue(results[0].content.contains("outputId=21"))
        assertTrue(results[1].content.contains("outputId=22"))
        assertEquals(t3Body, results[2].content)
        assertEquals(t4Body, results[3].content)

        // 全部同属唯一无 Text 回合时不得压缩
        val singleTurnOnly = rows.take(3)
        val singleOut = HistoryCompactor.compact(singleTurnOnly)
        val singleResults = singleOut.flatMap { Blocks.decode(it.blocksJson).filterIsInstance<SBlock.ToolResult>() }
        assertEquals(listOf(t1Body, t2Body), singleResults.map { it.content })
    }
}
