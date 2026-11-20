package com.celue.ai.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.R
import com.celue.ai.ai.ChatEngine
import com.celue.ai.data.ThinkingLevel
import com.celue.ai.data.VendorConfig
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.PageTopBar
import com.celue.ai.ui.kit.TopIcon
import com.celue.ai.ui.kit.GoldSegmented
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.theme.tk
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(vm: ChatViewModel, onOpenDrawer: () -> Unit, onConfigureVendor: (String) -> Unit, onManageVendors: () -> Unit, onOpenReview: (Long) -> Unit = {}) {
    val onReview = reviewAction(onOpenReview, onStart = { vm.draft = it })
    val t = tk
    val prefs by vm.prefs.collectAsState()
    val vendors by vm.vendors.collectAsState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // 跟随到底：流式期间只要用户没手动往上翻，就一直贴着最新内容
    var follow by remember { mutableStateOf(true) }
    // 最新回合的预测卡片高度：结束时滚到卡片上沿、跳过卡片，让结论留在视口里
    var latestCardHeight by remember { mutableIntStateOf(0) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) follow = false }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 24 }
            .collect { if (it) follow = true }
    }
    LaunchedEffect(vm.epoch) { follow = true; latestCardHeight = 0; listState.scrollToItem(0) }
    LaunchedEffect(vm.turns.size) { if (vm.turns.isNotEmpty()) { follow = true; listState.animateScrollToItem(0) } }
    LaunchedEffect(vm.streaming) {
        if (vm.streaming) {
            while (true) {
                if (follow && !listState.isScrollInProgress && (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0)) {
                    listState.scrollToItem(0)
                }
                delay(100)
            }
        } else {
            delay(450)
            // 卡片在 streaming 结束时才出现；滚到卡片之前，结论不被顶出屏幕
            if (follow) listState.animateScrollToItem(0, latestCardHeight)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            PageTopBar(
                title = vm.title.ifBlank { stringResource(R.string.chat_new_session) },
                left = { TopIcon(LineIcons.menu, stringResource(R.string.cd_menu), onOpenDrawer) },
                right = { TopIcon(LineIcons.messageSquarePlus, stringResource(R.string.cd_new_chat), { vm.newSession() }, enabled = vm.turns.isNotEmpty() || vm.sessionId > 0) },
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = vm.turns.isEmpty(),
                    transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(180)) },
                    label = "chatBody",
                ) { empty ->
                    if (empty) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.chat_greeting), style = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Bold, color = t.text))
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            reverseLayout = true,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
                        ) {
                            val items = vm.turns.asReversed()
                            itemsIndexed(items, key = { _, turn -> turn.id }) { i, turn ->
                                TurnView(turn, isLast = i == 0, onRetry = { vm.retry(turn) }, onReview = onReview, onCardHeight = { if (i == 0) latestCardHeight = it })
                            }
                        }
                    }
                }
            }
            Composer(
                text = vm.draft,
                onText = { vm.draft = it },
                streaming = vm.streaming,
                modelLabel = prettyModel(prefs.model),
                onModel = { vm.showModelSheet = !vm.showModelSheet },
                onSend = { vm.send(); scope.launch { listState.animateScrollToItem(0) } },
                onStop = { vm.stop() },
            )
        }
        AnimatedVisibility(vm.showModelSheet, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { vm.showModelSheet = false })
        }
        AnimatedVisibility(
            vm.showModelSheet,
            modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding().imePadding().padding(start = 12.dp, bottom = 112.dp),
            enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.92f, transformOrigin = TransformOrigin(0f, 1f)),
            exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.95f, transformOrigin = TransformOrigin(0f, 1f)),
        ) {
            ModelPopover(
                vendors = vendors,
                currentVendor = prefs.vendorId,
                currentModel = prefs.model,
                level = prefs.level,
                onLevel = { vm.selectLevel(it) },
                onPick = { v, m -> vm.selectModel(v, m); vm.showModelSheet = false },
                onConfigure = { vm.showModelSheet = false; onConfigureVendor(it) },
                onManage = { vm.showModelSheet = false; onManageVendors() },
            )
        }
    }
}

