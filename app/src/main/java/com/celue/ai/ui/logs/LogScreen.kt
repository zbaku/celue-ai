package com.celue.ai.ui.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.App
import com.celue.ai.R
import com.celue.ai.core.AppLog
import com.celue.ai.data.ApiMonitor
import com.celue.ai.data.ApiProbe
import com.celue.ai.data.DbLotteryStat
import com.celue.ai.data.DbSummary
import com.celue.ai.data.ProbeResult
import com.celue.ai.lottery.Lottery
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.GoldSegmented
import com.celue.ai.ui.kit.PageTopBar
import com.celue.ai.ui.kit.TopIcon
import com.celue.ai.ui.theme.NumberFont
import com.celue.ai.ui.theme.tk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private fun goodColor(dark: Boolean) = if (dark) Color(0xFF3DDC84) else Color(0xFF1C9659)
private fun warnColor(dark: Boolean) = if (dark) Color(0xFFF5B942) else Color(0xFFB37400)
private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val DATE_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")

private fun latencyColor(ms: Long, dark: Boolean) = when {
    ms <= 600 -> goodColor(dark)
    ms <= 1500 -> warnColor(dark)
    else -> Color(0xFFFF4D5E)
}

private fun formatSyncTime(ms: Long?): String? = ms?.takeIf { it > 0 }?.let {
    ZonedDateTime.ofInstant(Instant.ofEpochMilli(it), BEIJING).format(DATE_CLOCK)
}

private fun lotteryAccent(l: Lottery): Color = when (l) {
    Lottery.XINAO -> Color(0xFFF5C76B)
    Lottery.AOMEN -> Color(0xFF4CA8FF)
    Lottery.SANFEN -> Color(0xFF3DDC84)
}

private data class ProbeState(
    val running: Boolean = false,
    val results: List<ProbeResult> = emptyList(),
    val finishedAt: ZonedDateTime? = null,
    val costMs: Long = 0L,
)

/**
 * 参照 Niuliubate 的「日志与接口」诊断页（从设置页进入）：
 * - 接口状态：本地数据库三彩种概况/缺期体检 + 手动全量同步、九路开奖数据源并发延迟检测、运行以来真实请求统计；
 * - 运行日志：当日全局日志（按问题筛选、刷新、复制、分享）及未捕获闪退堆栈提示。
 */
@Composable
fun LogScreen(onBack: () -> Unit) {
    val c = App.c
    val t = tk
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    var entries by remember { mutableStateOf<List<AppLog.Entry>>(emptyList()) }
    var logsLoading by remember { mutableStateOf(true) }
    var crash by remember { mutableStateOf<AppLog.Crash?>(null) }
    var crashCount by remember { mutableIntStateOf(0) }

    var dbSummary by remember { mutableStateOf<DbSummary?>(null) }
    var dbSyncing by remember { mutableStateOf(false) }
    var dbReport by remember { mutableStateOf<String?>(null) }
    var probe by remember { mutableStateOf(ProbeState()) }
    val apiStats by ApiMonitor.stats.collectAsState()

    fun reloadLogs() {
        scope.launch {
            logsLoading = true
            val (list, latestCrash, crashes) = withContext(Dispatchers.IO) {
                Triple(AppLog.readToday(), AppLog.latestCrash(), AppLog.crashFiles().size)
            }
            entries = list
            crash = latestCrash
            crashCount = crashes
            logsLoading = false
        }
    }

    fun reloadDb() {
        scope.launch {
            dbSummary = withContext(Dispatchers.IO) { c.draws.dbSummary() }
        }
    }

    fun runProbe() {
        if (probe.running) return
        scope.launch {
            probe = probe.copy(running = true)
            val start = System.currentTimeMillis()
            val results = ApiProbe.probeAll(c.http, c.rules)
            probe = ProbeState(
                running = false,
                results = results,
                finishedAt = AppLog.nowBeijing(),
                costMs = System.currentTimeMillis() - start,
            )
            reloadLogs()
        }
    }

    fun syncDb() {
        if (dbSyncing) return
        scope.launch {
            dbSyncing = true
            val (summary, report) = withContext(Dispatchers.IO) { c.draws.syncAllForDiagnostics() }
            dbSummary = summary
            dbReport = report
            dbSyncing = false
            reloadLogs()
        }
    }

    LaunchedEffect(Unit) {
        reloadDb()
        reloadLogs()
        runProbe()
    }

    val subtitle = when {
        tab == 0 -> stringResource(R.string.logs_sub_api)
        logsLoading -> stringResource(R.string.logs_loading)
        else -> stringResource(R.string.logs_sub_count, entries.size)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        PageTopBar(
            title = stringResource(R.string.logs_title),
            subtitle = subtitle,
            left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) },
        )
        GoldSegmented(
            options = listOf(stringResource(R.string.logs_tab_api), stringResource(R.string.logs_tab_run)),
            selected = tab,
            onSelect = {
                tab = it
                AppLog.d("UI", "日志与接口页切换到 ${if (it == 0) "接口状态" else "运行日志"}")
                if (it == 1) reloadLogs() else reloadDb()
            },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(10.dp))

        AnimatedContent(
            targetState = tab,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
            label = "logTab",
            modifier = Modifier.weight(1f),
        ) { currentTab ->
            if (currentTab == 0) {
                ApiPane(
                    stats = apiStats,
                    probe = probe,
                    summary = dbSummary,
                    syncing = dbSyncing,
                    lastReport = dbReport,
                    onProbe = ::runProbe,
                    onSyncDb = ::syncDb,
                )
            } else {
                LogsPane(
                    entries = entries,
                    loading = logsLoading,
                    crash = crash,
                    crashCount = crashCount,
                    onRefresh = ::reloadLogs,
                )
            }
        }
    }
}

