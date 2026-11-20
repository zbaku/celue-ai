package com.celue.ai

import com.anthropic.models.messages.MessageCreateParams
import com.celue.ai.ai.Blocks
import com.celue.ai.ai.ChatEngine
import com.celue.ai.ai.OpenAiHttpException
import com.celue.ai.ai.OpenAiStreamException
import com.celue.ai.ai.RequestShaper
import com.celue.ai.ai.RunConfig
import com.celue.ai.ai.SBlock
import com.celue.ai.data.MessageEntity
import com.celue.ai.data.ThinkingLevel
import com.celue.ai.data.VendorConfig
import com.celue.ai.data.VendorPresets
import com.celue.ai.ui.components.Md
import com.celue.ai.ui.components.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {
    private var seq = 0L
    private fun msg(role: String, vendor: String, vararg blocks: SBlock) = MessageEntity(
        id = ++seq, sessionId = 1, turnId = 1, role = role, blocksJson = Blocks.encode(blocks.toList()),
        vendorId = vendor, model = "m", createdAt = seq,
    )

    private fun cfg(vendorId: String, model: String, level: ThinkingLevel = ThinkingLevel.STANDARD, fallback: Boolean = true): RunConfig {
        val p = VendorPresets.byId(vendorId)!!
        return RunConfig(VendorConfig(p, p.baseUrl, p.auth, p.thinking, p.models, p.maxOutput, true), "k", model, level, fallback)
    }

    @Test fun blocksRoundTrip() {
        val list = listOf(SBlock.Text("hi", hidden = true), SBlock.Thinking("t", "sig", 1200), SBlock.ToolUse("id1", "get_draws", "{\"lottery\":\"xinao\"}"), SBlock.Fallback("a", "b"))
        assertEquals(list, Blocks.decode(Blocks.encode(list)))
    }

    @Test fun replayKeepsSameVendorThinkingAndPairsTools() {
        val history = listOf(
            msg("user", "anthropic", SBlock.Text("[时间]", hidden = true), SBlock.Text("问题")),
            msg("assistant", "anthropic", SBlock.Thinking("想", "sig1"), SBlock.ToolUse("t1", "get_draws", "{\"lottery\":\"xinao\",\"count\":5}")),
            msg("user", "anthropic", SBlock.ToolResult("t1", "结果")),
            msg("assistant", "anthropic", SBlock.Thinking("再想", "sig2"), SBlock.Text("结论")),
        )
        val params = Blocks.toParams(history, "anthropic")
        assertEquals(4, params.size)
        val a1 = params[1].asAssistant().content().asContentBlockParams()
        assertTrue(a1[0].isThinking())
        assertEquals("sig1", a1[0].asThinking().signature())
        assertEquals("t1", a1[1].asToolUse().id())
        // 换厂商：别家的思考块不回传
        val other = Blocks.toParams(history, "deepseek")
        assertFalse(other[1].asAssistant().content().asContentBlockParams().any { it.isThinking() })
        assertFalse(other[3].asAssistant().content().asContentBlockParams().any { it.isThinking() })
    }

    @Test fun fallbackBoundaryDropsEarlierThinkingAndTools() {
        val history = listOf(
            msg("user", "anthropic", SBlock.Text("问题")),
            msg(
                "assistant", "anthropic",
                SBlock.Thinking("前", "s0"), SBlock.ToolUse("t0", "get_draws", "{}"),
                SBlock.Fallback("claude-opus-5-5", "claude-opus-4-8"),
                SBlock.Thinking("后", "s1"), SBlock.Text("答"),
            ),
        )
        val blocks = Blocks.toParams(history, "anthropic")[1].asAssistant().content().asContentBlockParams()
        assertEquals(2, blocks.size)
        assertEquals("s1", blocks[0].asThinking().signature())
        assertTrue(blocks[1].isText())
    }

    @Test fun orphanToolsDroppedAndUsersMerged() {
        val history = listOf(
            msg("user", "x", SBlock.Text("一")),
            // 进程被杀：工具调用没有结果
            msg("assistant", "x", SBlock.ToolUse("lost", "get_draws", "{}")),
            msg("user", "x", SBlock.Text("二")),
        )
        val params = Blocks.toParams(history, "x")
        assertEquals(1, params.size) // 落单的 tool_use 去掉后两条 user 合并
        assertEquals(2, params[0].asUser().content().asContentBlockParams().size)
    }

    @Test fun requestShapeOfficial() {
        val c = cfg("anthropic", "claude-opus-5-5", ThinkingLevel.MAX)
        val p = RequestShaper.apply(MessageCreateParams.builder(), c).addUserMessage("x").build()
        assertTrue(p.thinking().get().isAdaptive())
        assertEquals("max", p.outputConfig().get().effort().get().asString())
        assertEquals(64000L, p.maxTokens())
        assertTrue(p.cacheControl().isPresent)
        assertTrue(RequestShaper.fallbackApplies(c))
        assertFalse(RequestShaper.fallbackApplies(cfg("anthropic", "claude-haiku-5-5")))
        assertFalse(RequestShaper.fallbackApplies(cfg("anthropic", "claude-opus-5-5", fallback = false)))
    }

    @Test fun requestShapeThirdParty() {
        val c = cfg("deepseek", "deepseek-v4-pro", ThinkingLevel.HIGH)
        val p = RequestShaper.apply(MessageCreateParams.builder(), c).addUserMessage("x").build()
        assertEquals(12_000L, p.thinking().get().asEnabled().budgetTokens())
        assertEquals(12_000L + 32_000L, p.maxTokens())
        assertFalse(p.cacheControl().isPresent)
        assertFalse(p.outputConfig().isPresent)
        assertFalse(RequestShaper.fallbackApplies(c))
    }

    @Test fun markdown() {
        val md = MarkdownParser.parse("## 标题\n\n段落 **粗**\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n1. 一\n- 二\n\n```\ncode\n```\n> 引用")
        assertTrue(md[0] is Md.Heading)
        assertTrue(md[1] is Md.Para)
        val t = md[2] as Md.Table
        assertEquals(listOf("a", "b"), t.header)
        assertEquals(listOf(listOf("1", "2")), t.rows)
        assertTrue((md[3] as Md.Item).ordered)
        assertFalse((md[4] as Md.Item).ordered)
        assertEquals("code", (md[5] as Md.Code).code)
        assertTrue(md[6] is Md.Quote)
        // 流式中表格只出了表头：不能崩，按段落显示
        assertTrue(MarkdownParser.parse("| a | b |").first() is Md.Para)
    }

    @Test fun toParamsOnlyKeepsHiddenContextLineOnLatestUser() {
        val history = listOf(
            msg("user", "anthropic", SBlock.Text("[旧上下文]", hidden = true), SBlock.Text("第一轮问题")),
            msg("assistant", "anthropic", SBlock.Text("第一轮回答")),
            msg("user", "anthropic", SBlock.Text("[新上下文]", hidden = true), SBlock.Text("第二轮问题")),
            msg("assistant", "anthropic", SBlock.Text("第二轮回答")),
        )
        val params = Blocks.toParams(history, "anthropic")
        assertEquals(4, params.size)

        // 第一轮 user 消息中隐藏的旧上下文被跳过
        val u1 = params[0].asUser().content().asContentBlockParams()
        assertEquals(1, u1.size)
        assertEquals("第一轮问题", u1[0].asText().text())

        // 第二轮 user 消息中携带最新上下文与问题
        val u2 = params[2].asUser().content().asContentBlockParams()
        assertEquals(2, u2.size)
        assertEquals("[新上下文]", u2[0].asText().text())
        assertEquals("第二轮问题", u2[1].asText().text())
    }

    @Test fun maxUserTextLengthIs4000() {
        assertEquals(4000, ChatEngine.MAX_USER_TEXT_LEN)
        val longText = "a".repeat(4500)
        assertEquals(4000, longText.take(ChatEngine.MAX_USER_TEXT_LEN).length)
    }

    @Test fun describeErrorDisplaysRealCause() {
        val streamErr = ChatEngine.describeError(OpenAiStreamException("模型欠费"))
        assertTrue(streamErr.contains("模型欠费"))

        val httpErr400 = ChatEngine.describeError(OpenAiHttpException(400, """{"error":{"message":"参数非法"}}"""))
        assertTrue(httpErr400.contains("参数非法"))
        assertTrue(httpErr400.contains("400"))

        val httpErr200Json = ChatEngine.describeError(OpenAiHttpException(200, """{"type":"error","error":{"message":"额度用尽"}}"""))
        assertTrue(httpErr200Json.contains("额度用尽"))
    }

    @Test fun legacyToolResultJsonWithoutOutputIdDecodesCleanly() {
        val legacyJson = """[{"type":"tool_result","toolUseId":"t_old","content":"旧输出内容","isError":false},{"type":"tool_result","toolUseId":"t_min","content":"最小字段"}]"""
        val decoded = Blocks.decode(legacyJson)
        assertEquals(2, decoded.size)
        val first = decoded[0] as SBlock.ToolResult
        val second = decoded[1] as SBlock.ToolResult
        assertEquals("t_old", first.toolUseId)
        assertEquals("旧输出内容", first.content)
        assertFalse(first.isError)
        assertEquals(null, first.outputId)
        assertEquals("t_min", second.toolUseId)
        assertEquals(null, second.outputId)

        val withId = SBlock.ToolResult("t_new", "新输出", isError = false, outputId = 88L)
        val roundTrip = Blocks.decode(Blocks.encode(listOf(withId)))
        assertEquals(listOf(withId), roundTrip)
    }
}
