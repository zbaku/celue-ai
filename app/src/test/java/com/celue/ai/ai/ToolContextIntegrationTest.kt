package com.celue.ai.ai

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.celue.ai.context.ContextManager
import com.celue.ai.context.TokenBudget
import com.celue.ai.data.AppDatabase
import com.celue.ai.data.AuthStyle
import com.celue.ai.data.DrawEntity
import com.celue.ai.data.DrawRepository
import com.celue.ai.data.MemorySyncMarks
import com.celue.ai.data.MessageEntity
import com.celue.ai.data.PredictionStore
import com.celue.ai.data.Protocol
import com.celue.ai.data.ReviewStore
import com.celue.ai.data.RoomConversationSource
import com.celue.ai.data.RoomToolOutputStore
import com.celue.ai.data.SessionEntity
import com.celue.ai.data.SqliteFtsMemoryStore
import com.celue.ai.data.StrategyStore
import com.celue.ai.data.ThinkingLevel
import com.celue.ai.data.ThinkingStyle
import com.celue.ai.data.ToolOutputRecord
import com.celue.ai.data.ToolOutputStore
import com.celue.ai.data.VendorConfig
import com.celue.ai.data.VendorPresets
import com.celue.ai.data.WorkflowStore
import com.celue.ai.i18n.Lang
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.TestData
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * P0-1 工具上下文完整性与持久化集成测试（完全隔离的内存 Room 库 + 本地回环 SSE 服务，不触碰真实设备库）：
 * - 验证同一回合连续 3、5、10 次工具调用在第 5 次、第 10 次及结束请求中保留全部早期结果；
 * - 验证历史回合压缩与 `read_tool_output` 跨回合完整取回（OpenAI 与 Anthropic 双路径）；
 * - 验证相同内容工具输出拥有独立 `outputId` 且不会错配；
 * - 验证旧版无 `outputId` 历史消息兼容、最大工具轮次限制与读取异常保护。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ToolContextIntegrationTest {

    private lateinit var db: AppDatabase
    private lateinit var contextManager: ContextManager
    private lateinit var tools: AiTools
    private lateinit var http: OkHttpClient
    private lateinit var rules: NumberRules
    private val servers = mutableListOf<LoopbackSseServer>()

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        rules = NumberRules(
            app.assets.open("number_rules.json").bufferedReader().readText(),
            app.assets.open("wuxing.json").bufferedReader().readText(),
        )
        http = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        val workflowStore = WorkflowStore(db)
        val draws = DrawRepository(db, http, rules, MemorySyncMarks(), workflow = workflowStore)
        contextManager = ContextManager(
            memory = SqliteFtsMemoryStore(db),
            outputs = RoomToolOutputStore(db.toolOutputs()),
            conversations = RoomConversationSource(db),
            budget = TokenBudget(),
            toolOutputMaxChars = Int.MAX_VALUE,
            memoryTopK = 5,
        )
        tools = AiTools(
            draws = draws,
            rules = rules,
            db = db,
            strategies = StrategyStore(db),
            predictions = PredictionStore(db),
            reviews = ReviewStore(db),
            context = contextManager,
            config = null,
            workflow = workflowStore,
        )
        // 写入 120 期测试开奖数据到内存数据库，既保持原有 12..25 期用例稳定，又支持 100 期 >3000 字超长输出分片测试
        runBlocking {
            val entities = TestData.csv("xinao", Lottery.XINAO).takeLast(120).map { d ->
                DrawEntity(
                    lottery = Lottery.XINAO.code,
                    expect = d.expect,
                    openTime = d.openTime,
                    codes = d.numbers.joinToString(",") { it.toString().padStart(2, '0') },
                    zodiacs = d.zodiacs.joinToString(","),
                    waves = d.numbers.joinToString(",") { rules.wave(it) },
                )
            }
            db.draws().upsertAll(entities)
        }
    }

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
        servers.clear()
        db.close()
    }

    private suspend fun newSession(): Long =
        db.sessions().insert(SessionEntity(title = "P0-1 集成测试", createdAt = 1L, updatedAt = 1L))

    private fun openAiConfig(port: Int): RunConfig {
        val preset = VendorPresets.byId("openai")!!
        return RunConfig(
            vendor = VendorConfig(
                preset = preset,
                baseUrl = "http://127.0.0.1:$port",
                auth = AuthStyle.BEARER,
                thinking = ThinkingStyle.NONE,
                models = listOf("gpt-5.1"),
                maxOutput = 4096,
                hasKey = true,
                protocol = Protocol.OPENAI,
            ),
            apiKey = "test-key",
            model = "gpt-5.1",
            level = ThinkingLevel.STANDARD,
            fallback = false,
        )
    }

    private fun anthropicConfig(port: Int): RunConfig {
        val preset = VendorPresets.byId("anthropic")!!
        return RunConfig(
            vendor = VendorConfig(
                preset = preset,
                baseUrl = "http://127.0.0.1:$port",
                auth = AuthStyle.X_API_KEY,
                thinking = ThinkingStyle.NONE,
                models = listOf("claude-sonnet-4-6"),
                maxOutput = 4096,
                hasKey = true,
                protocol = Protocol.ANTHROPIC,
            ),
            apiKey = "test-key",
            model = "claude-sonnet-4-6",
            level = ThinkingLevel.STANDARD,
            fallback = false,
        )
    }

    private fun openAiToolCallSse(id: String, name: String, argsJson: String): String {
        val c1 = JSONObject().put(
            "choices",
            JSONArray().put(
                JSONObject().put("index", 0).put(
                    "delta",
                    JSONObject().put(
                        "tool_calls",
                        JSONArray().put(
                            JSONObject()
                                .put("index", 0)
                                .put("id", id)
                                .put("type", "function")
                                .put("function", JSONObject().put("name", name).put("arguments", argsJson)),
                        ),
                    ),
                ),
            ),
        )
        val c2 = JSONObject()
            .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", "tool_calls")))
            .put("usage", JSONObject().put("prompt_tokens", 10).put("completion_tokens", 5))
        return "data: $c1\n\ndata: $c2\n\ndata: [DONE]\n\n"
    }

    private fun openAiTextSse(text: String): String {
        val c1 = JSONObject().put(
            "choices",
            JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject().put("content", text))),
        )
        val c2 = JSONObject()
            .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", "stop")))
            .put("usage", JSONObject().put("prompt_tokens", 10).put("completion_tokens", 5))
        return "data: $c1\n\ndata: $c2\n\ndata: [DONE]\n\n"
    }

    private fun anthropicToolCallSse(id: String, name: String, argsJson: String): String {
        val msgStart = JSONObject().put(
            "type",
            "message_start",
        ).put(
            "message",
            JSONObject()
                .put("id", "msg_$id")
                .put("type", "message")
                .put("role", "assistant")
                .put("content", JSONArray())
                .put("model", "claude-sonnet-4-6")
                .put("stop_reason", JSONObject.NULL)
                .put("stop_sequence", JSONObject.NULL)
                .put("usage", JSONObject().put("input_tokens", 10).put("output_tokens", 1)),
        )
        val blockStart = JSONObject()
            .put("type", "content_block_start")
            .put("index", 0)
            .put(
                "content_block",
                JSONObject().put("type", "tool_use").put("id", id).put("name", name).put("input", JSONObject()),
            )
        val blockDelta = JSONObject()
            .put("type", "content_block_delta")
            .put("index", 0)
            .put("delta", JSONObject().put("type", "input_json_delta").put("partial_json", argsJson))
        val blockStop = JSONObject().put("type", "content_block_stop").put("index", 0)
        val msgDelta = JSONObject()
            .put("type", "message_delta")
            .put("delta", JSONObject().put("stop_reason", "tool_use").put("stop_sequence", JSONObject.NULL))
            .put("usage", JSONObject().put("output_tokens", 12))
        val msgStop = JSONObject().put("type", "message_stop")
        return buildString {
            append("event: message_start\ndata: ").append(msgStart).append("\n\n")
            append("event: content_block_start\ndata: ").append(blockStart).append("\n\n")
            append("event: content_block_delta\ndata: ").append(blockDelta).append("\n\n")
            append("event: content_block_stop\ndata: ").append(blockStop).append("\n\n")
            append("event: message_delta\ndata: ").append(msgDelta).append("\n\n")
            append("event: message_stop\ndata: ").append(msgStop).append("\n\n")
        }
    }

    private fun anthropicTextSse(text: String): String {
        val msgStart = JSONObject().put("type", "message_start").put(
            "message",
            JSONObject()
                .put("id", "msg_end")
                .put("type", "message")
                .put("role", "assistant")
                .put("content", JSONArray())
                .put("model", "claude-sonnet-4-6")
                .put("stop_reason", JSONObject.NULL)
                .put("stop_sequence", JSONObject.NULL)
                .put("usage", JSONObject().put("input_tokens", 10).put("output_tokens", 1)),
        )
        val blockStart = JSONObject()
            .put("type", "content_block_start")
            .put("index", 0)
            .put("content_block", JSONObject().put("type", "text").put("text", ""))
        val blockDelta = JSONObject()
            .put("type", "content_block_delta")
            .put("index", 0)
            .put("delta", JSONObject().put("type", "text_delta").put("text", text))
        val blockStop = JSONObject().put("type", "content_block_stop").put("index", 0)
        val msgDelta = JSONObject()
            .put("type", "message_delta")
            .put("delta", JSONObject().put("stop_reason", "end_turn").put("stop_sequence", JSONObject.NULL))
            .put("usage", JSONObject().put("output_tokens", 8))
        val msgStop = JSONObject().put("type", "message_stop")
        return buildString {
            append("event: message_start\ndata: ").append(msgStart).append("\n\n")
            append("event: content_block_start\ndata: ").append(blockStart).append("\n\n")
            append("event: content_block_delta\ndata: ").append(blockDelta).append("\n\n")
            append("event: content_block_stop\ndata: ").append(blockStop).append("\n\n")
            append("event: message_delta\ndata: ").append(msgDelta).append("\n\n")
            append("event: message_stop\ndata: ").append(msgStop).append("\n\n")
        }
    }

    private fun extractOpenAiToolResults(req: JSONObject): Map<String, String> {
        val msgs = req.getJSONArray("messages")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until msgs.length()) {
            val m = msgs.getJSONObject(i)
            if (m.optString("role") == "tool") {
                out[m.getString("tool_call_id")] = m.getString("content")
            }
        }
        return out
    }

    private fun extractAnthropicToolResults(req: JSONObject): Map<String, String> {
        val msgs = req.getJSONArray("messages")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until msgs.length()) {
            val m = msgs.getJSONObject(i)
            if (m.optString("role") != "user") continue
            val content = m.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val b = content.getJSONObject(j)
                if (b.optString("type") == "tool_result") {
                    val c = b.opt("content")
                    val text = when (c) {
                        is String -> c
                        is JSONArray -> (0 until c.length()).joinToString("\n") { c.getJSONObject(it).optString("text") }
                        else -> c?.toString().orEmpty()
                    }
                    out[b.getString("tool_use_id")] = text
                }
            }
        }
        return out
    }

    @Test
    fun openAi_tenConsecutiveToolCalls_preservesAllOutputsAtRound5AndRound10() = runBlocking {
        val server = LoopbackSseServer { round, _ ->
            if (round <= 10) {
                val count = 11 + round // 12..21 期，每次输出 > 400 字符且各不相同
                openAiToolCallSse("oa_call_$round", "draws", """{"lottery":"xinao","count":$count}""")
            } else {
                openAiTextSse("全部 10 次工具结果完整收到。")
            }
        }.also { servers += it }

        val engine = ChatEngine(db, tools, http, contextManager)
        val sid = newSession()
        val turn = UiTurn(1L, "连续执行 10 次工具查询", 1L)
        engine.runTurn(sid, turn, turn.userText, openAiConfig(server.port))

        assertEquals(TurnStatus.DONE, turn.status)
        assertEquals(11, server.capturedRequests.size)

        // 检查数据库落库的 10 条 SBlock.ToolResult 都有真实 outputId 且全文未丢
        val savedResults = db.messages().forSession(sid)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
        assertEquals(10, savedResults.size)
        savedResults.forEach { tr ->
            assertTrue("工具输出应 > 400 字以覆盖压缩阈值", tr.content.length > 400)
            assertNotNull("大型输出必须持久化获得 outputId", tr.outputId)
            assertEquals(tr.content, db.toolOutputs().get(tr.outputId!!)?.text)
        }

        // 检查第 4 次请求（含前 3 次连续工具结果）、第 5 次、第 6 次（含前 5 次工具结果）及第 10 次真实模型请求
        val req4Tools = extractOpenAiToolResults(server.capturedRequests[3])
        assertEquals(3, req4Tools.size)
        for (k in 1..3) {
            assertEquals(savedResults[k - 1].content, req4Tools["oa_call_$k"])
        }

        val req5Tools = extractOpenAiToolResults(server.capturedRequests[4])
        assertEquals(4, req5Tools.size)
        for (k in 1..4) {
            val id = "oa_call_$k"
            assertEquals(savedResults[k - 1].content, req5Tools[id])
            assertFalse(req5Tools.getValue(id).contains("compacted"))
        }

        val req6Tools = extractOpenAiToolResults(server.capturedRequests[5])
        assertEquals(5, req6Tools.size)
        for (k in 1..5) {
            assertEquals(savedResults[k - 1].content, req6Tools["oa_call_$k"])
        }

        // 检查第 10 次真实模型请求（index 9）包含第 1..9 次全部完整原文
        val req10Tools = extractOpenAiToolResults(server.capturedRequests[9])
        assertEquals(9, req10Tools.size)
        for (k in 1..9) {
            val id = "oa_call_$k"
            assertEquals("第 10 次请求不能丢失第 $k 次早期工具结果", savedResults[k - 1].content, req10Tools[id])
            assertFalse(req10Tools.getValue(id).contains("compacted"))
            assertFalse(req10Tools.getValue(id).contains("本地收折"))
        }

        // 第 11 次最终收尾请求包含全部 10 次完整原文
        val req11Tools = extractOpenAiToolResults(server.capturedRequests[10])
        assertEquals(10, req11Tools.size)
        for (k in 1..10) {
            assertEquals(savedResults[k - 1].content, req11Tools["oa_call_$k"])
        }
    }

    @Test
    fun anthropic_tenConsecutiveToolCalls_preservesAllOutputsAtRound5AndRound10() = runBlocking {
        val server = LoopbackSseServer { round, _ ->
            if (round <= 10) {
                val count = 11 + round
                anthropicToolCallSse("an_call_$round", "draws", """{"lottery":"xinao","count":$count}""")
            } else {
                anthropicTextSse("Anthropic 10 轮完成。")
            }
        }.also { servers += it }

        val engine = ChatEngine(db, tools, http, contextManager)
        val sid = newSession()
        val turn = UiTurn(1L, "Anthropic 连续 10 次工具查询", 1L)
        engine.runTurn(sid, turn, turn.userText, anthropicConfig(server.port))

        assertEquals(TurnStatus.DONE, turn.status)
        assertEquals(11, server.capturedRequests.size)

        val savedResults = db.messages().forSession(sid)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
        assertEquals(10, savedResults.size)

        val req5Tools = extractAnthropicToolResults(server.capturedRequests[4])
        assertEquals(4, req5Tools.size)
        for (k in 1..4) {
            assertEquals(savedResults[k - 1].content, req5Tools["an_call_$k"])
        }

        val req10Tools = extractAnthropicToolResults(server.capturedRequests[9])
        assertEquals(9, req10Tools.size)
        for (k in 1..9) {
            assertEquals("Anthropic 第 10 次请求不能丢失第 $k 次结果", savedResults[k - 1].content, req10Tools["an_call_$k"])
        }
    }

    @Test
    fun completedTurnCompactionAndReadToolOutputRecovery_openAiAndAnthropic() = runBlocking {
        val outputIdRegex = Regex("outputId=(\\d+)")

        // 1. OpenAI 路径：Turn 1 产出大结果 -> Turn 2 收到压缩占位符后调用 read_tool_output 完整恢复
        val oaServer = LoopbackSseServer { round, req ->
            when (round) {
                1 -> openAiToolCallSse("oa_t1", "draws", """{"lottery":"xinao","count":25}""")
                2 -> openAiTextSse("Turn1 完成")
                3 -> {
                    val toolMap = extractOpenAiToolResults(req)
                    val compacted = toolMap.getValue("oa_t1")
                    val oid = outputIdRegex.find(compacted)!!.groupValues[1].toLong()
                    openAiToolCallSse("oa_read", "read_tool_output", """{"id":$oid,"offset":0,"limit":5000}""")
                }
                else -> openAiTextSse("已取回 Turn1 原文")
            }
        }.also { servers += it }

        val engineOa = ChatEngine(db, tools, http, contextManager)
        val sidOa = newSession()
        val oaTurn1 = UiTurn(10L, "第一回合查询开奖", 10L)
        engineOa.runTurn(sidOa, oaTurn1, oaTurn1.userText, openAiConfig(oaServer.port))
        assertEquals(TurnStatus.DONE, oaTurn1.status)

        val oaOriginBlock = db.messages().forSession(sidOa)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
            .single()
        val oaOutputId = oaOriginBlock.outputId!!
        assertTrue(oaOriginBlock.content.length > 400)

        val oaTurn2 = UiTurn(20L, "第二回合恢复历史原文", 20L)
        engineOa.runTurn(sidOa, oaTurn2, oaTurn2.userText, openAiConfig(oaServer.port))
        assertEquals(TurnStatus.DONE, oaTurn2.status)

        val oaTurn2Req1Tools = extractOpenAiToolResults(oaServer.capturedRequests[2])
        assertTrue(oaTurn2Req1Tools.getValue("oa_t1").contains("outputId=$oaOutputId"))
        val oaTurn2Req2Tools = extractOpenAiToolResults(oaServer.capturedRequests[3])
        val oaRestoredContent = oaTurn2Req2Tools.getValue("oa_read")
        assertTrue(oaRestoredContent.contains(oaOriginBlock.content))

        // 2. Anthropic 路径：一致的压缩与 read_tool_output 恢复语义
        val anServer = LoopbackSseServer { round, req ->
            when (round) {
                1 -> anthropicToolCallSse("an_t1", "draws", """{"lottery":"xinao","count":25}""")
                2 -> anthropicTextSse("Turn1 完成")
                3 -> {
                    val toolMap = extractAnthropicToolResults(req)
                    val compacted = toolMap.getValue("an_t1")
                    val oid = outputIdRegex.find(compacted)!!.groupValues[1].toLong()
                    anthropicToolCallSse("an_read", "read_tool_output", """{"id":$oid,"offset":0,"limit":5000}""")
                }
                else -> anthropicTextSse("Anthropic 取回完成")
            }
        }.also { servers += it }

        val engineAn = ChatEngine(db, tools, http, contextManager)
        val sidAn = newSession()
        val anTurn1 = UiTurn(30L, "Anthropic 第一回合", 30L)
        engineAn.runTurn(sidAn, anTurn1, anTurn1.userText, anthropicConfig(anServer.port))
        assertEquals(TurnStatus.DONE, anTurn1.status)

        val anOriginBlock = db.messages().forSession(sidAn)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
            .single()
        val anOutputId = anOriginBlock.outputId!!

        val anTurn2 = UiTurn(40L, "Anthropic 第二回合", 40L)
        engineAn.runTurn(sidAn, anTurn2, anTurn2.userText, anthropicConfig(anServer.port))
        assertEquals(TurnStatus.DONE, anTurn2.status)

        val anTurn2Req1Tools = extractAnthropicToolResults(anServer.capturedRequests[2])
        assertTrue(anTurn2Req1Tools.getValue("an_t1").contains("outputId=$anOutputId"))
        val anTurn2Req2Tools = extractAnthropicToolResults(anServer.capturedRequests[3])
        assertTrue(anTurn2Req2Tools.getValue("an_read").contains(anOriginBlock.content))
    }

    @Test
    fun identicalOutputsGetDistinctOutputIdsAndNeverCrossLink() = runBlocking {
        val server = LoopbackSseServer { round, _ ->
            when (round) {
                1 -> openAiToolCallSse("same_1", "draws", """{"lottery":"xinao","count":20}""")
                2 -> openAiToolCallSse("same_2", "draws", """{"lottery":"xinao","count":20}""")
                3 -> openAiTextSse("Turn1 两次相同查询完成")
                else -> openAiTextSse("Turn2 完成")
            }
        }.also { servers += it }

        val engine = ChatEngine(db, tools, http, contextManager)
        val sid = newSession()
        engine.runTurn(sid, UiTurn(1L, "第一次提问", 1L), "第一次提问", openAiConfig(server.port))
        engine.runTurn(sid, UiTurn(2L, "第二次提问", 2L), "第二次提问", openAiConfig(server.port))

        val turn1Results = db.messages().forSession(sid)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
        assertEquals(2, turn1Results.size)
        assertEquals(turn1Results[0].content, turn1Results[1].content)
        val id1 = turn1Results[0].outputId!!
        val id2 = turn1Results[1].outputId!!
        assertTrue("相同内容的两次工具结果必须生成各自独立的 outputId", id1 != id2)

        val turn2ReqTools = extractOpenAiToolResults(server.capturedRequests[3])
        assertTrue(turn2ReqTools.getValue("same_1").contains("outputId=$id1"))
        assertTrue(turn2ReqTools.getValue("same_2").contains("outputId=$id2"))
        assertEquals(turn1Results[0].content, contextManager.readToolOutput(id1, 0, 10_000)!!.text)
        assertEquals(turn1Results[1].content, contextManager.readToolOutput(id2, 0, 10_000)!!.text)
    }

    @Test
    fun legacyHistoricalMessageWithoutOutputIdIsHandledAndRecoverable() = runBlocking {
        val sid = newSession()
        val legacyBody = "旧版本历史遗留的详细开奖与指标分析结果：" + "K".repeat(700)
        // 故意写入不含 outputId 字段的旧版 JSON
        val legacyToolResultJson = """[{"type":"tool_result","toolUseId":"legacy_call","content":"$legacyBody","isError":false}]"""
        db.messages().insert(
            MessageEntity(
                sessionId = sid, turnId = 1L, role = "user",
                blocksJson = Blocks.encode(listOf(SBlock.Text("旧提问"))),
                vendorId = "openai", model = "gpt-5.1", createdAt = 1L,
            ),
        )
        db.messages().insert(
            MessageEntity(
                sessionId = sid, turnId = 1L, role = "assistant",
                blocksJson = Blocks.encode(listOf(SBlock.ToolUse("legacy_call", "draws", """{"lottery":"xinao"}"""))),
                vendorId = "openai", model = "gpt-5.1", createdAt = 2L,
            ),
        )
        db.messages().insert(
            MessageEntity(
                sessionId = sid, turnId = 1L, role = "user",
                blocksJson = legacyToolResultJson,
                vendorId = "openai", model = "gpt-5.1", createdAt = 3L,
            ),
        )
        db.messages().insert(
            MessageEntity(
                sessionId = sid, turnId = 1L, role = "assistant",
                blocksJson = Blocks.encode(listOf(SBlock.Text("旧回答"))),
                vendorId = "openai", model = "gpt-5.1", createdAt = 4L,
            ),
        )

        val oidRegex = Regex("outputId=(\\d+)")
        val server = LoopbackSseServer { round, req ->
            if (round == 1) {
                val toolsMap = extractOpenAiToolResults(req)
                val oid = oidRegex.find(toolsMap.getValue("legacy_call"))!!.groupValues[1].toLong()
                openAiToolCallSse("read_legacy", "read_tool_output", """{"id":$oid,"offset":0,"limit":5000}""")
            } else {
                openAiTextSse("旧历史恢复完成")
            }
        }.also { servers += it }

        val engine = ChatEngine(db, tools, http, contextManager)
        val turn2 = UiTurn(2L, "读取旧历史", 5L)
        engine.runTurn(sid, turn2, turn2.userText, openAiConfig(server.port))

        assertEquals(TurnStatus.DONE, turn2.status)
        val req1Tools = extractOpenAiToolResults(server.capturedRequests[0])
        val compactedLegacy = req1Tools.getValue("legacy_call")
        assertTrue(compactedLegacy.contains("outputId="))
        val req2Tools = extractOpenAiToolResults(server.capturedRequests[1])
        assertTrue(req2Tools.getValue("read_legacy").contains(legacyBody))
    }

    @Test
    fun maxToolRoundsLimitStopsLoopWithErrorAndPreservesExecutedResults() = runBlocking {
        val server = LoopbackSseServer { round, _ ->
            openAiToolCallSse("loop_$round", "draws", """{"lottery":"xinao","count":15}""")
        }.also { servers += it }

        val limitedEngine = ChatEngine(db, tools, http, contextManager, maxToolRounds = 3)
        val sid = newSession()
        val turn = UiTurn(1L, "触发死循环测试", 1L)
        limitedEngine.runTurn(sid, turn, turn.userText, openAiConfig(server.port))

        assertEquals(TurnStatus.ERROR, turn.status)
        assertEquals(3, server.capturedRequests.size)

        val notices = turn.blocks.filterIsInstance<UiNotice>()
        assertTrue(notices.any { it.kind == NoticeKind.ERROR && it.text.contains("3") })

        // 3 轮已经执行的工具结果全部保留在数据库与 UI 块中，绝不静默丢失
        val dbToolResults = db.messages().forSession(sid)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
        assertEquals(3, dbToolResults.size)
        assertEquals(3, turn.blocks.filterIsInstance<UiTool>().count { it.status == ToolStatus.DONE })
    }

    @Test
    fun defaultEngineCompletesMoreThan30ToolRoundsWithoutArtificialCap() = runBlocking {
        val server = LoopbackSseServer { round, _ ->
            if (round <= 32) {
                openAiToolCallSse("loop_$round", "draws", """{"lottery":"xinao","count":15}""")
            } else {
                openAiTextSse("32 轮工具调用后正常收尾")
            }
        }.also { servers += it }

        val unlimitedEngine = ChatEngine(db, tools, http, contextManager)
        val sid = newSession()
        val turn = UiTurn(1L, "多步推演超过30轮", 1L)
        unlimitedEngine.runTurn(sid, turn, turn.userText, openAiConfig(server.port))

        assertEquals(TurnStatus.DONE, turn.status)
        assertEquals(33, server.capturedRequests.size)
        assertEquals(32, turn.blocks.filterIsInstance<UiTool>().count { it.status == ToolStatus.DONE })
        assertTrue(turn.blocks.filterIsInstance<UiNotice>().isEmpty())
    }

    @Test
    fun readToolOutputExceptionsReturnClearErrors() = runBlocking {
        val ctx = TurnContext(1L, "openai", "gpt-5.1", mapOf(Lottery.XINAO to "2026314"), Lang.ZH)
        val parser = com.fasterxml.jackson.databind.ObjectMapper()

        // 1. 不存在的 outputId
        val missing = tools.execute("read_tool_output", parser.readTree("""{"id":99999,"offset":0}"""), ctx)
        assertTrue(missing.isError)

        // 2. 偏移量越界（返回空正文但明确提示总长度且不崩溃）
        val savedId = contextManager.persistOutput(1L, "draws", "abcdef")!!
        val outOfBounds = tools.execute("read_tool_output", parser.readTree("""{"id":$savedId,"offset":999}"""), ctx)
        assertFalse(outOfBounds.isError)
        assertTrue(outOfBounds.content.contains("6–6"))

        // 3. 底层读取抛异常时不崩溃，返回工具错误
        val brokenCm = ContextManager(
            SqliteFtsMemoryStore(db),
            object : ToolOutputStore {
                override suspend fun save(sessionId: Long?, toolName: String, text: String): Long = 1L
                override suspend fun get(id: Long): ToolOutputRecord? = throw RuntimeException("disk io broken")
            },
        )
        val brokenTools = AiTools(
            draws = DrawRepository(db, http, rules, MemorySyncMarks(), workflow = WorkflowStore(db)),
            rules = rules,
            db = db,
            strategies = StrategyStore(db),
            predictions = PredictionStore(db),
            reviews = ReviewStore(db),
            context = brokenCm,
            config = null,
            workflow = WorkflowStore(db),
        )
        val readFailed = brokenTools.execute("read_tool_output", parser.readTree("""{"id":1,"offset":0}"""), ctx)
        assertTrue(readFailed.isError)
        assertTrue(readFailed.content.contains("disk io broken"))
    }

    @Test
    fun retryAcrossTurnId_withNullUserText_preservesPreviousToolsInChatEngine() = runBlocking {
        val retryServer = LoopbackSseServer(
            responder = { round, _ ->
                when (round) {
                    1 -> openAiToolCallSse("turn0_c1", "draws", """{"lottery":"xinao","count":15}""")
                    2 -> openAiTextSse("第 0 回合结束")
                    3 -> openAiToolCallSse("turn1_c1", "draws", """{"lottery":"xinao","count":16}""")
                    5 -> openAiToolCallSse("retry_c1", "draws", """{"lottery":"xinao","count":17}""")
                    else -> openAiTextSse("retry 完成")
                }
            },
            httpStatusForRound = { round -> if (round == 4) 500 else 200 },
        ).also { servers += it }

        val engine = ChatEngine(db, tools, http, contextManager)
        val sid = newSession()

        // Turn 0 正常结束
        val turn0 = UiTurn(1L, "第零回合", 1L)
        engine.runTurn(sid, turn0, turn0.userText, openAiConfig(retryServer.port))
        assertEquals(TurnStatus.DONE, turn0.status)

        // Turn 1 执行工具后在第 4 次请求遇 HTTP 500 中断
        val turn1 = UiTurn(2L, "第一回合待重试", 2L)
        engine.runTurn(sid, turn1, turn1.userText, openAiConfig(retryServer.port))
        assertEquals(TurnStatus.ERROR, turn1.status)

        // Retry 续接：新 turnId = 3L，userText = null
        val retryTurn = UiTurn(3L, "", 3L)
        engine.runTurn(sid, retryTurn, null, openAiConfig(retryServer.port))
        assertEquals(TurnStatus.DONE, retryTurn.status)

        val savedResults = db.messages().forSession(sid)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
            .associateBy { it.toolUseId }

        val reqRetry1 = extractOpenAiToolResults(retryServer.capturedRequests[4])
        assertTrue(reqRetry1.getValue("turn0_c1").contains("outputId="))
        assertEquals(savedResults.getValue("turn1_c1").content, reqRetry1.getValue("turn1_c1"))

        val reqRetry2 = extractOpenAiToolResults(retryServer.capturedRequests[5])
        assertTrue(reqRetry2.getValue("turn0_c1").contains("outputId="))
        assertEquals(savedResults.getValue("turn1_c1").content, reqRetry2.getValue("turn1_c1"))
        assertEquals(savedResults.getValue("retry_c1").content, reqRetry2.getValue("retry_c1"))
    }

    @Test
    fun productionLimit3000_persistsClampsAndMultiPageReadRestoresExactOriginal() = runBlocking {
        val prodCm = ContextManager(
            memory = SqliteFtsMemoryStore(db),
            outputs = RoomToolOutputStore(db.toolOutputs()),
            conversations = RoomConversationSource(db),
            budget = TokenBudget(),
            toolOutputMaxChars = 3_000,
            memoryTopK = 5,
        )
        val workflowStore = WorkflowStore(db)
        val prodTools = AiTools(
            draws = DrawRepository(db, http, rules, MemorySyncMarks(), workflow = workflowStore),
            rules = rules,
            db = db,
            strategies = StrategyStore(db),
            predictions = PredictionStore(db),
            reviews = ReviewStore(db),
            context = prodCm,
            config = null,
            workflow = workflowStore,
        )
        val offsetRegex = Regex("offset=(\\d+)")
        val oidRegex = Regex("outputId=(\\d+)")
        val collectedPages = StringBuilder()

        val server = LoopbackSseServer { round, req ->
            when (round) {
                1 -> openAiToolCallSse("big_1", "draws", """{"lottery":"xinao","count":100}""")
                2 -> {
                    val reqTools = extractOpenAiToolResults(req)
                    val clampedText = reqTools.getValue("big_1")
                    val oid = oidRegex.find(clampedText)!!.groupValues[1].toLong()
                    openAiToolCallSse("page_1", "read_tool_output", """{"id":$oid,"offset":0,"limit":2000}""")
                }
                else -> {
                    val reqTools = extractOpenAiToolResults(req)
                    val lastCallId = "page_${round - 2}"
                    val pageContent = reqTools.getValue(lastCallId)
                    val lines = pageContent.lines()
                    val bodyPart = if (lines.lastOrNull()?.contains("offset=") == true) {
                        lines.drop(1).dropLast(1).joinToString("\n")
                    } else {
                        lines.drop(1).joinToString("\n")
                    }
                    collectedPages.append(bodyPart)
                    val nextOffset = offsetRegex.find(lines.lastOrNull().orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                    if (nextOffset != null) {
                        val oid = oidRegex.find(reqTools.getValue("big_1"))!!.groupValues[1].toLong()
                        openAiToolCallSse("page_${round - 1}", "read_tool_output", """{"id":$oid,"offset":$nextOffset,"limit":2000}""")
                    } else {
                        openAiTextSse("多页拼接完成")
                    }
                }
            }
        }.also { servers += it }

        val engine = ChatEngine(db, prodTools, http, prodCm)
        val sid = newSession()
        val turn = UiTurn(100L, "生产 3000 限制超长输出多页恢复", 100L)
        engine.runTurn(sid, turn, turn.userText, openAiConfig(server.port))

        assertEquals(TurnStatus.DONE, turn.status)
        val bigBlock = db.messages().forSession(sid)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
            .first { it.toolUseId == "big_1" }

        assertNotNull(bigBlock.outputId)
        val storedRaw = db.toolOutputs().get(bigBlock.outputId!!)!!.text
        assertTrue("100 期输出应远超 3000 字符以触发截断与多页分页", storedRaw.length > 4_000)
        assertTrue("落库消息块应被截断至 < 3000 且带 outputId", bigBlock.content.length < 3_000 && bigBlock.content.contains("outputId=${bigBlock.outputId}"))
        assertTrue("应经过至少 2 次 read_tool_output 分页取回", server.capturedRequests.size >= 4)
        assertEquals("多次 read_tool_output 拼接结果必须与原始持久化文本 100% 一致", storedRaw, collectedPages.toString())
    }

    @Test
    fun chatEnginePersistenceFailure_neverTruncatesOrLosesOriginalText() = runBlocking {
        val failingStore = object : ToolOutputStore {
            override suspend fun save(sessionId: Long?, toolName: String, text: String): Long =
                throw RuntimeException("simulated save failure")
            override suspend fun get(id: Long): ToolOutputRecord? = null
        }
        val failingCm = ContextManager(
            memory = SqliteFtsMemoryStore(db),
            outputs = failingStore,
            conversations = RoomConversationSource(db),
            budget = TokenBudget(),
            toolOutputMaxChars = 3_000,
            memoryTopK = 5,
        )
        val workflowStore = WorkflowStore(db)
        val failingTools = AiTools(
            draws = DrawRepository(db, http, rules, MemorySyncMarks(), workflow = workflowStore),
            rules = rules,
            db = db,
            strategies = StrategyStore(db),
            predictions = PredictionStore(db),
            reviews = ReviewStore(db),
            context = failingCm,
            config = null,
            workflow = workflowStore,
        )
        val server = LoopbackSseServer { round, _ ->
            when (round) {
                1 -> openAiToolCallSse("fail_save_1", "draws", """{"lottery":"xinao","count":100}""")
                2 -> openAiTextSse("Turn1 写库失败但原文保留")
                else -> openAiTextSse("Turn2 继续保留原文")
            }
        }.also { servers += it }

        val engine = ChatEngine(db, failingTools, http, failingCm)
        val sid = newSession()

        val turn1 = UiTurn(1L, "第一回合", 1L)
        engine.runTurn(sid, turn1, turn1.userText, openAiConfig(server.port))
        assertEquals(TurnStatus.DONE, turn1.status)

        val savedBlock = db.messages().forSession(sid)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolResult>()
            .single()
        assertEquals(null, savedBlock.outputId)
        assertTrue("持久化失败时即使用 3000 限制也不能截断原文", savedBlock.content.length > 4_000)
        assertFalse(savedBlock.content.contains("outputId="))

        // Turn 2：HistoryCompactor 的 resolver 再次遭遇 save() 失败，依然必须保留全文，不得产生不可恢复占位符
        val turn2 = UiTurn(2L, "第二回合", 2L)
        engine.runTurn(sid, turn2, turn2.userText, openAiConfig(server.port))
        assertEquals(TurnStatus.DONE, turn2.status)

        val turn2ReqTools = extractOpenAiToolResults(server.capturedRequests[2])
        assertEquals(savedBlock.content, turn2ReqTools.getValue("fail_save_1"))
        assertFalse(turn2ReqTools.getValue("fail_save_1").contains("[tools output compacted"))
    }

    /** 最小本地 HTTP/1.1 + SSE 回环服务器，捕获每轮请求 JSON 原文用于精确断言。 */
    private class LoopbackSseServer(
        private val httpStatusForRound: (round: Int) -> Int = { 200 },
        private val responder: (round: Int, requestJson: JSONObject) -> String,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port: Int = socket.localPort
        val capturedRequests = CopyOnWriteArrayList<JSONObject>()
        @Volatile private var closed = false
        private val worker = Thread {
            var round = 0
            while (!closed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                try {
                    client.soTimeout = 10_000
                    val bodyText = readHttpRequestBody(BufferedInputStream(client.getInputStream()))
                    val reqJson = JSONObject(bodyText)
                    capturedRequests += reqJson
                    round++
                    val status = httpStatusForRound(round)
                    val out = client.getOutputStream()
                    if (status != 200) {
                        val errBody = """{"error":{"message":"simulated http $status"}}"""
                        val header = "HTTP/1.1 $status Error\r\n" +
                            "Content-Type: application/json; charset=utf-8\r\n" +
                            "Content-Length: ${errBody.toByteArray(StandardCharsets.UTF_8).size}\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(header.toByteArray(StandardCharsets.UTF_8))
                        out.write(errBody.toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                    } else {
                        val sse = responder(round, reqJson)
                        val header = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/event-stream; charset=utf-8\r\n" +
                            "Cache-Control: no-cache\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(header.toByteArray(StandardCharsets.UTF_8))
                        out.write(sse.toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                    }
                } catch (_: Throwable) {
                    // socket closed
                } finally {
                    runCatching { client.close() }
                }
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            closed = true
            runCatching { socket.close() }
            worker.join(1000)
        }

        private fun readHttpRequestBody(input: BufferedInputStream): String {
            val headerBytes = ByteArrayOutputStream()
            var state = 0
            while (true) {
                val b = input.read()
                if (b < 0) break
                headerBytes.write(b)
                state = when (state) {
                    0 -> if (b == '\r'.code) 1 else 0
                    1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                    2 -> if (b == '\r'.code) 3 else 0
                    3 -> if (b == '\n'.code) 4 else if (b == '\r'.code) 1 else 0
                    else -> 0
                }
                if (state == 4) break
            }
            val headers = headerBytes.toString(StandardCharsets.UTF_8)
                .split("\r\n")
                .drop(1)
                .filter { ':' in it }
                .associate { line ->
                    val idx = line.indexOf(':')
                    line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim()
                }
            val te = headers["transfer-encoding"]?.lowercase().orEmpty()
            return if ("chunked" in te) {
                val out = ByteArrayOutputStream()
                while (true) {
                    val sizeLine = readLineCrlf(input).substringBefore(';').trim()
                    val size = sizeLine.toIntOrNull(16) ?: 0
                    if (size <= 0) {
                        readLineCrlf(input)
                        break
                    }
                    val buf = input.readNBytes(size)
                    out.write(buf)
                    readLineCrlf(input)
                }
                out.toString(StandardCharsets.UTF_8)
            } else {
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len <= 0) "" else String(input.readNBytes(len), StandardCharsets.UTF_8)
            }
        }

        private fun readLineCrlf(input: BufferedInputStream): String {
            val line = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code) line.write(b)
            }
            return line.toString(StandardCharsets.UTF_8)
        }
    }
}
