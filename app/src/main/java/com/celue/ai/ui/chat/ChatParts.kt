package com.celue.ai.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.R
import com.celue.ai.ai.NoticeKind
import com.celue.ai.ai.ToolStatus
import com.celue.ai.ai.TurnStatus
import com.celue.ai.ai.UiNotice
import com.celue.ai.ai.UiText
import com.celue.ai.ai.UiThinking
import com.celue.ai.ai.UiTool
import com.celue.ai.ai.UiTurn
import com.celue.ai.ui.components.MarkdownText
import com.celue.ai.ui.kit.ShimmerText
import com.celue.ai.ui.kit.TypingDots
import com.celue.ai.ui.components.rememberSmoothText
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.theme.tk
import java.util.Locale

/** 首次出现时上浮淡入（样稿 rise），只给流式中新出现的块用。 */
fun Modifier.appear(enabled: Boolean): Modifier = composed {
    val a = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(Unit) { if (enabled) a.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) }
    graphicsLayer {
        alpha = a.value
        translationY = (1f - a.value) * 8.dp.toPx()
    }
}

fun prettyModel(id: String): String {
    val m = Regex("^claude-(opus|sonnet|haiku|fable|mythos)-(\\d+)(?:-(\\d+))?$").find(id) ?: return id
    val name = m.groupValues[1].replaceFirstChar { it.uppercase() }
    val ver = m.groupValues[2] + (m.groupValues[3].takeIf { it.isNotEmpty() }?.let { ".$it" } ?: "")
    return "$name $ver"
}

fun fmtTokens(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.2fM", n / 1_000_000.0)
    n >= 10_000 -> String.format(Locale.US, "%.1fk", n / 1000.0)
    n >= 1000 -> String.format(Locale.US, "%.2fk", n / 1000.0)
    else -> n.toString()
}

/** 工具的线条图标（查询开奖=三个球、数据统计=柱状图、策略方案=靶心、检索记忆=历史、读取全文=文本卷轴……）。 */
fun toolIcon(name: String): ImageVector = when (name) {
    "draws" -> LineIcons.balls
    "lottery_stats" -> LineIcons.chartColumn
    "strategy" -> LineIcons.target
    "record_prediction" -> LineIcons.filePenLine
    "past_predictions" -> LineIcons.listChecks
    "reviews" -> LineIcons.clipboardCheck
    "search_memory" -> LineIcons.history
    "read_tool_output" -> LineIcons.scrollText
    else -> LineIcons.sparkles
}

@Composable
fun toolTitle(name: String, fallback: String): String = when (name) {
    "draws" -> stringResource(R.string.tool_draws)
    "lottery_stats" -> stringResource(R.string.tool_lottery_stats)
    "strategy" -> stringResource(R.string.tool_strategy)
    "record_prediction" -> stringResource(R.string.tool_record_prediction)
    "past_predictions" -> stringResource(R.string.tool_past_predictions)
    "reviews" -> stringResource(R.string.tool_reviews)
    "search_memory" -> stringResource(R.string.tool_search_memory)
    "read_tool_output" -> stringResource(R.string.tool_read_tool_output)
    else -> fallback
}

