package com.celue.ai.ui

import com.celue.ai.ui.vendor.vendorName
import com.celue.ai.ui.vendor.LogoTile
import com.celue.ai.ui.kit.SwipeReveal
import com.celue.ai.data.TotalUsage
import com.celue.ai.data.BalanceCache
import com.celue.ai.data.Balance
import com.celue.ai.data.balanceUrl
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import com.celue.ai.R
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.theme.NumberFont
import com.celue.ai.ui.theme.tk
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.celue.ai.App
import com.celue.ai.data.DayUsage
import com.celue.ai.data.SessionEntity
import com.celue.ai.ui.chat.ChatScreen
import com.celue.ai.ui.chat.ChatViewModel
import com.celue.ai.ui.chat.fmtTokens
import com.celue.ai.ui.chat.prettyModel
import com.celue.ai.ui.draw.DrawScreen
import com.celue.ai.ui.prediction.PredictionScreen
import com.celue.ai.ui.logs.LogScreen
import com.celue.ai.ui.settings.SettingsScreen
import com.celue.ai.ui.strategy.StrategyDetailScreen
import com.celue.ai.ui.strategy.StrategyEditScreen
import com.celue.ai.ui.strategy.StrategyListScreen
import com.celue.ai.ui.vendor.VendorEditScreen
import com.celue.ai.ui.vendor.VendorListScreen
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun AppShell() {
    val nav = remember { Nav() }
    val chat: ChatViewModel = viewModel()
    val scope = rememberCoroutineScope()
    val drawer = remember { Animatable(0f) }
    val sessions by chat.sessions.collectAsState(initial = emptyList())

    fun openDrawer() = scope.launch { drawer.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 420f)) }
    fun closeDrawer() = scope.launch { drawer.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 480f)) }

    // 会话被清空 / 删除后，对话页回到新会话
    LaunchedEffect(sessions) {
        if (chat.sessionId > 0 && sessions.none { it.id == chat.sessionId }) chat.newSession()
    }

    // debug 包测试入口
    val cmd by com.celue.ai.DebugHooks.commands.collectAsState()
    LaunchedEffect(cmd) {
        val c = cmd ?: return@LaunchedEffect
        if (c.newSession) chat.newSession()
        when (c.open) {
            "drawer" -> openDrawer()
            "models" -> { nav.toTop(Route.Chat); chat.showModelSheet = true }
            "stop" -> chat.stop()
            "chat" -> nav.toTop(Route.Chat)
            "draws" -> nav.toTop(Route.Draws)
            "strategies" -> nav.toTop(Route.Strategies)
            "predictions" -> nav.toTop(Route.Predictions)
            "vendors" -> nav.push(Route.Vendors)
            "settings" -> nav.push(Route.Settings)
            "logs" -> nav.push(Route.Logs)
            "gallery" -> nav.push(Route.Gallery)
            null -> Unit
            else -> if (c.open.startsWith("vendor:")) nav.push(Route.VendorEdit(c.open.removePrefix("vendor:")))
                else if (c.open.startsWith("history:")) nav.push(Route.DrawHistory(c.open.removePrefix("history:")))
                else if (c.open.startsWith("strategy:")) c.open.removePrefix("strategy:").toLongOrNull()?.let { nav.push(Route.StrategyDetail(it)) }
                else if (c.open.startsWith("reviews:")) c.open.removePrefix("reviews:").toLongOrNull()?.let { nav.push(Route.StrategyReviews(it)) }
                else if (c.open.startsWith("review:")) c.open.removePrefix("review:").toLongOrNull()?.let { nav.push(Route.ReviewDetail(it)) }
                else if (c.open.startsWith("changes:")) c.open.removePrefix("changes:").toLongOrNull()?.let { nav.push(Route.StrategyChanges(it)) }
                else if (c.open.startsWith("edit:")) nav.push(Route.StrategyEdit(c.open.removePrefix("edit:").toLongOrNull()))
        }
        if (c.open != "drawer") closeDrawer()
        c.prompt?.let { nav.toTop(Route.Chat); chat.send(it) }
    }

    BackHandler(enabled = drawer.targetValue > 0f) { closeDrawer() }
    BackHandler(enabled = drawer.targetValue == 0f && nav.stack.size > 1) { nav.pop() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        com.celue.ai.ui.kit.AppBackground {}
        val drawerWidth = min(maxWidth * 0.72f, 300.dp)
        val widthPx = with(LocalDensity.current) { drawerWidth.toPx() }
        val radiusPx = with(LocalDensity.current) { 30.dp.toPx() }

        // 抽屉层（在后面，带视差）
        Box(
            Modifier.width(drawerWidth).fillMaxHeight().graphicsLayer {
                // 样稿：关着时整个移出屏幕、半透明，打开时滑入
                translationX = -(1f - drawer.value) * widthPx
                alpha = 0.4f + 0.6f * drawer.value
            }
        ) {
            DrawerContent(
                current = nav.top,
                chat = chat,
                sessions = sessions,
                onNavigate = { r -> nav.toTop(r); closeDrawer() },
                onOpenSession = { id -> chat.openSession(id); nav.toTop(Route.Chat); closeDrawer() },
                onVendors = { nav.push(Route.Vendors); closeDrawer() },
                onSettings = { nav.push(Route.Settings); closeDrawer() },
            )
        }

        // 内容层（打开抽屉时缩小、右移、圆角）
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val v = drawer.value
                translationX = v * widthPx
                // 打开抽屉时内容右移、缩到 0.9、圆角；不再改 alpha——之前 0.55→1
                // 的透明度变化会在点按钮切页时让右边主界面整块变亮/闪一下
                val s = 1f - 0.1f * v
                scaleX = s; scaleY = s
                transformOrigin = TransformOrigin(0f, 0.5f)
                shape = RoundedCornerShape(radiusPx * v)
                clip = v > 0.001f
                shadowElevation = 30f * v
            }
        ) {
            AnimatedContent(
                targetState = nav.top,
                transitionSpec = { transitionFor(nav.dir) },
                contentKey = { it.toString() },
                label = "nav",
            ) { route ->
                when (route) {
                    Route.Chat -> ChatScreen(
                        chat, onOpenDrawer = { openDrawer() },
                        onConfigureVendor = { nav.push(Route.VendorEdit(it)) },
                        onManageVendors = { nav.push(Route.Vendors) },
                        onOpenReview = { nav.push(Route.ReviewDetail(it)) },
                    )
                    Route.Draws -> DrawScreen(onOpenDrawer = { openDrawer() }, onOpenHistory = { nav.push(Route.DrawHistory(it.code)) })
                    is Route.DrawHistory -> com.celue.ai.ui.draw.DrawHistoryScreen(com.celue.ai.lottery.Lottery.of(route.code) ?: com.celue.ai.lottery.Lottery.XINAO, onBack = { nav.pop() })
                    Route.Strategies -> StrategyListScreen(
                        onOpenDrawer = { openDrawer() },
                        onOpen = { nav.push(Route.StrategyDetail(it)) },
                    )
                    is Route.StrategyDetail -> StrategyDetailScreen(
                        route.id, onBack = { nav.pop() },
                        onEdit = { nav.push(Route.StrategyEdit(route.id)) },
                        onReviews = { nav.push(Route.StrategyReviews(route.id)) },
                        onChanges = { nav.push(Route.StrategyChanges(route.id)) },
                        onUse = { text -> chat.newSession(); chat.draft = text; nav.toTop(Route.Chat) },
                    )
                    is Route.StrategyEdit -> StrategyEditScreen(route.id, onBack = { nav.pop() }, onDeleted = { nav.popTo { it == Route.Strategies } })
                    is Route.StrategyReviews -> com.celue.ai.ui.strategy.StrategyReviewsScreen(route.id, onBack = { nav.pop() }, onOpen = { nav.push(Route.ReviewDetail(it)) })
                    is Route.StrategyChanges -> com.celue.ai.ui.strategy.StrategyChangesScreen(route.id, onBack = { nav.pop() })
                    is Route.ReviewDetail -> com.celue.ai.ui.strategy.ReviewDetailScreen(route.id, onBack = { nav.pop() })
                    Route.Predictions -> PredictionScreen(
                        onOpenDrawer = { openDrawer() },
                        onOpenReview = { nav.push(Route.ReviewDetail(it)) },
                        onStartReview = { text -> chat.newSession(); chat.draft = text; nav.toTop(Route.Chat) },
                    )
                    Route.Vendors -> VendorListScreen(onBack = { nav.pop() }, onEdit = { nav.push(Route.VendorEdit(it)) })
                    is Route.VendorEdit -> VendorEditScreen(route.id, onBack = { nav.pop() })
                    Route.Settings -> SettingsScreen(onBack = { nav.pop() }, onLogs = { nav.push(Route.Logs) })
                    Route.Logs -> LogScreen(onBack = { nav.pop() })
                    Route.Gallery -> com.celue.ai.ui.kit.GalleryScreen()
                }
            }
            if (drawer.value > 0.001f) {
                val drag = rememberDraggableState { d -> scope.launch { drawer.snapTo((drawer.value + d / widthPx).coerceIn(0f, 1f)) } }
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { closeDrawer() } }
                        .draggable(drag, Orientation.Horizontal, onDragStopped = { v ->
                            if (v < -600f || drawer.value < 0.6f) closeDrawer() else openDrawer()
                        })
                )
            }
        }
    }
}

