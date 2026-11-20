package com.celue.ai.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.celue.ai.R

/** 设计令牌：和样稿 docs/原型/2026-11-12-视觉稿v3-全部页面.html 的 CSS 变量一一对应（深色、浅色两套）。 */
@Immutable
data class Tokens(
    val dark: Boolean,
    val bg: Color,
    val bgTop: Color,
    val card: Color,
    val cardEnd: Color,
    val raise: Color,
    val raise2: Color,
    val text: Color,
    val dim: Color,
    val faint: Color,
    val line: Color,
    val gold: Color,
    val onGold: Color,
    val live: Color,
    val userBubble: Color,
    val rimTop: Color,
    val rimBot: Color,
    val glowA: Color,
    val glowB: Color,
    val pop: Color,
    /** 浅色时光晕整体淡一些（样稿 opacity .55）。 */
    val glowAlpha: Float,
)

val DarkTokens = Tokens(
    dark = true,
    bg = Color(0xFF0B1020), bgTop = Color(0xFF151D3D), card = Color(0xFF182042), cardEnd = Color(0xFF10172F),
    raise = Color(0x0FFFFFFF), raise2 = Color(0x1AFFFFFF),
    text = Color(0xFFF2F4FF), dim = Color(0xA8E3E7FF), faint = Color(0x66E3E7FF), line = Color(0x14FFFFFF),
    gold = Color(0xFFF5C76B), onGold = Color(0xFF15110A), live = Color(0xFFFF4D5E), userBubble = Color(0x14FFFFFF),
    rimTop = Color(0x29FFFFFF), rimBot = Color(0x08FFFFFF), glowA = Color(0x30F5B942), glowB = Color(0x223DD6C6),
    pop = Color(0xFF1A2247), glowAlpha = 1f,
)

val LightTokens = Tokens(
    dark = false,
    bg = Color(0xFFEEF1F8), bgTop = Color(0xFFE2E8F6), card = Color(0xFFFFFFFF), cardEnd = Color(0xFFF6F8FD),
    raise = Color(0x0D141E46), raise2 = Color(0x14141E46),
    text = Color(0xFF141A2E), dim = Color(0xFF5B6378), faint = Color(0xFF9AA1B4), line = Color(0x1410183C),
    gold = Color(0xFFC08A1E), onGold = Color(0xFFFFFFFF), live = Color(0xFFE2384B), userBubble = Color(0xFFFFFFFF),
    rimTop = Color(0xE6FFFFFF), rimBot = Color(0x0F10183C), glowA = Color(0x26F5B942), glowB = Color(0x1C3DD6C6),
    pop = Color(0xFFFFFFFF), glowAlpha = 0.55f,
)

val LocalTokens = staticCompositionLocalOf { DarkTokens }

/** 当前主题的设计令牌。 */
val tk: Tokens @Composable get() = LocalTokens.current

/** 数字字体（倒计时、期号、统计数字）：Barlow Semi Condensed，OFL 许可，见 assets/licenses。 */
val NumberFont = FontFamily(
    Font(R.font.barlow_semi_condensed_medium, FontWeight.Medium),
    Font(R.font.barlow_semi_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_semi_condensed_bold, FontWeight.Bold),
)
