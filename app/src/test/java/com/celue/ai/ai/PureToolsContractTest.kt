package com.celue.ai.ai

import android.app.Application
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.celue.ai.context.ContextManager
import com.celue.ai.context.MemoryLayer
import com.celue.ai.context.TokenBudget
import com.celue.ai.data.AppDatabase
import com.celue.ai.data.CREATE_MEMORY_FTS
import com.celue.ai.data.DrawEntity
import com.celue.ai.data.DrawRepository
import com.celue.ai.data.MemorySyncMarks
import com.celue.ai.data.PredictionEntity
import com.celue.ai.data.PredictionStore
import com.celue.ai.data.ReviewStore
import com.celue.ai.data.RoomConversationSource
import com.celue.ai.data.RoomToolOutputStore
import com.celue.ai.data.SqliteFtsMemoryStore
import com.celue.ai.data.StrategyEntity
import com.celue.ai.data.StrategyStore
import com.celue.ai.data.StrategyVersionEntity
import com.celue.ai.data.WorkflowStore
import com.celue.ai.i18n.Lang
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.TestData
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import com.fasterxml.jackson.databind.ObjectMapper
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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

/**
 * Task 4 核心契约集成测试：
 * - 8 工具纯净输出（无打分/排行/八维度/回测/硬规则/原策略差异）
 * - 自动 L2/L3 记忆写入与去重/停用及按层检索
 * - 4 条 SaveGate 底线（含跨期推进 IssueMismatch、无策略/跨彩种拦截、未复盘与连败不再阻断）
 * - 旧 Room v7 locked/candidate 策略与三段式旧预测单兼容
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PureToolsContractTest {

    private lateinit var db: AppDatabase
    private lateinit var rules: NumberRules
    private lateinit var memoryStore: SqliteFtsMemoryStore
    private lateinit var contextManager: ContextManager
    private lateinit var strategies: StrategyStore
    private lateinit var predictions: PredictionStore
    private lateinit var reviews: ReviewStore
    private lateinit var workflow: WorkflowStore
    private lateinit var tools: AiTools
    private val mapper = ObjectMapper()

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
            .addInterceptor { throw java.io.IOException("offline unit test") }
            .build()
        val draws = DrawRepository(db, offlineHttp, rules, MemorySyncMarks(), workflow = workflow)
        tools = AiTools(
            draws = draws,
            rules = rules,
            db = db,
            strategies = strategies,
            predictions = predictions,
            reviews = reviews,
            context = contextManager,
            config = null,
            workflow = workflow,
        )

        runBlocking {
            val xinaoDraws = TestData.csv("xinao", Lottery.XINAO)
                .sortedBy { it.expect }
                .takeLast(30)
                .map { d ->
                DrawEntity(
                    lottery = Lottery.XINAO.code,
                    expect = d.expect,
                    openTime = d.openTime,
                    codes = d.numbers.joinToString(",") { it.toString().padStart(2, '0') },
                    zodiacs = d.zodiacs.joinToString(","),
                    waves = d.numbers.joinToString(",") { rules.wave(it) },
                )
            }
            db.draws().upsertAll(xinaoDraws)
            db.draws().upsertAll(
                listOf(
                    DrawEntity(
                        lottery = Lottery.SANFEN.code,
                        expect = "20261119001",
                        openTime = "2026-11-19 00:03:00",
                        codes = "01,02,03,04,05,06,07",
                        zodiacs = "马,蛇,龙,兔,虎,牛,鼠",
                        waves = "01,02,03,04,05,06,07".split(",").joinToString(",") { rules.wave(it.toInt()) },
                    ),
                ),
            )
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun exec(ctx: TurnContext, tool: String, json: String): ToolOutcome =
        tools.execute(tool, mapper.readTree(json), ctx)

    private fun ctx(
        sessionId: Long = 10L,
        xinaoCutoff: String = "2026315",
        sanfenCutoff: String = "20261119001",
    ) = TurnContext(
        sessionId = sessionId,
        vendorId = "custom",
        model = "test-model",
        cutoffs = mapOf(Lottery.XINAO to xinaoCutoff, Lottery.SANFEN to sanfenCutoff),
        lang = Lang.ZH,
    )

    @Test
    fun drawsReturnsPureTableWithoutPredictionsStreakOrEightDimensions() = runBlocking {
        // 先写入一条未复盘的失利预测单，确保 draws 仍保持纯净不混入对账与催促
        db.predictions().insert(
            PredictionEntity(
                lottery = "xinao",
                expect = "2026315",
                strategyId = 1L,
                strategyVersion = 1,
                scheme = 2,
                picksJson = PicksParser.toJson(Picks(special = listOf(1, 2))),
                specialPool = "1,2",
                verdict = "miss",
                status = "miss",
                result = "loss",
                actual = 48,
                createdAt = 100L,
            ),
        )
        workflow.recompute("xinao")

        val out = exec(ctx(), "draws", """{"lottery":"xinao","count":5}""")
        assertFalse(out.isError)
        assertTrue(out.content.contains("2026315"))
        assertTrue(out.content.contains("2026316"))
        for (forbidden in listOf("预测单号", "连败", "八维度", "待复盘", "回测")) {
            assertFalse("draws 输出不应包含「$forbidden」：\n${out.content}", out.content.contains(forbidden))
        }
    }

    @Test
    fun pastPredictionsListsAllPlayPicksAndReadsNewAndLegacyBasisWithoutStrategyDiff() = runBlocking {
        val stratId = strategies.createText(
            name = "纯打法策略",
            lottery = "xinao",
            source = "ai",
            summary = "观察波色与尾数",
            method = "优先红蓝波单双交替",
            author = "ai:custom/test",
        )
        // 新单：仅写 basisJudgement
        val newPicks = Picks(
            special = listOf(7, 19),
            lianMa = listOf(listOf(6, 9), listOf(22, 33)),
            lianXiao = listOf(listOf("牛", "羊")),
        )
        db.predictions().insert(
            PredictionEntity(
                lottery = "xinao",
                expect = "2026315",
                strategyId = stratId,
                strategyVersion = 1,
                scheme = 2,
                combinationId = null,
                picksJson = PicksParser.toJson(newPicks),
                specialPool = "7,19",
                basisStrategy = "",
                basisSpecial = "",
                basisJudgement = "新单推演逻辑：近5期红波偏冷，关注07与19",
                verdict = "miss",
                status = "miss",
                result = "loss",
                actual = 48,
                createdAt = 200L,
            ),
        )
        // 旧单：三段式 basisStrategy/basisSpecial/basisJudgement + 非空 combinationId
        val legacyPicks = Picks(
            special = listOf(12, 24),
            lianMa = listOf(listOf(1, 2)),
            lianXiao = listOf(listOf("鼠", "龙")),
        )
        db.predictions().insert(
            PredictionEntity(
                lottery = "xinao",
                expect = "2026314",
                strategyId = stratId,
                strategyVersion = 1,
                scheme = 2,
                combinationId = 99L,
                picksJson = PicksParser.toJson(legacyPicks),
                specialPool = "12,24",
                basisStrategy = "旧策略依据A",
                basisSpecial = "旧特码分析B",
                basisJudgement = "旧综合判断C",
                verdict = "hit",
                status = "hit",
                result = "win",
                actual = 12,
                createdAt = 100L,
            ),
        )

        val out = exec(ctx(), "past_predictions", """{"lottery":"xinao","limit":10}""")
        assertFalse(out.isError)
        assertTrue(out.content.contains("07 19"))
        assertTrue(out.content.contains("06-09"))
        assertTrue(out.content.contains("22-33"))
        assertTrue(out.content.contains("牛+羊"))
        assertTrue(out.content.contains("新单推演逻辑：近5期红波偏冷，关注07与19"))
        assertTrue(out.content.contains("旧策略依据A"))
        assertTrue(out.content.contains("旧特码分析B"))
        assertTrue(out.content.contains("旧综合判断C"))
        assertFalse("past_predictions 不得包含原策略差异", out.content.contains("原策略差异"))
    }

    @Test
    fun reviewsWritePersistsPureReviewAndReminderOnlyAndSyncsEpisodicAndSemanticMemory() = runBlocking {
        val stratId = strategies.createText("波色观察", "xinao", "ai", "观察", "波色打法", "ai:test")
        val pid = db.predictions().insert(
            PredictionEntity(
                lottery = "xinao",
                expect = "2026315",
                strategyId = stratId,
                strategyVersion = 1,
                scheme = 2,
                picksJson = PicksParser.toJson(Picks(special = listOf(7, 19))),
                specialPool = "7,19",
                basisJudgement = "关注红波单数",
                verdict = "miss",
                status = "miss",
                result = "loss",
                actual = 48,
                createdAt = 100L,
            ),
        )

        // 仅传 prediction_id/root_cause/detail/conclusion + reminders（无需 decision / measures）
        val writeOut = exec(
            ctx(),
            "reviews",
            """
            {
              "action": "write",
              "prediction_id": $pid,
              "root_cause": "蓝波大号反弹未被纳入",
              "detail": "第2026315期开出48属蓝波羊，仅看红波遗漏了蓝波回补",
              "conclusion": "后续推演需核对蓝波近10期走势",
              "reminders": ["红波连热后注意防蓝绿波大号回补"]
            }
            """.trimIndent(),
        )
        assertFalse(writeOut.content, writeOut.isError)

        val storedReview = db.reviews().byPrediction(pid)
        assertNotNull(storedReview)
        assertEquals("loss", storedReview!!.kind)
        assertEquals("[]", storedReview.measuresJson)

        val lessons = db.lessons().all("xinao")
        assertEquals(1, lessons.size)
        val lesson = lessons.single()
        assertEquals("reminder", lesson.kind)
        assertNull("不再写入硬规则 specJson", lesson.specJson)
        assertTrue(lesson.active)

        // 自动写入 L2 event:review 与 L3 kind:lesson
        val reviewMems = memoryStore.findByTag("dedup:review:$pid", 10)
        assertEquals(1, reviewMems.size)
        assertTrue(MemoryLayer.EPISODIC.tag in reviewMems.single().tags)
        assertTrue("event:review" in reviewMems.single().tags)

        val semanticMems = memoryStore.findByTag("lesson:${lesson.id}", 10)
        assertEquals(1, semanticMems.size)
        assertTrue(MemoryLayer.SEMANTIC.tag in semanticMems.single().tags)
        assertTrue("kind:lesson" in semanticMems.single().tags)
        assertTrue(semanticMems.single().summary.contains("红波连热后注意防蓝绿波大号回补"))

        // reviews(list) 包含复盘内容与当前文字提醒
        val listOut = exec(ctx(), "reviews", """{"action":"list","lottery":"xinao"}""")
        assertFalse(listOut.isError)
        assertTrue(listOut.content.contains("蓝波大号反弹未被纳入"))
        assertTrue(listOut.content.contains("红波连热后注意防蓝绿波大号回补"))

        // delete_reminder_ids 停用提醒并同步调用 retireSemanticLesson 删除 L3 记忆，且不要求 delete_reason
        val delOut = exec(
            ctx(),
            "reviews",
            """
            {
              "action": "write",
              "prediction_id": $pid,
              "root_cause": "修正复盘根因",
              "detail": "补充蓝波统计校验",
              "conclusion": "调整波色观察周期",
              "delete_reminder_ids": [${lesson.id}]
            }
            """.trimIndent(),
        )
        assertFalse(delOut.content, delOut.isError)
        assertEquals(1, memoryStore.findByTag("dedup:review:$pid", 10).size)
        assertTrue(
            "停用提醒后必须同步删除 L3 长期记忆",
            memoryStore.findByTag("lesson:${lesson.id}", 10).isEmpty(),
        )
        assertFalse(db.lessons().all("xinao").single().active)

        // 兼容旧 lessons 传参也仅写 reminder / specJson=null
        val legacyLessonOut = exec(
            ctx(),
            "reviews",
            """
            {
              "action": "write",
              "prediction_id": $pid,
              "root_cause": "测试旧参数",
              "detail": "明细",
              "conclusion": "结论",
              "lessons": [{"kind":"rule","text":"仅保留为文字提醒","spec":{"type":"max_special_per_zodiac","max":2}}]
            }
            """.trimIndent(),
        )
        assertFalse(legacyLessonOut.content, legacyLessonOut.isError)
        val latestLesson = db.lessons().all("xinao").last()
        assertEquals("reminder", latestLesson.kind)
        assertNull(latestLesson.specJson)
    }

    @Test
    fun strategyCreateAndReviseActivateImmediatelyWithoutRuleAndHandleLegacyLockedCandidate() = runBlocking {
        // 1. 无 rule JSON 即建即 active + 自动写 L2 event:strategy
        val createOut = exec(
            ctx(),
            "strategy",
            """
            {
              "action": "create",
              "lottery": "xinao",
              "name": "纯统计波色流",
              "summary": "基于红蓝绿遗漏与生肖共现",
              "method": "1. 查看近30期波色遗漏 2. 结合7码生肖走势选号"
            }
            """.trimIndent(),
        )
        assertFalse(createOut.content, createOut.isError)
        val createdRow = strategies.rows().single { it.name == "纯统计波色流" }
        assertEquals("active", createdRow.status)
        assertEquals(1, createdRow.currentVersion)
        assertNull(createdRow.ruleJson)
        val createdVer = strategies.version(createdRow.id, 1)!!
        assertEquals("active", createdVer.status)
        assertNull(createdVer.ruleJson)
        assertNull(createdVer.ruleHash)
        assertEquals("manual", createdVer.mergeMode)

        val createMem = memoryStore.findByTag("dedup:strategy:${createdRow.id}:v1", 10)
        assertEquals(1, createMem.size)
        assertTrue(MemoryLayer.EPISODIC.tag in createMem.single().tags)
        assertTrue("event:strategy" in createMem.single().tags)

        // 2. revise 升版立即 active + 自动写 L2 event:strategy
        val reviseOut = exec(
            ctx(),
            "strategy",
            """
            {
              "action": "revise",
              "strategy_id": ${createdRow.id},
              "method": "1. 改看近50期波色与合数统计",
              "reason": "扩大统计视野"
            }
            """.trimIndent(),
        )
        assertFalse(reviseOut.content, reviseOut.isError)
        val revisedEntity = strategies.getAny(createdRow.id)!!
        assertEquals("active", revisedEntity.status)
        assertEquals(2, revisedEntity.currentVersion)
        assertEquals("active", strategies.version(createdRow.id, 2)!!.status)
        assertEquals(1, memoryStore.findByTag("dedup:strategy:${createdRow.id}:v2", 10).size)

        // 3. 旧库 locked 与 candidate 策略正常可查可改版
        val now = System.currentTimeMillis()
        val lockedId = db.strategies().insert(
            StrategyEntity(
                name = "旧锁定策略",
                lottery = "xinao",
                source = "ai",
                status = "locked",
                currentVersion = 1,
                lockedAt = now,
                createdAt = now,
                updatedAt = now,
            ),
        )
        db.strategyVersions().insert(
            StrategyVersionEntity(
                strategyId = lockedId,
                version = 1,
                status = "locked",
                summary = "旧锁定",
                method = "旧方法",
                ruleJson = """{"k":6}""",
                ruleHash = "legacyhash1",
                author = "ai:old",
                createdAt = now,
            ),
        )
        val candidateId = db.strategies().insert(
            StrategyEntity(
                name = "旧候选策略",
                lottery = "xinao",
                source = "ai",
                status = "candidate",
                currentVersion = 1,
                createdAt = now,
                updatedAt = now,
            ),
        )
        db.strategyVersions().insert(
            StrategyVersionEntity(
                strategyId = candidateId,
                version = 1,
                status = "candidate",
                summary = "旧候选",
                method = "旧候选方法",
                ruleJson = """{"k":8}""",
                ruleHash = "legacyhash2",
                author = "ai:old",
                createdAt = now,
            ),
        )

        val listOut = exec(ctx(), "strategy", """{"action":"list","lottery":"xinao"}""")
        assertFalse(listOut.isError)
        assertTrue(listOut.content.contains("旧锁定策略"))
        assertTrue(listOut.content.contains("旧候选策略"))

        val viewLocked = exec(ctx(), "strategy", """{"action":"view","strategy_id":$lockedId}""")
        assertFalse(viewLocked.isError)
        assertTrue(viewLocked.content.contains("旧方法"))

        val viewCandidate = exec(ctx(), "strategy", """{"action":"view","strategy_id":$candidateId}""")
        assertFalse(viewCandidate.isError)
        assertTrue(viewCandidate.content.contains("旧候选方法"))

        val reviseLocked = exec(
            ctx(),
            "strategy",
            """{"action":"revise","strategy_id":$lockedId,"method":"解除旧锁并更新纯打法","reason":"迁移纯推演"}""",
        )
        assertFalse(reviseLocked.content, reviseLocked.isError)
        assertEquals("active", strategies.getAny(lockedId)!!.status)
        assertEquals(2, strategies.getAny(lockedId)!!.currentVersion)

        val reviseCandidate = exec(
            ctx(),
            "strategy",
            """{"action":"revise","strategy_id":$candidateId,"method":"转正旧候选打法","reason":"迁移纯推演"}""",
        )
        assertFalse(reviseCandidate.content, reviseCandidate.isError)
        assertEquals("active", strategies.getAny(candidateId)!!.status)
        assertEquals(2, strategies.getAny(candidateId)!!.currentVersion)
    }

    @Test
    fun recordPredictionEnforcesFourBaselinesWritesEpisodicMemoryAndBlocksIssueMismatch() = runBlocking {
        // 1. 尚无策略时拦截 (StrategyNotFound)
        val noStratOut = exec(
            ctx(),
            "record_prediction",
            """{"lottery":"xinao","strategy_id":999,"version":1,"special":[1,2],"basis":"测试"}""",
        )
        assertTrue(noStratOut.isError)

        // 2. 创建澳门策略，尝试用于新澳 -> WrongLottery
        val aomenId = strategies.createText("澳门策略", "aomen", "ai", "简介", "做法", "ai:test")
        val wrongLotteryOut = exec(
            ctx(),
            "record_prediction",
            """{"lottery":"xinao","strategy_id":$aomenId,"version":1,"special":[1,2],"basis":"跨彩种测试"}""",
        )
        assertTrue(wrongLotteryOut.isError)
        assertTrue(wrongLotteryOut.content.contains("aomen"))

        // 3. 插入 2 条未命中预测单且不复盘，新工作流不应阻断合法存单
        val xinaoId = strategies.createText("新澳策略", "xinao", "ai", "简介", "做法", "ai:test")
        db.predictions().insert(
            PredictionEntity(
                lottery = "xinao",
                expect = "2026314",
                strategyId = xinaoId,
                strategyVersion = 1,
                scheme = 2,
                picksJson = PicksParser.toJson(Picks(special = listOf(1))),
                specialPool = "1",
                verdict = "miss",
                status = "miss",
                result = "loss",
                actual = 20,
                createdAt = 10L,
            ),
        )
        db.predictions().insert(
            PredictionEntity(
                lottery = "xinao",
                expect = "2026315",
                strategyId = xinaoId,
                strategyVersion = 1,
                scheme = 2,
                picksJson = PicksParser.toJson(Picks(special = listOf(2))),
                specialPool = "2",
                verdict = "miss",
                status = "miss",
                result = "loss",
                actual = 48,
                createdAt = 20L,
            ),
        )
        workflow.recompute("xinao")

        val saveOut = exec(
            ctx(),
            "record_prediction",
            """
            {
              "lottery": "xinao",
              "strategy_id": $xinaoId,
              "version": 1,
              "special": [7, 19, 31],
              "lian_ma": [[6, 9]],
              "lian_xiao": [["牛", "羊"]],
              "basis": "红波与尾数共现支持 07 19 31"
            }
            """.trimIndent(),
        )
        assertFalse(saveOut.content, saveOut.isError)
        val saved = db.predictions().byIssue("xinao", "2026316")!!
        assertNull("combinationId 必须为 null", saved.combinationId)
        assertEquals("红波与尾数共现支持 07 19 31", saved.basisJudgement)
        assertEquals("", saved.basisStrategy)
        assertEquals("", saved.basisSpecial)

        // 自动写入 L2 event:prediction
        val predMems = memoryStore.findByTag("dedup:prediction:${saved.id}", 10)
        assertEquals(1, predMems.size)
        assertTrue(MemoryLayer.EPISODIC.tag in predMems.single().tags)
        assertTrue("event:prediction" in predMems.single().tags)

        // 4. 同期重复存单被 IssueAlreadySaved 拦截
        val dupOut = exec(
            ctx(),
            "record_prediction",
            """{"lottery":"xinao","strategy_id":$xinaoId,"version":1,"special":[8],"basis":"重单"}""",
        )
        assertTrue(dupOut.isError)

        // 5. 跨期推进拦截：回合开始时三分彩 cutoff=20261119001（目标 20261119002），用户确认前开出 20261119002（最新目标推进到 20261119003）
        val sanfenId = strategies.createText("三分策略", "sanfen", "ai", "三分", "三分打法", "ai:test")
        val staleCtx = ctx(sanfenCutoff = "20261119001")
        db.draws().upsertAll(
            listOf(
                DrawEntity(
                    lottery = Lottery.SANFEN.code,
                    expect = "20261119002",
                    openTime = "2026-11-19 00:06:00",
                    codes = "08,09,10,11,12,13,14",
                    zodiacs = "猪,狗,鸡,猴,羊,马,蛇",
                    waves = "08,09,10,11,12,13,14".split(",").joinToString(",") { rules.wave(it.toInt()) },
                ),
            ),
        )
        val mismatchOut = exec(
            staleCtx,
            "record_prediction",
            """{"lottery":"sanfen","strategy_id":$sanfenId,"version":1,"special":[15,27],"basis":"基于20261119001推演20261119002"}""",
        )
        assertTrue("跨期推进必须被 IssueMismatch 拒绝", mismatchOut.isError)
        assertTrue(mismatchOut.content.contains("20261119002") && mismatchOut.content.contains("20261119003"))
        assertNull("被拒绝后绝不能写入新期预测单", db.predictions().byIssue("sanfen", "20261119003"))
    }

    @Test
    fun lotteryStatsSearchMemoryLayerAndRemovedToolsBehaveCorrectly() = runBlocking {
        // 1. lottery_stats 正常工作，拒绝旧动作
        val statsOut = exec(
            ctx(),
            "lottery_stats",
            """{"lottery":"xinao","action":"combos","conditions":[["红波"],["单"]],"window":10}""",
        )
        assertFalse(statsOut.content, statsOut.isError)
        assertTrue(statsOut.content.contains("01 07 13 19 23 29 35 45"))

        for (removedAction in listOf("panel", "overview", "evaluate")) {
            val bad = exec(ctx(), "lottery_stats", """{"lottery":"xinao","action":"$removedAction"}""")
            assertTrue("lottery_stats 不应允许旧动作 $removedAction", bad.isError)
        }

        // 2. backtest / quant 返回未知工具错误
        for (removedTool in listOf("backtest", "quant", "unknown_tool")) {
            val badTool = exec(ctx(), removedTool, """{"lottery":"xinao"}""")
            assertTrue("已移除或未知工具 $removedTool 必须返回 isError=true", badTool.isError)
        }

        // 3. search_memory 按 layer 过滤 (working / episodic / semantic)
        memoryStore.addMemory(
            "红波工作摘要关键字",
            listOf(MemoryLayer.WORKING.tag, "summary", "session:10"),
        )
        contextManager.recordEpisodicEvent(
            eventType = "prediction",
            lottery = "xinao",
            summary = "红波情景记忆关键字",
            dedupKey = "test_ep_1",
        )
        contextManager.recordSemanticLesson(
            lottery = "xinao",
            kind = "lesson",
            text = "红波长期经验关键字",
            lessonId = 501L,
        )

        val workingHits = exec(ctx(), "search_memory", """{"query":"红波","layer":"working","limit":5}""")
        assertFalse(workingHits.isError)
        assertTrue(workingHits.content.contains("红波工作摘要关键字"))
        assertFalse(workingHits.content.contains("红波情景记忆关键字"))
        assertFalse(workingHits.content.contains("红波长期经验关键字"))

        val episodicHits = exec(ctx(), "search_memory", """{"query":"红波","layer":"episodic","limit":5}""")
        assertFalse(episodicHits.isError)
        assertTrue(episodicHits.content.contains("红波情景记忆关键字"))
        assertFalse(episodicHits.content.contains("红波长期经验关键字"))

        val semanticHits = exec(ctx(), "search_memory", """{"query":"红波","layer":"semantic","limit":5}""")
        assertFalse(semanticHits.isError)
        assertTrue(semanticHits.content.contains("红波长期经验关键字"))
        assertFalse(semanticHits.content.contains("红波工作摘要关键字"))

        val badLayer = exec(ctx(), "search_memory", """{"query":"红波","layer":"bogus"}""")
        assertTrue(badLayer.isError)

        // 4. 非法非对象 JsonNode 与 null text 提醒不会崩溃
        val nonObjectInput = tools.execute("draws", mapper.readTree(""""not-an-object""""), ctx())
        assertTrue(nonObjectInput.isError)

        // 5. reviews(write) 对 {"text": null} 不会写入 "null" 字符串
        val settledPid = db.predictions().insert(
            PredictionEntity(
                lottery = "xinao",
                expect = "2026315",
                scheme = 2,
                picksJson = PicksParser.toJson(Picks(special = listOf(1))),
                specialPool = "1",
                verdict = "miss",
                status = "miss",
                result = "loss",
                actual = 48,
                createdAt = 300L,
            ),
        )
        val rv = exec(
            ctx(),
            "reviews",
            """{"action":"write","prediction_id":$settledPid,"root_cause":"rc","detail":"d","conclusion":"c","reminders":[{"text":null},{"text":"有效提醒"}]}""",
        )
        assertFalse(rv.content, rv.isError)
        val active = workflow.activeLessons("xinao")
        assertEquals(listOf("有效提醒"), active.map { it.text })
    }
}
