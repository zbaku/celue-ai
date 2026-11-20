package com.celue.ai.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkflowSchemaQueriesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun v6(): JdbcConnection {
        val c = JdbcConnection.open(File(tmp.root, "v6.db").path)
        val db = JSONObject(File("schemas/com.celue.ai.data.AppDatabase/6.json").readText()).getJSONObject("database")
        val entities = db.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val t = e.getString("tableName")
            c.exec(e.getString("createSql").replace("\${TABLE_NAME}", t))
            val idx = e.optJSONArray("indices") ?: continue
            for (j in 0 until idx.length()) c.exec(idx.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", t))
        }
        return c
    }

    @Test fun categoryScoresQueryHandlesPredictions() {
        val c = v6()
        c.exec("INSERT INTO categories (id, lottery, name, note, createdAt) VALUES (1, 'xinao', '冷门号', '', 100)")
        c.exec("INSERT INTO categories (id, lottery, name, note, createdAt) VALUES (2, 'xinao', '热门号', '', 100)")
        // insert predictions
        c.exec(
            "INSERT INTO predictions (id, lottery, expect, categoryId, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
                "(1, 'xinao', '2026001', 1, 2, 'reward', 'win', 'hit', 1, 1, '', '', '01,02', '', '', '', '[]', '[]', 0, '', '', 100), " +
                "(2, 'xinao', '2026002', 1, 2, 'punishment', 'loss', 'miss', 1, 1, '', '', '01,02', '', '', '', '[]', '[]', 0, '', '', 200), " +
                "(3, 'xinao', '2026003', 1, 2, 'reward', 'win', 'hit', 1, 1, '', '', '01,02', '', '', '', '[]', '[]', 0, '', '', 300)",
        )

        val sql = """
            SELECT c.id AS categoryId, c.name AS name,
              COUNT(CASE WHEN p.verdict IN ('reward', 'punishment') THEN 1 END) AS judged,
              COUNT(CASE WHEN p.verdict = 'reward' THEN 1 END) AS rewards,
              COUNT(CASE WHEN p.verdict = 'punishment' THEN 1 END) AS punishments
            FROM categories c
            LEFT JOIN predictions p ON p.categoryId = c.id AND p.lottery = c.lottery
            WHERE c.lottery = 'xinao'
            GROUP BY c.id, c.name
            ORDER BY c.id
        """.trimIndent()

        val rows = c.rows(sql)
        assertEquals(2, rows.size)

        val cat1 = rows[0]
        assertEquals(1L, (cat1["categoryId"] as Number).toLong())
        assertEquals(3L, (cat1["judged"] as Number).toLong())
        assertEquals(2L, (cat1["rewards"] as Number).toLong())
        assertEquals(1L, (cat1["punishments"] as Number).toLong())

        val cat2 = rows[1]
        assertEquals(2L, (cat2["categoryId"] as Number).toLong())
        assertEquals(0L, (cat2["judged"] as Number).toLong())
        assertEquals(0L, (cat2["rewards"] as Number).toLong())
        assertEquals(0L, (cat2["punishments"] as Number).toLong())
    }

    @Test fun lessonStatsQueryCalculatesJudgedAndRewards() {
        val c = v6()
        c.exec(
            "INSERT INTO predictions (id, lottery, expect, scheme, verdict, result, status, attempt, isLatest, zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, netScoreMilli, vendorId, model, createdAt) VALUES " +
                "(1, 'xinao', '2026001', 2, 'reward', 'win', 'hit', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, '', '', 100), " +
                "(2, 'xinao', '2026002', 2, 'punishment', 'loss', 'miss', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, '', '', 200), " +
                "(3, 'xinao', '2026003', 2, 'hit', 'win', 'hit', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, '', '', 300), " +
                "(4, 'xinao', '2026004', 2, 'miss', 'loss', 'miss', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, '', '', 400), " +
                "(5, 'xinao', '2026005', 2, 'not_played', 'not_played', 'not_played', 1, 1, '', '', '', '', '', '', '[]', '[]', 0, '', '', 500), " +
                "(6, 'xinao', '2026006', 2, 'reward', 'win', 'hit', 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, '', '', 600)",
        )

        val sql = """
            SELECT 
                COALESCE(SUM(CASE WHEN verdict IN ('hit', 'miss', 'reward', 'punishment') THEN 1 ELSE 0 END), 0) AS judged,
                COALESCE(SUM(CASE WHEN verdict IN ('hit', 'reward') THEN 1 ELSE 0 END), 0) AS rewards,
                COALESCE(SUM(CASE WHEN verdict IN ('miss', 'punishment') THEN 1 ELSE 0 END), 0) AS punishments
            FROM predictions
            WHERE lottery = 'xinao'
              AND createdAt >= 150
              AND (NULL IS NULL OR createdAt <= NULL)
              AND (vendorId IS NULL OR vendorId != 'mock')
        """.trimIndent()

        val rows = c.rows(sql)
        assertEquals(1, rows.size)
        assertEquals(4L, (rows[0]["judged"] as Number).toLong())
        assertEquals(2L, (rows[0]["rewards"] as Number).toLong())
        assertEquals(2L, (rows[0]["punishments"] as Number).toLong())
    }

    @Test fun categoryRepresentativeRowsQueryOrder() {
        val c = v6()
        c.exec("INSERT INTO categories (id, lottery, name, note, createdAt) VALUES (1, 'xinao', '冷门号', '', 100)")
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, categoryId, createdAt, updatedAt) VALUES (1, '策略A', 'xinao', 'ai', 'active', 1, 1, 100, 500)")
        c.exec("INSERT INTO strategies (id, name, lottery, source, status, currentVersion, categoryId, createdAt, updatedAt) VALUES (2, '策略B', 'xinao', 'ai', 'active', 1, 1, 100, 800)")
        c.exec("INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, ruleJson, ruleHash, reason, author, createdAt, mergeMode) VALUES (1, 1, 1, 'active', 's', 'm', '{\"a\":1}', 'h1', '', 'ai', 100, 'overlap')")
        c.exec("INSERT INTO strategy_versions (id, strategyId, version, status, summary, method, ruleJson, ruleHash, reason, author, createdAt, mergeMode) VALUES (2, 2, 1, 'active', 's', 'm', '{\"b\":2}', 'h2', '', 'ai', 100, 'coverage')")

        val sql = """
            SELECT c.name AS category, v.ruleJson AS ruleJson, v.mergeMode AS mergeMode
            FROM categories c
            JOIN strategies s ON s.categoryId = c.id
            JOIN strategy_versions v ON v.strategyId = s.id AND v.version = s.currentVersion
            WHERE c.lottery = 'xinao' AND v.ruleJson IS NOT NULL
            ORDER BY s.updatedAt DESC
        """.trimIndent()

        val rows = c.rows(sql)
        assertEquals(2, rows.size)
        assertEquals("{\"b\":2}", rows[0]["ruleJson"])
        assertEquals("coverage", rows[0]["mergeMode"])
    }
}
