package com.celue.ai.ui.kit

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/** 扫光文字（思考中、连接中）。 */
@Composable
fun ShimmerText(text: String, style: TextStyle, base: Color, highlight: Color, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "x")
    val brush = Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(x * 300f - 150f, 0f),
        end = Offset(x * 300f + 150f, 0f),
    )
    Text(text, modifier, style = style.copy(brush = brush))
}

/** 三点跳动。 */
@Composable
fun TypingDots(color: Color, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "dots")
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val y by t.animateFloat(
                0f, 1f,
                infiniteRepeatable(tween(900, delayMillis = i * 140, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "d$i",
            )
            Box(
                Modifier
                    .size(7.dp)
                    .graphicsLayer { translationY = -y * 6.dp.toPx(); alpha = 0.45f + 0.55f * y }
                    .background(color, CircleShape),
            )
        }
    }
}
