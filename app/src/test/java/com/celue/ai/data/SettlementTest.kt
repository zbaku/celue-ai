package com.celue.ai.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.TestData
import com.celue.ai.ui.strategy.ResultParse
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 真实新澳：存单时截止 2026314，2026315 开出特码 48。 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SettlementTest {
    private val raw = TestData.csv("xinao", Lottery.XINAO)
    private val draw315 = raw.first { it.expect == "2026315" }
    private val draw314 = raw.first { it.expect == "2026314" }

    private fun prediction(pool: List<Int>, status: String = "pending") = PredictionEntity(
        id = 7, lottery = "xinao", expect = "2026315", specialPool = pool.joinToString(","),
        combinationId = null, status = status, createdAt = 1,
    )

    @Test fun noCombinationOnlyHitMiss() {
        val hit = Settlement.settle(prediction(listOf(1, 48)), draw315, now = 5)!!
        assertEquals("hit", hit.status)
        assertEquals("win", hit.result)
        assertEquals(48, hit.actual)
        assertNull(hit.rank)
        assertNull(hit.diagnosisJson)
        assertNotNull(hit.resultsJson)
        val parsedHit = ResultParse.parse(hit.resultsJson)!!
        assertEquals(2, parsedHit.plays.single().lineCount)
        assertEquals(1, parsedHit.plays.single().hitCount)

        val miss = Settlement.settle(prediction(listOf(1, 2)), draw315, now = 5)!!
        assertEquals("miss", miss.status)
        assertEquals("loss", miss.result)
        assertEquals(48, miss.actual)
        val parsedMiss = ResultParse.parse(miss.resultsJson)!!
        assertEquals(0, parsedMiss.plays.single().hitCount)
    }

    @Test fun incompleteDrawKeepsPending() {
        val partial = Draw(Lottery.XINAO, "2026315", draw315.openTime, draw315.numbers.take(5), draw315.zodiacs.take(5), draw315.waves.take(5))
        assertNull(Settlement.settle(prediction(listOf(48)), partial, now = 5))
    }

    @Test fun wrongIssueIgnored() {
        assertNull(Settlement.settle(prediction(listOf(48)), draw314, now = 5))
        assertNull(Settlement.settle(prediction(listOf(48)).copy(lottery = "aomen"), draw315, now = 5))
        assertNull(Settlement.settle(prediction(listOf(48), status = "miss"), draw315, now = 5))
    }

    @Test fun settles_legacy_and_new_predictions_without_evaluator() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val rules = NumberRules(
                app.assets.open("number_rules.json").bufferedReader().readText(),
                app.assets.open("wuxing.json").bufferedReader().readText(),
            )
            val offlineHttp = OkHttpClient.Builder()
                .addInterceptor { throw java.io.IOException("offline") }
                .build()
            val repo = DrawRepository(db, offlineHttp, rules, MemorySyncMarks())

            fun Draw.toEntity() = DrawEntity(
                lottery.code, expect, openTime,
                numbers.joinToString(","), zodiacs.joinToString(","),
                numbers.joinToString(",") { rules.wave(it) },
            )
            db.draws().upsertAll(listOf(draw314.toEntity(), draw315.toEntity()))

            // 1. 新工作流单：scheme=2, combinationId=null, picksJson 含特码(48中)、连码(6,9中)、连肖(牛,羊中)
            val picks2 = Picks(
                special = listOf(1, 48),
                lianMa = listOf(listOf(6, 9), listOf(1, 2)),
                lianXiao = listOf(listOf("牛", "羊"), listOf("鼠", "虎")),
            )
            val newId = db.predictions().insert(
                PredictionEntity(
                    lottery = "xinao",
                    expect = "2026315",
                    scheme = 2,
                    combinationId = null,
                    specialPool = picks2.special.joinToString(","),
                    picksJson = PicksParser.toJson(picks2),
                    vendorId = "custom",
                    model = "test",
                    createdAt = 100L,
                ),
            )

            // 2. 历史旧单：scheme=1, combinationId=99 (combination 表为空，且无 ruleJson)
            val legacyHitId = db.predictions().insert(
                PredictionEntity(
                    lottery = "xinao",
                    expect = "2026315",
                    scheme = 1,
                    combinationId = 99L,
                    specialPool = "1,48",
                    vendorId = "custom",
                    model = "test",
                    createdAt = 101L,
                ),
            )
            val legacyMissId = db.predictions().insert(
                PredictionEntity(
                    lottery = "xinao",
                    expect = "2026314",
                    scheme = 1,
                    combinationId = 99L,
                    specialPool = "1,2",
                    vendorId = "custom",
                    model = "test",
                    createdAt = 102L,
                ),
            )

            repo.settlePredictions()

            val settledNew = db.predictions().get(newId)!!
            assertEquals("hit", settledNew.verdict)
            assertEquals(true, settledNew.specialPass)
            assertEquals(true, settledNew.lianMaPass)
            assertEquals(true, settledNew.lianXiaoPass)
            assertEquals(48, settledNew.actual)

            val settledLegacyHit = db.predictions().get(legacyHitId)!!
            assertEquals("hit", settledLegacyHit.status)
            assertEquals("win", settledLegacyHit.result)
            assertEquals(48, settledLegacyHit.actual)

            val settledLegacyMiss = db.predictions().get(legacyMissId)!!
            assertEquals("miss", settledLegacyMiss.status)
            assertEquals("loss", settledLegacyMiss.result)
            assertEquals(draw314.special, settledLegacyMiss.actual)

            // 直接调用无 Evaluator/Combination/Rule 依赖的 3 参结算入口
            val directHit = Settlement.settle(
                PredictionEntity(
                    id = 77L,
                    lottery = "xinao",
                    expect = "2026315",
                    scheme = 1,
                    combinationId = 99L,
                    specialPool = "1,48",
                    createdAt = 103L,
                ),
                draw315,
                now = 555L,
            )!!
            assertEquals("hit", directHit.status)
            assertEquals(48, directHit.actual)
        } finally {
            db.close()
        }
    }

    @Test fun settles_scheme1_blank_specialPool_via_combination_fallback() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val rules = NumberRules(
                app.assets.open("number_rules.json").bufferedReader().readText(),
                app.assets.open("wuxing.json").bufferedReader().readText(),
            )
            val offlineHttp = OkHttpClient.Builder()
                .addInterceptor { throw java.io.IOException("offline") }
                .build()
            val repo = DrawRepository(db, offlineHttp, rules, MemorySyncMarks())

            fun Draw.toEntity() = DrawEntity(
                lottery.code, expect, openTime,
                numbers.joinToString(","), zodiacs.joinToString(","),
                numbers.joinToString(",") { rules.wave(it) },
            )
            db.draws().upsertAll(listOf(draw314.toEntity(), draw315.toEntity()))

            val comboId = db.combinations().insert(
                CombinationEntity(
                    lottery = "xinao",
                    ruleHash = "legacy-hash-v1",
                    ruleJson = "{}",
                    dataVersion = "dv314",
                    engineVersion = "6",
                    cutoffIssue = "2026314",
                    targetIssue = "2026315",
                    json = """{"cutoffIssue":"2026314","targetIssue":"2026315","special":[1,48],"numbers":[1,48],"zodiacs":["羊"]}""",
                    createdAt = 99L,
                ),
            )
            val predId = db.predictions().insert(
                PredictionEntity(
                    lottery = "xinao",
                    expect = "2026315",
                    scheme = 1,
                    combinationId = comboId,
                    specialPool = "",
                    vendorId = "custom",
                    model = "test",
                    createdAt = 100L,
                ),
            )

            repo.settlePredictions()

            val settled = db.predictions().get(predId)!!
            assertEquals("hit", settled.status)
            assertEquals("win", settled.result)
            assertEquals(48, settled.actual)
            val parsed = ResultParse.parse(settled.resultsJson)!!
            assertEquals(2, parsed.plays.single().lineCount)
            assertEquals(1, parsed.plays.single().hitCount)
        } finally {
            db.close()
        }
    }
}