private val PREDICTION_ID = Regex("#(\\d+)")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TurnView(turn: UiTurn, isLast: Boolean, onRetry: () -> Unit, onReview: ((PredictionCardData) -> Unit)? = null, onCardHeight: (Int) -> Unit = {}) {
    val t = tk
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val animate = remember { turn.status == TurnStatus.STREAMING }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (turn.userText.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxWidth().appear(animate), contentAlignment = Alignment.CenterEnd) {
                Text(
                    turn.userText,
                    style = TextStyle(fontSize = 15.5.sp, lineHeight = 25.sp, color = t.text),
                    modifier = Modifier
                        .widthIn(max = maxWidth * 0.84f)
                        .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                        .background(t.userBubble)
                        .combinedClickable(onClick = {}, onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            clipboard.setText(AnnotatedString(turn.userText))
                        })
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        val streaming = turn.status == TurnStatus.STREAMING
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            turn.blocks.forEach { b ->
                key(b.key) {
                    Box(Modifier.appear(animate)) {
                        when (b) {
                            is UiThinking -> ThinkingView(b)
                            is UiTool -> ToolView(b)
                            is UiText -> TextView(b)
                            is UiNotice -> NoticeView(b)
                        }
                    }
                }
            }
            if (streaming && (turn.blocks.isEmpty() || turn.blocks.all { it is UiTool && it.status != ToolStatus.INPUT && it.status != ToolStatus.RUNNING })) {
                TypingDots(t.gold, Modifier.padding(vertical = 6.dp))
            }
        }
        // 这一回合存下的预测单：等流式结束（最终结论写完）再出现。
        // 工具完成就插入的话，卡片会先把滚动位置带到下面，上面的结论还在流式输出，看起来像「焦点跑到卡片上、顶部一直在跑」。
        val predictionIds = turn.blocks.filterIsInstance<UiTool>()
            .filter { it.name == "record_prediction" && it.status == ToolStatus.DONE }
            .mapNotNull { tool -> tool.result?.let { PREDICTION_ID.find(it)?.groupValues?.get(1)?.toLongOrNull() } }
            .distinct()
        if (!streaming) {
            Column(Modifier.onGloballyPositioned { onCardHeight(it.size.height) }) {
                predictionIds.forEach { id ->
                    key("pred-$id") {
                        Spacer(Modifier.height(10.dp))
                        PredictionCard(id, Modifier.appear(true), onReview = onReview)
                    }
                }
            }
        }
        AnimatedVisibility(!streaming, enter = fadeIn(tween(300)), exit = fadeOut()) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val text = turn.blocks.filterIsInstance<UiText>().joinToString("\n\n") { it.text }
                if (text.isNotBlank()) {
                    Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).clickable { clipboard.setText(AnnotatedString(text)) }, contentAlignment = Alignment.Center) {
                        LineIcon(LineIcons.copy, t.faint, 16.dp)
                    }
                    Spacer(Modifier.width(6.dp))
                }
                if (turn.inputTokens + turn.outputTokens > 0) {
                    Text(
                        if (turn.durationMs > 0) stringResource(R.string.turn_usage, fmtTokens(turn.inputTokens), fmtTokens(turn.outputTokens), String.format(Locale.US, "%.1f", turn.durationMs / 1000.0))
                        else stringResource(R.string.turn_usage_short, fmtTokens(turn.inputTokens), fmtTokens(turn.outputTokens)),
                        style = TextStyle(fontSize = 11.5.sp, color = t.faint),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (turn.status == TurnStatus.STOPPED) Text(stringResource(R.string.turn_stopped), style = TextStyle(fontSize = 12.sp, color = t.dim))
                if (turn.status == TurnStatus.ERROR && isLast) {
                    Text(
                        stringResource(R.string.turn_retry),
                        style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = t.gold),
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onRetry).padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThinkingView(b: UiThinking) {
    val t = tk
    var expanded by remember { mutableStateOf(false) }
    val live = !b.done
    val spin = rememberInfiniteTransition(label = "think")
    val deg by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "deg")
    val arrow by animateFloatAsState(if (expanded) 180f else 0f, label = "arrow")
    Column(Modifier.fillMaxWidth().animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))) {
        Row(
            Modifier.clip(RoundedCornerShape(10.dp))
                .clickable(remember { MutableInteractionSource() }, null, enabled = !live) { expanded = !expanded }
                .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(LineIcons.sparkles, t.gold, 18.dp, Modifier.graphicsLayer { if (live) rotationZ = deg })
            Spacer(Modifier.width(8.dp))
            val style = TextStyle(fontSize = 14.sp, color = t.dim)
            if (live) {
                ShimmerText(stringResource(R.string.thinking_live), style, t.dim, t.text)
            } else {
                val sec = (b.durationMs / 1000.0).toInt()
                Text(
                    when {
                        b.redacted -> stringResource(R.string.thinking_redacted)
                        sec >= 1 -> stringResource(R.string.thinking_done, sec)
                        else -> stringResource(R.string.thinking_short)
                    },
                    style = style,
                )
                if (!b.redacted && b.text.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    LineIcon(LineIcons.chevronDown, t.faint, 14.dp, Modifier.rotate(arrow))
                }
            }
        }
        if (live && b.text.isNotBlank()) {
            Box(
                Modifier.padding(start = 26.dp, top = 2.dp).fillMaxWidth().heightIn(max = 63.dp).clipToBounds()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, size.height * 0.5f), blendMode = BlendMode.DstIn)
                    },
                contentAlignment = Alignment.BottomStart,
            ) {
                Text(b.text.takeLast(420), style = TextStyle(fontSize = 13.sp, lineHeight = 21.sp, color = t.dim), modifier = Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true))
            }
        }
        AnimatedVisibility(!live && expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(Modifier.padding(start = 8.dp, top = 6.dp)) {
                Box(Modifier.width(2.dp).heightIn(min = 20.dp).background(t.line))
                Spacer(Modifier.width(16.dp))
                Text(b.text, style = TextStyle(fontSize = 13.sp, lineHeight = 21.sp, color = t.dim))
            }
        }
    }
}