@Composable
private fun ApiPane(
    stats: Map<String, ApiMonitor.Stat>,
    probe: ProbeState,
    summary: DbSummary?,
    syncing: Boolean,
    lastReport: String?,
    onProbe: () -> Unit,
    onSyncDb: () -> Unit,
) {
    val t = tk
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "dbCard") { DbCard(summary, syncing, lastReport, onSyncDb) }
        item(key = "probeHeader") { ProbeHeader(probe, onProbe) }

        probe.results.groupBy { it.group }.forEach { (group, results) ->
            item(key = "pg-$group") { SectionTitle(group) }
            items(results, key = { "p-${it.group}-${it.url}" }) { ProbeRow(it, Modifier.animateItem()) }
        }

        item(key = "statsTitle") { SectionTitle(stringResource(R.string.logs_runtime_stats_title)) }
        if (stats.isEmpty()) {
            item(key = "statsEmpty") {
                Text(stringResource(R.string.logs_stats_empty), color = t.faint, fontSize = 12.sp)
            }
        }
        items(stats.entries.toList(), key = { "s-${it.key}" }) { (_, stat) -> StatRow(stat, Modifier.animateItem()) }
    }
}

@Composable
private fun DbCard(
    summary: DbSummary?,
    syncing: Boolean,
    lastReport: String?,
    onSync: () -> Unit,
) {
    val t = tk
    val syncLabel = formatSyncTime(summary?.latestSyncMs)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(t.card)
            .border(1.dp, t.line, RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.logs_db_title), color = t.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        syncing -> stringResource(R.string.logs_db_syncing)
                        syncLabel != null -> stringResource(R.string.logs_db_last_sync, syncLabel)
                        else -> stringResource(R.string.logs_db_never_sync)
                    },
                    color = t.dim,
                    fontSize = 12.sp,
                    style = TextStyle(fontFamily = NumberFont, fontFeatureSettings = "tnum"),
                )
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (syncing) t.gold.copy(alpha = 0.4f) else t.gold)
                    .clickable(enabled = !syncing, onClick = onSync)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (syncing) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = t.onGold, strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    stringResource(if (syncing) R.string.logs_syncing_btn else R.string.logs_sync_now_btn),
                    color = t.onGold,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        summary?.items?.forEach { st ->
            DbLotteryRow(st)
        }
        lastReport?.let {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.logs_db_report, it), color = t.faint, fontSize = 11.5.sp)
        }
    }
}