private fun transitionFor(dir: NavDir): ContentTransform = when (dir) {
    // 旧页保持不透明垫在下面，只有新页淡入/滑入；两页不会同时半透明，背景不会透出来
    // 旧页保持不透明 450ms，只让新页淡入/滑入；新页半透明时透出的是旧页，不是背景
    NavDir.PUSH -> (slideInHorizontally(spring(dampingRatio = 0.9f, stiffness = 380f)) { it / 3 } + fadeIn(tween(220))) togetherWith
        fadeOut(tween(450), targetAlpha = 1f)
    NavDir.POP -> (slideInHorizontally(spring(dampingRatio = 0.9f, stiffness = 380f)) { -it / 6 } + fadeIn(tween(220))) togetherWith
        fadeOut(tween(450), targetAlpha = 1f)
    NavDir.SWAP -> (fadeIn(tween(240, delayMillis = 60)) + scaleIn(tween(320, easing = FastOutSlowInEasing), initialScale = 0.96f)) togetherWith
        fadeOut(tween(450), targetAlpha = 1f)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerContent(
    current: Route,
    chat: ChatViewModel,
    sessions: List<SessionEntity>,
    onNavigate: (Route) -> Unit,
    onOpenSession: (Long) -> Unit,
    onVendors: () -> Unit,
    onSettings: () -> Unit,
) {
    val t = tk
    val prefs by chat.prefs.collectAsState()
    var editing by remember { mutableStateOf<SessionEntity?>(null) }
    var swiped by remember { mutableStateOf<Long?>(null) }
    // 测试入口：--ez revealfirst true 打开抽屉时把第一条会话的删除按钮露出来（截图验收用）
    val reveal by com.celue.ai.DebugHooks.revealFirstSession.collectAsState()
    LaunchedEffect(reveal, sessions.firstOrNull()?.id) { if (reveal) swiped = sessions.firstOrNull()?.id }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(start = 10.dp, end = 10.dp, top = 18.dp, bottom = 14.dp)) {
        UsageHeader(onBalance = onVendors)
        Spacer(Modifier.height(16.dp))
        NavItem(LineIcons.messageSquare, stringResource(R.string.nav_chat), current == Route.Chat) { onNavigate(Route.Chat) }
        NavItem(LineIcons.balls, stringResource(R.string.nav_draws), current == Route.Draws) { onNavigate(Route.Draws) }
        NavItem(LineIcons.target, stringResource(R.string.nav_strategies), current == Route.Strategies || current is Route.StrategyDetail || current is Route.StrategyReviews || current is Route.StrategyChanges || current is Route.ReviewDetail || current is Route.StrategyEdit) { onNavigate(Route.Strategies) }
        NavItem(LineIcons.listChecks, stringResource(R.string.nav_predictions), current == Route.Predictions) { onNavigate(Route.Predictions) }
        Row(Modifier.padding(start = 14.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LineIcon(LineIcons.history, t.faint, 18.dp)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.drawer_recent), style = TextStyle(fontSize = 13.5.sp, color = t.faint))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (sessions.isEmpty()) item {
                Text(stringResource(R.string.drawer_no_sessions), style = TextStyle(fontSize = 13.sp, color = t.faint), modifier = Modifier.padding(start = 14.dp, top = 6.dp))
            }
            items(sessions, key = { it.id }) { s ->
                val sel = s.id == chat.sessionId && current == Route.Chat
                // 左滑露出「删除」，点一下就删（用户：不用长按）；同一时间只开一行。长按仍可改名。
                SwipeReveal(
                    revealed = swiped == s.id,
                    onRevealedChange = { open -> swiped = if (open) s.id else null },
                    actionWidth = 76.dp,
                    action = {
                        Row(
                            Modifier.fillMaxSize().padding(start = 6.dp).clip(RoundedCornerShape(12.dp)).background(t.live)
                                .clickable { swiped = null; chat.deleteSession(s.id) },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                        ) {
                            LineIcon(LineIcons.trash2, Color.White, 16.dp)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_delete), style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White))
                        }
                    },
                ) {
                    Text(
                        s.title,
                        style = TextStyle(fontSize = 15.sp, color = if (sel) t.text else t.dim),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (sel) t.raise2 else Color.Transparent)
                            .combinedClickable(
                                onClick = { if (swiped != null) swiped = null else onOpenSession(s.id) },
                                onLongClick = { swiped = null; editing = s },
                            )
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp).background(t.line))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(18.dp)).background(t.raise).border(1.dp, t.line, RoundedCornerShape(18.dp))
                    .clickable(onClick = onVendors).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(LineIcons.cloud, t.dim, 22.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    val v = App.c.settings.vendor(prefs.vendorId)
                    Text(stringResource(R.string.drawer_vendors), style = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = t.text), maxLines = 1)
                    Text("${com.celue.ai.ui.vendor.vendorName(v)} · ${prettyModel(prefs.model)}", style = TextStyle(fontSize = 12.5.sp, color = t.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(t.raise).border(1.dp, t.line, RoundedCornerShape(18.dp)).clickable(onClickLabel = stringResource(R.string.cd_settings), onClick = onSettings),
                contentAlignment = Alignment.Center,
            ) { LineIcon(LineIcons.settings, t.dim, 22.dp) }
        }
    }

    editing?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = t.pop,
            title = { Text(stringResource(R.string.session_title), color = t.text) },
            text = { com.celue.ai.ui.kit.InputBox(name, { name = it }, placeholder = stringResource(R.string.field_name)) },
            confirmButton = {
                TextButton({ chat.renameSession(s.id, name.trim().ifBlank { s.title }); editing = null }) { Text(stringResource(R.string.action_save), color = t.gold) }
            },
            dismissButton = {
                Row {
                    TextButton({ chat.deleteSession(s.id); editing = null }) { Text(stringResource(R.string.action_delete), color = t.live) }
                    TextButton({ editing = null }) { Text(stringResource(R.string.action_cancel), color = t.dim) }
                }
            },
        )
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val t = tk
    Row(
        Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(16.dp)).background(if (selected) t.raise2 else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, if (selected) t.gold else t.dim, 22.dp)
        Spacer(Modifier.width(14.dp))
        Text(label, style = TextStyle(fontSize = 16.sp, color = if (selected) t.text else t.dim, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal))
    }
}

