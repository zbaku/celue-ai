package com.celue.ai.ui.kit

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.ui.theme.NumberFont
import com.celue.ai.ui.theme.tk

// ───────── 背景 ─────────

/** 光晕漂移的进度：periodMs 走到头再走回来，带 FastOutSlowIn 缓动，0..1。 */
fun glowPhase(ms: Long, periodMs: Long): Float {
    val p = (ms % (2 * periodMs)).toFloat() / periodMs
    return FastOutSlowInEasing.transform(if (p <= 1f) p else 2f - p)
}

/**
 * 页面背景：竖向渐变 + 两团缓慢漂移的光晕（样稿 .app::before / ::after）。
 * 光晕每秒只挪二十来像素，按 100ms 一步更新就看不出差别；只在绘制阶段读时间，不触发重组；
 * 用帧时钟取时间，App 在后台时自动停。原来用无限动画会让页面静止时也按屏幕刷新率满帧重绘。
 */
@Composable
fun AppBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val t = tk
    val clock = remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (true) {
            withFrameMillis { clock.longValue = it - start }
            delay(100)
        }
    }
    BoxWithConstraints(modifier.fillMaxSize().background(Brush.verticalGradient(0f to t.bgTop, 0.7f to t.bg))) {
        // 透明度直接乘进渐变色，不套 alpha()：那样每帧都要开一整屏的离屏缓冲
        val ga = t.glowA.copy(alpha = t.glowA.alpha * t.glowAlpha)
        val gb = t.glowB.copy(alpha = t.glowB.alpha * t.glowAlpha)
        Canvas(Modifier.fillMaxSize()) {
            val ms = clock.longValue
            val a = glowPhase(ms, 16000)
            val b = glowPhase(ms, 18000)
            val w = size.width
            val c1 = Offset(0.5f * w + 0.3f * w * a, 0f)
            drawCircle(Brush.radialGradient(listOf(ga, Color.Transparent), center = c1, radius = 0.75f * w), radius = 0.75f * w, center = c1)
            val c2 = Offset(0.95f * w - 0.26f * w * b, 0.35f * size.height + 0.85f * w)
            drawCircle(Brush.radialGradient(listOf(gb, Color.Transparent), center = c2, radius = 0.85f * w), radius = 0.85f * w, center = c2)
        }
        content()
    }
}

// ───────── 卡片 ─────────

/** 玻璃卡（样稿 .card2）：上亮下暗的描边 + 135° 渐变底。 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    radius: Dp = 22.dp,
    padding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    tint: Color? = null,
    rim: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = tk
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.985f else 1f, spring(dampingRatio = 0.5f, stiffness = 900f), label = "press")
    val outer = RoundedCornerShape(radius)
    Box(
        modifier.scale(scale).clip(outer).background(if (rim != null) Brush.verticalGradient(listOf(rim, rim.copy(alpha = 0.35f))) else Brush.verticalGradient(listOf(t.rimTop, t.rimBot)))
            .then(if (onClick != null) Modifier.clickable(src, null, onClick = onClick) else Modifier).padding(1.5.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(radius - 1.5.dp))
                .background(
                    Brush.linearGradient(
                        listOf(if (tint != null) androidx.compose.ui.graphics.lerp(t.card, tint, if (t.dark) 0.16f else 0.08f) else t.card, t.cardEnd),
                        start = Offset.Zero, end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                    ),
                )
                .padding(padding),
            content = content,
        )
    }
}

// ───────── 号码球 ─────────

enum class Wave(val hi: Color, val mid: Color, val lo: Color) {
    RED(Color(0xFFFF9A8F), Color(0xFFE53945), Color(0xFF7E1420)),
    BLUE(Color(0xFF9CC2FF), Color(0xFF2F72EB), Color(0xFF0F347F)),
    GREEN(Color(0xFF9AF2B4), Color(0xFF22A55B), Color(0xFF0B5229)),
}

/** 立体号码球（样稿 .ball）：径向渐变 + 高光 + 底部阴影；special 加金边，dim 变暗。 */
@Composable
fun Ball(n: Int, wave: Wave, size: Dp = 40.dp, special: Boolean = false, dim: Boolean = false, modifier: Modifier = Modifier) {
    val gold = tk.gold
    // 浅色底上：亮部往中间色收、高光和阴影减淡，没中的球不再半透明（叠在白底上会发白），改成实心偏灰
    val light = !tk.dark
    val fontSize = with(LocalDensity.current) { (size * 0.42f).toSp() }
    Box(modifier.size(size).alpha(if (dim) (if (light) 0.8f else 0.35f) else 1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val s = this.size.width
            // 底部阴影
            drawCircle(Color(if (light) 0x2E000000 else 0x59000000), radius = s / 2 - s * 0.05f, center = Offset(s / 2, s / 2 + s * 0.08f))
            val c = Offset(s * 0.36f, s * 0.31f)
            val base = if (light) listOf(androidx.compose.ui.graphics.lerp(wave.hi, wave.mid, 0.4f), wave.mid, wave.lo) else listOf(wave.hi, wave.mid, wave.lo)
            val colors = if (dim) base.map { if (light) grayish(it) else lerp(it) } else base
            drawCircle(Brush.radialGradient(colors, center = c, radius = s * 0.675f), radius = s / 2)
            drawOval(Color(if (light) 0x40FFFFFF else 0x61FFFFFF), topLeft = Offset(s * 0.21f, s * 0.08f), size = Size(s * 0.41f, s * 0.21f))
            if (special) drawCircle(gold, radius = s / 2 - 0.8.dp.toPx(), style = Stroke(1.6.dp.toPx()))
        }
        Text(
            n.toString().padStart(2, '0'),
            style = TextStyle(
                color = Color.White, fontSize = fontSize, fontWeight = FontWeight.ExtraBold,
                shadow = Shadow(Color(0x73000000), Offset(0f, 2f), 4f), textAlign = TextAlign.Center,
            ),
        )
    }
}

