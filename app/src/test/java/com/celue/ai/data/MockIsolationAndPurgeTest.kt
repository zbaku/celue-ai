package com.celue.ai.data

import com.celue.ai.ai.AutoReviewPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MockIsolationAndPurgeTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun createDb(): JdbcConnection {
        val c = JdbcConnection.open(File(tmp.root, "test_${System.nanoTime()}.db").path)
        c.exec("PRAGMA foreign_keys = ON;")
        val schemaFile = File("app/schemas/com.celue.ai.data.AppDatabase/7.json")
        val fallbackFile = File("schemas/com.celue.ai.data.AppDatabase/7.json")
        val file = if (schemaFile.exists()) schemaFile else fallbackFile
        val db = JSONObject(file.readText()).getJSONObject("database")
        val entities = db.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val t = e.getString("tableName")
            c.exec(e.getString("createSql").replace("\${TABLE_NAME}", t))
            val idx = e.optJSONArray("indices") ?: continue
            for (j in 0 until idx.length()) {
                c.exec(idx.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", t))
            }
        }
        return c
    }

    // ── 验收测试 1：策略列表隔离 ──
    @Test
    fun test1_formalStrategyListExcludesMock() {
        val c = createDb()
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, createdAt, updatedAt) VALUES (1, '用户策略', 'xinao', 'user', 'active', 1, 100, 100)")
        c.exec("INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, reason, author, createdAt) VALUES (1, 1, 1, 'active', 's', 'm', 'r', 'u', 100)")

        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, createdAt, updatedAt) VALUES (2, '正式AI策略', 'xinao', 'ai', 'active', 1, 200, 200)")
        c.exec("INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, reason, author, createdAt) VALUES (2, 2, 1, 'active', 's', 'm', 'r', 'ai', 200)")

        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, createdAt, updatedAt) VALUES (3, '测试Mock策略', 'xinao', 'mock', 'active', 1, 300, 300)")
        c.exec("INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, reason, author, createdAt) VALUES (3, 3, 1, 'active', 's', 'm', 'r', 'mock', 300)")

        val formalSql = StrategyDao.ROW_SQL + " ORDER BY s.id"
        val rows = c.rows(formalSql)
        assertEquals(2, rows.size)
        assertEquals(1L, (rows[0]["id"] as Number).toLong())
        assertEquals("user", rows[0]["source"])
        assertEquals(2L, (rows[1]["id"] as Number).toLong())
        assertEquals("ai", rows[1]["source"])

        // 管理专用查询可以看到全部包括 mock
        val allSql = StrategyDao.BASE_ROW_SQL + " ORDER BY s.id"
        val allRows = c.rows(allSql)
        assertEquals(3, allRows.size)
    }

    // ── 验收测试 2：策略详情防穿透 ──
    @Test
    fun test2_strategyDetailPreventsBypass() {
        val c = createDb()
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, createdAt, updatedAt) VALUES (1, '正式AI', 'xinao', 'ai', 'active', 1, 100, 100)")
        c.exec("INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, reason, author, createdAt) VALUES (1, 1, 1, 'active', 's', 'm', 'r', 'ai', 100)")
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, createdAt, updatedAt) VALUES (2, 'Mock', 'xinao', 'mock', 'active', 1, 200, 200)")
        c.exec("INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, reason, author, createdAt) VALUES (2, 2, 1, 'active', 's', 'm', 'r', 'mock', 200)")

        val formalRowSql = StrategyDao.ROW_SQL + " AND s.id = ?"
        c.jdbc.prepareStatement(formalRowSql).use { ps ->
            ps.setLong(1, 1L)
            ps.executeQuery().use { rs -> assertTrue(rs.next()) }
        }
        c.jdbc.prepareStatement(formalRowSql).use { ps ->
            ps.setLong(1, 2L)
            ps.executeQuery().use { rs -> assertFalse(rs.next()) } // mock 无法通过 ID 穿透获取
        }
    }

    // ── 验收测试 3 & 4：预测读取与历史分析隔离 ──
    @Test
    fun test3_and_4_predictionQueriesExcludeMock() {
        val c = createDb()
        // 插入正式预测 1 (custom)
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(1, 'xinao', '2026310', 2, 'reward', 'win', 'hit', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, 'custom', 'mock-model', 100)")
        // 插入测试预测 2 (mock)
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(2, 'xinao', '2026311', 2, 'punishment', 'loss', 'miss', 1, 1, '', '', '02', '', '', '', '[]', '[]', 0, 'mock', 'mock-model', 200)")
        // 插入待开奖预测 3 (mock pending)
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(3, 'xinao', '2026312', 2, null, 'pending', 'pending', 1, 1, '', '', '03', '', '', '', '[]', '[]', 0, 'mock', 'mock-model', 300)")

        // all() 过滤
        val allSql = "SELECT * FROM predictions WHERE isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock')"
        val allRows = c.rows(allSql)
        assertEquals(1, allRows.size)
        assertEquals(1L, (allRows[0]["id"] as Number).toLong())

        // pending() 过滤
        val pendingSql = "SELECT * FROM predictions WHERE status = 'pending' AND isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock')"
        val pendingRows = c.rows(pendingSql)
        assertTrue(pendingRows.isEmpty()) // mock pending 不进入自动对奖

        // workflowRows() 过滤
        val wfSql = "SELECT * FROM predictions WHERE lottery = 'xinao' AND scheme = 2 AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY expect, id"
        val wfRows = c.rows(wfSql)
        assertEquals(1, wfRows.size)
        assertEquals(1L, (wfRows[0]["id"] as Number).toLong())

        // previousJudged() 过滤
        val prevSql = "SELECT * FROM predictions WHERE lottery = 'xinao' AND verdict IS NOT NULL AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY expect DESC, id DESC LIMIT 1"
        val prevRows = c.rows(prevSql)
        assertEquals(1, prevRows.size)
        assertEquals(1L, (prevRows[0]["id"] as Number).toLong()) // 排除 mock 预测 2
    }

    // ── 验收测试 8：AutoReviewPolicy 排除 mock 预测 ──
    @Test
    fun test8_autoReviewPolicyExcludesMock() {
        val p1 = PredictionEntity(
            id = 1, lottery = "xinao", expect = "2026310", scheme = 2,
            zodiacPool = "", numberPool = "", specialPool = "01",
            verdict = "punishment", result = "loss", status = "miss",
            vendorId = "custom", model = "mock-model", createdAt = 1000L,
        )
        val p2 = PredictionEntity(
            id = 2, lottery = "xinao", expect = "2026311", scheme = 2,
            zodiacPool = "", numberPool = "", specialPool = "02",
            verdict = "punishment", result = "loss", status = "miss",
            vendorId = "mock", model = "mock-model", createdAt = 2000L,
        )
        val picked = AutoReviewPolicy.pick(listOf(p1, p2), emptySet(), emptySet(), since = 0L)
        assertEquals(1, picked.size)
        assertEquals(1L, picked[0].id)
        assertEquals("custom", picked[0].vendorId)
    }

    // ── AutoReview 历史数据兼容性：NULL / 空字符串 / 正式厂商 / mock 四种情况与 DAO 一致性 ──
    @Test
    fun test8b_autoReviewHistoryCompatibilityAllVendorIdCases() {
        val c = JdbcConnection.open(File(tmp.root, "legacy_autoreview_${System.nanoTime()}.db").path)
        c.exec("""
            CREATE TABLE predictions (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                lottery TEXT NOT NULL,
                expect TEXT NOT NULL,
                scheme INTEGER NOT NULL DEFAULT 1,
                isLatest INTEGER NOT NULL,
                specialPool TEXT NOT NULL,
                verdict TEXT,
                result TEXT NOT NULL,
                status TEXT NOT NULL,
                vendorId TEXT,
                model TEXT NOT NULL,
                createdAt INTEGER NOT NULL
            )
        """.trimIndent())
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, isLatest, specialPool, verdict, result, status, vendorId, model, createdAt) VALUES " +
            "(1, 'xinao', '2026301', 2, 1, '01', 'punishment', 'loss', 'miss', NULL, '', 100)")
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, isLatest, specialPool, verdict, result, status, vendorId, model, createdAt) VALUES " +
            "(2, 'xinao', '2026302', 2, 1, '02', 'punishment', 'loss', 'miss', '', '', 200)")
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, isLatest, specialPool, verdict, result, status, vendorId, model, createdAt) VALUES " +
            "(3, 'xinao', '2026303', 2, 1, '03', 'punishment', 'loss', 'miss', 'custom', 'custom-model', 300)")
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, isLatest, specialPool, verdict, result, status, vendorId, model, createdAt) VALUES " +
            "(4, 'xinao', '2026304', 2, 1, '04', 'punishment', 'loss', 'miss', 'mock', 'mock-model', 400)")

        // 1. 验证 PredictionDao.all() SQL 过滤结果：返回 1(NULL)、2('')、3('custom')，排除 4('mock')
        val daoRows = c.rows("SELECT * FROM predictions WHERE isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY createdAt DESC")
        assertEquals(listOf(3L, 2L, 1L), daoRows.map { (it["id"] as Number).toLong() })

        // 2. 映射到实体（NULL 按 Room/历史兼容兜底为空字符串）后验证 AutoReviewPolicy.pick() 与 DAO 完全一致
        fun mapRow(r: Map<String, Any?>) = PredictionEntity(
            id = (r["id"] as Number).toLong(),
            lottery = r["lottery"] as String,
            expect = r["expect"] as String,
            scheme = (r["scheme"] as Number).toInt(),
            isLatest = (r["isLatest"] as Number).toInt() != 0,
            specialPool = r["specialPool"] as String,
            verdict = r["verdict"] as String?,
            result = r["result"] as String,
            status = r["status"] as String,
            vendorId = (r["vendorId"] as? String) ?: "",
            model = r["model"] as String,
            createdAt = (r["createdAt"] as Number).toLong(),
        )
        val daoEntities = daoRows.map(::mapRow)
        val allEntitiesIncludingMock = c.rows("SELECT * FROM predictions ORDER BY createdAt DESC").map(::mapRow)

        val pickedFromDao = AutoReviewPolicy.pick(daoEntities, emptySet(), emptySet(), since = 0L, limit = 10)
        val pickedFromAll = AutoReviewPolicy.pick(allEntitiesIncludingMock, emptySet(), emptySet(), since = 0L, limit = 10)
        assertEquals(listOf(3L, 2L, 1L), pickedFromDao.map { it.id })
        assertEquals(pickedFromDao.map { it.id }, pickedFromAll.map { it.id })

        // 3. 验证 NULL(映射为空串)与空字符串在 AutoReviewPolicy.reviewer() 中走 currentVendor/currentModel 兜底
        val keys = setOf("deepseek", "custom")
        val entityNull = pickedFromAll.first { it.id == 1L }
        val entityBlank = pickedFromAll.first { it.id == 2L }
        val entityFormal = pickedFromAll.first { it.id == 3L }
        assertEquals("deepseek" to "deepseek-v4-pro", AutoReviewPolicy.reviewer(entityNull, { it in keys }, "deepseek", "deepseek-v4-pro"))
        assertEquals("deepseek" to "deepseek-v4-pro", AutoReviewPolicy.reviewer(entityBlank, { it in keys }, "deepseek", "deepseek-v4-pro"))
        assertEquals("custom" to "custom-model", AutoReviewPolicy.reviewer(entityFormal, { it in keys }, "deepseek", "deepseek-v4-pro"))
    }

    // ── 验收测试 10, 11, 12：Lesson 四分类正式业务读取规则 ──
    @Test
    fun test10_11_12_lessonFourCategoryResolution() {
        val c = createDb()
        // 场景 1：用户手动录入的正式 Lesson (createdReviewId 为 NULL)
        c.exec("INSERT INTO lessons (id, lottery, kind, text, active, triggerCount, createdReviewId, createdAt) VALUES (1, 'xinao', 'rule', '手动硬规则', 1, 0, NULL, 100)")

        // 场景 2：正式复盘沉淀的 Lesson (关联 Prediction 1 为 custom)
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(1, 'xinao', '2026310', 2, 'reward', 'win', 'hit', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, 'custom', 'm', 100)")
        c.exec("INSERT INTO reviews (id, predictionId, kind, decision, rootCause, detail, measuresJson, conclusion, createdAt, updatedAt) VALUES (10, 1, 'win', 'keep', 'rc', 'd', '[]', 'c', 100, 100)")
        c.exec("INSERT INTO lessons (id, lottery, kind, text, active, triggerCount, createdReviewId, createdAt) VALUES (2, 'xinao', 'rule', '正式复盘硬规则', 1, 0, 10, 200)")

        // 场景 3：测试复盘产生的 mock Lesson (关联 Prediction 2 为 mock)
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(2, 'xinao', '2026311', 2, 'punishment', 'loss', 'miss', 1, 1, '', '', '02', '', '', '', '[]', '[]', 0, 'mock', 'm', 200)")
        c.exec("INSERT INTO reviews (id, predictionId, kind, decision, rootCause, detail, measuresJson, conclusion, createdAt, updatedAt) VALUES (20, 2, 'loss', 'keep', 'rc', 'd', '[]', 'c', 200, 200)")
        c.exec("INSERT INTO lessons (id, lottery, kind, text, active, triggerCount, createdReviewId, createdAt) VALUES (3, 'xinao', 'rule', '测试Mock规则', 1, 0, 20, 300)")

        // 场景 4：关联已断裂的孤儿 Lesson (createdReviewId = 999 对应 review 不存在)
        c.exec("INSERT INTO lessons (id, lottery, kind, text, active, triggerCount, createdReviewId, createdAt) VALUES (4, 'xinao', 'rule', '孤儿断裂规则', 1, 0, 999, 400)")

        // 正式业务读取 SQL
        val formalLessonSql = """
            SELECT l.* FROM lessons l
            LEFT JOIN reviews r ON r.id = l.createdReviewId
            LEFT JOIN predictions p ON p.id = r.predictionId
            WHERE l.lottery = 'xinao' 
              AND l.active = 1
              AND (
                l.createdReviewId IS NULL
                OR
                (r.id IS NOT NULL AND p.id IS NOT NULL AND (p.vendorId IS NULL OR p.vendorId != 'mock'))
              )
            ORDER BY l.id
        """.trimIndent()
        val activeFormal = c.rows(formalLessonSql)
        assertEquals(2, activeFormal.size)
        // 场景 1 正常放行
        assertEquals(1L, (activeFormal[0]["id"] as Number).toLong())
        assertEquals("手动硬规则", activeFormal[0]["text"])
        // 场景 2 正常放行
        assertEquals(2L, (activeFormal[1]["id"] as Number).toLong())
        assertEquals("正式复盘硬规则", activeFormal[1]["text"])
        // 场景 3 (mock) 与 场景 4 (孤儿) 均被安全排除出正式 AI 决策

        // 人工管理全量读取 (allLessons) 依然能够完整查看所有 4 条
        val allLessons = c.rows("SELECT * FROM lessons WHERE lottery = 'xinao' ORDER BY id")
        assertEquals(4, allLessons.size)
    }

    // ── 验收测试 13：SQL NULL 三值逻辑安全谓词验证 ──
    @Test
    fun test13_sqlNullThreeValuedLogicCompatTest() {
        val c = createDb()
        // 模拟老版本允许 NULL 的预测单
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(1, 'xinao', '2026001', 1, null, 'win', 'hit', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, 'custom', 'm', 100)")
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(2, 'xinao', '2026002', 1, null, 'win', 'hit', 1, 1, '', '', '02', '', '', '', '[]', '[]', 0, 'mock', 'm', 200)")

        // 验证标准谓词 (vendorId IS NULL OR vendorId != 'mock')
        val rows = c.rows("SELECT * FROM predictions WHERE (vendorId IS NULL OR vendorId != 'mock')")
        assertEquals(1, rows.size)
        assertEquals(1L, (rows[0]["id"] as Number).toLong())
    }

    // ── 验收测试 14 & 第二阶段独立测试库验证：定向清理与多彩种状态自愈 ──
    @Test
    fun test14_directionalPurgeAndMultiLotteryStateHeal() {
        val c = createDb()
        // 注入新澳测试数据：预测 23, 24 (mock)，复盘 8，经验 10 (mock)，玩法，拒绝 23
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, createdAt, updatedAt) VALUES (15, '测试策略', 'xinao', 'mock', 'active', 1, 100, 100)")
        c.exec("INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, reason, author, createdAt) VALUES (15, 15, 1, 'active', 's', 'm', 'r', 'm', 100)")
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(23, 'xinao', '2026314', 2, 'punishment', 'loss', 'miss', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, 'mock', 'mock-model', 100)")
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(24, 'xinao', '2026315', 2, 'punishment', 'loss', 'miss', 1, 1, '', '', '02', '', '', '', '[]', '[]', 0, 'mock', 'mock-model', 200)")
        c.exec("INSERT INTO prediction_plays (predictionId, play, level, picksJson, lineCount, hitCount, netScoreMilli) VALUES (23, 'special', 0, '[]', 1, 0, 0)")
        c.exec("INSERT INTO prediction_plays (predictionId, play, level, picksJson, lineCount, hitCount, netScoreMilli) VALUES (24, 'special', 0, '[]', 1, 0, 0)")
        c.exec("INSERT INTO reviews (id, predictionId, kind, decision, rootCause, detail, measuresJson, conclusion, createdAt, updatedAt) VALUES (8, 24, 'loss', 'keep', 'rc', 'd', '[]', 'c', 200, 200)")
        c.exec("INSERT INTO lessons (id, lottery, kind, text, active, triggerCount, createdReviewId, createdAt) VALUES (10, 'xinao', 'rule', '测试经验', 1, 0, 8, 200)")
        c.exec("INSERT INTO prediction_rejections (id, lottery, expect, strategyId, reasonsJson, createdAt) VALUES (23, 'xinao', '2026320', 15, '[\"处于强制换策略大类状态，必须更换不同于「遗漏回补」的大类\"]', 300)")

        // 注入澳门正式数据：预测 26 (custom), 复盘 9, 经验 13, 14, 玩法, 拒绝 24
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(26, 'aomen', '2026320', 2, 'reward', 'win', 'hit', 1, 1, '', '', '03', '', '', '', '[]', '[]', 0, 'custom', 'mock-model', 400)")
        c.exec("INSERT INTO prediction_plays (predictionId, play, level, picksJson, lineCount, hitCount, netScoreMilli) VALUES (26, 'special', 0, '[]', 1, 1, 47000)")
        c.exec("INSERT INTO reviews (id, predictionId, kind, decision, rootCause, detail, measuresJson, conclusion, createdAt, updatedAt) VALUES (9, 26, 'win', 'keep', 'rc', 'd', '[]', 'c', 400, 400)")
        c.exec("INSERT INTO lessons (id, lottery, kind, text, active, triggerCount, createdReviewId, createdAt) VALUES (13, 'aomen', 'rule', '同生肖特码最多选 3 码', 1, 0, 9, 400)")
        c.exec("INSERT INTO lessons (id, lottery, kind, text, active, triggerCount, createdReviewId, createdAt) VALUES (14, 'aomen', 'reminder', '连开三期同尾数后防反转', 1, 0, 9, 400)")
        c.exec("INSERT INTO prediction_rejections (id, lottery, expect, strategyId, reasonsJson, createdAt) VALUES (24, 'aomen', '2026320', 15, '[\"本期已有预测单 #26\"]', 500)")

        // 注入新澳被污染的状态 (mustSwitch = 1)
        c.exec("INSERT INTO lottery_state (lottery, losingStreak, mustSwitch, originalStrategyId, updatedAt) VALUES ('xinao', 2, 1, 15, 200)")

        // 执行带复合业务约束的定向清理
        MockDataCleaner.purgeMockAndHealStates(
            c = c,
            approvedPredIds = listOf(23L, 24L),
            approvedReviewIds = listOf(8L),
            approvedLessonIds = listOf(10L),
            approvedStratIds = listOf(15L),
            approvedRejection23 = true,
        )

        // 验证清理结果：mock 数据被精准清除
        assertEquals(0, c.rows("SELECT * FROM predictions WHERE id IN (23, 24)").size)
        assertEquals(0, c.rows("SELECT * FROM prediction_plays WHERE predictionId IN (23, 24)").size)
        assertEquals(0, c.rows("SELECT * FROM reviews WHERE id = 8").size)
        assertEquals(0, c.rows("SELECT * FROM lessons WHERE id = 10").size)
        assertEquals(0, c.rows("SELECT * FROM prediction_rejections WHERE id = 23").size)
        assertEquals(0, c.rows("SELECT * FROM strategies WHERE id = 15").size)
        assertEquals(0, c.rows("SELECT * FROM strategy_versions WHERE strategyId = 15").size)

        // 验证正式数据 100% 完整保留
        assertEquals(1, c.rows("SELECT * FROM predictions WHERE id = 26").size)
        assertEquals(1, c.rows("SELECT * FROM prediction_plays WHERE predictionId = 26").size)
        assertEquals(1, c.rows("SELECT * FROM reviews WHERE id = 9").size)
        assertEquals(1, c.rows("SELECT * FROM lessons WHERE id = 13").size)
        assertEquals(1, c.rows("SELECT * FROM lessons WHERE id = 14").size)
        assertEquals(1, c.rows("SELECT * FROM prediction_rejections WHERE id = 24").size)

        // 验证无悬空 prediction_plays
        assertEquals(0, c.rows("SELECT * FROM prediction_plays WHERE predictionId NOT IN (SELECT id FROM predictions)").size)

        // 验证状态自愈：新澳状态由剩余正式数据折叠重算（无真实预测，折叠结果为 0 连败，0 换大类）
        val xinaoState = c.rows("SELECT * FROM lottery_state WHERE lottery = 'xinao'")[0]
        assertEquals(0, (xinaoState["losingStreak"] as Number).toInt())
        assertEquals(0, (xinaoState["mustSwitch"] as Number).toInt())
        assertNull(xinaoState["originalStrategyId"])
    }

    // ── 独立测试库任务：正式 Prediction 引用 mock Strategy 时禁止删除策略 ──
    @Test
    fun test_abortStrategyDeletionIfFormalPredictionReferencesIt() {
        val c = createDb()
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, createdAt, updatedAt) VALUES (10, 'Mock策略', 'xinao', 'mock', 'active', 1, 100, 100)")
        // 正式出单 (custom) 引用了该策略
        c.exec("INSERT INTO predictions (id, lottery, expect, strategyId, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(1, 'xinao', '2026320', 10, 2, 'reward', 'win', 'hit', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, 'custom', 'm', 100)")

        try {
            MockDataCleaner.purgeMockAndHealStates(
                c = c,
                approvedPredIds = emptyList(),
                approvedReviewIds = emptyList(),
                approvedLessonIds = emptyList(),
                approvedStratIds = listOf(10L),
            )
            fail("应抛出 IllegalStateException 中止策略删除")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("formal predictions referencing it"))
        }

        // 事务整笔回滚，策略 10 依然存在
        assertEquals(1, c.rows("SELECT * FROM strategies WHERE id = 10").size)
    }

    // ── 独立测试库任务：Rejection 身份核验失败时整笔事务回滚 ──
    @Test
    fun test_rejectionSignatureMismatchRollsBack() {
        val c = createDb()
        // 拒绝记录特征被篡改（如 lottery 变为 aomen）
        c.exec("INSERT INTO prediction_rejections (id, lottery, expect, strategyId, reasonsJson, createdAt) VALUES (23, 'aomen', '2026320', 15, '[\"处于强制换策略大类状态\"]', 300)")

        try {
            MockDataCleaner.purgeMockAndHealStates(
                c = c,
                approvedPredIds = emptyList(),
                approvedReviewIds = emptyList(),
                approvedLessonIds = emptyList(),
                approvedStratIds = emptyList(),
                approvedRejection23 = true,
            )
            fail("应抛出特征不匹配异常")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("signature mismatch"))
        }

        // 事务整笔回滚，记录 23 保持原样
        assertEquals(1, c.rows("SELECT * FROM prediction_rejections WHERE id = 23").size)
    }

    // ── 独立测试库任务：模拟任一步骤异常时完整回滚 ──
    @Test
    fun test_simulatedFailureRollsBackEntireTransaction() {
        val c = createDb()
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, createdAt, updatedAt) VALUES (10, 'Mock策略', 'xinao', 'mock', 'active', 1, 100, 100)")
        c.exec("INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
            "(1, 'xinao', '2026320', 2, 'punishment', 'loss', 'miss', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, 'mock', 'm', 100)")

        // 模拟步骤 2 异常
        try {
            MockDataCleaner.purgeMockAndHealStates(
                c = c,
                approvedPredIds = listOf(1L),
                approvedReviewIds = emptyList(),
                approvedLessonIds = emptyList(),
                approvedStratIds = listOf(10L),
                simulateFailureAtStep = 2,
            )
            fail("应抛出模拟异常")
        } catch (e: RuntimeException) {
            assertEquals("Simulated failure at step 2", e.message)
        }

        // 验证全量回滚：预测 1 和策略 10 均未被删除
        assertEquals(1, c.rows("SELECT * FROM predictions WHERE id = 1").size)
        assertEquals(1, c.rows("SELECT * FROM strategies WHERE id = 10").size)
    }
}