/** 今日 Token（样稿 07）：输入金色大数字、输出白色，右边近 7 天的柱子（今天金色）。 */
@Composable
private fun UsageHeader(onBalance: () -> Unit) {
    val t = tk
    val c = App.c
    val today = remember { LocalDate.now().toString() }
    val from = remember { LocalDate.now().minusDays(6).toString() }
    val u by c.db.usage().observeDay(today).collectAsState(initial = TotalUsage(0, 0, 0, 0))
    val daily by c.db.usage().observeDaily(from).collectAsState(initial = emptyList())
    val inTok = u.input ?: 0L
    val outTok = u.output ?: 0L
    val hit = u.cacheRead ?: 0L
    val prefs by c.settings.chat.collectAsState()
    val vendor = remember(prefs.vendorId) { c.settings.vendor(prefs.vendorId) }
    var balance by remember { mutableStateOf<Balance?>(null) }
    // 换厂商、或用量变了（刚跑完一轮）就看一眼余额；30 秒内不重复查
    LaunchedEffect(prefs.vendorId, outTok) { balance = BalanceCache.get(c.http, c.settings.vendor(prefs.vendorId), c.settings.apiKey(prefs.vendorId)) }
    val anim = remember { Animatable(0f) }
    LaunchedEffect(inTok + outTok) { anim.snapTo(0f); anim.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val total by c.db.usage().observeTotal().collectAsState(initial = TotalUsage(0, 0, 0, 0))
    // 厂商卡（方案 C，用户：卡片包住余额、总 Token 和当天的输入输出）；点一下进厂商设置
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(t.raise).border(1.dp, t.line, RoundedCornerShape(18.dp))
            .clickable(onClick = onBalance).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        val hasBalanceApi = balanceUrl(vendor.id, vendor.baseUrl) != null
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoTile(vendor.id, 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (hasBalanceApi) {
                    Text(stringResource(R.string.drawer_vendor_balance, vendorName(vendor)), style = TextStyle(fontSize = 12.sp, color = t.faint), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(balance?.text ?: "—", style = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 26.sp, color = t.text), maxLines = 1)
                } else {
                    // 没有余额接口：不显示余额，改显示当前厂商和模型
                    Text(vendorName(vendor), style = TextStyle(fontSize = 12.sp, color = t.faint), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(prefs.model, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp, color = t.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            WeekBars(daily, Modifier.width(56.dp).height(26.dp))
        }
        Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(t.line))
        Row {
            @Composable
            fun cell(label: String, value: Long, color: Color, size: Int, m: Modifier) = Column(m) {
                Text(label, style = TextStyle(fontSize = 11.5.sp, color = t.faint), maxLines = 1)
                Text(fmtTokens((value * anim.value).toLong()), style = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight.Bold, fontSize = size.sp, color = color), maxLines = 1)
            }
            cell(stringResource(R.string.drawer_today_token), inTok + outTok, t.gold, 20, Modifier.weight(1.2f))
            cell(stringResource(R.string.drawer_in), inTok, t.text, 17, Modifier.weight(1f))
            cell(stringResource(R.string.drawer_out), outTok, t.text, 17, Modifier.weight(1f))
        }
        val rate = if (inTok > 0) "${hit * 100 / inTok}%" else "—"
        Text(
            stringResource(R.string.drawer_total_line, fmtTokens((total.input ?: 0L) + (total.output ?: 0L)), fmtTokens(hit), rate),
            Modifier.padding(top = 8.dp), style = TextStyle(fontSize = 11.5.sp, color = t.faint), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WeekBars(daily: List<DayUsage>, modifier: Modifier) {
    val t = tk
    val days = remember { (6 downTo 0).map { LocalDate.now().minusDays(it.toLong()).toString() } }
    val values = days.map { d -> daily.firstOrNull { it.day == d }?.let { it.input + it.output } ?: 0L }
    val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 120f)) }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            val frac = (v.toFloat() / max).coerceIn(0.18f, 1f) * grow.value
            Box(Modifier.weight(1f).fillMaxHeight(frac).clip(RoundedCornerShape(2.dp)).background(if (i == values.lastIndex) t.gold else t.raise2))
        }
    }
}
