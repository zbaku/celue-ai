package com.celue.ai.context

import android.app.Application
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.celue.ai.ai.AiTools
import com.celue.ai.ai.ChatEngine
import com.celue.ai.ai.RunConfig
import com.celue.ai.ai.UiTurn
import com.celue.ai.data.AppDatabase
import com.celue.ai.data.AuthStyle
import com.celue.ai.data.CREATE_MEMORY_FTS
import com.celue.ai.data.DrawEntity
import com.celue.ai.data.DrawRepository
import com.celue.ai.data.JdbcConnection
import com.celue.ai.data.MemorySyncMarks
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
import com.celue.ai.data.VendorConfig
import com.celue.ai.data.VendorPresets
import com.celue.ai.data.WorkflowStore
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LayeredMemoryTest {

    private lateinit var app: Application
    private lateinit var dbWithFts: AppDatabase
    private lateinit var dbNoFts: AppDatabase
    private lateinit var storeWithFts: SqliteFtsMemoryStore
    private lateinit var storeNoFts: SqliteFtsMemoryStore

    private class FakeConversations(
        var msgs: List<SummaryMessage>,
        var state: StateInput? = null,
    ) : ConversationSource {
        override suspend fun messages(sessionId: Long): List<SummaryMessage> = msgs
        override suspend fun state(sessionId: Long): StateInput? = state
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        dbWithFts = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(object : RoomDatabase.Callback() {
                override fun onCreate(connection: SQLiteConnection) {
                    runCatching { connection.execSQL(CREATE_MEMORY_FTS) }
                }
            })
            .build()
        dbNoFts = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storeWithFts = SqliteFtsMemoryStore(dbWithFts)
        storeNoFts = SqliteFtsMemoryStore(dbNoFts)
    }

    @After
    fun tearDown() {
        dbWithFts.close()
        dbNoFts.close()
    }

    private fun turnsRange(fromTurn: Int, toTurn: Int): List<SummaryMessage> =
        (fromTurn..toTurn).flatMap { t ->
            val uId = (t * 2 - 1).toLong()
            val aId = (t * 2).toLong()
            listOf(
                SummaryMessage(uId, "user", "第${t}轮询问新澳特码走势", uId),
                SummaryMessage(aId, "assistant", "第${t}轮分析红波单数表现", aId),
            )
        }

    @Test
    fun working_summary_writes_l1_and_session_episodic_tags() = runBlocking {
        val conv = FakeConversations(
            msgs = turnsRange(1, 5),
            state = StateInput("xinao", "2026315", 12L, 3, 8, "第2026315期未复盘"),
        )
        val cm = ContextManager(storeWithFts, RoomToolOutputStore(dbWithFts.toolOutputs()), conv)

        val first = cm.summarizeIfNeeded(7L)
        assertNotNull(first)
        assertEquals(10L, first!!.coveredToMessageId)

        val rowsAfterFirst = dbWithFts.memory().all()
        val workingRows1 = rowsAfterFirst.filter { MemoryLayer.WORKING.tag in it.tags.split(",") }
        val sessionEpisodic1 = rowsAfterFirst.filter {
            MemoryLayer.EPISODIC.tag in it.tags.split(",") && "event:session" in it.tags.split(",")
        }
        assertEquals(1, workingRows1.size)
        assertEquals(1, sessionEpisodic1.size)
        val wTags1 = workingRows1.single().tags.split(",")
        assertTrue("session:7" in wTags1 && "summary" in wTags1 && "to:10" in wTags1 && "rounds:5" in wTags1)

        val eTags1 = sessionEpisodic1.single().tags.split(",")
        assertTrue("session:7" in eTags1 && "xinao" in eTags1 && "dedup:session:7" in eTags1)
        assertFalse("summary" in eTags1)
        assertTrue(cm.latestSummaryText(7L)!!.contains("[STATE]"))

        // 同一会话再跑 5 轮并再次触发摘要：L1 与 L2 session 均按会话去重，不产生重复条
        conv.msgs = turnsRange(1, 10)
        val second = cm.summarizeIfNeeded(7L)
        assertNotNull(second)
        assertEquals(20L, second!!.coveredToMessageId)

        val rowsAfterSecond = dbWithFts.memory().all()
        val workingRows2 = rowsAfterSecond.filter { MemoryLayer.WORKING.tag in it.tags.split(",") }
        val sessionEpisodic2 = rowsAfterSecond.filter {
            MemoryLayer.EPISODIC.tag in it.tags.split(",") && "event:session" in it.tags.split(",")
        }
        assertEquals("同一会话多次摘要不应堆积旧 L1 工作记忆", 1, workingRows2.size)
        assertEquals("同一会话多次摘要不应产生重复 L2 event:session", 1, sessionEpisodic2.size)
        assertTrue("to:20" in workingRows2.single().tags.split(","))
        assertTrue(cm.latestSummaryText(7L)!!.contains("第10轮"))
        assertNull(cm.summarizeIfNeeded(7L))
    }

    @Test
    fun episodic_and_semantic_dedup_and_retirement_work() = runBlocking {
        val cm = ContextManager(storeWithFts, RoomToolOutputStore(dbWithFts.toolOutputs()))

        val reviewText1 = LayeredMemory.formatReviewEpisodic(
            lottery = "xinao",
            expect = "2026318",
            predictionId = 42L,
            kind = "loss",
            rootCause = "连肖覆盖过窄",
            detail = "只选了两组冷门生肖",
            conclusion = "后续需核对近30期7码生肖分布",
            strategyId = 5L,
            strategyVersion = 2,
        )
        val id1 = cm.recordEpisodicEvent(
            eventType = "review",
            lottery = "xinao",
            summary = reviewText1,
            extraTags = listOf("strategy:5", "version:2", "expect:2026318"),
            sessionId = 1L,
            predictionId = 42L,
            dedupKey = LayeredMemory.reviewDedupKey(42L),
        )
        assertTrue(id1 > 0L)

        // 同一 dedupKey 二次写入：替换旧条不产生重复
        val reviewText2 = LayeredMemory.formatReviewEpisodic(
            lottery = "xinao",
            expect = "2026318",
            predictionId = 42L,
            kind = "loss",
            rootCause = "特码波色判断偏差且连肖未分散",
            detail = "重新核对后确认绿波遗漏未达均衡点",
            conclusion = "重修复盘更新为观察蓝绿波交替",
            strategyId = 5L,
            strategyVersion = 2,
        )
        val id2 = cm.recordEpisodicEvent(
            eventType = "review",
            lottery = "xinao",
            summary = reviewText2,
            extraTags = listOf("strategy:5", "version:2", "expect:2026318"),
            sessionId = 2L,
            predictionId = 42L,
            dedupKey = LayeredMemory.reviewDedupKey(42L),
        )
        assertTrue(id2 != id1)

        val reviewRows = dbWithFts.memory().all().filter { "dedup:review:42" in it.tags.split(",") }
        assertEquals(1, reviewRows.size)
        assertTrue(reviewRows.single().summary.contains("重修复盘更新为观察蓝绿波交替"))
        assertFalse(reviewRows.single().summary.contains("只选了两组冷门生肖"))
        assertTrue(cm.searchMemory("只选了两组冷门生肖", limit = 5).none { it.id == id1 })

        // L3 长期经验写入、同 lessonId 更新去重、停用后同步删除
        val l1 = cm.recordSemanticLesson("xinao", "lesson", "连肖不要全押同一热门生肖", lessonId = 77L, sessionId = 1L)
        val l2 = cm.recordSemanticLesson("xinao", "lesson", "连肖必须至少覆盖三个不同生肖属性", lessonId = 77L, sessionId = 2L)
        assertTrue(l2 != l1)
        val lessonRows = storeWithFts.findByTag("lesson:77")
        assertEquals(1, lessonRows.size)
        assertTrue(lessonRows.single().summary.contains("至少覆盖三个不同生肖属性"))
        assertTrue(MemoryLayer.SEMANTIC.tag in lessonRows.single().tags)
        assertTrue("kind:lesson" in lessonRows.single().tags)

        cm.retireSemanticLesson(77L)
        assertTrue(storeWithFts.findByTag("lesson:77").isEmpty())
        assertTrue(cm.searchMemory("三个不同生肖属性", limit = 5, layer = MemoryLayer.SEMANTIC).isEmpty())
    }

    @Test
    fun search_memory_filters_by_layer_boosts_semantic_and_survives_special_chars() = runBlocking {
        val cm = ContextManager(storeWithFts, RoomToolOutputStore(dbWithFts.toolOutputs()))

        // 历史无 layer: 标签旧记忆
        val legacyId = cm.saveMemory("红波单数 遗漏均衡 旧经验备注", listOf("xinao", "历史"))
        // L1 工作记忆
        storeWithFts.addMemory(
            "红波单数 遗漏均衡 工作摘要",
            listOf(MemoryLayer.WORKING.tag, "summary", "session:99", "to:2"),
        )
        // L2 情景记忆
        val episodicId = cm.recordEpisodicEvent(
            eventType = "prediction",
            lottery = "xinao",
            summary = "红波单数 遗漏均衡 推演记录",
            dedupKey = "prediction:501",
        )
        // L3 长期经验（故意在文中加上稍微更长的前缀以验证加成足以胜过长度分差）
        val semanticId = cm.recordSemanticLesson(
            lottery = "xinao",
            kind = "lesson",
            text = "红波单数 遗漏均衡 核心教训",
            lessonId = 88L,
        )

        val semanticOnly = cm.searchMemory("红波单数 遗漏均衡", limit = 10, layer = MemoryLayer.SEMANTIC)
        assertEquals(listOf(semanticId), semanticOnly.map { it.id })

        val episodicOnly = cm.searchMemory("红波单数 遗漏均衡", limit = 10, layer = MemoryLayer.EPISODIC)
        assertEquals(listOf(episodicId), episodicOnly.map { it.id })

        val allHits = cm.searchMemory("红波单数 遗漏均衡", limit = 10, layer = null)
        assertEquals("不限层时 L3 长期经验应排在同等匹配的 L2 前面", semanticId, allHits.first().id)
        assertTrue("历史无 layer 标签旧记忆仍应正常召回", allHits.any { it.id == legacyId })
        assertTrue("L2 事件记忆应正常召回", allHits.any { it.id == episodicId })

        // 构造超过 RECENT_POOL (200) 条的后续噪音，迫使老记录必须通过 FTS/LIKE 召回，再测试特殊字符查询
        val specialCmWithFts = cm
        val specialTargetFts = specialCmWithFts.recordSemanticLesson(
            lottery = "aomen",
            kind = "pref",
            text = "用户强调遇到引号和括号策略时不要激进加码",
            lessonId = 301L,
        )
        repeat(210) { idx ->
            storeWithFts.addMemory("无关填充记忆条目编号 $idx", listOf(MemoryLayer.EPISODIC.tag, "aomen", "noise"))
        }
        val specialQuery = "\"引号\" (括号) * : - 策略"
        val ftsHits = specialCmWithFts.searchMemory(
            specialQuery,
            limit = 5,
            tags = listOf("aomen"),
            layer = MemoryLayer.SEMANTIC,
        )
        assertTrue("含 FTS5 特殊符号且附带彩种+层级标签查询不得抛异常且应准确命中目标", ftsHits.any { it.id == specialTargetFts })

        // 无 FTS5 表的纯 LIKE 回退路径也必须对特殊符号安全且命中超过 RECENT_POOL 的目标
        val noFtsCm = ContextManager(storeNoFts, RoomToolOutputStore(dbNoFts.toolOutputs()))
        val specialTargetNoFts = noFtsCm.recordSemanticLesson(
            lottery = "aomen",
            kind = "pref",
            text = "记录包含引号和括号以及星号冒号的复盘偏好",
            lessonId = 302L,
        )
        repeat(210) { idx ->
            storeNoFts.addMemory("无关填充记忆条目编号 $idx", listOf(MemoryLayer.EPISODIC.tag, "noise"))
        }
        val likeHits = noFtsCm.searchMemory("\"引号\" (括号) * : - 偏好", limit = 5)
        assertTrue("无 FTS5 时 LIKE 回退必须越过 RECENT_POOL 并正常命中", likeHits.any { it.id == specialTargetNoFts })

        // 纯特殊符号查询也不得抛异常
        assertTrue(specialCmWithFts.searchMemory("\"\" () * : -", limit = 5).isEmpty())
        assertTrue(noFtsCm.searchMemory("\"\" () * : -", limit = 5).isEmpty())

        // 用 sqlite-jdbc 真实 FTS5 虚拟表验证 buildFtsMatch 对特殊符号与布尔关键字的转义可正常执行 MATCH 查询
        val jdbc = JdbcConnection.open(":memory:")
        try {
            jdbc.exec(CREATE_MEMORY_FTS)
            jdbc.jdbc.prepareStatement("INSERT INTO memory_fts(rowid, summary, tags) VALUES (?, ?, ?)").use { ps ->
                ps.setLong(1, 101L)
                ps.setString(2, "遇到引号和括号策略时 NOT OR AND 稳健控制")
                ps.setString(3, "layer:semantic,kind:pref,aomen")
                ps.executeUpdate()
            }
            val escapedMatch = storeWithFts.buildFtsMatch("\"引号\" (括号) * : - NOT OR AND 策略")!!
            val matchedIds = jdbc.jdbc.prepareStatement(
                "SELECT rowid FROM memory_fts WHERE memory_fts MATCH ? ORDER BY rank",
            ).use { ps ->
                ps.setString(1, escapedMatch)
                ps.executeQuery().use { rs ->
                    buildList { while (rs.next()) add(rs.getLong(1)) }
                }
            }
            assertEquals(listOf(101L), matchedIds)
            assertNull(storeWithFts.buildFtsMatch("\"\" () * : -"))
        } finally {
            jdbc.close()
        }
    }

    @Test
    fun chat_engine_turn_end_passes_token_estimate_to_working_and_episodic_summary() = runBlocking {
        val rules = NumberRules(
            app.assets.open("number_rules.json").bufferedReader().readText(),
            app.assets.open("wuxing.json").bufferedReader().readText(),
        )
        val wf = WorkflowStore(dbWithFts)
        dbWithFts.draws().upsertAll(
            listOf(
                DrawEntity(
                    lottery = Lottery.XINAO.code,
                    expect = "2026315",
                    openTime = "2026-11-19 21:30:00",
                    codes = "01,02,03,04,05,06,07",
                    zodiacs = "马,蛇,龙,兔,虎,牛,鼠",
                    waves = "红,红,蓝,蓝,绿,绿,红",
                ),
            ),
        )
        // 小预算（400 tokens -> 70% = 280 tokens）确保单轮结束后由 token 预算触发自动摘要（适配 v6 精简系统提示词）
        val smallBudgetCm = ContextManager(
            memory = storeWithFts,
            outputs = RoomToolOutputStore(dbWithFts.toolOutputs()),
            conversations = RoomConversationSource(dbWithFts),
            budget = TokenBudget(maxInputTokens = 400, reserveOutputTokens = 50),
        )
        val http = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
        val tools = AiTools(
            draws = DrawRepository(dbWithFts, http, rules, MemorySyncMarks(), workflow = wf),
            rules = rules,
            db = dbWithFts,
            strategies = StrategyStore(dbWithFts),
            predictions = PredictionStore(dbWithFts),
            reviews = ReviewStore(dbWithFts),
            context = smallBudgetCm,
            config = null,
            workflow = wf,
        )
        val server = SingleTextSseServer("已记录本轮新澳特码分析要点。").use { srv ->
            val engine = ChatEngine(dbWithFts, tools, http, smallBudgetCm)
            val sid = dbWithFts.sessions().insert(SessionEntity(title = "预算触发摘要", createdAt = 1L, updatedAt = 1L))
            val turn = UiTurn(1L, "帮我看看新澳特码", 1L)
            val preset = VendorPresets.byId("openai")!!
            val cfg = RunConfig(
                vendor = VendorConfig(
                    preset = preset,
                    baseUrl = "http://127.0.0.1:${srv.port}",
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
            engine.runTurn(sid, turn, turn.userText, cfg)

            val allRows = dbWithFts.memory().all()
            assertTrue(allRows.any { MemoryLayer.WORKING.tag in it.tags.split(",") && "session:$sid" in it.tags.split(",") })
            assertTrue(allRows.any { MemoryLayer.EPISODIC.tag in it.tags.split(",") && "event:session" in it.tags.split(",") && "session:$sid" in it.tags.split(",") })
        }
    }

    private class SingleTextSseServer(private val replyText: String) : AutoCloseable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int = socket.localPort
        @Volatile private var closed = false
        private val worker = Thread {
            while (!closed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                try {
                    val input = BufferedInputStream(client.getInputStream())
                    drainHttpRequest(input)
                    val c1 = JSONObject().put(
                        "choices",
                        JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject().put("content", replyText))),
                    )
                    val c2 = JSONObject().put(
                        "choices",
                        JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", "stop")),
                    )
                    val sse = "data: $c1\n\ndata: $c2\n\ndata: [DONE]\n\n"
                    val header = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: text/event-stream; charset=utf-8\r\n" +
                        "Cache-Control: no-cache\r\n" +
                        "Connection: close\r\n\r\n"
                    client.getOutputStream().apply {
                        write(header.toByteArray(StandardCharsets.UTF_8))
                        write(sse.toByteArray(StandardCharsets.UTF_8))
                        flush()
                    }
                } catch (_: Throwable) {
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

        private fun drainHttpRequest(input: BufferedInputStream) {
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
                .associate {
                    val i = it.indexOf(':')
                    it.substring(0, i).trim().lowercase() to it.substring(i + 1).trim()
                }
            val len = headers["content-length"]?.toIntOrNull() ?: 0
            if (len > 0) input.readNBytes(len)
        }
    }
}