/** 浅色主题里没中的球：大半褪成灰、整体压暗一点，在白底上仍是一颗实心球。 */
private fun grayish(c: Color): Color {
    val g = (c.red * 0.3f + c.green * 0.59f + c.blue * 0.11f) * 0.85f
    return Color(c.red * 0.3f + g * 0.7f, c.green * 0.3f + g * 0.7f, c.blue * 0.3f + g * 0.7f, c.alpha)
}

private fun lerp(c: Color): Color {
    val g = (c.red * 0.3f + c.green * 0.59f + c.blue * 0.11f)
    return Color(c.red * 0.4f + g * 0.6f, c.green * 0.4f + g * 0.6f, c.blue * 0.4f + g * 0.6f, c.alpha)
}

/** 开奖中还没开出的球（样稿 .ball.ph）：淡底 + 金色转圈。 */
@Composable
fun BallPlaceholder(size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val t = tk
    val spin = rememberInfiniteTransition(label = "spin")
    val deg by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "deg")
    Box(modifier.size(size).clip(CircleShape).background(t.raise), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize().padding(2.dp).rotate(deg)) {
            drawArc(t.gold, -90f, 90f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            drawArc(t.gold.copy(alpha = 0.4f), 0f, 90f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
        Text("?", style = TextStyle(fontFamily = NumberFont, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold, color = t.faint))
    }
}

// ───────── 小部件 ─────────

/** 药丸标签（样稿 .pill）。 */
@Composable
fun Pill(text: String, color: Color, filled: Boolean = false, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.clip(CircleShape)
            .then(if (filled) Modifier.background(color) else Modifier.border(1.dp, color.copy(alpha = 0.45f), CircleShape))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (filled) Color.White else color),
    )
}

/** 分段选择（样稿 .seg）：金色滑块。 */
@Composable
fun GoldSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = tk
    BoxWithConstraints(modifier.clip(RoundedCornerShape(12.dp)).background(t.raise).padding(3.dp)) {
        val w = maxWidth / options.size
        val x by animateDpAsState(w * selected, spring(dampingRatio = 0.6f, stiffness = 500f), label = "knob")
        Box(Modifier.offset(x = x).width(w).height(32.dp).clip(RoundedCornerShape(9.dp)).background(t.gold))
        Row {
            options.forEachIndexed { i, o ->
                Box(
                    Modifier.width(w).height(32.dp).clickable(remember { MutableInteractionSource() }, null) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(o, style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = if (i == selected) t.onGold else t.dim))
                }
            }
        }
    }
}

@Composable
private fun pressScale(src: MutableInteractionSource): Float {
    val pressed by src.collectIsPressedAsState()
    return animateFloatAsState(if (pressed) 0.97f else 1f, spring(dampingRatio = 0.45f, stiffness = 900f), label = "btn").value
}

