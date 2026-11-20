package com.celue.ai.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/** 主题：设计令牌（Tokens.kt，照样稿 CSS 的深浅两套）+ 给 Material 组件（对话框、菜单、下拉刷新）的配色。 */
@Composable
fun CelueTheme(mode: String = "system", content: @Composable () -> Unit) {
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val t = if (dark) DarkTokens else LightTokens
    val scheme = if (dark) darkColorScheme(
        primary = t.gold, onPrimary = t.onGold, secondary = t.gold, background = t.bg, surface = t.card,
        surfaceContainer = t.pop, surfaceContainerHigh = t.pop, surfaceContainerLow = t.card,
        onSurface = t.text, onBackground = t.text, onSurfaceVariant = t.dim, outline = t.line, outlineVariant = t.line, error = t.live,
    ) else lightColorScheme(
        primary = t.gold, onPrimary = t.onGold, secondary = t.gold, background = t.bg, surface = t.card,
        surfaceContainer = t.pop, surfaceContainerHigh = t.pop, surfaceContainerLow = t.card,
        onSurface = t.text, onBackground = t.text, onSurfaceVariant = t.dim, outline = t.line, outlineVariant = t.line, error = t.live,
    )
    CompositionLocalProvider(LocalTokens provides t) {
        MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
    }
}
