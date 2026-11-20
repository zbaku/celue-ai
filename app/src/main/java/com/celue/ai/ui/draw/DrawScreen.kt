package com.celue.ai.ui.draw

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.celue.ai.App
import com.celue.ai.R
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.ui.kit.PageTopBar
import com.celue.ai.ui.kit.dateLabel
import com.celue.ai.ui.kit.TopIcon
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.Ball
import com.celue.ai.ui.kit.BallPlaceholder
import com.celue.ai.ui.kit.FlipCountdown
import com.celue.ai.ui.kit.GlassCard
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.kit.Pill
import com.celue.ai.ui.kit.waveOf
import com.celue.ai.ui.theme.tk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 每个彩种的点缀色（样稿：新澳金、澳门粉红、三分彩蓝）。 */
fun accentOf(l: Lottery): Color = when (l) {
    Lottery.XINAO -> Color(0xFFF5C76B)
    Lottery.AOMEN -> Color(0xFFFF5C7A)
    Lottery.SANFEN -> Color(0xFF6E8BFF)
}

@Composable
fun lotteryFullName(l: Lottery): String = when (l) {
    Lottery.XINAO -> stringResource(R.string.lottery_full_xinao)
    Lottery.AOMEN -> stringResource(R.string.lottery_full_aomen)
    Lottery.SANFEN -> stringResource(R.string.lottery_full_sanfen)
}

/** 开奖页（样稿 08 / 09）：三个彩种各一张卡，下拉刷新；点卡片右上角进往期开奖。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrawScreen(onOpenDrawer: () -> Unit, onOpenHistory: (Lottery) -> Unit) {
    val t = tk
    val c = App.c
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    suspend fun refreshAll(force: Boolean) = coroutineScope {
        Lottery.entries.map { l -> async { runCatching { c.draws.syncHistory(l, force); c.draws.refreshLatest(l, force = true) } } }.awaitAll()
    }
    LaunchedEffect(Unit) { refreshAll(false) }

    // 设置里的「开奖页默认彩种」排第一，其余照原顺序
    val first by c.settings.defaultLottery.collectAsState()
    val order = remember(first) { listOf(first) + Lottery.entries.filter { it != first } }
    val latest = Lottery.entries.associateWith { l -> c.draws.observe(l, 1).collectAsState(initial = null).value?.firstOrNull()?.let { with(c.draws) { it.toDraw() } } }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TopIcon(LineIcons.menu, stringResource(R.string.cd_menu), onOpenDrawer)
            Box(Modifier.weight(1f).padding(end = 44.dp), contentAlignment = Alignment.Center) { TonightLine(latest, now) }
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; refreshAll(true); refreshing = false } },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(order, key = { it.code }) { l -> LotteryCard(l, latest[l], now) { onOpenHistory(l) } }
            }
        }
    }
}

private val SHANGHAI_ZONE = java.time.ZoneId.of("Asia/Shanghai")

/** 顶部一句话：今晚还有几场、下一场是哪个。 */
@Composable
private fun TonightLine(latest: Map<Lottery, Draw?>, now: Long) {
    val t = tk
    val c = App.c
    val nowBj = LocalDateTime.now(SHANGHAI_ZONE)
    val upcoming = Lottery.entries.filter { it.isDaily }.mapNotNull { l ->
        latest[l]?.let { d -> c.draws.nextDrawTime(d)?.let { l to it } }
    }.filter { (_, at) -> at.toLocalDate() == nowBj.toLocalDate() && Duration.between(nowBj, at).toMillis() > -60_000 }
        .sortedBy { it.second }
    val style = TextStyle(fontSize = 15.sp, color = t.dim)
    if (upcoming.isEmpty()) {
        Text(stringResource(R.string.board_done), style = style)
        return
    }
    val (l, at) = upcoming.first()
    val name = when (l) { Lottery.XINAO -> stringResource(R.string.lottery_xinao); Lottery.AOMEN -> stringResource(R.string.lottery_aomen); else -> stringResource(R.string.lottery_sanfen) }
    val head = stringResource(R.string.board_tonight, upcoming.size)
    val next = stringResource(R.string.board_next)
    Text(
        buildAnnotatedString {
            append("$head · $next ")
            withStyle(SpanStyle(color = accentOf(l))) { append("● ") }
            withStyle(SpanStyle(color = t.text, fontWeight = FontWeight.Bold)) { append("$name ${at.toLocalTime().toString().take(5)}") }
        },
        style = style, maxLines = 1,
    )
}

