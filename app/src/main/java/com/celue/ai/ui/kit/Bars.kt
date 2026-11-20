package com.celue.ai.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.getValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.celue.ai.R
import com.celue.ai.ui.theme.tk

/** 页面顶栏（样稿 .bar）：左按钮、标题（可带一行小字）、右侧按钮。 */
@Composable
fun PageTopBar(title: String, left: @Composable () -> Unit, right: @Composable () -> Unit = {}, subtitle: String? = null) {
    Row(Modifier.fillMaxWidth().height(if (subtitle == null) 60.dp else 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        left()
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = tk.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = TextStyle(fontSize = 13.sp, color = tk.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        right()
    }
}

@Composable
fun TopIcon(icon: ImageVector, desc: String, onClick: () -> Unit, enabled: Boolean = true) {
    val t = tk
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { LineIcon(icon, if (enabled) t.text else t.faint, 26.dp) }
}

/** 顶栏右侧的文字按钮（样稿 .tbtn，金色）。 */
@Composable
fun TopTextButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    val t = tk
    Text(
        text,
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (enabled) t.gold else t.faint),
    )
}

/** 小节标题（样稿 .sec-t）。 */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 2.dp, end = 2.dp, top = 22.dp, bottom = 8.dp), style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = tk.dim))
}

/** 空状态：线条图标 + 标题 + 一句说明。 */
@Composable
fun EmptyHint(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    val t = tk
    Column(modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).then(Modifier), contentAlignment = Alignment.Center) { LineIcon(icon, t.gold, 40.dp) }
        Spacer(Modifier.height(14.dp))
        Text(title, style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold, color = t.text))
        Spacer(Modifier.height(6.dp))
        Text(body, style = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, color = t.dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
    }
}

/** 预测单状态药丸：按 v14 视觉规范，纯主题色半透明轻量微标（无星、无绿点）。 */
@Composable
fun StatusPill(status: String, modifier: Modifier = Modifier) {
    val t = tk
    val isDark = t.dark
    val text: String
    val color: androidx.compose.ui.graphics.Color
    val bgAlpha: Float
    val borderAlpha: Float
    when (status) {
        "hit" -> {
            text = stringResource(R.string.status_hit)
            color = t.live
            bgAlpha = if (isDark) 0.12f else 0.08f
            borderAlpha = if (isDark) 0.32f else 0.28f
        }
        "miss" -> {
            text = stringResource(R.string.status_miss)
            color = t.faint
            bgAlpha = if (isDark) 0.05f else 0.08f
            borderAlpha = if (isDark) 0.16f else 0.22f
        }
        else -> {
            text = stringResource(R.string.status_pending)
            color = t.gold
            bgAlpha = if (isDark) 0.12f else 0.08f
            borderAlpha = if (isDark) 0.32f else 0.28f
        }
    }
    Text(
        text = text,
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = bgAlpha))
            .border(1.dp, color.copy(alpha = borderAlpha), CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color),
    )
}

/** 一组行（样稿 .group）：淡底圆角，行间细线。 */
@Composable
fun RowGroup(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(tk.raise), content = content)
}

@Composable
fun RowDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(tk.line))
}

/** 开关（样稿 .sw）：开是金色。 */
@Composable
fun GoldSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val t = tk
    val x by androidx.compose.animation.core.animateDpAsState(
        if (on) 20.dp else 0.dp, androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 600f), label = "sw",
    )
    val track by androidx.compose.animation.animateColorAsState(if (on) t.gold else t.raise2, label = "swc")
    Box(
        Modifier.width(48.dp).height(28.dp).clip(RoundedCornerShape(14.dp)).background(track)
            .clickable { onChange(!on) }.padding(3.dp),
    ) {
        Box(Modifier.offset(x = x).size(22.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color.White))
    }
}
