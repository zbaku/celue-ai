package com.celue.ai.ui.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 左滑露出右侧按钮（如会话行的「删除」）。[revealed] 由外面管（同一时间只开一行）；滑过一半或快速左滑就展开，
 * 否则弹回。按钮只画在露出来的那一截里，行本身透明也不会透出按钮。
 */
@Composable
fun SwipeReveal(
    revealed: Boolean,
    onRevealedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    actionWidth: Dp = 80.dp,
    action: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val maxPx = with(LocalDensity.current) { actionWidth.toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val springSpec = spring<Float>(dampingRatio = 0.85f, stiffness = 500f)
    LaunchedEffect(revealed) { offset.animateTo(if (revealed) -maxPx else 0f, springSpec) }
    val drag = rememberDraggableState { d -> scope.launch { offset.snapTo((offset.value + d).coerceIn(-maxPx, 0f)) } }
    Box(modifier.fillMaxWidth().height(IntrinsicSize.Min).clipToBounds()) {
        val shown = with(LocalDensity.current) { (-offset.value).toDp() }
        Box(Modifier.align(Alignment.CenterEnd).width(shown).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.width(actionWidth).fillMaxHeight()) { action() }
        }
        Box(
            Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }.draggable(
                drag, Orientation.Horizontal,
                onDragStopped = { v ->
                    val open = v < -400f || (v <= 400f && offset.value < -maxPx / 2)
                    if (open == revealed) offset.animateTo(if (open) -maxPx else 0f, springSpec) else onRevealedChange(open)
                },
            ),
        ) { content() }
    }
}