/** 一个彩种的卡：最新一期、下一期倒计时；到点前后轮询直播接口，开奖中逐颗显示（样稿 09）。 */
@Composable
internal fun LotteryCard(l: Lottery, latest: Draw?, now: Long, onOpen: (() -> Unit)?) {
    val t = tk
    val c = App.c
    val acc = accentOf(l)
    var live by remember(l) { mutableStateOf<Draw?>(null) }
    val latestState = rememberUpdatedState(latest)
    LaunchedEffect(l) {
        while (true) {
            val last = latestState.value
            val next = last?.let { c.draws.nextDrawTime(it) }
            if (next == null) { delay(5000); continue }
            val untilMs = Duration.between(LocalDateTime.now(SHANGHAI_ZONE), next).toMillis()
            val window = if (l.isDaily) 60_000L else 8_000L
            if (untilMs > window) { delay(minOf(untilMs - window, 30_000L)); continue }
            val d = c.draws.fetchLive(l)
            if (d != null && d.expect != last.expect) {
                live = d
                if (d.complete) { delay(4000); c.draws.refreshLatest(l, force = true); live = null }
            }
            delay(if (-untilMs > 20 * 60_000L) 30_000L else 2_000L)
        }
    }
    val fake by com.celue.ai.DebugHooks.fakeLive.collectAsState()
    val fakeDraw = if (fake == l.code && latest != null) latest.copy(expect = c.draws.nextExpect(latest), numbers = latest.numbers.take(6), zodiacs = latest.zodiacs.take(6)) else null
    val drawing = (fakeDraw ?: live)?.complete == false
    val shown = fakeDraw ?: live ?: latest
    GlassCard(Modifier.fillMaxWidth(), radius = 26.dp, padding = 18.dp, tint = acc, rim = if (drawing) acc else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(acc))
            Spacer(Modifier.width(10.dp))
            Text(lotteryFullName(l), style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = t.text))
            if (drawing) {
                Spacer(Modifier.width(8.dp))
                Pill(stringResource(R.string.drawing_badge), t.live, filled = true)
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(10.dp)).then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (l.isDaily) stringResource(R.string.schedule_daily, scheduleTime(latest)) else stringResource(R.string.schedule_3min),
                    style = TextStyle(fontSize = 13.5.sp, color = t.dim),
                )
                if (onOpen != null) LineIcon(LineIcons.chevronRight, t.faint, 16.dp)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (shown == null) {
            Text(stringResource(R.string.no_draws), style = TextStyle(fontSize = 14.sp, color = t.dim))
            return@GlassCard
        }
        val issue = if (l.isDaily) shown.expect else shown.expect.takeLast(3)
        val date = NumberRules.parseTime(shown.openTime)
        if (drawing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.issue_n, issue) + " · " + stringResource(R.string.drawing_now), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text))
                Spacer(Modifier.weight(1f))
                Text(stringResource(R.string.drawn_count, shown.numbers.size), style = TextStyle(fontSize = 14.sp, color = acc))
            }
        } else {
            val sub = date?.let { if (l.isDaily) dateLabel(it.toLocalDate()) else dateLabel(it.toLocalDate(), false) + " " + it.toLocalTime().toString().take(5) }.orEmpty()
            Text(stringResource(R.string.issue_n, issue) + " · " + sub, style = TextStyle(fontSize = 15.sp, color = t.dim))
        }
        Spacer(Modifier.height(10.dp))
        BallRow(shown, 40.dp)
        Box(Modifier.padding(vertical = 14.dp).fillMaxWidth().height(1.dp).background(t.line))
        if (drawing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(t.live).border(2.dp, t.live.copy(alpha = 0.3f), CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.live_now), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.live))
            }
        } else {
            val next = latest?.let { c.draws.nextDrawTime(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val nextIssue = latest?.let { c.draws.nextExpect(it) }.orEmpty().let { if (l.isDaily) it else it.takeLast(3) }
                    Text(stringResource(R.string.until_issue, nextIssue), style = TextStyle(fontSize = 15.sp, color = t.dim))
                    if (next != null) {
                        Text(
                            if (l.isDaily) dateLabel(next.toLocalDate()) + " " + next.toLocalTime().toString().take(5) else dateLabel(next.toLocalDate(), false) + " " + next.toLocalTime().toString().take(5),
                            style = TextStyle(fontSize = 12.5.sp, color = t.faint),
                        )
                    }
                }
                if (next != null) {
                    val left = Duration.between(LocalDateTime.now(SHANGHAI_ZONE), next).seconds.coerceAtLeast(0)
                    FlipCountdown(left, soon = left < 60, color = t.text, soonColor = acc)
                }
            }
        }
    }
}