@Composable
private fun DbLotteryRow(st: DbLotteryStat) {
    val t = tk
    val hasIssues = st.problems.isNotEmpty()
    val rangeText = if (st.count == 0) {
        stringResource(R.string.logs_db_empty)
    } else {
        "${st.count} 期 · ${st.earliest?.take(10).orEmpty()} ~ ${st.latest?.take(10).orEmpty()}"
    }
    Column(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(lotteryAccent(st.lottery)))
            Spacer(Modifier.width(8.dp))
            Text(st.lottery.shortName, color = t.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(56.dp))
            Text(
                rangeText,
                color = t.dim,
                fontSize = 12.sp,
                style = TextStyle(fontFamily = NumberFont, fontFeatureSettings = "tnum"),
                modifier = Modifier.weight(1f),
            )
            Text(
                if (st.count == 0) "待同步" else if (hasIssues) "${st.problems.size} 项异常" else "完整",
                color = if (st.count == 0) t.faint else if (hasIssues) t.live else goodColor(t.dark),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (hasIssues) {
            Text(
                st.problems.joinToString("；") { "${it.kind}:${it.detail}" },
                color = t.live,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, top = 2.dp),
            )
        }
    }
}

@Composable
private fun ProbeHeader(probe: ProbeState, onProbe: () -> Unit) {
    val t = tk
    val total = probe.results.size
    val okCount = probe.results.count { it.ok }
    val failCount = total - okCount
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(t.card)
            .border(1.dp, t.line, RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.logs_probe_title), color = t.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            val summary = when {
                probe.running -> stringResource(R.string.logs_probe_running)
                probe.finishedAt == null -> stringResource(R.string.logs_probe_idle)
                else -> "正常 $okCount · 失败 $failCount · 用时 ${probe.costMs}ms · ${probe.finishedAt.format(CLOCK)}"
            }
            Text(
                summary,
                color = if (probe.finishedAt != null && failCount > 0 && !probe.running) warnColor(t.dark) else t.dim,
                fontSize = 12.sp,
                style = TextStyle(fontFamily = NumberFont, fontFeatureSettings = "tnum"),
            )
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (probe.running) t.gold.copy(alpha = 0.4f) else t.gold)
                .clickable(enabled = !probe.running, onClick = onProbe)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (probe.running) {
                CircularProgressIndicator(Modifier.size(14.dp), color = t.onGold, strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                when {
                    probe.running -> stringResource(R.string.logs_probe_btn_running)
                    probe.finishedAt == null -> stringResource(R.string.logs_probe_btn_start)
                    else -> stringResource(R.string.logs_probe_btn_retry)
                },
                color = t.onGold,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ProbeRow(result: ProbeResult, modifier: Modifier = Modifier) {
    val t = tk
    val statusColor = if (result.ok) goodColor(t.dark) else t.live
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.card.copy(alpha = 0.85f))
            .border(1.dp, t.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(result.name, color = t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                result.detail,
                color = if (result.ok) t.dim else t.live,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = NumberFont, fontFeatureSettings = "tnum"),
            )
            Text(result.url, color = t.faint, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        LatencyBadge(result.ms, failed = !result.ok)
    }
}

@Composable
private fun StatRow(stat: ApiMonitor.Stat, modifier: Modifier = Modifier) {
    val t = tk
    val (statusText, statusColor) = if (stat.lastOk == false) {
        "最近失败：${stat.lastError ?: "未知原因"}" to t.live
    } else {
        "正常" to goodColor(t.dark)
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.card.copy(alpha = 0.85f))
            .border(1.dp, t.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.width(10.dp))
            Text(stat.label, color = t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            stat.lastMs?.let { LatencyBadge(it, failed = stat.lastOk == false) }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "平均 ${stat.avgMs?.let { "${it}ms" } ?: "—"} · 成功 ${stat.ok} · 失败 ${stat.fail} · 成功率 ${stat.successRate}%",
            color = t.dim,
            fontSize = 11.5.sp,
            style = TextStyle(fontFamily = NumberFont, fontFeatureSettings = "tnum"),
        )
        Text(
            statusText + (stat.lastAt?.let { " · 最近请求 ${it.format(CLOCK)}" } ?: ""),
            color = statusColor,
            fontSize = 11.5.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = NumberFont, fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun LatencyBadge(ms: Long, failed: Boolean) {
    val t = tk
    val color = if (failed) t.live else latencyColor(ms, t.dark)
    val fraction by animateFloatAsState((ms / 2000f).coerceIn(0.05f, 1f), tween(450), label = "latency")
    Column(horizontalAlignment = Alignment.End) {
        Text(
            if (failed) "失败 ${ms}ms" else "${ms}ms",
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFamily = NumberFont, fontFeatureSettings = "tnum"),
        )
        Spacer(Modifier.height(3.dp))
        Box(Modifier.width(60.dp).height(4.dp).clip(RoundedCornerShape(50)).background(t.raise2)) {
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).clip(RoundedCornerShape(50)).background(color))
        }
    }
}

