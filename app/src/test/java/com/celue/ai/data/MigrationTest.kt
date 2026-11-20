package com.celue.ai.data

import com.celue.ai.workflow.LotteryState
import com.celue.ai.workflow.StateEvent
import com.celue.ai.workflow.Verdict
import com.celue.ai.workflow.WorkflowStateMath
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 第 1 → 2 → 3 版：用 sqlite-jdbc 直接跑 Room 迁移，再和导出 schema 逐表比对。 */
class MigrationTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun schema(v: Int) =
        JSONObject(File("schemas/com.celue.ai.data.AppDatabase/$v.json").readText()).getJSONObject("database")

    /** 按某个版本的导出 schema 建一个空库。 */
    private fun create(c: JdbcConnection, version: Int) {
        val db = schema(version)
        val entities = db.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val t = e.getString("tableName")
            c.exec(e.getString("createSql").replace("\${TABLE_NAME}", t))
            val idx = e.optJSONArray("indices") ?: continue
            for (j in 0 until idx.length()) c.exec(idx.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", t))
        }
        val setup = db.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) c.exec(setup.getString(i))
        c.exec("PRAGMA user_version = $version")
    }

    private fun migrate12(c: JdbcConnection) = AppDatabase_AutoMigration_1_2_Impl().migrate(c)

    private fun migrate23(c: JdbcConnection) = Migration2To3.migrate(c)

    private fun migrate34(c: JdbcConnection) = AppDatabase_AutoMigration_3_4_Impl().migrate(c)

    private fun migrate45(c: JdbcConnection) = AppDatabase_AutoMigration_4_5_Impl().migrate(c)

    private fun migrate56(c: JdbcConnection) = Migration5To6.migrate(c)

    private fun migrate67(c: JdbcConnection) = Migration6To7.migrate(c)

    /** FTS5 的虚拟表和它的影子表不是 Room 实体，比对时排除。 */
    private fun tables(c: JdbcConnection): Set<String> =
        c.rows("SELECT name FROM sqlite_master WHERE type = 'table'").map { it["name"] as String }
            .filterNot {
                it.startsWith("sqlite_") || it == "android_metadata" || it == "room_master_table" ||
                    it == "memory_fts" || it.startsWith("memory_fts_")
            }.toSet()

    private fun count(c: JdbcConnection, table: String): Long =
        (c.rows("SELECT COUNT(*) AS n FROM `$table`")[0]["n"] as Number).toLong()

    /** 迁移后每张表的列（名、类型、非空、主键位置）和索引（名、唯一、列）都要和目标版本 schema 一致。 */
    private fun assertMatches(c: JdbcConnection, version: Int) {
        val entities = schema(version).getJSONArray("entities")
        val expectedTables = (0 until entities.length()).map { entities.getJSONObject(it).getString("tableName") }.toSet()
        assertEquals(expectedTables, tables(c))
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val t = e.getString("tableName")
            val pk = e.getJSONObject("primaryKey").getJSONArray("columnNames").let { a -> (0 until a.length()).map { a.getString(it) } }
            val fields = e.getJSONArray("fields")
            val expectedCols = (0 until fields.length()).map { j ->
                val f = fields.getJSONObject(j)
                val name = f.getString("columnName")
                listOf(name, f.getString("affinity"), f.optBoolean("notNull", false), pk.indexOf(name) + 1)
            }.sortedBy { it[0] as String }
            val actualCols = c.rows("PRAGMA table_info(`$t`)").map {
                listOf(it["name"], it["type"], (it["notnull"] as Int) == 1, it["pk"] as Int)
            }.sortedBy { it[0] as String }
            assertEquals("表 $t 的列", expectedCols, actualCols)

            val idx = e.optJSONArray("indices")
            val expectedIdx = (0 until (idx?.length() ?: 0)).map { j ->
                val x = idx!!.getJSONObject(j)
                val cols = x.getJSONArray("columnNames").let { a -> (0 until a.length()).map { a.getString(it) } }
                Triple(x.getString("name"), x.optBoolean("unique", false), cols)
            }.sortedBy { it.first }
            val actualIdx = c.rows("PRAGMA index_list(`$t`)").filter { it["origin"] == "c" }.map { r ->
                val name = r["name"] as String
                Triple(name, (r["unique"] as Int) == 1, c.rows("PRAGMA index_info(`$name`)").sortedBy { it["seqno"] as Int }.map { it["name"] as String })
            }.sortedBy { it.first }
            assertEquals("表 $t 的索引", expectedIdx, actualIdx)
        }
    }

    @Test fun keepsSessionsDrawsUsageAndClearsLedger() {
        val c = JdbcConnection.open(File(tmp.root, "v1.db").path)
        create(c, 1)
        c.exec("INSERT INTO sessions VALUES (1, '第一个', 100, 200), (2, '第二个', 300, 400)")
        c.exec(
            "INSERT INTO messages (id, sessionId, turnId, role, blocksJson, vendorId, model, createdAt, inputTokens, outputTokens, stopReason) VALUES " +
                "(1, 1, 1, 'user', '[{\"t\":\"text\"}]', 'anthropic', 'm', 101, 0, 0, NULL), " +
                "(2, 1, 1, 'assistant', '[]', 'anthropic', 'm', 102, 10, 20, 'end_turn'), " +
                "(3, 2, 2, 'user', '[]', 'deepseek', 'd', 301, 0, 0, NULL)",
        )
        c.exec("INSERT INTO usage (id, day, vendorId, model, inputTokens, outputTokens, cacheRead, cacheWrite, at) VALUES (1, '2026-11-12', 'anthropic', 'm', 10, 20, 0, 0, 102)")
        c.exec("INSERT INTO draws VALUES ('xinao', '2026315', '2026-11-11 21:32:32', '6,9,25,27,33,22,48', '牛,狗,马,龙,狗,鸡,羊', '绿,蓝,蓝,绿,绿,绿,蓝'), ('aomen', '2026315', '2026-11-11 21:32:32', '1,2,3,4,5,6,7', '马,蛇,龙,兔,虎,牛,鼠', '红,红,蓝,蓝,绿,绿,红')")
        c.exec("INSERT INTO strategies VALUES (1, '旧策略', 'all', '摘要', '内容', 'ai', 1, 1)")
        c.exec("INSERT INTO predictions (id, lottery, expect, kind, picks, strategyId, sessionId, note, createdAt, status) VALUES (1, 'xinao', '2026316', '号码', '01,02', 1, 1, '', 1, 'pending')")
        val before = listOf("sessions", "messages", "usage", "draws").associateWith { c.rows("SELECT * FROM $it ORDER BY 1, 2") }

        migrate12(c)

        // 第 2 版的策略/预测/复盘/组合/回测：迁移到第 3 版后必须清空。
        c.exec("INSERT INTO strategy VALUES (1, '旧策略', 'xinao', 'ai', 1, 0, 1, 2)")
        c.exec("INSERT INTO strategy_version VALUES (1, 1, 1, '摘要', '做法', NULL, NULL, '', NULL, NULL, 'ai', 1)")
        c.exec(
            "INSERT INTO prediction (id, lottery, expect, strategyId, strategyVersion, zodiacPool, numberPool, specialPool, " +
                "basisStrategy, basisSpecial, basisJudgement, combinationId, backtestId, vendorId, model, status, actual, rank, " +
                "diagnosisJson, sessionId, createdAt, settledAt) VALUES " +
                "(1, 'xinao', '2026316', 1, 1, '', '', '01,02', '', '', '', NULL, NULL, '', '', 'pending', NULL, NULL, NULL, NULL, 1, NULL)",
        )
        c.exec("INSERT INTO review VALUES (1, 1, '根因', '细节', '[]', '结论', 1, 2)")
        c.exec("INSERT INTO combination VALUES (1, 'xinao', 'h', '{}', 'dv', '1', '2026315', '2026316', '{}', 1)")
        c.exec("INSERT INTO backtest VALUES (1, 'xinao', 'k', '2026315', 'dv', '1', 100, 2, 'h', '{}', 1)")

        migrate23(c)
        migrate34(c)
        migrate45(c)
        migrate56(c)

        for ((t, rows) in before) assertEquals("表 $t 的数据", rows, c.rows("SELECT * FROM $t ORDER BY 1, 2"))
        assertTrue("strategy" !in tables(c) && "prediction" !in tables(c) && "review" !in tables(c))
        assertTrue("backtest 表应在 v5 删除", "backtest" !in tables(c))
        assertTrue("backtest_results 表应在 v6 删除", "backtest_results" !in tables(c))
        for (t in listOf("strategies", "strategy_versions", "predictions", "reviews", "combination", "prediction_plays", "categories", "lessons", "prediction_rejections")) {
            assertEquals("表 $t 应为空", 0L, count(c, t))
        }
        assertEquals("lottery_state 初始有 3 行", 3L, count(c, "lottery_state"))
    }

    @Test fun schemaMatchesRoomExport() {
        val c = JdbcConnection.open(File(tmp.root, "schema.db").path)
        create(c, 1)
        migrate12(c)
        migrate23(c)
        migrate34(c)
        migrate45(c)
        migrate56(c)
        assertMatches(c, 6)
    }

    /** v4 的真实用户数据在 v5 只删旧 backtest 表，其他行原样保留。 */
    @Test fun v4DataSurvivesV5AndBacktestDropped() {
        val c = JdbcConnection.open(File(tmp.root, "v4-data.db").path)
        create(c, 1)
        migrate12(c)
        migrate23(c)
        migrate34(c)
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, lockedAt, lockReviewId, createdAt, updatedAt) VALUES (1, 'v4策略', 'xinao', 'ai', 'active', 1, NULL, NULL, 100, 200)")
        c.exec("INSERT INTO memory (id, summary, tags, sourceSessionId, sourcePredictionId, createdAt) VALUES (1, 'v4记忆', 'xinao', 3, NULL, 100)")
        c.exec("INSERT INTO tool_outputs (id, sessionId, toolName, text, createdAt) VALUES (1, 3, 'quant', 'v4全文', 100)")
        c.exec("INSERT INTO backtest VALUES (1, 'xinao', 'k', '2026315', 'dv', '6', 100, 2, 'h', '{}', 1)")

        migrate45(c)
        migrate56(c)

        assertEquals(1L, count(c, "strategies"))
        assertEquals(1L, count(c, "memory"))
        assertEquals(1L, count(c, "tool_outputs"))
        assertEquals("v4策略", c.rows("SELECT name FROM strategies WHERE id = 1")[0]["name"])
        assertEquals("v4记忆", c.rows("SELECT summary FROM memory WHERE id = 1")[0]["summary"])
        assertEquals("v4全文", c.rows("SELECT text FROM tool_outputs WHERE id = 1")[0]["text"])
        assertTrue("backtest 表应在 v5 删除", "backtest" !in tables(c))
        assertTrue("backtest_results 表应在 v6 删除", "backtest_results" !in tables(c))
        assertMatches(c, 6)
    }

    /** 手机库的副本：gradle 加 -Pcelue.v1db=<路径> 才跑。支持 v1..v5 旧库升 v6，以及当前真实 v6 副本升 v7。 */
    @Test fun realDeviceCopy() {
        val path = System.getProperty("celue.v1db").orEmpty()
        assumeTrue("没给 -Pcelue.v1db，跳过", path.isNotEmpty())
        val work = File(tmp.root, "device.db")
        File(path).copyTo(work)
        listOf("-wal", "-shm").forEach { s -> File(path + s).takeIf { it.exists() }?.copyTo(File(work.path + s)) }
        val c = JdbcConnection.open(work.path)
        val verBefore = (c.rows("PRAGMA user_version")[0].values.first() as Number).toInt()
        val draws = c.rows("SELECT lottery, COUNT(*) AS n FROM draws GROUP BY lottery ORDER BY lottery")
        val sessions = c.rows("SELECT COUNT(*) AS n FROM sessions")

        if (verBefore < 6) {
            migrate12(c)
            migrate23(c)
            migrate34(c)
            migrate45(c)
            migrate56(c)
            assertEquals(draws, c.rows("SELECT lottery, COUNT(*) AS n FROM draws GROUP BY lottery ORDER BY lottery"))
            assertEquals(sessions, c.rows("SELECT COUNT(*) AS n FROM sessions"))
            assertMatches(c, 6)
            println("手机库副本迁移通过：开奖 $draws，会话 $sessions")
            return
        }

        assertEquals(6, verBefore)
        val formalPredBefore = c.rows("SELECT * FROM predictions WHERE id IN (25, 26) ORDER BY id")
        val formalRevBefore = c.rows("SELECT * FROM reviews WHERE id IN (9) ORDER BY id")
        val formalLessBefore = c.rows("SELECT * FROM lessons WHERE id IN (13, 14) ORDER BY id")
        val formalRejBefore = c.rows("SELECT * FROM prediction_rejections WHERE id IN (24) ORDER BY id")
        val predCountBefore = count(c, "predictions")
        val revCountBefore = count(c, "reviews")
        val lessCountBefore = count(c, "lessons")
        val rejCountBefore = count(c, "prediction_rejections")
        val stratCountBefore = count(c, "strategies")
        val verCountBefore = count(c, "strategy_versions")
        val stateBefore = c.rows("SELECT * FROM lottery_state ORDER BY lottery")

        // 执行当前工程的 v6 -> v7 迁移（模拟 RoomOpenHelper 升级并设置 user_version = 7）
        c.exec("PRAGMA foreign_keys = ON")
        migrate67(c)
        c.exec("PRAGMA user_version = 7")
        val verAfter = (c.rows("PRAGMA user_version")[0].values.first() as Number).toInt()
        assertEquals(7, verAfter)

        assertMatches(c, 7)
        assertTrue("categories 表必须在 v7 删除", "categories" !in tables(c))
        assertEquals(draws, c.rows("SELECT lottery, COUNT(*) AS n FROM draws GROUP BY lottery ORDER BY lottery"))
        assertEquals(sessions, c.rows("SELECT COUNT(*) AS n FROM sessions"))

        // 验证正式记录完整保留且无其他业务数据变化
        assertEquals(predCountBefore, count(c, "predictions"))
        assertEquals(revCountBefore, count(c, "reviews"))
        assertEquals(lessCountBefore, count(c, "lessons"))
        assertEquals(rejCountBefore, count(c, "prediction_rejections"))
        assertEquals(stratCountBefore, count(c, "strategies"))
        assertEquals(verCountBefore, count(c, "strategy_versions"))
        assertEquals(formalPredBefore, c.rows("SELECT * FROM predictions WHERE id IN (25, 26) ORDER BY id"))
        assertEquals(formalRevBefore, c.rows("SELECT * FROM reviews WHERE id IN (9) ORDER BY id"))
        assertEquals(formalLessBefore, c.rows("SELECT * FROM lessons WHERE id IN (13, 14) ORDER BY id"))
        assertEquals(formalRejBefore, c.rows("SELECT * FROM prediction_rejections WHERE id IN (24) ORDER BY id"))

        // 验证 integrity_check 与 foreign_key_check
        val integrity = c.rows("PRAGMA integrity_check").map { it.values.first() }
        val fkCheck = c.rows("PRAGMA foreign_key_check")
        assertEquals(listOf("ok"), integrity)
        assertTrue("foreign_key_check 应无异常: $fkCheck", fkCheck.isEmpty())

        // 计算并比对 xinao / aomen 迁移后 lottery_state 与 WorkflowStateMath.fold()
        fun foldFor(lot: String): LotteryState {
            val rows = c.rows(
                "SELECT id, expect, scheme, verdict, strategyId, switched FROM predictions " +
                    "WHERE lottery = '$lot' AND scheme = 2 AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY expect, id",
            )
            val events = mutableListOf<StateEvent>()
            for (r in rows) {
                if ((r["switched"] as Number).toInt() != 0) events += StateEvent.Switched
                val verdict = r["verdict"] as? String
                val sid = (r["strategyId"] as? Number)?.toLong()
                if (verdict != null && sid != null) {
                    val v = when (verdict) {
                        "reward" -> Verdict.REWARD
                        "punishment" -> Verdict.PUNISHMENT
                        else -> null
                    }
                    if (v != null) events += StateEvent.Judged(v, sid)
                }
            }
            return WorkflowStateMath.fold(events)
        }

        val stateAfter = c.rows("SELECT * FROM lottery_state ORDER BY lottery")
        val actualStates = stateAfter.associate { row ->
            (row["lottery"] as String) to LotteryState(
                losingStreak = (row["losingStreak"] as Number).toInt(),
                mustSwitch = (row["mustSwitch"] as Number).toInt() != 0,
                originalStrategyId = (row["originalStrategyId"] as? Number)?.toLong(),
            )
        }
        val expectedXinao = foldFor("xinao")
        val expectedAomen = foldFor("aomen")
        val expectedSanfen = foldFor("sanfen")

        println("[V6->V7] path=$path verBefore=$verBefore verAfter=$verAfter")
        println("[V6->V7] counts before: pred=$predCountBefore rev=$revCountBefore less=$lessCountBefore rej=$rejCountBefore strat=$stratCountBefore ver=$verCountBefore")
        println("[V6->V7] integrity=$integrity fkCheck=$fkCheck")
        println("[V6->V7] stateBefore=$stateBefore")
        println("[V6->V7] stateAfter=$stateAfter")
        println("[V6->V7] xinao actual=${actualStates["xinao"]} vs fold=$expectedXinao")
        println("[V6->V7] aomen actual=${actualStates["aomen"]} vs fold=$expectedAomen")
        println("[V6->V7] sanfen actual=${actualStates["sanfen"]} vs fold=$expectedSanfen")

        assertEquals("xinao 状态必须与正式预测事件折叠结果一致", expectedXinao, actualStates["xinao"])
        assertEquals("aomen 状态必须与正式预测事件折叠结果一致", expectedAomen, actualStates["aomen"])
        assertEquals("sanfen 状态必须与正式预测事件折叠结果一致", expectedSanfen, actualStates["sanfen"])
    }

    @Test fun v5ToV6KeepsHistoryAndAddsWorkflow() {
        val c = JdbcConnection.open(File(tmp.root, "v5.db").path)
        create(c, 5)
        // v5 库插两条旧策略（xinao/aomen）、一条旧预测、一条 backtest_results
        c.exec(
            "INSERT INTO strategies (id, name, lottery, source, status, currentVersion, lockedAt, lockReviewId, createdAt, updatedAt) VALUES " +
                "(1, '新澳策略', 'xinao', 'ai', 'active', 1, NULL, NULL, 100, 200), " +
                "(2, '澳门策略', 'aomen', 'ai', 'active', 1, NULL, NULL, 300, 400)",
        )
        c.exec(
            "INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, ruleJson, ruleHash, searchId, backtestId, reason, fromReviewId, author, lockedAt, lockReviewId, createdAt) VALUES " +
                "(1, 1, 1, 'active', '摘要1', '做法1', '{}', 'h1', NULL, NULL, '', NULL, 'ai', NULL, NULL, 100), " +
                "(2, 2, 1, 'active', '摘要2', '做法2', '{}', 'h2', NULL, NULL, '', NULL, 'ai', NULL, NULL, 300)",
        )
        c.exec(
            "INSERT INTO predictions (id, lottery, expect, strategyId, strategyVersion, attempt, isLatest, supersededBy, supersededAt, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, combinationId, playsJson, picksJson, resultsJson, netScoreMilli, cumulativeScoreMilli, drawdownMilli, maxDrawdownMilli, result, status, actual, rank, diagnosisJson, searchId, backtestId, vendorId, model, sessionId, createdAt, settledAt) VALUES " +
                "(1, 'xinao', '2026001', 1, 1, 1, 1, NULL, NULL, '', '', '01,02', '', '', '', NULL, '[]', '[]', NULL, 0, NULL, NULL, NULL, 'pending', 'pending', NULL, NULL, NULL, NULL, NULL, '', '', NULL, 100, NULL)",
        )
        c.exec(
            "INSERT INTO backtest_results (id, searchId, lottery, ruleHash, configHash, dataVersion, engineVersion, splitMode, splitPolicyJson, trainNetMilli, validationNetMilli, testNetMilli, trainPeakMilli, validationPeakMilli, testPeakMilli, trainMaxDrawdownMilli, validationMaxDrawdownMilli, testMaxDrawdownMilli, trainValid, validationValid, testValid, neighborhoodJson, segmentsJson, gameplayJson, reportJson, passed, rejectReason, createdAt) VALUES " +
                "(1, 1, 'xinao', 'h', 'c', 'dv', 1, '3way', '{}', 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, NULL, '{}', '{}', '{}', 1, NULL, 100)",
        )
        c.exec("INSERT INTO sessions VALUES (1, 'v5会话', 100, 200)")

        migrate56(c)

        // 两个“未分类”大类
        val categories = c.rows("SELECT * FROM categories ORDER BY id")
        assertEquals(2, categories.size)
        assertEquals(setOf("xinao", "aomen"), categories.map { it["lottery"] as String }.toSet())
        assertTrue(categories.all { it["name"] == "未分类" })

        // 策略 categoryId 有值
        val s1 = (c.rows("SELECT categoryId FROM strategies WHERE id = 1")[0]["categoryId"] as Number).toLong()
        val s2 = (c.rows("SELECT categoryId FROM strategies WHERE id = 2")[0]["categoryId"] as Number).toLong()
        val cXinao = (c.rows("SELECT id FROM categories WHERE lottery = 'xinao'")[0]["id"] as Number).toLong()
        val cAomen = (c.rows("SELECT id FROM categories WHERE lottery = 'aomen'")[0]["id"] as Number).toLong()
        assertEquals(cXinao, s1)
        assertEquals(cAomen, s2)

        // 版本 mergeMode='manual'
        val versions = c.rows("SELECT mergeMode FROM strategy_versions")
        assertTrue(versions.all { it["mergeMode"] == "manual" })

        // 旧预测 scheme=1/verdict=null
        val p = c.rows("SELECT scheme, verdict, switched FROM predictions WHERE id = 1")[0]
        assertEquals(1, (p["scheme"] as Number).toInt())
        assertEquals(null, p["verdict"])
        assertEquals(0, (p["switched"] as Number).toInt())

        // lottery_state 3 行
        assertEquals(3L, count(c, "lottery_state"))

        // backtest_results 不存在
        assertTrue("backtest_results 不应在 v6 存在", "backtest_results" !in tables(c))

        assertMatches(c, 6)
    }

    @Test fun dropsCategoriesAndRecreatesLotteryStateInV7() {
        val c = JdbcConnection.open(File(tmp.root, "v6.db").path)
        create(c, 6)
        c.exec("INSERT INTO categories VALUES (1, 'xinao', '追热', 'note', 100)")
        c.exec("INSERT INTO lottery_state VALUES ('xinao', 2, 1, 1, 200)")

        migrate67(c)

        assertTrue("categories 不应在 v7 存在", "categories" !in tables(c))
        assertEquals(3L, count(c, "lottery_state"))

        // lottery_state 列检查
        val cols = c.rows("PRAGMA table_info(`lottery_state`)").map { it["name"] as String }
        assertTrue("originalStrategyId 应在 lottery_state 中", "originalStrategyId" in cols)
        assertTrue("originalCategoryId 不应在 lottery_state 中", "originalCategoryId" !in cols)

        assertMatches(c, 7)
    }

    @Test fun v6ToV7RebuildsLotteryStateFromFormalPredictionsOnly() {
        val c = JdbcConnection.open(File(tmp.root, "v6-events.db").path)
        create(c, 6)
        c.exec("INSERT INTO lottery_state VALUES ('xinao', 0, 0, NULL, 100), ('aomen', 0, 0, NULL, 100)")

        fun insertPred(
            id: Long,
            lottery: String,
            expect: String,
            strategyId: Long?,
            scheme: Int,
            verdict: String?,
            vendorId: String,
            switched: Int = 0,
        ) {
            val sidSql = strategyId?.toString() ?: "NULL"
            val vSql = verdict?.let { "'$it'" } ?: "NULL"
            c.exec(
                "INSERT INTO predictions (id, lottery, expect, strategyId, strategyVersion, attempt, isLatest, " +
                    "zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, " +
                    "netScoreMilli, result, status, vendorId, model, createdAt, scheme, verdict, switched) VALUES " +
                    "($id, '$lottery', '$expect', $sidSql, 1, 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, 'pending', 'pending', '$vendorId', 'm', $id, $scheme, $vSql, $switched)",
            )
        }

        // xinao: 2 条 mock 惩戒（必须排除） + 1 条空 vendorId 正式惩戒（必须保留 -> streak=1, orig=11）
        insertPred(1, "xinao", "2026001", 10L, 2, "punishment", "mock")
        insertPred(2, "xinao", "2026002", 10L, 2, "punishment", "mock")
        insertPred(3, "xinao", "2026003", 11L, 2, "punishment", "")

        // aomen: 2 条正式惩戒（触发 mustSwitch -> streak=2, mustSwitch=1, orig=22） + 1 条 scheme=1（必须忽略）
        insertPred(4, "aomen", "2026001", 21L, 2, "punishment", "custom")
        insertPred(5, "aomen", "2026002", 22L, 2, "punishment", "deepseek")
        insertPred(6, "aomen", "2026003", 23L, 1, "reward", "custom")

        // 非基础彩种 hk：先 Switched 再惩戒 -> streak=1, mustSwitch=0, orig=31
        insertPred(7, "hk", "2026001", 30L, 2, "punishment", "custom")
        insertPred(8, "hk", "2026002", 31L, 2, "punishment", "custom", switched = 1)

        migrate67(c)
        assertMatches(c, 7)

        val rows = c.rows("SELECT lottery, losingStreak, mustSwitch, originalStrategyId FROM lottery_state ORDER BY lottery")
            .associateBy { it["lottery"] as String }
        assertEquals(setOf("aomen", "hk", "sanfen", "xinao"), rows.keys)

        assertEquals(1, (rows["xinao"]!!["losingStreak"] as Number).toInt())
        assertEquals(0, (rows["xinao"]!!["mustSwitch"] as Number).toInt())
        assertEquals(11L, (rows["xinao"]!!["originalStrategyId"] as Number).toLong())

        assertEquals(2, (rows["aomen"]!!["losingStreak"] as Number).toInt())
        assertEquals(1, (rows["aomen"]!!["mustSwitch"] as Number).toInt())
        assertEquals(22L, (rows["aomen"]!!["originalStrategyId"] as Number).toLong())

        assertEquals(1, (rows["hk"]!!["losingStreak"] as Number).toInt())
        assertEquals(0, (rows["hk"]!!["mustSwitch"] as Number).toInt())
        assertEquals(31L, (rows["hk"]!!["originalStrategyId"] as Number).toLong())

        assertEquals(0, (rows["sanfen"]!!["losingStreak"] as Number).toInt())
        assertEquals(0, (rows["sanfen"]!!["mustSwitch"] as Number).toInt())
        assertEquals(null, rows["sanfen"]!!["originalStrategyId"])
    }
}