private fun scheduleTime(d: Draw?): String = d?.openTime?.let { NumberRules.parseTime(it)?.toLocalTime()?.toString()?.take(5) } ?: "--:--"

/** 7 个球（第 7 个是特码，金边）+ 生肖；开奖中没开出的位置转圈。球的大小按宽度自适应，最大 maxBall。 */
@Composable
fun BallRow(d: Draw, maxBall: Dp) {
    val t = tk
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val plus = 18.dp
        val gap = 6.dp
        val size = min(maxBall, (maxWidth - plus - gap * 7) / 7)
        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Top) {
            for (i in 0 until 7) {
                if (i == 6) Text("+", Modifier.width(plus).padding(top = size / 2 - 11.dp), style = TextStyle(fontSize = 20.sp, color = t.faint, textAlign = TextAlign.Center))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val n = d.numbers.getOrNull(i)
                    if (n != null) Ball(n, waveOf(n), size, special = i == 6) else BallPlaceholder(size)
                    Spacer(Modifier.height(6.dp))
                    Text(d.zodiacs.getOrNull(i).orEmpty(), style = TextStyle(fontSize = 13.sp, color = if (i == 6) t.text else t.dim))
                }
            }
        }
    }
}

/** 往期开奖（样稿 10）：最近 150 期。 */
@Composable
fun DrawHistoryScreen(l: Lottery, onBack: () -> Unit) {
    val t = tk
    val c = App.c
    val rows by c.draws.observe(l, 150).collectAsState(initial = null)
    val list = remember(rows) { rows?.map { with(c.draws) { it.toDraw() } }.orEmpty() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack)
            Spacer(Modifier.width(6.dp))
            Column {
                Text(lotteryFullName(l), style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = t.text))
                Text(stringResource(R.string.history_subtitle, list.size), style = TextStyle(fontSize = 13.sp, color = t.dim))
            }
        }
        // 实时开奖（参考 Niuliubate：状态卡固定在顶栏下面，翻历史时也一直看得到）：倒计时 / 开奖中逐颗出号 / 刚开完
        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { LotteryCard(l, list.firstOrNull(), now, onOpen = null) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.expect }) { d ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(t.card.copy(alpha = 0.85f)).border(1.dp, t.line, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.issue_n, if (l.isDaily) d.expect else d.expect.takeLast(3)), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text))
                        Spacer(Modifier.weight(1f))
                        val at = NumberRules.parseTime(d.openTime)
                        Text(
                            at?.let { if (l.isDaily) dateLabel(it.toLocalDate()) else dateLabel(it.toLocalDate(), false) + " " + it.toLocalTime().toString().take(5) }.orEmpty(),
                            style = TextStyle(fontSize = 12.5.sp, color = t.faint),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    BallRow(d, 36.dp)
                }
            }
        }
    }
}