/** 一级页面的顶栏（样稿：左边菜单、紧跟标题、右边一个操作图标）。 */
@Composable
private fun Composer(
    text: String,
    onText: (String) -> Unit,
    streaming: Boolean,
    modelLabel: String,
    onModel: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val t = tk
    Box(Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 12.dp)) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Brush.verticalGradient(listOf(t.rimTop, t.rimBot))).padding(1.5.dp)) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.5.dp))
                    .background(Brush.linearGradient(listOf(t.card, t.cardEnd)))
                    .padding(start = 16.dp, end = 10.dp, top = 13.dp, bottom = 10.dp),
            ) {
                Box(Modifier.fillMaxWidth().padding(end = 6.dp)) {
                    if (text.isEmpty()) Text(stringResource(R.string.chat_placeholder), style = TextStyle(fontSize = 15.5.sp, color = t.faint), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(
                        value = text, onValueChange = { onText(it.take(ChatEngine.MAX_USER_TEXT_LEN)) },
                        textStyle = TextStyle(fontSize = 15.5.sp, lineHeight = 23.sp, color = t.text),
                        cursorBrush = SolidColor(t.gold), maxLines = 6, modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.widthIn(max = 180.dp).height(40.dp).clip(CircleShape).background(t.raise).border(1.dp, t.line, CircleShape)
                            .clickable(onClick = onModel).padding(start = 14.dp, end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(modelLabel, Modifier.weight(1f, fill = false), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = t.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(4.dp))
                        LineIcon(LineIcons.chevronDown, t.dim, 16.dp)
                    }
                    Spacer(Modifier.weight(1f))
                    SendButton(streaming = streaming, enabled = text.isNotBlank(), onSend = onSend, onStop = onStop)
                }
            }
        }
    }
}

/** 发送键：空时淡色，能发时金色箭头，流式中金色停止键外加一圈转动的弧（样稿 02）。 */
@Composable
private fun SendButton(streaming: Boolean, enabled: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    val t = tk
    val active = streaming || enabled
    val desc = stringResource(if (streaming) R.string.cd_stop else R.string.cd_send)
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        if (streaming) {
            val spin = rememberInfiniteTransition(label = "ring")
            val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "a")
            Canvas(Modifier.size(48.dp).rotate(angle)) {
                drawArc(t.gold, -90f, 100f, false, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (active) t.gold else t.raise2)
                .clickable(enabled = active) { if (streaming) onStop() else onSend() }
                .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(streaming, transitionSpec = { (scaleIn(spring(dampingRatio = 0.6f)) + fadeIn()) togetherWith (scaleOut() + fadeOut()) }, label = "send") { s ->
                if (s) Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(t.onGold))
                else LineIcon(LineIcons.arrowUp, if (active) t.onGold else t.faint, 20.dp)
            }
        }
    }
}

/** 模型与思考深度弹窗（样稿 06）：按厂商分组的模型、思考深度、管理云端 API。 */
@Composable
private fun ModelPopover(
    vendors: List<VendorConfig>,
    currentVendor: String,
    currentModel: String,
    level: ThinkingLevel,
    onLevel: (ThinkingLevel) -> Unit,
    onPick: (String, String) -> Unit,
    onConfigure: (String) -> Unit,
    onManage: () -> Unit,
) {
    val t = tk
    val levels = listOf(ThinkingLevel.STANDARD to R.string.level_standard, ThinkingLevel.HIGH to R.string.level_high, ThinkingLevel.MAX to R.string.level_max)
    Column(
        Modifier.width(270.dp).heightIn(max = 520.dp).clip(RoundedCornerShape(20.dp)).background(t.pop).border(1.dp, t.line, RoundedCornerShape(20.dp))
            .verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
    ) {
        val shown = vendors.filter { it.hasKey || it.id == currentVendor }
        shown.forEach { v ->
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(com.celue.ai.ui.vendor.vendorName(v), Modifier.weight(1f), style = TextStyle(fontSize = 13.sp, color = t.faint))
                if (!v.hasKey) Text(stringResource(R.string.model_add_key), Modifier.clip(RoundedCornerShape(8.dp)).clickable { onConfigure(v.id) }.padding(6.dp), style = TextStyle(fontSize = 13.sp, color = t.gold))
            }
            v.models.forEach { m ->
                val sel = v.id == currentVendor && m == currentModel
                Row(
                    Modifier.fillMaxWidth().clickable { if (v.hasKey) onPick(v.id, m) else onConfigure(v.id) }.padding(horizontal = 20.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(prettyModel(m), Modifier.weight(1f), style = TextStyle(fontSize = 16.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = t.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (sel) LineIcon(LineIcons.check, t.gold, 18.dp)
                }
            }
        }
        Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(t.line))
        Text(stringResource(R.string.model_level), Modifier.padding(start = 18.dp, top = 2.dp, bottom = 8.dp), style = TextStyle(fontSize = 13.sp, color = t.faint))
        GoldSegmented(levels.map { stringResource(it.second) }, levels.indexOfFirst { it.first == level }.coerceAtLeast(0), { onLevel(levels[it].first) }, Modifier.padding(horizontal = 12.dp))
        Row(Modifier.fillMaxWidth().clickable(onClick = onManage).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.model_manage), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text))
            Spacer(Modifier.width(4.dp))
            LineIcon(LineIcons.chevronRight, t.dim, 16.dp)
        }
    }
}