@Composable
private fun LogsPane(
    entries: List<AppLog.Entry>,
    loading: Boolean,
    crash: AppLog.Crash?,
    crashCount: Int,
    onRefresh: () -> Unit,
) {
    val t = tk
    val context = LocalContext.current
    var onlyProblems by rememberSaveable { mutableStateOf(false) }
    var showCrash by rememberSaveable { mutableStateOf(false) }
    val shown = if (onlyProblems) entries.filter { it.level == 'W' || it.level == 'E' } else entries

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionChip(stringResource(R.string.logs_only_problems), active = onlyProblems) { onlyProblems = !onlyProblems }
            ActionChip(stringResource(R.string.logs_refresh)) { onRefresh() }
            ActionChip(stringResource(R.string.logs_copy)) { copyText(context, exportText(shown), shown.size) }
            ActionChip(stringResource(R.string.logs_share)) { shareText(context, exportText(shown)) }
        }

        if (crash != null) {
            Row(
                Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.live.copy(alpha = 0.15f))
                    .clickable { showCrash = !showCrash }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "发现 $crashCount 次闪退记录，最近一次：${crash.name.removePrefix("crash-").removeSuffix(".log")}",
                    color = t.live,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (showCrash) "收起" else "查看",
                    color = t.live,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                )
            }
            AnimatedVisibility(visible = showCrash, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Text(
                    crash.content,
                    color = t.dim,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .fillMaxWidth()
                        .height(260.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.raise)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.logs_loading), color = t.dim)
            }
            shown.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(if (onlyProblems) R.string.logs_empty_problems else R.string.logs_empty),
                    color = t.dim,
                )
            }
            else -> LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
                items(shown.asReversed()) { entry -> LogLine(entry) }
            }
        }
    }
}

@Composable
private fun LogLine(entry: AppLog.Entry) {
    val t = tk
    val color = when (entry.level) {
        'E' -> t.live
        'W' -> warnColor(t.dark)
        'I' -> t.text
        else -> t.faint
    }
    Column {
        Text(
            entry.text.drop(11),
            color = color,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(t.line))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = tk.dim,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp),
    )
}

@Composable
private fun ActionChip(text: String, active: Boolean = false, onClick: () -> Unit) {
    val t = tk
    val shape = RoundedCornerShape(50)
    val bg by animateColorAsState(if (active) t.gold else Color.Transparent, tween(220), label = "chipBg")
    val fg by animateColorAsState(if (active) t.onGold else t.dim, tween(220), label = "chipFg")
    Text(
        text,
        color = fg,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, if (active) Color.Transparent else t.faint, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

private fun exportText(entries: List<AppLog.Entry>): String =
    entries.takeLast(500).joinToString("\n") { it.text }

private fun copyText(context: Context, text: String, count: Int) {
    val n = minOf(count, 500)
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("CelueAI 日志", text))
    Toast.makeText(context, "已复制 $n 条日志", Toast.LENGTH_SHORT).show()
    AppLog.i("UI", "复制日志 $n 条")
}

private fun shareText(context: Context, text: String) {
    AppLog.i("UI", "分享日志")
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "CelueAI 运行日志")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, "分享日志"))
}
