package com.celue.ai.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.celue.ai.App
import com.celue.ai.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 号码的波色（按号码规则表）。 */
fun waveOf(n: Int): Wave = when (App.c.rules.wave(n)) {
    "红" -> Wave.RED
    "蓝" -> Wave.BLUE
    else -> Wave.GREEN
}

/** 彩种的界面名（按系统语言）。 */
@Composable
fun lotteryLabel(code: String): String = when (code) {
    "xinao" -> stringResource(R.string.lottery_xinao)
    "aomen" -> stringResource(R.string.lottery_aomen)
    "sanfen" -> stringResource(R.string.lottery_sanfen)
    "all" -> stringResource(R.string.lottery_all)
    else -> code
}

/** 按系统语言写日期：中文「11月11日 周三」，英文「Nov 11 Wed」。 */
@Composable
fun dateLabel(d: LocalDate, withWeek: Boolean = true): String {
    val loc = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val zh = loc.language == "zh"
    val pattern = if (zh) (if (withWeek) "M月d日 EEE" else "M月d日") else (if (withWeek) "MMM d EEE" else "MMM d")
    return d.format(DateTimeFormatter.ofPattern(pattern, loc))
}

fun localDate(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
