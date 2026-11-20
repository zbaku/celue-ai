package com.celue.ai.data

import androidx.room.withTransaction
import com.celue.ai.core.AppLog
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.DrawParsing
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.celue.ai.ai.SeriesWindow
import com.celue.ai.quant.DrawSeries
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** 各彩种上次补历史成功的时间。App 里存进 SharedPreferences，冷启动不必再把今年的数据重拉一遍。 */
interface SyncMarks {
    fun last(l: Lottery): Long
    fun mark(l: Lottery, at: Long)
}

class MemorySyncMarks : SyncMarks {
    private val m = ConcurrentHashMap<Lottery, Long>()
    override fun last(l: Lottery) = m[l] ?: 0L
    override fun mark(l: Lottery, at: Long) { m[l] = at }
}

class DrawRepository(
    private val db: AppDatabase,
    private val http: OkHttpClient,
    private val rules: NumberRules,
    private val marks: SyncMarks = MemorySyncMarks(),
    private val workflow: WorkflowStore = WorkflowStore(db),
    private val historyFallback: (Lottery, Int) -> List<Draw> = { _, _ -> emptyList() },
) {
    private val locks = ConcurrentHashMap<Lottery, Mutex>()
    private val lastLatest = ConcurrentHashMap<Lottery, Long>()
    private val lastGapAttempt = ConcurrentHashMap<Lottery, Long>()
    private val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private fun lock(l: Lottery) = locks.getOrPut(l) { Mutex() }

    // ───────── 网络 ─────────

    private suspend fun get(url: String): String = request(HistoryCall(url, null))

    /** GET，或带 JSON 请求体的 POST（三分彩历史接口）。 */
    private suspend fun request(call: HistoryCall): String = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(call.url).header("User-Agent", "celue-ai/0.1")
        call.postJson?.let { b.post(it.toRequestBody("application/json".toMediaType())) }
        http.newCall(b.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            resp.body?.string() ?: error("空响应")
        }
    }

    internal fun parseList(lottery: Lottery, body: String): List<Draw> = DrawParsing.parseList(lottery, body, rules)

    // ───────── 缓存 ─────────

    private fun Draw.toEntity() = DrawEntity(
        lottery.code, expect, openTime,
        numbers.joinToString(","), zodiacs.joinToString(","), waves.joinToString(","),
    )

    fun DrawEntity.toDraw(): Draw {
        val l = Lottery.of(lottery) ?: Lottery.XINAO
        val nums = codes.split(",").mapNotNull { it.trim().toIntOrNull() }
        return Draw(l, expect, openTime, nums, zodiacs.split(",").take(nums.size), waves.split(",").take(nums.size))
    }

    /** 只存完整的期（直播中只开出部分号码的不存）；存完顺带对奖。 */
    private suspend fun save(list: List<Draw>, settle: Boolean = true) {
        val done = list.filter { it.complete }
        if (done.isNotEmpty()) {
            db.draws().upsertAll(done.map { it.toEntity() })
            if (settle) settlePredictions()
        }
    }

    /** 拉最新一期（带节流），失败时静默返回 null。和缓存里最新一期之间缺了期，就顺带补历史。 */
    suspend fun refreshLatest(l: Lottery, force: Boolean = false): Draw? = lock(l).withLock {
        val now = System.currentTimeMillis()
        val minGap = if (l.isDaily) 60_000L else 20_000L
        if (!force && now - (lastLatest[l] ?: 0) < minGap) return@withLock null
        val before = db.draws().recent(l.code, 1).firstOrNull()?.toDraw()
        runCatching { parseList(l, get(l.latestUrl)) }.getOrNull()?.also { list ->
            lastLatest[l] = now
            save(list)
            val newest = list.firstOrNull { it.complete }
            val jumped = before != null && newest != null && newest.expect > before.expect && newest.expect != nextExpect(before)
            if (jumped) {
                syncLocked(l, force = true)
            } else if (now - (lastGapAttempt[l] ?: 0L) >= GAP_RETRY_GAP_MS && recentGapCalls(l, LocalDate.now(BEIJING)).isNotEmpty()) {
                syncLocked(l, force = false)
            }
        }?.firstOrNull()
    }

    /** 实时接口：开奖进行中可能只有部分号码。 */
    suspend fun fetchLive(l: Lottery): Draw? =
        runCatching { parseList(l, get(l.liveUrl)) }.getOrNull()?.firstOrNull()?.also { if (it.complete) save(listOf(it)) }

    /**
     * 补历史：新澳、澳门最近两年，三分彩最近 3 天（本机保留一年），见 [SyncPlanner]。
     * 日开奖 6 小时、三分彩 10 分钟内不重复拉；force 时不管。任何一个请求失败返回 false（已拿到的照样存）。
     * 若近期窗口内存在跳期缺期，即使在常规冷却期内也会按 5 分钟防抖自动定向补齐缺失日期/年份。
     */
    suspend fun syncHistory(l: Lottery, force: Boolean = false): Boolean = lock(l).withLock { syncLocked(l, force) }

    private suspend fun recentGapCalls(l: Lottery, today: LocalDate): List<HistoryCall> {
        val recent = db.draws().recent(l.code, SERIES_LIMIT).map { it.toDraw() }
        if (recent.isEmpty()) return emptyList()
        return SyncPlanner.gapCalls(l, DrawSeries.build(l, recent).problems, today)
    }

    private suspend fun fetchAndSave(l: Lottery, call: HistoryCall, today: LocalDate): Boolean {
        val remote = runCatching { parseList(l, request(call)) }
        remote.exceptionOrNull()?.let { e ->
            AppLog.w("Sync", "${l.shortName} 拉取失败 ${call.url}: ${e.message}")
        }
        val remoteDraws = remote.getOrNull()
        val fallbackYear = SyncPlanner.fallbackYearNeeded(l, call, today, remoteDraws)
        val fallbackDraws = if (fallbackYear != null) historyFallback(l, fallbackYear) else emptyList()
        if (fallbackDraws.isNotEmpty()) {
            AppLog.i("Sync", "${l.shortName} $fallbackYear 年远端缺漏，使用内置归档补齐 ${fallbackDraws.size} 期")
            save(fallbackDraws, settle = false)
        }
        if (remoteDraws != null) save(remoteDraws, settle = false)
        return remote.isSuccess || fallbackDraws.isNotEmpty()
    }

    private suspend fun syncLocked(l: Lottery, force: Boolean): Boolean {
        val now = System.currentTimeMillis()
        val today = LocalDate.now(BEIJING)
        val hasData = db.draws().count(l.code) > 0
        val due = SyncPlanner.historyDue(l, now, marks.last(l), hasData, force)
        val gapDue = hasData && (force || now - (lastGapAttempt[l] ?: 0L) >= GAP_RETRY_GAP_MS)
        val pendingGaps = if (gapDue) recentGapCalls(l, today) else emptyList()
        if (!due && pendingGaps.isEmpty()) return true

        val executed = LinkedHashSet<HistoryCall>()
        var ok = true
        var pruneBefore: String? = null
        if (due) {
            fun day(t: String?) = t?.let { NumberRules.parseTime(it)?.toLocalDate() }
            val plan = SyncPlanner.plan(l, today, day(db.draws().earliestTime(l.code)), day(db.draws().latestTime(l.code)))
            pruneBefore = plan.pruneBefore
            for (call in plan.calls) {
                executed += call
                if (!fetchAndSave(l, call, today)) ok = false
            }
        }
        val repairCalls = if (gapDue) {
            recentGapCalls(l, today).filter { it !in executed }
        } else {
            emptyList()
        }
        if (repairCalls.isNotEmpty()) {
            lastGapAttempt[l] = now
            AppLog.i("Sync", "${l.shortName} 检测到缺期，发起定向补齐 ${repairCalls.size} 个请求")
            for (call in repairCalls) {
                if (!fetchAndSave(l, call, today)) ok = false
            }
        }
        pruneBefore?.let { db.draws().deleteBefore(l.code, it) }
        settlePredictions()
        if (due && ok) marks.mark(l, now)
        if (due || repairCalls.isNotEmpty()) {
            val total = db.draws().count(l.code)
            AppLog.i("Sync", "${l.shortName} 同步结束 ok=$ok 当前库内 ${total} 期")
        }
        return ok
    }

    /**
     * 回合开始时定截止期：三个彩种并行刷新最新一期，最多等 [SNAPSHOT_WAIT_MS]（网络慢时不让第一个字等太久，超时的刷新在后台继续），
     * 再取缓存里最新已开奖的期号（没有数据的不放）。
     */
    suspend fun snapshot(): Map<Lottery, String> {
        awaitAtMost(background, SNAPSHOT_WAIT_MS) {
            coroutineScope { Lottery.entries.map { l -> async { runCatching { refreshLatest(l) } } }.awaitAll() }
        }
        return Lottery.entries.mapNotNull { l -> db.draws().recent(l.code, 1).firstOrNull()?.let { l to it.expect } }.toMap()
    }

    /** 截止期及以前的最后 [SERIES_LIMIT] 期原始开奖（未过滤残缺记录，用于完整性校验）。 */
    suspend fun rawAt(l: Lottery, cutoff: String, limit: Int = SERIES_LIMIT): List<Draw> =
        SeriesWindow.at(db.draws().upTo(l.code, cutoff, limit).map { it.toDraw() }, cutoff, limit)

    /** 截止期及以前的最后 [SERIES_LIMIT] 期，清洗成量化计算用的序列。同一截止期取到的永远是同一批。 */
    suspend fun seriesAt(l: Lottery, cutoff: String, limit: Int = SERIES_LIMIT): DrawSeries =
        DrawSeries.build(l, SeriesWindow.at(db.draws().upTo(l.code, cutoff, limit).map { it.toDraw() }, cutoff, limit))

    /** 缓存里的全部开奖，清洗成量化计算用的序列（期号升序）。 */
    suspend fun series(l: Lottery): DrawSeries = DrawSeries.build(l, db.draws().all(l.code).map { it.toDraw() })

    /** 最近 n 期（新的在前），按需刷新。 */
    suspend fun recent(l: Lottery, n: Int): List<Draw> {
        if (l.historyKey != null && db.draws().count(l.code) < n.coerceAtMost(300)) syncHistory(l)
        refreshLatest(l)
        return db.draws().recent(l.code, n).map { it.toDraw() }
    }

    suspend fun cached(l: Lottery, n: Int): List<Draw> = db.draws().recent(l.code, n).map { it.toDraw() }

    /** 本地数据库统计概况与缺期体检（供日志与接口检测页使用）。 */
    suspend fun dbSummary(): DbSummary {
        val items = Lottery.entries.map { l ->
            val count = db.draws().count(l.code)
            val earliest = db.draws().earliestTime(l.code)
            val latest = db.draws().latestTime(l.code)
            val latestExpect = db.draws().recent(l.code, 1).firstOrNull()?.expect
            val recent = db.draws().recent(l.code, SERIES_LIMIT).map { it.toDraw() }
            val problems = if (recent.isEmpty()) emptyList() else DrawSeries.build(l, recent).problems
            DbLotteryStat(l, count, earliest, latest, latestExpect, problems, marks.last(l))
        }
        val latestSync = items.mapNotNull { it.lastSyncMs.takeIf { ts -> ts > 0 } }.maxOrNull()
        return DbSummary(items, latestSync)
    }

    /** 立即强制全量同步三彩种历史与最新开奖，返回汇总结果。 */
    suspend fun syncAllForDiagnostics(): Pair<DbSummary, String> {
        AppLog.i("Sync", "手动触发三彩种全量同步")
        val okMap = coroutineScope {
            Lottery.entries.associateWith { l ->
                async {
                    val histOk = runCatching { syncHistory(l, force = true) }.getOrDefault(false)
                    runCatching { refreshLatest(l, force = true) }
                    histOk
                }
            }.mapValues { it.value.await() }
        }
        val summary = dbSummary()
        val report = summary.items.joinToString(" · ") { st ->
            val ok = okMap[st.lottery] == true
            val pText = if (st.problems.isEmpty()) "0问题" else "${st.problems.size}问题"
            "${st.lottery.shortName} ${st.count}期($pText)${if (ok) "" else "[部分失败]"}"
        }
        AppLog.i("Sync", "全量同步完成: $report")
        return summary to report
    }

    fun observe(l: Lottery, n: Int) = db.draws().observeRecent(l.code, n)

    suspend fun find(lottery: String, expect: String): Draw? = db.draws().get(lottery, expect)?.toDraw()

    // ───────── 期号与时间 ─────────

    fun nextExpect(latest: Draw): String = nextExpect(latest.lottery, latest.expect, latest.openTime)

    fun nextExpect(l: Lottery, expect: String, openTime: String): String = DrawParsing.nextExpect(l, expect, openTime)

    fun nextDrawTime(latest: Draw): LocalDateTime? =
        NumberRules.parseTime(latest.openTime)?.plusMinutes(latest.lottery.intervalMinutes.toLong())

    // ───────── 对奖 ─────────

    private val settleMutex = Mutex()

    /** 对每条待开奖的预测：有开奖就对，按存单时的组合附上诊断。不调 AI。 */
    suspend fun settlePredictions() = settleMutex.withLock {
        val pending = db.predictions().pending()
        if (pending.isEmpty()) return@withLock
        val now = System.currentTimeMillis()
        var settled = 0
        val settledLotteries = mutableSetOf<String>()
        for (p in pending) {
            val d = db.draws().get(p.lottery, p.expect)?.toDraw() ?: continue
            if (p.scheme == 2) {
                WorkflowSettlement.settle(p, d, now)?.let { res ->
                    db.withTransaction {
                        db.predictions().update(res.prediction)
                        db.predictionPlays().deleteForPrediction(res.prediction.id)
                        db.predictionPlays().upsertAll(res.plays)
                    }
                    settled++
                    settledLotteries += p.lottery
                }
            } else {
                val fallbackSpecials = if (p.specialPool.isBlank() && p.combinationId != null) {
                    db.combinations().get(p.combinationId)?.let { ce ->
                        runCatching { QuantCodec.decodeSpecialPool(ce.json) }.getOrNull()
                    }.orEmpty()
                } else {
                    emptyList()
                }
                Settlement.settleDetailed(p, d, now, fallbackSpecials)?.let { res ->
                    db.withTransaction {
                        db.predictions().update(res.prediction)
                        db.predictionPlays().deleteForPrediction(res.prediction.id)
                        db.predictionPlays().upsertAll(res.plays)
                    }
                    settled++
                }
            }
        }
        for (lottery in settledLotteries) {
            workflow.recompute(lottery)
        }
        if (settled > 0) onSettled?.invoke()
    }

    /** 有预测单刚开奖时回调（App 里接自动复盘）。 */
    @Volatile var onSettled: (() -> Unit)? = null

    /** App 在前台时每分钟调一次：有待开奖的预测、而且那一期到开奖时间了，才去拉最新一期（入库即对奖）。 */
    suspend fun refreshForPending() {
        val lotteries = db.predictions().pending().mapNotNull { Lottery.of(it.lottery) }.distinct()
        for (l in lotteries) {
            val latest = db.draws().recent(l.code, 1).firstOrNull()?.toDraw()
            if (SyncPlanner.drawDue(latest?.let { nextDrawTime(it) }, LocalDateTime.now(BEIJING))) runCatching { refreshLatest(l) }
        }
    }
}

/** 工具一次最多载入的期数（三分彩一天 480 期，3000 期约 6 天）。 */
const val SERIES_LIMIT = 3000

/** 回合开始刷新开奖最多等这么久，超时就用缓存定截止期。 */
const val SNAPSHOT_WAIT_MS = 4_000L

/** 同一彩种缺期自动补拉防抖间隔，避免上游长期缺期时高频重复请求。 */
private const val GAP_RETRY_GAP_MS = 5 * 60_000L

/** 期号、日期一律按北京时间。 */
private val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")

/** 补历史的时间存进 SharedPreferences（键 history_<彩种>）。 */
class PrefsSyncMarks(private val sp: android.content.SharedPreferences) : SyncMarks {
    override fun last(l: Lottery) = sp.getLong("history_${l.code}", 0L)
    override fun mark(l: Lottery, at: Long) { sp.edit().putLong("history_${l.code}", at).apply() }
}
