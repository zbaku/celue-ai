package com.celue.ai.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.celue.ai.core.AppLog
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AppLogAndMonitorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var app: Application
    private lateinit var db: AppDatabase
    private lateinit var rules: NumberRules

    @Before
    fun setUp() {
        ApiMonitor.clear()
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
        ApiMonitor.clear()
    }

    @Test
    fun appLogWritesDailyEntriesAndPreservesMultilineStackTraces() {
        val logDir = tmp.newFolder("logs")
        AppLog.initDir(logDir, installCrash = false)
        AppLog.i("Sync", "同步完成 xinao 730 期")
        AppLog.w("Tool", "quant 参数异常", IllegalArgumentException("bad input"))
        AppLog.e("AI", "连接超时", RuntimeException("timeout"))

        val entries = AppLog.readToday()
        assertTrue(entries.any { it.level == 'I' && it.text.contains("同步完成 xinao 730 期") })
        val warn = entries.first { it.level == 'W' && it.text.contains("quant 参数异常") }
        assertTrue("堆栈应合并在同一条日志里", warn.text.contains("IllegalArgumentException: bad input"))
        assertTrue(entries.any { it.level == 'E' && it.text.contains("RuntimeException: timeout") })
    }

    @Test
    fun apiMonitorInterceptorClassifiesEndpointsAndStripsQuerySecrets() {
        assertEquals("xinao_latest" to "新澳 · 最新开奖", ApiMonitor.classify("https://macaumarksix.com/api/macaujc2.com"))
        assertEquals("aomen_history" to "澳门 · 历史接口", ApiMonitor.classify("https://history.macaumarksix.com/history/macaujc/y/2026"))
        assertEquals("sanfen_live" to "三分彩 · 实时开奖", ApiMonitor.classify("https://macaumarksix.com/api/live3"))
        assertEquals("host:api.example.com" to "外部接口 · api.example.com", ApiMonitor.classify("https://api.example.com/v1/chat?key=secret"))

        val http = OkHttpClient.Builder()
            .addInterceptor(ApiMonitor.interceptor())
            .addInterceptor(Interceptor { chain ->
                Thread.sleep(5)
                val url = chain.request().url.toString()
                val code = if (url.contains("live2")) 503 else 200
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Unavailable")
                    .body("[]".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        http.newCall(Request.Builder().url("https://macaumarksix.com/api/macaujc2.com?token=abc").build()).execute().close()
        http.newCall(Request.Builder().url("https://macaumarksix.com/api/live2").build()).execute().close()

        val okStat = ApiMonitor.stats.value["xinao_latest"]
        assertNotNull(okStat)
        assertEquals(1, okStat!!.ok)
        assertEquals(0, okStat.fail)
        assertFalse("记录 URL 不应包含 query 参数", okStat.url.contains("token="))

        val failStat = ApiMonitor.stats.value["xinao_live"]
        assertNotNull(failStat)
        assertEquals(1, failStat!!.fail)
        assertEquals("HTTP 503", failStat.lastError)
    }

    @Test
    fun apiProbeAndDbSummaryWorkWithMockEndpoints() = runBlocking {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val sanfenPrefix = today.format(DateTimeFormatter.BASIC_ISO_DATE)

        fun drawJson(expect: String, openTime: String): String = JSONObject()
            .put(
                "data",
                JSONArray().put(
                    JSONObject()
                        .put("expect", expect)
                        .put("openTime", openTime)
                        .put("openCode", "01,02,03,04,05,06,07"),
                ),
            ).toString()

        val http = OkHttpClient.Builder()
            .addInterceptor(ApiMonitor.interceptor())
            .addInterceptor(Interceptor { chain ->
                Thread.sleep(5)
                val url = chain.request().url.toString()
                val body = when {
                    url.contains("macaujc3") || url.contains("live3") ->
                        drawJson("${sanfenPrefix}001", "$today 00:00:30")
                    else ->
                        drawJson("${today.year}001", "${today.year}-01-01 21:32:32")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val probes = ApiProbe.probeAll(http, rules)
        assertEquals(9, probes.size)
        assertTrue("全部 9 个测试接口应探测成功", probes.all { it.ok })
        assertTrue("探测耗时应统计实际请求用时", probes.all { it.ms >= 5L })

        val repo = DrawRepository(db, http, rules, MemorySyncMarks())
        val (summary, report) = repo.syncAllForDiagnostics()
        assertEquals(3, summary.items.size)
        assertTrue(report.contains("新澳") && report.contains("澳门") && report.contains("三分彩"))
        val xinao = summary.items.first { it.lottery == Lottery.XINAO }
        assertTrue(xinao.count >= 1)
        assertTrue(xinao.problems.isEmpty())
    }
}
