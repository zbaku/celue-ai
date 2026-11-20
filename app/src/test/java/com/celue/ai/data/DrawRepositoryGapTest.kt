package com.celue.ai.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.DrawParsing
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.DrawSeries
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class DrawRepositoryGapTest {

    private lateinit var app: Application
    private lateinit var db: AppDatabase
    private lateinit var rules: NumberRules
    private val beijing = ZoneId.of("Asia/Shanghai")

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        rules = NumberRules(
            app.assets.open("number_rules.json").bufferedReader().readText(),
            app.assets.open("wuxing.json").bufferedReader().readText(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun readBody(request: Request): String {
        val body = request.body ?: return ""
        val buf = Buffer()
        body.writeTo(buf)
        return buf.readUtf8()
    }

    private fun mockHttp(handler: (url: String, postBody: String) -> String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val json = handler(req.url.toString(), readBody(req))
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

    private fun sanfenJsonForDate(date: LocalDate, seqRange: IntRange): String {
        val prefix = date.format(DateTimeFormatter.BASIC_ISO_DATE)
        val arr = JSONArray()
        for (seq in seqRange) {
            val hh = ((seq - 1) * 3) / 60
            val mm = ((seq - 1) * 3) % 60
            val openTime = "%s %02d:%02d:30".format(date.toString(), hh, mm)
            arr.put(
                JSONObject()
                    .put("expect", prefix + seq.toString().padStart(3, '0'))
                    .put("openTime", openTime)
                    .put("openCode", "01,02,03,04,05,06,07")
            )
        }
        return JSONObject().put("data", JSONObject().put("records", arr)).toString()
    }

    private fun dailyDrawsForYear(year: Int, range: IntRange, specialFirst: Int = 7): List<Draw> {
        val d0 = LocalDate.of(year, 1, 1)
        return range.map { seq ->
            val d = d0.plusDays((seq - 1).toLong())
            val nums = listOf(1, 2, 3, 4, 5, 6, specialFirst)
            val ly = NumberRules.lunarYear(d)
            Draw(
                lottery = Lottery.XINAO,
                expect = "$year${seq.toString().padStart(3, '0')}",
                openTime = "$d 21:32:32",
                numbers = nums,
                zodiacs = nums.map { NumberRules.zodiacOf(it, ly) },
                waves = nums.map { rules.wave(it) },
            )
        }
    }

    private fun Draw.toEntity() = DrawEntity(
        lottery.code, expect, openTime,
        numbers.joinToString(","), zodiacs.joinToString(","), waves.joinToString(","),
    )

    @Test
    fun xinao2025AssetIsCompleteAndGapFree() {
        val raw = app.assets.open("draws/xinao_2025.json").bufferedReader().use { it.readText() }
        val draws = DrawParsing.parseList(Lottery.XINAO, raw, rules)
        assertEquals(365, draws.size)
        val series = DrawSeries.build(Lottery.XINAO, draws)
        assertEquals(365, series.draws.size)
        assertTrue("Expected zero problems in xinao_2025.json, got ${series.problems}", series.problems.isEmpty())
    }

    @Test
    fun sanfenRepairsCachedMiddleGapEvenDuringCooldown() = runBlocking {
        val today = LocalDate.now(beijing)
        val gapDate = today.minusDays(2)
        val midDate = today.minusDays(1)

        val seeded = DrawParsing.parseList(Lottery.SANFEN, sanfenJsonForDate(gapDate, 1..108), rules) +
            DrawParsing.parseList(Lottery.SANFEN, sanfenJsonForDate(gapDate, 404..480), rules) +
            DrawParsing.parseList(Lottery.SANFEN, sanfenJsonForDate(midDate, 1..480), rules) +
            DrawParsing.parseList(Lottery.SANFEN, sanfenJsonForDate(today, 1..20), rules)
        db.draws().upsertAll(seeded.map { it.toEntity() })

        val marks = MemorySyncMarks().apply { mark(Lottery.SANFEN, System.currentTimeMillis()) }
        val requestedDates = mutableListOf<String>()
        val http = mockHttp { url, postBody ->
            assertEquals("https://history.macaumarksix.com/history/macaujc3", url)
            val dateStr = JSONObject(postBody).getString("date")
            requestedDates += dateStr
            sanfenJsonForDate(LocalDate.parse(dateStr), 1..480)
        }
        val repo = DrawRepository(db, http, rules, marks)

        assertTrue(repo.syncHistory(Lottery.SANFEN, force = false))
        assertTrue("Expected gapDate $gapDate to be requested, got $requestedDates", gapDate.toString() in requestedDates)
        val series = repo.series(Lottery.SANFEN)
        assertTrue("Expected zero problems after gap repair, got ${series.problems}", series.problems.isEmpty())
        assertEquals(480 + 480 + 20, series.draws.size)
    }

    @Test
    fun dailyMissingPastYearUsesFallbackOnBrokenUpstreamDuringCooldown() = runBlocking {
        val today = LocalDate.now(beijing)
        val prevYear = today.year - 1
        val twoYearsAgo = today.year - 2

        // 本地只有两年前年底和今年，跳过去年（模拟上游 /y/<去年> 不返回去年数据后的残缺库）
        val twoYearsLen = Year.of(twoYearsAgo).length()
        val prevYearLen = Year.of(prevYear).length()
        val seedTwoYearsAgo = dailyDrawsForYear(twoYearsAgo, 325..twoYearsLen)
        val seedCurrent = dailyDrawsForYear(today.year, 1..30)
        db.draws().upsertAll((seedTwoYearsAgo + seedCurrent).map { it.toEntity() })

        val marks = MemorySyncMarks().apply { mark(Lottery.XINAO, System.currentTimeMillis()) }
        val http = mockHttp { url, _ ->
            // 模拟上游 /y/<prevYear> 错返回前一年+当年数据，完全漏掉 prevYear
            assertTrue(url.endsWith("/y/$prevYear"))
            val arr = JSONArray()
            for (d in seedCurrent) {
                arr.put(JSONObject().put("expect", d.expect).put("openTime", d.openTime).put("openCode", "01,02,03,04,05,06,07"))
            }
            JSONObject().put("data", arr).toString()
        }
        val fallbackPrevYear = dailyDrawsForYear(prevYear, 1..prevYearLen, specialFirst = 9)
        val repo = DrawRepository(db, http, rules, marks) { l, year ->
            if (l == Lottery.XINAO && year == prevYear) fallbackPrevYear else emptyList()
        }

        assertTrue(repo.syncHistory(Lottery.XINAO, force = false))
        val series = repo.series(Lottery.XINAO)
        assertTrue("Expected zero problems after fallback repair, got ${series.problems}", series.problems.isEmpty())
        assertEquals(seedTwoYearsAgo.size + prevYearLen + seedCurrent.size, series.draws.size)
    }
}
