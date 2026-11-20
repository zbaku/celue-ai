package com.celue.ai.workflow

import android.app.Application
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.celue.ai.ai.AiTools
import com.celue.ai.ai.Blocks
import com.celue.ai.ai.ChatEngine
import com.celue.ai.ai.RunConfig
import com.celue.ai.ai.SBlock
import com.celue.ai.ai.SystemPrompt
import com.celue.ai.ai.SystemPromptV2
import com.celue.ai.ai.TurnContext
import com.celue.ai.ai.TurnStatus
import com.celue.ai.ai.UiTurn
import com.celue.ai.context.ContextManager
import com.celue.ai.context.MemoryLayer
import com.celue.ai.context.TokenBudget
import com.celue.ai.data.AppDatabase
import com.celue.ai.data.AuthStyle
import com.celue.ai.data.CREATE_MEMORY_FTS
import com.celue.ai.data.DrawEntity
import com.celue.ai.data.DrawRepository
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
import com.celue.ai.i18n.Lang
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.Issue
import com.celue.ai.quant.TestData
import com.fasterxml.jackson.databind.ObjectMapper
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
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * 重塑工作流全流程端到端测试（Room 内存库 + FTS5 + 本地回环 SSE 服务）：
 * 覆盖 5 步闭环：
 * 1) 查开奖（draws）+ 查纯组合统计（lottery_stats combos）+ 查策略（strategy list）
 * 2) 创建纯挑法策略（strategy create -> active、ruleJson=null、自动写 L2 event:strategy）
 * 3) 第一轮仅展示选号与依据并询问确认，绝不自动存单
 * 4) 第二轮用户确认后调用 record_prediction 落库（combinationId=null、自动写 L2 event:prediction）
 * 5) 开奖结算（DrawRepository.settlePredictions / WorkflowSettlement）→ reviews(write) 写入纯复盘与文字提醒
 *    （自动写 L2 event:review 与 L3 layer:semantic + kind:lesson 且复写去重）→ search_memory 分层精准召回；
 * 并校验跨期推进（IssueMismatch）拦截。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class FullWorkflowE2ETest {

    private lateinit var db: AppDatabase
    private lateinit var rules: NumberRules
    private lateinit var memoryStore: SqliteFtsMemoryStore
    private lateinit var contextManager: ContextManager
    private lateinit var strategies: StrategyStore
    private lateinit var predictions: PredictionStore
    private lateinit var reviews: ReviewStore
    private lateinit var workflow: WorkflowStore
    private lateinit var drawRepo: DrawRepository
    private lateinit var tools: AiTools
    private lateinit var loopbackHttp: OkHttpClient
    private val mapper = ObjectMapper()
    private val servers = mutableListOf<LoopbackSseServer>()

    private lateinit var cutoffIssue: String
    private lateinit var targetIssue: String

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(object : RoomDatabase.Callback() {
                override fun onCreate(connection: SQLiteConnection) {
                    runCatching { connection.execSQL(CREATE_MEMORY_FTS) }
                }
            })
            .build()
        rules = NumberRules(
            app.assets.open("number_rules.json").bufferedReader().readText(),
            app.assets.open("wuxing.json").bufferedReader().readText(),
        )
        memoryStore = SqliteFtsMemoryStore(db)
        contextManager = ContextManager(
            memory = memoryStore,
            outputs = RoomToolOutputStore(db.toolOutputs()),
            conversations = RoomConversationSource(db),
            budget = TokenBudget(),
        )
        strategies = StrategyStore(db)
        predictions = PredictionStore(db)
        reviews = ReviewStore(db)
        workflow = WorkflowStore(db)

        val offlineHttp = OkHttpClient.Builder()
            .addInterceptor { throw IOException("offline unit test") }
            .build()
        loopbackHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        drawRepo = DrawRepository(db, offlineHttp, rules, MemorySyncMarks(), workflow = workflow)
        tools = AiTools(
            draws = drawRepo,
            rules = rules,
            db = db,
            strategies = strategies,
            predictions = predictions,
            reviews = reviews,
            context = contextManager,
            config = null,
            workflow = workflow,
        )

        val xinaoDraws = TestData.csv("xinao", Lottery.XINAO)
            .sortedBy { it.expect }
            .takeLast(30)
        cutoffIssue = xinaoDraws.last().expect
        targetIssue = Issue(cutoffIssue, Lottery.XINAO).next().text

        runBlocking {
            db.draws().upsertAll(
                xinaoDraws.map { d ->
                    DrawEntity(
                        lottery = Lottery.XINAO.code,
                        expect = d.expect,
                        openTime = d.openTime,
                        codes = d.numbers.joinToString(",") { it.toString().padStart(2, '0') },
                        zodiacs = d.zodiacs.joinToString(","),
                        waves = d.numbers.joinToString(",") { rules.wave(it) },
                    )
                },
            )
            db.draws().upsertAll(
                listOf(
                    DrawEntity(
                        lottery = Lottery.SANFEN.code,
                        expect = "20261119001",
                        openTime = "2026-11-19 00:03:00",
                        codes = "01,02,03,04,05,06,07",
                        zodiacs = "马,蛇,龙,兔,虎,牛,鼠",
                        waves = listOf(1, 2, 3, 4, 5, 6, 7).joinToString(",") { rules.wave(it) },
                    ),
                ),
            )
        }
    }

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
        servers.clear()
        db.close()
    }

    @Test
    fun fullFiveStepClosedLoop_askBeforeSave_settle_review_andMemorySearch() = runBlocking {
        // 0. 校验 Prompt v6 与 8 工具契约
        assertEquals(6, SystemPromptV2.PROMPT_VERSION)
        assertEquals(
            listOf(
                "draws",
                "past_predictions",
                "reviews",
                "lottery_stats",
                "strategy",
                "record_prediction",
                "search_memory",
                "read_tool_output",
            ),
            AiTools.SPECS.map { it.name },
        )
        val ctxLine = SystemPrompt.contextLine(
            now = LocalDateTime.of(2026, 11, 20, 12, 0),
            cutoffs = mapOf(Lottery.XINAO to cutoffIssue),
        )
        assertTrue(ctxLine.contains("[Cutoff: xinao $cutoffIssue (target $targetIssue)]"))
        assertFalse(ctxLine.contains("[Workflow:"))

        var createdStrategyId = 0L
        var savedPredictionId = 0L
        var turn1ObservedDraws = ""
        var turn1ObservedConditionCombos = ""
        var turn1ObservedLianXiaoCombos = ""
        var turn1ObservedStrategyList = ""
        var turn3ObservedEpisodicSearch = ""
        var turn3ObservedSemanticSearch = ""

        val server = LoopbackSseServer { round, req ->
            // 确保模型始终收到完整 8 工具定义与 v6 提示词，无旧 backtest/quant
            val toolNames = req.getJSONArray("tools").let { arr ->
                (0 until arr.length()).map { arr.getJSONObject(it).getJSONObject("function").getString("name") }
            }
            assertEquals(8, toolNames.size)
            assertFalse("backtest" in toolNames)
            assertFalse("quant" in toolNames)

            val toolResults = extractOpenAiToolResults(req)
            when (round) {
                // ── Turn 1 Round 1: 并行查开奖、纯组合统计（condition & lianxiao）、策略列表 ──
                1 -> openAiToolCallsSse(
                    listOf(
                        Triple("call_draws", "draws", """{"lottery":"xinao","count":10}"""),
                        Triple(
                            "call_combos_cond",
                            "lottery_stats",
                            """{"lottery":"xinao","action":"combos","combo_mode":"condition","conditions":[["红波"],["单"]],"window":20}""",
                        ),
                        Triple(
                            "call_combos_lx",
                            "lottery_stats",
                            """{"lottery":"xinao","action":"combos","combo_mode":"lianxiao","objects":[["牛","虎"],["兔","龙"]],"window":30}""",
                        ),
                        Triple("call_strat_list", "strategy", """{"action":"list","lottery":"xinao"}"""),
                    ),
                )
                // ── Turn 1 Round 2: 创建纯挑法策略 ──
                2 -> {
                    turn1ObservedDraws = toolResults.getValue("call_draws")
                    turn1ObservedConditionCombos = toolResults.getValue("call_combos_cond")
                    turn1ObservedLianXiaoCombos = toolResults.getValue("call_combos_lx")
                    turn1ObservedStrategyList = toolResults.getValue("call_strat_list")

                    openAiToolCallsSse(
                        listOf(
                            Triple(
                                "call_strat_create",
                                "strategy",
                                JSONObject()
                                    .put("action", "create")
                                    .put("lottery", "xinao")
                                    .put("name", "红波单数与连肖观察")
                                    .put("summary", "结合红波单数条件与7码连肖同出统计")
                                    .put("method", "1. 观察红波单数交集与遗漏\n2. 核对7码连肖历史同出频率选号")
                                    .toString(),
                            ),
                        ),
                    )
                }
                // ── Turn 1 Round 3: 只展示结果并询问是否保存，绝不调用 record_prediction ──
                3 -> {
                    val createMsg = toolResults.getValue("call_strat_create")
                    assertTrue(createMsg.contains("已创建并生效"))
                    createdStrategyId = Regex("#(\\d+)").find(createMsg)!!.groupValues[1].toLong()
                    openAiTextSse(
                        """
                        - **所用策略**：红波单数与连肖观察（#$createdStrategyId 第 1 版）
                        - **核心依据与推演逻辑**：结合近20期红波单数统计与近30期7码连肖同出次数推演。
                        - **本期选号**：
                          - 特码：01 07 13 19
                          - 连码：06-09
                          - 连肖：牛+虎
                        - **保存确认**：是否保存本期预测单？
                        """.trimIndent(),
                    )
                }
                // ── Turn 2 Round 4: 用户确认后才调用 record_prediction ──
                4 -> openAiToolCallsSse(
                    listOf(
                        Triple(
                            "call_record",
                            "record_prediction",
                            JSONObject()
                                .put("lottery", "xinao")
                                .put("strategy_id", createdStrategyId)
                                .put("version", 1)
                                .put("special", JSONArray(listOf(1, 7, 13, 19)))
                                .put("lian_ma", JSONArray().put(JSONArray(listOf(6, 9))))
                                .put("lian_xiao", JSONArray().put(JSONArray(listOf("牛", "虎"))))
                                .put("basis", "依据近20期红波单数交集与30期连肖同出统计综合选号")
                                .toString(),
                        ),
                    ),
                )
                // ── Turn 2 Round 5: 确认入库完成 ──
                5 -> {
                    val recMsg = toolResults.getValue("call_record")
                    assertTrue(recMsg.contains("已存"))
                    savedPredictionId = Regex("预测单 #(\\d+)").find(recMsg)!!.groupValues[1].toLong()
                    openAiTextSse("已保存本期预测单 #$savedPredictionId（新澳 $targetIssue）。")
                }
                // ── Turn 3 Round 6 (开奖结算后复盘会话): 查往期预测 + 写入纯复盘与经验提醒 ──
                6 -> openAiToolCallsSse(
                    listOf(
                        Triple("call_past", "past_predictions", """{"lottery":"xinao","limit":5}"""),
                        Triple(
                            "call_rev_write_1",
                            "reviews",
                            JSONObject()
                                .put("action", "write")
                                .put("prediction_id", savedPredictionId)
                                .put("root_cause", "特码25未在红波单数选号范围内")
                                .put("detail", "平码06-09连码命中，但特码落入25号")
                                .put("conclusion", "后续特码选号兼顾蓝波中段号")
                                .put("reminders", JSONArray(listOf("红波热态下仍需预留蓝波中段防守号")))
                                .toString(),
                        ),
                    ),
                )
                // ── Turn 3 Round 7: 对同一预测单复写复盘，验证 L2 event:review 去重覆盖 ──
                7 -> openAiToolCallsSse(
                    listOf(
                        Triple(
                            "call_rev_write_2",
                            "reviews",
                            JSONObject()
                                .put("action", "write")
                                .put("prediction_id", savedPredictionId)
                                .put("root_cause", "特码25冷态回补未被纳入")
                                .put("detail", "重核后确认连码06-09命中，特码缺中段防守")
                                .put("conclusion", "复盘修订：特码必查蓝波中段遗漏")
                                .toString(),
                        ),
                    ),
                )
                // ── Turn 3 Round 8: 调用 search_memory 分别校验 L2 与 L3 召回 ──
                8 -> openAiToolCallsSse(
                    listOf(
                        Triple("call_mem_ep", "search_memory", """{"query":"红波","layer":"episodic","limit":10}"""),
                        Triple("call_mem_sem", "search_memory", """{"query":"防守号","layer":"semantic","limit":10}"""),
                    ),
                )
                // ── Turn 3 Round 9: 复盘总结 ──
                else -> {
                    turn3ObservedEpisodicSearch = toolResults.getValue("call_mem_ep")
                    turn3ObservedSemanticSearch = toolResults.getValue("call_mem_sem")
                    openAiTextSse("复盘与记忆检索完成。")
                }
            }
        }.also { servers += it }

        val engine = ChatEngine(db, tools, loopbackHttp, contextManager)
        val cfg = openAiConfig(server.port)
        val sid = db.sessions().insert(SessionEntity(title = "新澳5步闭环E2E", createdAt = 1L, updatedAt = 1L))

        // ── 执行 Turn 1 ──
        val turn1 = UiTurn(1L, "请帮我推演新澳六合彩下一期", 1L)
        engine.runTurn(sid, turn1, turn1.userText, cfg)
        assertEquals(TurnStatus.DONE, turn1.status)

        // 验证步骤 1 输出纯净
        assertTrue(turn1ObservedDraws.contains(cutoffIssue))
        assertTrue(turn1ObservedDraws.contains(targetIssue))
        assertFalse(turn1ObservedDraws.contains("连败"))
        assertTrue(turn1ObservedConditionCombos.contains("01 07 13 19 23 29 35 45"))
        assertTrue(turn1ObservedLianXiaoCombos.contains("牛+虎"))
        assertTrue(turn1ObservedStrategyList.contains("空"))

        // 验证步骤 2：纯挑法策略已 active、ruleJson=null、L2 event:strategy 已写
        assertTrue(createdStrategyId > 0L)
        val stratRow = strategies.row(createdStrategyId)!!
        assertEquals("active", stratRow.status)
        assertEquals(1, stratRow.currentVersion)
        assertNull(stratRow.ruleJson)
        val stratVer = strategies.version(createdStrategyId, 1)!!
        assertEquals("active", stratVer.status)
        assertNull(stratVer.ruleJson)
        assertNull(stratVer.ruleHash)
        val stratMems = memoryStore.findByTag("dedup:strategy:$createdStrategyId:v1", 10)
        assertEquals(1, stratMems.size)
        assertTrue(MemoryLayer.EPISODIC.tag in stratMems.single().tags)
        assertTrue("event:strategy" in stratMems.single().tags)

        // 验证步骤 3：Turn 1 展示选号并询问确认，绝未自动存单！
        assertTrue("Turn 1 绝不可自动保存预测单", predictions.all().isEmpty())
        assertNull(db.predictions().byIssue("xinao", targetIssue))
        val turn1ToolUses = db.messages().forSession(sid)
            .flatMap { Blocks.decode(it.blocksJson) }
            .filterIsInstance<SBlock.ToolUse>()
        assertFalse("Turn 1 绝不可调用 record_prediction", turn1ToolUses.any { it.name == "record_prediction" })

        // ── 执行 Turn 2（用户明确确认保存）──
        val turn2 = UiTurn(2L, "确认保存本期预测单", 2L)
        engine.runTurn(sid, turn2, turn2.userText, cfg)
        assertEquals(TurnStatus.DONE, turn2.status)

        // 验证步骤 4：record_prediction 落库且 combinationId == null，L2 event:prediction 自动写入
        val savedPred = db.predictions().byIssue("xinao", targetIssue)
        assertNotNull(savedPred)
        savedPred!!
        assertEquals(savedPredictionId, savedPred.id)
        assertNull("纯选号工作流 combinationId 必须为 null", savedPred.combinationId)
        assertEquals(createdStrategyId, savedPred.strategyId)
        assertEquals(1, savedPred.strategyVersion)
        assertEquals(2, savedPred.scheme)
        assertEquals("pending", savedPred.status)
        assertEquals("pending", savedPred.result)
        assertNull(savedPred.verdict)
        val parsedPicks = PicksParser.fromJson(savedPred.picksJson)
        assertEquals(listOf(1, 7, 13, 19), parsedPicks.special)
        assertEquals(listOf(listOf(6, 9)), parsedPicks.lianMa)
        assertEquals(listOf(listOf("牛", "虎")), parsedPicks.lianXiao)

        val predMems = memoryStore.findByTag("dedup:prediction:${savedPred.id}", 10)
        assertEquals(1, predMems.size)
        assertTrue(MemoryLayer.EPISODIC.tag in predMems.single().tags)
        assertTrue("event:prediction" in predMems.single().tags)

        // ── 执行步骤 5A：模拟目标期开奖入库并调用 DrawRepository.settlePredictions() 纯对奖结算 ──
        val drawNums = listOf(6, 9, 10, 14, 15, 20, 25) // 平码含 06/09（连码命中），特码 25（特码未中）
        val drawDate = LocalDate.parse("2026-11-12")
        val ly = NumberRules.lunarYear(drawDate)
        val drawZodiacs = drawNums.map { NumberRules.zodiacOf(it, ly) }
        val expectedLianXiaoPass = ("牛" in drawZodiacs) && ("虎" in drawZodiacs)
        db.draws().upsertAll(
            listOf(
                DrawEntity(
                    lottery = Lottery.XINAO.code,
                    expect = targetIssue,
                    openTime = "2026-11-12 21:32:32",
                    codes = drawNums.joinToString(",") { it.toString().padStart(2, '0') },
                    zodiacs = drawZodiacs.joinToString(","),
                    waves = drawNums.joinToString(",") { rules.wave(it) },
                ),
            ),
        )
        drawRepo.settlePredictions()

        val settled = db.predictions().get(savedPred.id)!!
        assertEquals("hit", settled.verdict)
        assertEquals("win", settled.result)
        assertEquals("hit", settled.status)
        assertEquals(false, settled.specialPass)
        assertEquals(true, settled.lianMaPass)
        assertEquals(expectedLianXiaoPass, settled.lianXiaoPass)
        assertEquals(25, settled.actual)
        val playRows = db.predictionPlays().forPrediction(savedPred.id)
        assertEquals(3, playRows.size)
        assertEquals(1, playRows.first { it.play == "lianMa" }.hitCount)
        assertEquals(0, playRows.first { it.play == "special" }.hitCount)

        // ── 执行步骤 5B：跨会话 Turn 3 复盘写入（含复写去重）+ L2/L3 记忆自动沉淀 + search_memory 召回 ──
        val sidReview = db.sessions().insert(SessionEntity(title = "复盘与记忆检验", createdAt = 3L, updatedAt = 3L))
        val turn3 = UiTurn(3L, "复盘第${targetIssue}期新澳预测并检索历史记忆", 3L)
        engine.runTurn(sidReview, turn3, turn3.userText, cfg)
        assertEquals(TurnStatus.DONE, turn3.status)

        val storedReview = db.reviews().byPrediction(savedPred.id)
        assertNotNull(storedReview)
        assertEquals("复盘修订：特码必查蓝波中段遗漏", storedReview!!.conclusion)
        assertEquals("[]", storedReview.measuresJson)

        val storedLessons = db.lessons().all("xinao")
        assertEquals(1, storedLessons.size)
        val lesson = storedLessons.single()
        assertEquals("reminder", lesson.kind)
        assertNull(lesson.specJson)
        assertTrue(lesson.active)
        assertEquals("红波热态下仍需预留蓝波中段防守号", lesson.text)

        // L2 event:review 复写后仍严格只有 1 条且已更新为最新结论
        val revMems = memoryStore.findByTag("dedup:review:${savedPred.id}", 10)
        assertEquals("同一预测单重复复盘必须按 dedup:review:<id> 去重", 1, revMems.size)
        assertTrue(MemoryLayer.EPISODIC.tag in revMems.single().tags)
        assertTrue("event:review" in revMems.single().tags)
        assertTrue(revMems.single().summary.contains("复盘修订：特码必查蓝波中段遗漏"))
        assertFalse(revMems.single().summary.contains("后续特码选号兼顾蓝波中段号"))

        // L3 layer:semantic + kind:lesson 自动写入
        val semMems = memoryStore.findByTag("lesson:${lesson.id}", 10)
        assertEquals(1, semMems.size)
        assertTrue(MemoryLayer.SEMANTIC.tag in semMems.single().tags)
        assertTrue("kind:lesson" in semMems.single().tags)
        assertTrue(semMems.single().summary.contains("红波热态下仍需预留蓝波中段防守号"))

        // search_memory 工具分层检索准确命中 L2 与 L3
        assertTrue(turn3ObservedEpisodicSearch.contains("layer:episodic"))
        assertTrue(
            "L2 检索应命中策略/存单记忆",
            turn3ObservedEpisodicSearch.contains("红波单数与连肖观察") || turn3ObservedEpisodicSearch.contains("[预测存单]"),
        )
        assertFalse("指定 layer=episodic 时不得混入 L3 语义记忆", turn3ObservedEpisodicSearch.contains("layer:semantic"))

        assertTrue(turn3ObservedSemanticSearch.contains("layer:semantic"))
        assertTrue(turn3ObservedSemanticSearch.contains("红波热态下仍需预留蓝波中段防守号"))
        assertFalse("指定 layer=semantic 时不得混入 L2 情景记忆", turn3ObservedSemanticSearch.contains("layer:episodic"))
    }

    @Test
    fun crossIssueAdvancementRejectsSaveWithIssueMismatchAndDoesNotPersist() = runBlocking {
        val sanfenStratId = strategies.createText(
            name = "三分节奏观察",
            lottery = "sanfen",
            source = "ai",
            summary = "三分节奏",
            method = "1. 看近10期红蓝绿波走势",
            author = "ai:custom/mock",
        )
        // 回合开始时最新期为 20261119001（目标期 20261119002）
        val staleCtx = TurnContext(
            sessionId = 99L,
            vendorId = "custom",
            model = "mock-model",
            cutoffs = mapOf(Lottery.SANFEN to "20261119001"),
            lang = Lang.ZH,
        )

        // 用户确认前三分彩推进到了 20261119002（最新待开奖目标期变为 20261119003）
        db.draws().upsertAll(
            listOf(
                DrawEntity(
                    lottery = Lottery.SANFEN.code,
                    expect = "20261119002",
                    openTime = "2026-11-19 00:06:00",
                    codes = "08,09,10,11,12,13,14",
                    zodiacs = "猪,狗,鸡,猴,羊,马,蛇",
                    waves = listOf(8, 9, 10, 11, 12, 13, 14).joinToString(",") { rules.wave(it) },
                ),
            ),
        )

        val out = tools.execute(
            "record_prediction",
            mapper.readTree(
                """
                {
                  "lottery": "sanfen",
                  "strategy_id": $sanfenStratId,
                  "version": 1,
                  "special": [15, 27],
                  "basis": "基于20261119001推演20261119002"
                }
                """.trimIndent(),
            ),
            staleCtx,
        )

        assertTrue("跨期推进必须被 IssueMismatch 拒绝", out.isError)
        assertTrue(out.content.contains("20261119002"))
        assertTrue(out.content.contains("20261119003"))
        assertNull(db.predictions().byIssue("sanfen", "20261119002"))
        assertNull(db.predictions().byIssue("sanfen", "20261119003"))
        val rejections = workflow.recentRejections("sanfen", 5)
        assertEquals(1, rejections.size)
        assertTrue(rejections.single().reasonsJson.contains("20261119002"))
    }

    private fun openAiConfig(port: Int): RunConfig {
        val preset = VendorPresets.byId("openai-compat")!!
        return RunConfig(
            vendor = VendorConfig(
                preset = preset,
                baseUrl = "http://127.0.0.1:$port/v1",
                auth = AuthStyle.BEARER,
                thinking = ThinkingStyle.NONE,
                models = listOf("mock-model"),
                maxOutput = 4096,
                hasKey = true,
                protocol = Protocol.OPENAI,
            ),
            apiKey = "test-key",
            model = "mock-model",
            level = ThinkingLevel.STANDARD,
            fallback = false,
        )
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

    private fun openAiToolCallsSse(calls: List<Triple<String, String, String>>): String {
        val tcArray = JSONArray()
        calls.forEachIndexed { idx, (id, name, argsJson) ->
            tcArray.put(
                JSONObject()
                    .put("index", idx)
                    .put("id", id)
                    .put("type", "function")
                    .put("function", JSONObject().put("name", name).put("arguments", argsJson)),
            )
        }
        val c1 = JSONObject().put(
            "choices",
            JSONArray().put(
                JSONObject().put("index", 0).put(
                    "delta",
                    JSONObject().put("tool_calls", tcArray),
                ),
            ),
        )
        val c2 = JSONObject()
            .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", "tool_calls")))
            .put("usage", JSONObject().put("prompt_tokens", 120).put("completion_tokens", 40))
        return "data: $c1\n\ndata: $c2\n\ndata: [DONE]\n\n"
    }

    private fun openAiTextSse(text: String): String {
        val c1 = JSONObject().put(
            "choices",
            JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject().put("content", text))),
        )
        val c2 = JSONObject()
            .put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", "stop")))
            .put("usage", JSONObject().put("prompt_tokens", 150).put("completion_tokens", 50))
        return "data: $c1\n\ndata: $c2\n\ndata: [DONE]\n\n"
    }

    private class LoopbackSseServer(
        private val responder: (round: Int, request: JSONObject) -> String,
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
                    val input = BufferedInputStream(client.getInputStream())
                    val body = readHttpRequestBody(input)
                    val reqJson = JSONObject(body.ifBlank { "{}" })
                    capturedRequests += reqJson
                    round += 1
                    val sse = responder(round, reqJson)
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
                    out.write(input.readNBytes(size))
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