/** 金色主按钮（样稿 .btnp）。 */
@Composable
fun GoldButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val t = tk
    val src = remember { MutableInteractionSource() }
    Box(
        modifier.fillMaxWidth().height(50.dp).scale(pressScale(src)).clip(RoundedCornerShape(16.dp))
            .background(if (enabled) t.gold else t.raise2).clickable(src, null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TextStyle(fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = if (enabled) t.onGold else t.faint))
    }
}

/** 次按钮（样稿 .btn2）：淡底 + 细边，金色图标。 */
@Composable
fun SecondaryButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = tk
    val src = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().height(46.dp).scale(pressScale(src)).clip(RoundedCornerShape(14.dp)).background(t.raise)
            .border(1.dp, t.line, RoundedCornerShape(14.dp)).clickable(src, null, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = t.gold)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = t.text))
    }
}

/** 可删除的芯片（样稿 .chipx）。 */
@Composable
fun ChipX(text: String, onRemove: (() -> Unit)?, modifier: Modifier = Modifier) {
    val t = tk
    Row(
        modifier.height(34.dp).clip(RoundedCornerShape(11.dp)).background(t.raise).border(1.dp, t.line, RoundedCornerShape(11.dp))
            .padding(start = 12.dp, end = if (onRemove != null) 6.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = TextStyle(fontSize = 13.5.sp, color = t.text))
        if (onRemove != null) {
            Spacer(Modifier.width(4.dp))
            Icon(com.celue.ai.ui.icons.LineIcons.x, null, Modifier.size(15.dp).clickable(onClick = onRemove), tint = t.faint)
        }
    }
}

/** 添加用的虚线芯片（样稿 .chipadd）。 */
@Composable
fun ChipAdd(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = tk
    Row(
        modifier.height(34.dp).clip(RoundedCornerShape(11.dp)).dashedBorder(t.line, 11.dp).clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(com.celue.ai.ui.icons.LineIcons.plus, null, Modifier.size(15.dp), tint = t.dim)
        Spacer(Modifier.width(4.dp))
        Text(text, style = TextStyle(fontSize = 13.5.sp, color = t.dim))
    }
}

private fun Modifier.dashedBorder(color: Color, radius: Dp): Modifier = this.then(
    Modifier.drawBehindDashed(color, radius),
)

private fun Modifier.drawBehindDashed(color: Color, radius: Dp): Modifier = drawBehind {
    val r = radius.toPx()
    drawRoundRect(
        color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
        style = Stroke(1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 5f))),
    )
}

// ───────── 翻页倒计时 ─────────

/** 翻页倒计时（样稿 .cd）：时:分:秒，每一位数字换的时候从上往下翻；soon 时变色并轻微呼吸。 */
@Composable
fun FlipCountdown(seconds: Long, soon: Boolean = false, color: Color = tk.text, soonColor: Color = tk.live, modifier: Modifier = Modifier) {
    val t = tk
    val s = seconds.coerceAtLeast(0)
    val parts = listOf(s / 3600, s / 60 % 60, s % 60).map { it.toString().padStart(2, '0') }
    // 呼吸只在快开奖时才建（无限动画一直开着会让开奖页满帧重绘），缩放只在图层阶段读
    val breath = if (soon) rememberInfiniteTransition(label = "breathe").animateFloat(1f, 1.06f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "k") else null
    val c = if (soon) soonColor else color
    Row(modifier.graphicsLayer { val v = breath?.value ?: 1f; scaleX = v; scaleY = v }, verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, p ->
            if (i > 0) Text(":", Modifier.padding(horizontal = 3.dp), style = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = t.dim))
            Row(Modifier.clip(RoundedCornerShape(8.dp)).background(t.raise).padding(horizontal = 5.dp, vertical = 2.dp)) {
                p.forEach { d -> FlipDigit(d, c) }
            }
        }
    }
}

@Composable
private fun FlipDigit(d: Char, color: Color) {
    AnimatedContent(
        d,
        transitionSpec = { (slideInVertically(tween(320)) { -it } togetherWith slideOutVertically(tween(320)) { it }) },
        label = "digit",
    ) { ch ->
        Text(
            ch.toString(), Modifier.width(12.dp),
            style = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 25.sp, color = color, textAlign = TextAlign.Center),
        )
    }
}

/** 线条图标的统一尺寸和颜色。 */
@Composable
fun LineIcon(icon: ImageVector, tint: Color = tk.dim, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Icon(icon, null, modifier.size(size), tint = tint)
}
