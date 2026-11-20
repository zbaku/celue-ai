package com.celue.ai.ai

import com.celue.ai.data.MessageEntity
import com.celue.ai.data.Protocol
import com.celue.ai.data.ThinkingLevel
import com.celue.ai.data.VendorConfig
import com.celue.ai.data.VendorPresets
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** OpenAI 协议的纯函数：消息互转、工具定义、请求体、流式事件、模型列表、错误。 */
class OpenAiWireTest {
    private var seq = 0L
    private fun msg(role: String, vendor: String, vararg blocks: SBlock) = MessageEntity(
        id = ++seq, sessionId = 1, turnId = 1, role = role, blocksJson = Blocks.encode(blocks.toList()),
        vendorId = vendor, model = "m", createdAt = seq,
    )

    private fun cfg(model: String = "gpt-5.1", thinking: com.celue.ai.data.ThinkingStyle = com.celue.ai.data.ThinkingStyle.EFFORT): RunConfig {
        val p = VendorPresets.byId("openai")!!
        return RunConfig(VendorConfig(p, p.baseUrl, p.auth, thinking, p.models, p.maxOutput, true, Protocol.OPENAI), "k", model, ThinkingLevel.HIGH, true)
    }

    @Test fun messagesConvertTextAndPairTools() {
        val history = listOf(
            msg("user", "openai", SBlock.Text("[时间]", hidden = true), SBlock.Text("问题")),
            msg("assistant", "openai", SBlock.Thinking("想法", "sig"), SBlock.ToolUse("t1", "draws", "{\"lottery\":\"xinao\"}")),
            msg("user", "openai", SBlock.ToolResult("t1", "结果")),
            msg("assistant", "openai", SBlock.Thinking("再想", "sig2"), SBlock.Text("结论")),
        )
        val a = OpenAiWire.messages(history)
        assertEquals(4, a.length())
        assertEquals("user", a.getJSONObject(0).getString("role"))
        assertTrue(a.getJSONObject(0).getString("content").contains("[时间]"))
        assertTrue(a.getJSONObject(0).getString("content").contains("问题"))
        val asst = a.getJSONObject(1)
        assertEquals("assistant", asst.getString("role"))
        assertEquals("", asst.getString("content"))
        assertEquals("t1", asst.getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        assertEquals("draws", asst.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("name"))
        assertEquals("{\"lottery\":\"xinao\"}", asst.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments"))
        assertEquals("tool", a.getJSONObject(2).getString("role"))
        assertEquals("t1", a.getJSONObject(2).getString("tool_call_id"))
        assertEquals("结果", a.getJSONObject(2).getString("content"))
        assertEquals("结论", a.getJSONObject(3).getString("content"))
        // 思考内容不回传
        assertFalse(a.toString().contains("想法"))
        assertFalse(a.toString().contains("再想"))
    }

    @Test fun consecutiveSameRoleAreMergedButToolCallsAreNot() {
        val history = listOf(
            msg("user", "openai", SBlock.Text("一")),
            msg("user", "openai", SBlock.Text("二")),
            msg("assistant", "openai", SBlock.Text("甲")),
            msg("assistant", "openai", SBlock.Text("乙")),
            msg("assistant", "openai", SBlock.ToolUse("t", "draws", "{}")),
            msg("user", "openai", SBlock.ToolResult("t", "结果")),
            msg("user", "openai", SBlock.Text("三")),
        )
        val a = OpenAiWire.messages(history)
        assertEquals(5, a.length())
        assertEquals("user", a.getJSONObject(0).getString("role"))
        assertEquals("一\n二", a.getJSONObject(0).getString("content"))
        assertEquals("甲\n乙", a.getJSONObject(1).getString("content"))
        assertTrue(a.getJSONObject(2).has("tool_calls"))
        assertEquals("tool", a.getJSONObject(3).getString("role"))
        assertEquals("三", a.getJSONObject(4).getString("content"))
    }

    @Test fun orphanToolsAreDroppedAndErrorResultGetsPrefix() {
        val history = listOf(
            msg("user", "openai", SBlock.Text("一")),
            msg("assistant", "openai", SBlock.ToolUse("lost", "draws", "{}")),
            msg("user", "openai", SBlock.Text("二")),
            msg("user", "openai", SBlock.ToolResult("orphan", "孤儿子结果")),
            msg("assistant", "openai", SBlock.ToolUse("t2", "draws", "{}")),
            msg("user", "openai", SBlock.ToolResult("t2", "缺参数", isError = true)),
        )
        val a = OpenAiWire.messages(history)
        val s = a.toString()
        assertFalse(s.contains("lost"))
        assertFalse(s.contains("orphan"))
        assertFalse(s.contains("孤儿子结果"))
        assertEquals("Error: 缺参数", a.getJSONObject(a.length() - 1).getString("content"))
    }

    @Test fun toolDefsAreFunctionSchemas() {
        val spec = AiTools.Spec(
            "draws", "查询开奖", "desc",
            mapOf(
                "lottery" to mapOf("type" to "string", "enum" to listOf("xinao", "aomen")),
                "count" to mapOf("type" to "integer"),
            ),
            listOf("lottery"),
        )
        val f = OpenAiWire.toolDefs(listOf(spec)).getJSONObject(0).getJSONObject("function")
        assertEquals("draws", f.getString("name"))
        assertEquals("desc", f.getString("description"))
        val params = f.getJSONObject("parameters")
        assertEquals("object", params.getString("type"))
        assertEquals("string", params.getJSONObject("properties").getJSONObject("lottery").getString("type"))
        assertEquals("xinao", params.getJSONObject("properties").getJSONObject("lottery").getJSONArray("enum").getString(0))
        assertEquals("lottery", params.getJSONArray("required").getString(0))
    }

    @Test fun requestBodyUsesSystemToolsAndEffort() {
        val body = OpenAiWire.requestBody(cfg(), "SYS", OpenAiWire.messages(emptyList()), OpenAiWire.toolDefs(emptyList()))
        assertEquals("gpt-5.1", body.getString("model"))
        assertEquals("system", body.getJSONArray("messages").getJSONObject(0).getString("role"))
        assertEquals("SYS", body.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertTrue(body.getBoolean("stream"))
        assertEquals("medium", body.getString("reasoning_effort")) // HIGH -> medium
        assertEquals(32000, body.getInt("max_completion_tokens"))
        assertFalse(body.has("max_tokens"))
        // 不支持 effort 的厂商不发
        val none = OpenAiWire.requestBody(cfg(thinking = com.celue.ai.data.ThinkingStyle.NONE), "S", OpenAiWire.messages(emptyList()), OpenAiWire.toolDefs(emptyList()))
        assertFalse(none.has("reasoning_effort"))
        // Grok 用 max_tokens
        val grok = OpenAiWire.requestBody(cfg(model = "grok-4.1"), "S", OpenAiWire.messages(emptyList()), OpenAiWire.toolDefs(emptyList()))
        assertEquals(32000, grok.getInt("max_tokens"))
        assertFalse(grok.has("max_completion_tokens"))
    }

    @Test fun streamEventsParseTextReasoningToolsUsageAndFinish() {
        val c1 = JSONObject(
            """{"model":"gpt-5.1","choices":[{"index":0,"delta":{"content":"你","reasoning_content":"想","tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"draws","arguments":"{\"lot"}}]},"finish_reason":null}]}""",
        )
        val e1 = OpenAiWire.events(c1)
        assertTrue(e1.any { it is OpenAiWire.Event.Model && it.id == "gpt-5.1" })
        assertTrue(e1.any { it is OpenAiWire.Event.Text && it.text == "你" })
        assertTrue(e1.any { it is OpenAiWire.Event.Reasoning && it.text == "想" })
        assertTrue(e1.any { it is OpenAiWire.Event.Tool && it.index == 0 && it.id == "call_1" && it.name == "draws" && it.args == "{\"lot" })
        val c2 = JSONObject(
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"tery\":\"xinao\"}"}}]},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":100,"completion_tokens":20,"prompt_tokens_details":{"cached_tokens":40}}}""",
        )
        val e2 = OpenAiWire.events(c2)
        assertTrue(e2.any { it is OpenAiWire.Event.Tool && it.args == "tery\":\"xinao\"}" })
        assertTrue(e2.any { it is OpenAiWire.Event.Usage && it.prompt == 100L && it.completion == 20L && it.cached == 40L })
        assertTrue(e2.any { it is OpenAiWire.Event.Finish && it.reason == "tool_calls" })
        // 只带 usage 的尾块
        val e3 = OpenAiWire.events(JSONObject("""{"choices":[],"usage":{"prompt_tokens":7,"completion_tokens":3}}"""))
        assertTrue(e3.any { it is OpenAiWire.Event.Usage && it.prompt == 7L && it.completion == 3L && it.cached == 0L })
        // DeepSeek 兼容接口把缓存命中放在顶层 prompt_cache_hit_tokens
        val e5 = OpenAiWire.events(JSONObject("""{"choices":[],"usage":{"prompt_tokens":100,"completion_tokens":9,"prompt_cache_hit_tokens":64,"prompt_cache_miss_tokens":36}}"""))
        assertTrue(e5.any { it is OpenAiWire.Event.Usage && it.prompt == 100L && it.completion == 9L && it.cached == 64L })
        // 有的厂商叫 reasoning
        val e4 = OpenAiWire.events(JSONObject("""{"choices":[{"delta":{"reasoning":"想2"}}]}"""))
        assertTrue(e4.any { it is OpenAiWire.Event.Reasoning && it.text == "想2" })
    }

    @Test fun explicitJsonNullsAreIgnored() {
        // Android 的 optString 对 null 会返回 "null"；这两条守着不走 optString
        assertEquals(null, OpenAiWire.strOrNull(JSONObject("""{"x":null}"""), "x"))
        assertEquals("v", OpenAiWire.strOrNull(JSONObject("""{"x":"v"}"""), "x"))
        assertEquals(null, OpenAiWire.strOrNull(JSONObject("""{}"""), "x"))
        val chunk = JSONObject(
            """{"model":null,"choices":[{"index":0,"delta":{"content":null,"reasoning_content":null,"tool_calls":[{"index":0,"id":null,"function":{"name":null,"arguments":null}}]},"finish_reason":null}]}""",
        )
        val e = OpenAiWire.events(chunk)
        assertFalse(e.any { it is OpenAiWire.Event.Model || it is OpenAiWire.Event.Text || it is OpenAiWire.Event.Reasoning || it is OpenAiWire.Event.Finish })
        val t = e.filterIsInstance<OpenAiWire.Event.Tool>().single()
        assertEquals(null, t.id)
        assertEquals(null, t.name)
        assertEquals(null, t.args)
        // 真实工具调用首块常见 content:null；不能产出正文 "null"，真实 id/name 要保留
        val first = OpenAiWire.events(
            JSONObject(
                """{"choices":[{"index":0,"delta":{"role":"assistant","content":null,"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"draws","arguments":""}}]},"finish_reason":null}]}""",
            ),
        )
        assertFalse(first.any { it is OpenAiWire.Event.Text })
        assertTrue(first.any { it is OpenAiWire.Event.Tool && it.id == "call_1" && it.name == "draws" })
    }

    @Test fun sseLinesJoinMultiLineDataAndFlush() {
        val s = OpenAiWire.SseLines()
        assertEquals(null, s.feed("data: a"))
        assertEquals(null, s.feed("data: b"))
        assertEquals("a\nb", s.feed(""))
        assertEquals(null, s.feed(": ping"))
        assertEquals(null, s.feed("data: [DONE]"))
        assertEquals("[DONE]", s.feed(""))
        val t = OpenAiWire.SseLines()
        assertEquals(null, t.feed("data: x"))
        assertEquals("x", t.flush())
        assertEquals(null, t.flush())
    }

    @Test fun toolAccumulatorUsesIdsAndJoinsLateId() {
        val a = OpenAiWire.ToolAccumulator()
        a.feed(0, "call_1", "draws", "{\"lot")
        a.feed(0, null, null, "tery\":\"x\"}")
        a.feed(1, "call_2", "quant", "{}")
        val r = a.result()!!
        assertEquals(2, r.size)
        assertEquals("call_1", r[0].id)
        assertEquals("draws", r[0].name)
        assertEquals("{\"lottery\":\"x\"}", r[0].args.toString())
        assertEquals("call_2", r[1].id)

        val b = OpenAiWire.ToolAccumulator()
        b.feed(0, null, "draws", "{\"a\":")
        b.feed(0, "call_1", null, "1}")
        val late = b.result()!!
        assertEquals(1, late.size)
        assertEquals("call_1", late[0].id)
        assertEquals("draws", late[0].name)
        assertEquals("{\"a\":1}", late[0].args.toString())

        val c = OpenAiWire.ToolAccumulator()
        c.feed(0, null, null, "{}")
        assertEquals(null, c.result())
    }

    @Test fun finishReasonsMapToEngineStopReasons() {
        assertEquals("tool_use", OpenAiWire.stopReason("tool_calls"))
        assertEquals("max_tokens", OpenAiWire.stopReason("length"))
        assertEquals("refusal", OpenAiWire.stopReason("content_filter"))
        assertEquals("end_turn", OpenAiWire.stopReason("stop"))
        assertEquals(null, OpenAiWire.stopReason(null))
    }

    @Test fun modelsAndErrors() {
        assertEquals(listOf("a", "b"), OpenAiWire.parseModels("""{"data":[{"id":"a"},{"id":"b"}]}"""))
        assertEquals("bad key", OpenAiWire.errorDetail("""{"error":{"message":"bad key"}}"""))
        assertEquals("nested type error", OpenAiWire.errorDetail("""{"type":"error","error":{"message":"nested type error"}}"""))
        assertEquals("flat string error", OpenAiWire.errorDetail("""{"error":"flat string error"}"""))
        assertEquals("top level message error", OpenAiWire.errorDetail("""{"message":"top level message error"}"""))
        assertEquals("detail error", OpenAiWire.errorDetail("""{"detail":"detail error"}"""))
        assertEquals("plain", OpenAiWire.errorDetail("plain"))
    }

    @Test fun onlyLatestUserMessageCarriesHiddenContextLine() {
        val history = listOf(
            msg("user", "openai", SBlock.Text("[旧上下文]", hidden = true), SBlock.Text("第一轮问题")),
            msg("assistant", "openai", SBlock.Text("第一轮回答")),
            msg("user", "openai", SBlock.Text("[新上下文]", hidden = true), SBlock.Text("第二轮问题")),
            msg("assistant", "openai", SBlock.Text("第二轮回答")),
        )
        val msgs = OpenAiWire.messages(history)
        assertEquals(4, msgs.length())

        val turn1User = msgs.getJSONObject(0)
        assertEquals("user", turn1User.getString("role"))
        assertFalse(turn1User.getString("content").contains("[旧上下文]"))
        assertTrue(turn1User.getString("content").contains("第一轮问题"))

        val turn2User = msgs.getJSONObject(2)
        assertEquals("user", turn2User.getString("role"))
        assertTrue(turn2User.getString("content").contains("[新上下文]"))
        assertTrue(turn2User.getString("content").contains("第二轮问题"))
    }

    @Test fun openAiAndAnthropicShareIdenticalToolRecoverySemantics() {
        val body1 = "回测明细A-" + "1".repeat(800)
        val body2 = "量化明细B-" + "2".repeat(800)
        val legacy = "旧版结果C-" + "3".repeat(800)
        val history = listOf(
            msg("user", "openai", SBlock.Text("第一轮")),
            msg("assistant", "openai", SBlock.ToolUse("t1", "backtest", "{}"), SBlock.ToolUse("t0", "draws", "{}")),
            msg(
                "user",
                "openai",
                SBlock.ToolResult("t1", body1, outputId = 55L),
                SBlock.ToolResult("t0", legacy, outputId = null),
            ),
            msg("assistant", "openai", SBlock.Text("第一轮结论")),
            msg("user", "openai", SBlock.Text("第二轮")).copy(turnId = 2L),
            msg("assistant", "openai", SBlock.ToolUse("t2", "quant", "{}")).copy(turnId = 2L),
            msg("user", "openai", SBlock.ToolResult("t2", body2, outputId = 56L)).copy(turnId = 2L),
        )
        val compacted = HistoryCompactor.compact(history)
        val openAiMsgs = OpenAiWire.messages(compacted)
        val anthropicMsgs = Blocks.toParams(compacted, "anthropic")

        val openAiToolContents = buildList {
            for (i in 0 until openAiMsgs.length()) {
                val m = openAiMsgs.getJSONObject(i)
                if (m.getString("role") == "tool") add(m.getString("tool_call_id") to m.getString("content"))
            }
        }.toMap()
        val anthropicToolContents = anthropicMsgs.flatMap { mp ->
            if (!mp.isUser()) emptyList()
            else mp.asUser().content().asContentBlockParams()
                .filter { it.isToolResult() }
                .map { val tr = it.asToolResult(); tr.toolUseId() to tr.content().get().asString() }
        }.toMap()

        assertEquals(anthropicToolContents, openAiToolContents)
        assertTrue(openAiToolContents.getValue("t1").contains("outputId=55"))
        assertEquals(legacy, openAiToolContents.getValue("t0"))
        assertEquals(body2, openAiToolContents.getValue("t2"))
    }

    @Test fun pingRequiresConfiguredModelInsteadOfRetiredFallback() {
        val p = VendorPresets.byId("openai")!!
        val emptyModelsCfg = VendorConfig(p, p.baseUrl, p.auth, p.thinking, emptyList(), p.maxOutput, true, Protocol.OPENAI)
        assertThrows(IllegalArgumentException::class.java) {
            OpenAiWire.ping(okhttp3.OkHttpClient(), emptyModelsCfg, "k")
        }
    }
}
