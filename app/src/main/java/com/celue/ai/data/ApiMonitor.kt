package com.celue.ai.data

import com.celue.ai.core.AppLog
import com.celue.ai.lottery.DrawParsing
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.SeriesProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** 单个接口检测结果。 */
data class ProbeResult(
    val group: String,
    val name: String,
    val url: String,
    val ms: Long,
    val ok: Boolean,
    val detail: String,
)

/** 本地数据库单个彩种概况（含缺期与数据问题数量）。 */
data class DbLotteryStat(
    val lottery: Lottery,
    val count: Int,
    val earliest: String?,
    val latest: String?,
    val latestExpect: String?,
    val problems: List<SeriesProblem>,
    val lastSyncMs: Long,
)

data class DbSummary(
    val items: List<DbLotteryStat>,
    val latestSyncMs: Long?,
)

/**
 * 接口运行统计：通过共享 OkHttp Interceptor 自动统计本次启动以来的真实请求耗时、成败与失败原因；
 * 只记录不含 query/header 的路径摘要，绝不读取或打印密钥。
 */
object ApiMonitor {
    data class Stat(
        val key: String,
        val label: String,
        val url: String,
        val lastMs: Long? = null,
        val avgMs: Long? = null,
        val ok: Int = 0,
        val fail: Int = 0,
        val lastOk: Boolean? = null,
        val lastError: String? = null,
        val lastAt: ZonedDateTime? = null,
    ) {
        val successRate: Int get() = if (ok + fail == 0) 0 else ok * 100 / (ok + fail)
    }

    private val _stats = MutableStateFlow<Map<String, Stat>>(emptyMap())
    val stats: StateFlow<Map<String, Stat>> = _stats.asStateFlow()

    internal fun classify(url: String): Pair<String, String> {
        val clean = url.substringBefore('?')
        return when {
            clean.endsWith("/api/macaujc2.com") -> "xinao_latest" to "新澳 · 最新开奖"
            clean.endsWith("/api/live2") -> "xinao_live" to "新澳 · 实时开奖"
            clean.contains("/history/macaujc2") -> "xinao_history" to "新澳 · 历史接口"
            clean.endsWith("/api/macaujc.com") -> "aomen_latest" to "澳门 · 最新开奖"
            clean.endsWith("/api/live") -> "aomen_live" to "澳门 · 实时开奖"
            clean.contains("/history/macaujc") && !clean.contains("macaujc2") && !clean.contains("macaujc3") -> "aomen_history" to "澳门 · 历史接口"
            clean.endsWith("/api/macaujc3.com") -> "sanfen_latest" to "三分彩 · 最新开奖"
            clean.endsWith("/api/live3") -> "sanfen_live" to "三分彩 · 实时开奖"
            clean.contains("/history/macaujc3") -> "sanfen_history" to "三分彩 · 历史接口"
            else -> {
                val host = url.toHttpUrlOrNull()?.host ?: "unknown"
                "host:$host" to "外部接口 · $host"
            }
        }
    }

    fun record(key: String, label: String, url: String, ms: Long, ok: Boolean, error: String? = null) {
        _stats.update { map ->
            val prev = map[key] ?: Stat(key, label, url.substringBefore('?'))
            map + (key to prev.copy(
                label = label,
                url = url.substringBefore('?'),
                lastMs = ms,
                avgMs = if (ok) prev.avgMs?.let { (it * 0.7 + ms * 0.3).toLong() } ?: ms else prev.avgMs,
                ok = prev.ok + if (ok) 1 else 0,
                fail = prev.fail + if (ok) 0 else 1,
                lastOk = ok,
                lastError = if (ok) prev.lastError else error,
                lastAt = AppLog.nowBeijing(),
            ))
        }
    }

    fun clear() {
        _stats.value = emptyMap()
    }

    fun interceptor(): Interceptor = Interceptor { chain ->
        val req = chain.request()
        val url = req.url.toString()
        val safeUrl = url.substringBefore('?')
        val (key, label) = classify(url)
        val start = System.currentTimeMillis()
        try {
            val resp = chain.proceed(req)
            val ms = System.currentTimeMillis() - start
            val ok = resp.isSuccessful
            val err = if (ok) null else "HTTP ${resp.code}"
            record(key, label, safeUrl, ms, ok, err)
            if (!ok) {
                AppLog.w("Net", "$label 请求失败 $err (${ms}ms) $safeUrl")
            } else if (ms >= 1500) {
                AppLog.w("Net", "$label 响应较慢 ${ms}ms HTTP ${resp.code}")
            } else {
                AppLog.d("Net", "$label ${ms}ms HTTP ${resp.code}")
            }
            resp
        } catch (t: Throwable) {
            val ms = System.currentTimeMillis() - start
            val msg = t.message?.take(120) ?: t.javaClass.simpleName
            record(key, label, safeUrl, ms, false, msg)
            AppLog.w("Net", "$label 请求异常 (${ms}ms) $safeUrl: $msg")
            throw t
        }
    }
}

/** 一键并发探测三个彩种的最新、实时、历史开奖接口。 */
object ApiProbe {
    private val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")

    suspend fun probeAll(http: OkHttpClient, rules: NumberRules): List<ProbeResult> = coroutineScope {
        val today = LocalDate.now(BEIJING)
        val jobs = ArrayList<Deferred<ProbeResult>>()
        for (l in Lottery.entries) {
            jobs += async(Dispatchers.IO) {
                probe(l.title, "最新开奖", l.latestUrl) {
                    val body = execute(http, HistoryCall(l.latestUrl, null))
                    val first = DrawParsing.parseList(l, body, rules).firstOrNull() ?: error("返回为空")
                    "第 ${first.expect} 期 · ${first.openTime.take(16)}"
                }
            }
            jobs += async(Dispatchers.IO) {
                probe(l.title, "实时开奖", l.liveUrl) {
                    val body = execute(http, HistoryCall(l.liveUrl, null))
                    val first = DrawParsing.parseList(l, body, rules).firstOrNull() ?: error("返回为空")
                    "第 ${first.expect} 期 · 已开 ${first.numbers.size}/7 球"
                }
            }
            val histCall = if (l.isDaily) l.historyCall(today.year) else l.historyCall(today)
            jobs += async(Dispatchers.IO) {
                probe(l.title, "历史接口", histCall.url) {
                    val body = execute(http, histCall)
                    val list = DrawParsing.parseList(l, body, rules)
                    if (list.isEmpty()) error("返回 0 条")
                    "共 ${list.size} 条 · 最新 ${list.first().expect}"
                }
            }
        }
        AppLog.i("Probe", "发起全量接口检测 (${jobs.size} 项)")
        jobs.awaitAll().also { res ->
            val ok = res.count { it.ok }
            AppLog.i("Probe", "接口检测完成: 正常 $ok/${res.size}")
        }
    }

    private fun execute(http: OkHttpClient, call: HistoryCall): String {
        val b = Request.Builder().url(call.url).header("User-Agent", "celue-ai/0.1")
        call.postJson?.let { b.post(it.toRequestBody("application/json".toMediaType())) }
        http.newCall(b.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body?.string() ?: error("空响应")
        }
    }

    private inline fun probe(group: String, name: String, url: String, block: () -> String): ProbeResult {
        val start = System.currentTimeMillis()
        return try {
            val detail = block()
            ProbeResult(group, name, url, System.currentTimeMillis() - start, true, detail)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            ProbeResult(group, name, url, System.currentTimeMillis() - start, false, t.message?.take(120) ?: t.javaClass.simpleName)
        }
    }
}