@Composable
private fun ToolView(b: UiTool) {
    val t = tk
    var expanded by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.raise)
            .clickable(remember { MutableInteractionSource() }, null) { expanded = !expanded }
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LineIcon(toolIcon(b.name), t.dim, 18.dp)
            Spacer(Modifier.width(10.dp))
            Text(toolTitle(b.name, b.title), style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = t.text), maxLines = 1)
            Spacer(Modifier.width(8.dp))
            val line = when {
                b.status == ToolStatus.INPUT && b.args.isEmpty() -> stringResource(R.string.tool_preparing)
                b.status == ToolStatus.RUNNING -> b.args.ifBlank { stringResource(R.string.tool_running) }
                b.summary.isNotBlank() -> b.summary
                else -> b.args
            }
            Text(line, Modifier.weight(1f), style = TextStyle(fontSize = 12.5.sp, color = t.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            when (b.status) {
                ToolStatus.INPUT, ToolStatus.RUNNING -> Spinner(15.dp)
                ToolStatus.DONE -> LineIcon(LineIcons.check, t.gold, 16.dp)
                ToolStatus.ERROR -> LineIcon(LineIcons.circleX, t.live, 16.dp)
            }
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            if (b.inputJson.isNotBlank()) {
                Text(stringResource(R.string.tool_args), style = TextStyle(fontSize = 11.5.sp, color = t.faint))
                Text(b.inputJson, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp, color = t.dim), modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
            }
            b.result?.let { r ->
                Text(stringResource(R.string.tool_result), style = TextStyle(fontSize = 11.5.sp, color = t.faint))
                Box(Modifier.padding(top = 4.dp).heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    MarkdownText(r, baseStyle = TextStyle(fontSize = 13.5.sp, lineHeight = 21.sp), color = if (b.status == ToolStatus.ERROR) t.live else t.text)
                }
            }
        }
    }
}

/** 工具执行中的小转圈（样稿 .tool .st）。 */
@Composable
fun Spinner(size: androidx.compose.ui.unit.Dp) {
    val t = tk
    val spin = rememberInfiniteTransition(label = "st")
    val deg by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing)), label = "deg")
    Canvas(Modifier.size(size).rotate(deg)) {
        val w = 2.dp.toPx()
        drawCircle(t.raise2, radius = this.size.minDimension / 2 - w / 2, style = Stroke(w))
        drawArc(t.gold, -90f, 90f, false, style = Stroke(w, cap = StrokeCap.Round))
    }
}

@Composable
private fun TextView(b: UiText) {
    val shown = rememberSmoothText(b.text, !b.done)
    MarkdownText(shown, baseStyle = TextStyle(fontSize = 15.5.sp, lineHeight = 25.sp), color = tk.text)
}

@Composable
private fun NoticeView(b: UiNotice) {
    val t = tk
    val color = when (b.kind) { NoticeKind.ERROR -> t.live; NoticeKind.WARN -> t.gold; NoticeKind.INFO -> t.dim }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.1f)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        LineIcon(when (b.kind) { NoticeKind.ERROR -> LineIcons.circleX; NoticeKind.WARN -> LineIcons.activity; NoticeKind.INFO -> LineIcons.sparkles }, color, 18.dp, Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(10.dp))
        Text(b.text, style = TextStyle(fontSize = 13.5.sp, lineHeight = 21.sp, color = t.text))
    }
}
