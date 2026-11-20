package com.celue.ai.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 按玩法/层级聚合不依赖 JSON1：用第 3 版 schema 在 sqlite-jdbc 上直接验。 */
class PredictionPlaysTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun v3(): JdbcConnection {
        val c = JdbcConnection.open(File(tmp.root, "v3.db").path)
        val db = JSONObject(File("schemas/com.celue.ai.data.AppDatabase/3.json").readText()).getJSONObject("database")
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

    @Test
    fun aggregationSqlDoesNotDependOnJson1() {
        assertFalse(PREDICTION_PLAY_TOTALS.lowercase().contains("json_"))
    }

    @Test
    fun totalsGroupByPlayAndLevel() {
        val c = v3()
        c.exec(
            "INSERT INTO prediction_plays (predictionId, play, level, picksJson, lineCount, hitCount, netScoreMilli) VALUES " +
                "(1, 'special', 0, '[]', 10, 1, 47000), " +
                "(1, 'lianXiao', 2, '[]', 3, 1, 3500), " +
                "(2, 'special', 0, '[]', 10, 0, -10000)",
        )
        val rows = c.rows(PREDICTION_PLAY_TOTALS).associateBy { it["play"] as String }
        assertEquals(2, rows.size)
        val special = rows.getValue("special")
        assertEquals(1L, (special["hits"] as Number).toLong())
        assertEquals(20L, (special["lines"] as Number).toLong())
        assertEquals(37000L, (special["net"] as Number).toLong())
        val lianXiao = rows.getValue("lianXiao")
        assertEquals(1L, (lianXiao["hits"] as Number).toLong())
        assertEquals(3L, (lianXiao["lines"] as Number).toLong())
        assertEquals(3500L, (lianXiao["net"] as Number).toLong())
        assertEquals(2L, (lianXiao["level"] as Number).toLong())
    }

    @Test
    fun json1ProbeOnSqliteJdbc() {
        val c = v3()
        assertTrue(JsonSupport.hasJson1(c))
    }
}
