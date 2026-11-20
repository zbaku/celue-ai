package com.celue.ai.data

import android.app.Application
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 隔离环境下的真实 Room 自动迁移（v6 -> v7）验收测试：
 * - 通过 @Config(application = Application::class) 禁用真实 App.onCreate()，绝不触碰设备真实 celue.db。
 * - 将独立 v6 数据库复制到 Robolectric 沙盒临时目录，直接调用工程真实的 AppDatabase.build(context)。
 * - 通过真实 Room DAO 查询触发 RoomOpenDelegate 自动选择 Migration6To7 并完成迁移后 Schema 验证。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class RoomAutoMigrationTest {

    private fun isolatedContextAndDbFile(): Pair<Application, File> {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertFalse("不得加载真实 com.celue.ai.App，避免执行 App.onCreate()", context is com.celue.ai.App)
        val targetDb = context.getDatabasePath("celue.db")
        assertFalse("数据库路径不得指向设备真实 /data/ 目录: ${targetDb.absolutePath}", targetDb.absolutePath.startsWith("/data/"))
        targetDb.parentFile?.mkdirs()
        return context to targetDb
    }

    private fun cleanDbFiles(dbFile: File) {
        listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
            File(dbFile.path + suffix).delete()
        }
    }

    @After
    fun tearDown() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        cleanDbFiles(context.getDatabasePath("celue.db"))
    }

    @Test
    fun realDeviceCopyAutoMigration() = runBlocking(Dispatchers.IO) {
        val srcPath = System.getProperty("celue.v1db").orEmpty()
        assumeTrue("未传 -Pcelue.v1db，跳过外部副本 Room 自动迁移测试", srcPath.isNotEmpty())
        val srcFile = File(srcPath)
        assertTrue("外部副本不存在: $srcPath", srcFile.exists())

        val (context, targetDb) = isolatedContextAndDbFile()
        cleanDbFiles(targetDb)
        srcFile.copyTo(targetDb, overwrite = true)
        listOf("-wal", "-shm").forEach { suffix ->
            val sidecar = File(srcPath + suffix)
            if (sidecar.exists() && sidecar.length() > 0L) {
                sidecar.copyTo(File(targetDb.path + suffix), overwrite = true)
            }
        }

        // 1. 迁移前只读检查：确认为 v6 并捕获完整记录快照
        val snapshotTables = listOf(
            "predictions",
            "reviews",
            "lessons",
            "prediction_rejections",
            "strategies",
            "strategy_versions",
            "draws",
            "sessions",
        )
        val beforeSnapshot: Map<String, List<Map<String, Any?>>>
        val predIdsBefore: Set<Long>
        val revIdsBefore: Set<Long>
        val rejIdsBefore: Set<Long>
        SQLiteDatabase.openDatabase(targetDb.path, null, SQLiteDatabase.OPEN_READONLY).use { ro ->
            val verBefore = singleIntPragma(ro, "PRAGMA user_version")
            assertEquals("输入副本必须为 v6", 6, verBefore)
            beforeSnapshot = snapshotTables.associateWith { dumpTable(ro, it) }
            predIdsBefore = beforeSnapshot.getValue("predictions").map { (it["id"] as Number).toLong() }.toSet()
            revIdsBefore = beforeSnapshot.getValue("reviews").map { (it["id"] as Number).toLong() }.toSet()
            rejIdsBefore = beforeSnapshot.getValue("prediction_rejections").map { (it["id"] as Number).toLong() }.toSet()
        }

        // 2. 使用工程真实 AppDatabase.build(context) 打开并由 Room 自动触发 v6 -> v7 迁移与 Schema 校验
        val db = AppDatabase.build(context)
        try {
            val allStates = db.lotteryStates().all().associateBy { it.lottery }
            val xinao = db.lotteryStates().get("xinao")
            val aomen = db.lotteryStates().get("aomen")
            val sanfen = db.lotteryStates().get("sanfen")

            assertNotNull("xinao 状态必须存在", xinao)
            assertEquals(0, xinao!!.losingStreak)
            assertFalse(xinao.mustSwitch)
            assertNull(xinao.originalStrategyId)

            assertNotNull("aomen 状态必须存在", aomen)
            assertEquals(1, aomen!!.losingStreak)
            assertFalse(aomen.mustSwitch)
            assertEquals(17L, aomen.originalStrategyId)

            assertNotNull("sanfen 状态必须存在", sanfen)
            assertEquals(0, sanfen!!.losingStreak)
            assertFalse(sanfen.mustSwitch)
            assertNull(sanfen.originalStrategyId)

            assertEquals(setOf("aomen", "sanfen", "xinao"), allStates.keys)

            // 通过真实 Room DAO 读取正式预测、复盘、经验、拒绝记录
            val xinaoWorkflow = db.predictions().workflowRows("xinao")
            val aomenWorkflow = db.predictions().workflowRows("aomen")
            assertEquals(listOf(25L), xinaoWorkflow.map { it.id })
            assertEquals(listOf(26L), aomenWorkflow.map { it.id })

            // 检查 Room 自身打开后的 SQLite 元数据与完整性
            val writable = db.openHelper.writableDatabase
            val verAfter = writable.query("PRAGMA user_version").use { c ->
                c.moveToFirst()
                c.getInt(0)
            }
            assertEquals("迁移后 PRAGMA user_version 必须为 7", 7, verAfter)

            val integrity = mutableListOf<String>()
            writable.query("PRAGMA integrity_check").use { c ->
                while (c.moveToNext()) integrity += c.getString(0)
            }
            assertEquals(listOf("ok"), integrity)

            val fkIssues = mutableListOf<String>()
            writable.query("PRAGMA foreign_key_check").use { c ->
                while (c.moveToNext()) fkIssues += c.getString(0)
            }
            assertTrue("PRAGMA foreign_key_check 必须为空: $fkIssues", fkIssues.isEmpty())

            println("[ROOM-AUTO-MIGRATE] src=$srcPath target=${targetDb.absolutePath}")
            println("[ROOM-AUTO-MIGRATE] verAfter=$verAfter integrity=$integrity fkIssues=$fkIssues")
            println("[ROOM-AUTO-MIGRATE] xinao=$xinao aomen=$aomen sanfen=$sanfen")
        } finally {
            db.close()
        }

        // 3. 关闭 Room 实例后以只读方式核对完整 Schema 与 7.json 一致，且所有正式/历史业务表逐行未变
        SQLiteDatabase.openDatabase(targetDb.path, null, SQLiteDatabase.OPEN_READONLY).use { ro ->
            assertEquals(7, singleIntPragma(ro, "PRAGMA user_version"))
            assertMatchesSchemaV7(ro)
            assertFalse("categories 表必须在 v7 删除", tableNames(ro).contains("categories"))

            for (table in snapshotTables) {
                assertEquals("表 $table 迁移前后记录必须完全一致", beforeSnapshot.getValue(table), dumpTable(ro, table))
            }

            // 原始副本（copy1）必须保留全部 4 条 mock/test 记录；两份副本均保留正式记录
            if (predIdsBefore.containsAll(setOf(23L, 24L))) {
                assertTrue("原始副本应保留 predictions #23/#24", predIdsBefore.containsAll(setOf(23L, 24L)))
                assertTrue("原始副本应保留 reviews #8", revIdsBefore.contains(8L))
                assertTrue("原始副本应保留 prediction_rejections #23", rejIdsBefore.contains(23L))
            }
            assertTrue("正式 predictions #25/#26 必须保留", predIdsBefore.containsAll(setOf(25L, 26L)))
            assertTrue("正式 reviews #9 必须保留", revIdsBefore.contains(9L))
            assertTrue("正式 prediction_rejections #24 必须保留", rejIdsBefore.contains(24L))
        }
    }

    @Test
    fun autoMigratesConstructedV6DatabaseWithoutSkip() = runBlocking(Dispatchers.IO) {
        val (context, targetDb) = isolatedContextAndDbFile()
        cleanDbFiles(targetDb)

        // 按导出的 6.json 建出独立 v6 库并写入模拟 + 正式事件
        val schema6 = loadSchema(6)
        SQLiteDatabase.openOrCreateDatabase(targetDb, null).use { rw ->
            val entities = schema6.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val t = e.getString("tableName")
                rw.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", t))
                val idx = e.optJSONArray("indices") ?: continue
                for (j in 0 until idx.length()) {
                    rw.execSQL(idx.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", t))
                }
            }
            val setup = schema6.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) rw.execSQL(setup.getString(i))
            rw.execSQL("PRAGMA user_version = 6")

            rw.execSQL("INSERT INTO lottery_state VALUES ('xinao', 0, 0, NULL, 100), ('aomen', 0, 0, NULL, 100)")
            rw.execSQL(
                "INSERT INTO predictions (id, lottery, expect, strategyId, strategyVersion, attempt, isLatest, " +
                    "zodiacPool, numberPool, specialPool, basisStrategy, basisSpecial, basisJudgement, playsJson, picksJson, " +
                    "netScoreMilli, result, status, vendorId, model, createdAt, scheme, verdict, switched) VALUES " +
                    "(23, 'xinao', '2026314', NULL, 1, 1, 1, '', '', '01', '', '', '', '[]', '[]', 0, 'lose', 'settled', 'mock', 'm', 100, 2, 'punishment', 0), " +
                    "(25, 'xinao', '2026320', 16, 1, 1, 1, '', '', '02', '', '', '', '[]', '[]', 0, 'pending', 'pending', 'custom', 'm', 200, 2, NULL, 1), " +
                    "(26, 'aomen', '2026320', 17, 1, 1, 1, '', '', '03', '', '', '', '[]', '[]', 0, 'lose', 'settled', 'custom', 'm', 300, 2, 'punishment', 0)",
            )
        }

        val db = AppDatabase.build(context)
        try {
            val xinao = db.lotteryStates().get("xinao")
            val aomen = db.lotteryStates().get("aomen")
            val sanfen = db.lotteryStates().get("sanfen")
            assertEquals(0, xinao?.losingStreak)
            assertEquals(false, xinao?.mustSwitch)
            assertNull(xinao?.originalStrategyId)

            assertEquals(1, aomen?.losingStreak)
            assertEquals(false, aomen?.mustSwitch)
            assertEquals(17L, aomen?.originalStrategyId)

            assertEquals(0, sanfen?.losingStreak)
            assertEquals(false, sanfen?.mustSwitch)
            assertNull(sanfen?.originalStrategyId)
        } finally {
            db.close()
        }

        SQLiteDatabase.openDatabase(targetDb.path, null, SQLiteDatabase.OPEN_READONLY).use { ro ->
            assertEquals(7, singleIntPragma(ro, "PRAGMA user_version"))
            assertMatchesSchemaV7(ro)
        }
    }

    private fun loadSchema(version: Int): JSONObject {
        val candidates = listOf(
            File("schemas/com.celue.ai.data.AppDatabase/$version.json"),
            File("app/schemas/com.celue.ai.data.AppDatabase/$version.json"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("找不到 exported schema $version.json，当前工作目录=${File(".").absolutePath}")
        return JSONObject(file.readText()).getJSONObject("database")
    }

    private fun singleIntPragma(db: SQLiteDatabase, sql: String): Int =
        db.rawQuery(sql, null).use { c ->
            assertTrue(c.moveToFirst())
            c.getInt(0)
        }

    private fun tableNames(db: SQLiteDatabase): Set<String> {
        val out = linkedSetOf<String>()
        db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        return out
    }

    private fun dumpTable(db: SQLiteDatabase, table: String): List<Map<String, Any?>> {
        val rows = mutableListOf<Map<String, Any?>>()
        db.rawQuery("SELECT * FROM `$table` ORDER BY 1", null).use { c ->
            val cols = c.columnNames
            while (c.moveToNext()) {
                val map = LinkedHashMap<String, Any?>(cols.size)
                for (i in cols.indices) {
                    map[cols[i]] = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_STRING -> c.getString(i)
                        Cursor.FIELD_TYPE_BLOB -> c.getBlob(i).contentHashCode()
                        else -> c.getString(i)
                    }
                }
                rows += map
            }
        }
        return rows
    }

    private fun assertMatchesSchemaV7(db: SQLiteDatabase) {
        val schema7 = loadSchema(7)
        val expectedHash = schema7.getString("identityHash")
        val actualHash = db.rawQuery("SELECT identity_hash FROM room_master_table WHERE id = 42", null).use { c ->
            assertTrue("room_master_table 必须存在 id=42 行", c.moveToFirst())
            c.getString(0)
        }
        assertEquals("room_master_table identity_hash 必须与 7.json 一致", expectedHash, actualHash)

        val actualTables = tableNames(db).filterNot {
            it.startsWith("sqlite_") || it == "android_metadata" || it == "room_master_table" ||
                it == "memory_fts" || it.startsWith("memory_fts_")
        }.toSet()
        val entities = schema7.getJSONArray("entities")
        val expectedTables = (0 until entities.length()).map { entities.getJSONObject(it).getString("tableName") }.toSet()
        assertEquals("v7 表集合必须与 7.json 一致", expectedTables, actualTables)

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

            val actualCols = mutableListOf<List<Any?>>()
            db.rawQuery("PRAGMA table_info(`$t`)", null).use { c ->
                val nameIdx = c.getColumnIndexOrThrow("name")
                val typeIdx = c.getColumnIndexOrThrow("type")
                val notNullIdx = c.getColumnIndexOrThrow("notnull")
                val pkIdx = c.getColumnIndexOrThrow("pk")
                while (c.moveToNext()) {
                    actualCols += listOf(
                        c.getString(nameIdx),
                        c.getString(typeIdx),
                        c.getInt(notNullIdx) == 1,
                        c.getInt(pkIdx),
                    )
                }
            }
            actualCols.sortBy { it[0] as String }
            assertEquals("表 $t 的列定义与 7.json 一致", expectedCols, actualCols)

            val idx = e.optJSONArray("indices")
            val expectedIdx = (0 until (idx?.length() ?: 0)).map { j ->
                val x = idx!!.getJSONObject(j)
                val cols = x.getJSONArray("columnNames").let { a -> (0 until a.length()).map { a.getString(it) } }
                Triple(x.getString("name"), x.optBoolean("unique", false), cols)
            }.sortedBy { it.first }

            val actualIdx = mutableListOf<Triple<String, Boolean, List<String>>>()
            db.rawQuery("PRAGMA index_list(`$t`)", null).use { c ->
                val nameIdx = c.getColumnIndexOrThrow("name")
                val uniqueIdx = c.getColumnIndexOrThrow("unique")
                val originIdx = c.getColumnIndexOrThrow("origin")
                while (c.moveToNext()) {
                    if (c.getString(originIdx) != "c") continue
                    val idxName = c.getString(nameIdx)
                    val unique = c.getInt(uniqueIdx) == 1
                    val idxCols = mutableListOf<Pair<Int, String>>()
                    db.rawQuery("PRAGMA index_info(`$idxName`)", null).use { ic ->
                        val seqIdx = ic.getColumnIndexOrThrow("seqno")
                        val colNameIdx = ic.getColumnIndexOrThrow("name")
                        while (ic.moveToNext()) {
                            idxCols += ic.getInt(seqIdx) to ic.getString(colNameIdx)
                        }
                    }
                    actualIdx += Triple(idxName, unique, idxCols.sortedBy { it.first }.map { it.second })
                }
            }
            actualIdx.sortBy { it.first }
            assertEquals("表 $t 的索引定义与 7.json 一致", expectedIdx, actualIdx)
        }
    }
}
