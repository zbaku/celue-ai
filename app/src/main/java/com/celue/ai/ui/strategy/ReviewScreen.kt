package com.celue.ai.ui.strategy

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.celue.ai.App
import com.celue.ai.R
import com.celue.ai.data.LessonEntity
import com.celue.ai.data.PredictionEntity
import com.celue.ai.data.ReviewEntity
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.NumberRules
import com.celue.ai.ui.chat.VerdictUiTone
import com.celue.ai.ui.chat.WorkflowPicksSection
import com.celue.ai.ui.chat.resolveVerdictUi
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.Ball
import com.celue.ai.ui.kit.PageTopBar
import com.celue.ai.ui.kit.Pill
import com.celue.ai.ui.kit.RowDivider
import com.celue.ai.ui.kit.TopIcon
import com.celue.ai.ui.kit.lotteryLabel
import com.celue.ai.ui.kit.waveOf
import com.celue.ai.ui.theme.tk
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 复盘页数据：复盘、预测单、策略名、开奖、逐玩法结果与关联经验提醒。 */
private data class ReviewData(
    val r: ReviewEntity,
    val p: PredictionEntity,
    val strategyName: String?,
    val specialZodiac: String?,
    val drawZodiacs: List<String>,
    val draw: Draw?,
    val result: ResultView?,
    val reminders: List<LessonEntity>,
)

private fun ints(csv: String) = csv.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..49 }
private fun pad2(n: Int) = n.toString().padStart(2, '0')

/** 复盘详情（无卡片平铺排版）：平铺结果摘要与玩法对照、复盘根因 / 详细分析 / 改善结论、纯文字经验提醒。 */
@Composable
fun ReviewDetailScreen(reviewId: Long, onBack: () -> Unit) {
    val data by produceState<ReviewData?>(null, reviewId) {
        value = withContext(Dispatchers.IO) {
            val c = App.c
            val r = c.reviewStore.get(reviewId) ?: return@withContext null
            val p = c.predictionStore.get(r.predictionId) ?: return@withContext null
            val name = p.strategyId?.let { c.strategyStore.get(it)?.name }
            val draw = c.draws.find(p.lottery, p.expect)
            val reminders = reviewRemindersFor(c.workflowStore.allLessons(p.lottery), reviewId)
            ReviewData(
                r = r,
                p = p,
                strategyName = name,
                specialZodiac = draw?.specialZodiac,
                drawZodiacs = draw?.zodiacs.orEmpty(),
                draw = draw,
                result = ResultParse.parse(p.resultsJson),
                reminders = reminders,
            )
        }
    }
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    val d = data
    val lottery = d?.let { lotteryLabel(it.p.lottery) }.orEmpty()
    val strategyPart = d?.strategyName?.let { n -> d.p.strategyVersion?.let { "$n " + stringResource(R.string.version_n, it) } ?: n }
    val subtitle = d?.let { listOfNotNull("$lottery " + stringResource(R.string.issue_n, shortExpect(it.p.lottery, it.p.expect)), strategyPart).joinToString(" · ") }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PageTopBar(
            stringResource(R.string.review_title),
            left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) },
            right = {
                if (d != null) {
                    TopIcon(
                        if (copied) LineIcons.copyCheck else LineIcons.copy,
                        stringResource(R.string.cd_copy),
                        onClick = {
                            clipboard.setText(AnnotatedString(copyText(ctx, d, subtitle.orEmpty())))
                            copied = true
                        },
                    )
                }
            },
            subtitle = subtitle,
        )
        d ?: return@Column
        val t = tk
        val body = TextStyle(fontSize = 15.5.sp, lineHeight = 26.sp, color = t.text)
        val dimBody = TextStyle(fontSize = 14.5.sp, lineHeight = 23.sp, color = t.dim)

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            FlatResultSummary(d)

            Spacer(Modifier.height(14.dp))
            RowDivider()
            Spacer(Modifier.height(14.dp))

            var hasProse = false
            if (d.r.rootCause.isNotBlank()) {
                ReviewSectionLabel(stringResource(R.string.sec_root))
                Text(d.r.rootCause, style = body)
                hasProse = true
            }
            if (d.r.detail.isNotBlank()) {
                if (hasProse) Spacer(Modifier.height(14.dp))
                ReviewSectionLabel(stringResource(R.string.sec_detail))
                MethodText(d.r.detail)
                hasProse = true
            }
            val ms = remember(d.r.measuresJson) { parseReviewMeasures(d.r.measuresJson) }
            if (ms.isNotEmpty()) {
                if (hasProse) Spacer(Modifier.height(14.dp))
                ReviewSectionLabel(stringResource(R.string.sec_measures))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ms.forEach { content ->
                        Text("• $content", style = dimBody)
                    }
                }
                hasProse = true
            }
            if (d.r.conclusion.isNotBlank()) {
                if (hasProse) Spacer(Modifier.height(14.dp))
                ReviewSectionLabel(stringResource(R.string.sec_conclusion))
                Text(d.r.conclusion, style = body)
                hasProse = true
            }

            if (d.reminders.isNotEmpty()) {
                if (hasProse) {
                    Spacer(Modifier.height(16.dp))
                    RowDivider()
                    Spacer(Modifier.height(14.dp))
                }
                ReviewSectionLabel(stringResource(R.string.wf_review_reminders))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    d.reminders.forEach { rem ->
                        Text("• ${rem.text}", style = dimBody)
                    }
                }
            }

            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
}

@Composable
private fun ReviewSectionLabel(text: String) {
    Text(
        text,
        Modifier.padding(bottom = 6.dp),
        style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = tk.gold),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlatResultSummary(d: ReviewData) {
    val t = tk
    val p = d.p
    val zodiacs = remember(p.zodiacPool) { p.zodiacPool.split(",").map { it.trim() }.filter { it.isNotBlank() } }
    val specials = remember(p.specialPool) { ints(p.specialPool) }
    val picks = remember(p.picksJson) { runCatching { PicksParser.fromJson(p.picksJson) }.getOrNull() }
    val vUi = resolveVerdictUi(p.verdict, p.specialPass, p.lianMaPass, p.lianXiaoPass)

    val outcomePositive = when (vUi?.tone) {
        VerdictUiTone.POSITIVE -> true
        VerdictUiTone.NEGATIVE -> false
        VerdictUiTone.NEUTRAL -> null
        null -> p.result == "win"
    }
    val headline = when {
        vUi != null -> if (vUi.arg != null) stringResource(vUi.labelRes, vUi.arg) else stringResource(vUi.labelRes)
        else -> stringResource(if (p.result == "win") R.string.card_result_win else R.string.card_result_loss)
    }
    val headlineColor = when (outcomePositive) {
        true -> t.gold
        false -> t.live
        null -> t.faint
    }

    Column(Modifier.fillMaxWidth()) {
        // 顶部摘要：结果状态 + 开出特码
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(headline, style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = headlineColor))
                if (picks != null && picks.special.isNotEmpty() && p.actual != null) {
                    val spHit = p.specialPass ?: (p.actual in picks.special)
                    Pill(
                        stringResource(R.string.wf_special) + stringResource(if (spHit) R.string.wf_hit else R.string.wf_miss),
                        if (spHit) t.gold else t.live,
                    )
                }
            }
            if (p.actual != null) {
                val zodiacSuffix = d.specialZodiac?.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
                Text(
                    "${stringResource(R.string.drawn_special)} ${pad2(p.actual)}$zodiacSuffix",
                    style = TextStyle(fontSize = 12.5.sp, color = t.dim),
                )
            }
        }

        if (picks != null && !picks.isEmpty) {
            Spacer(Modifier.height(10.dp))
            FlatPlayComparisonRows(p, picks, d.result, d.draw)
            Spacer(Modifier.height(10.dp))
            WorkflowPicksSection(picks, d.draw, p.actual)
        } else {
            if (zodiacs.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                PoolRow(stringResource(R.string.pool_zodiac)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        zodiacs.forEach { z ->
                            val hit = z in d.drawZodiacs
                            Box(
                                Modifier.defaultMinSize(minWidth = 36.dp).height(32.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (hit) t.gold else t.raise2)
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(z, style = TextStyle(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = if (hit) t.onGold else t.text))
                            }
                        }
                    }
                }
            }
            if (specials.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                PoolRow(stringResource(R.string.pool_special)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        specials.forEach { Ball(it, waveOf(it), size = 32.dp, special = true, dim = p.actual != null && it != p.actual) }
                    }
                }
            }
            d.result?.let { r ->
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    r.plays.forEach { play ->
                        RowDivider()
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(reviewPlayLabel(play.play, play.level), style = TextStyle(fontSize = 13.sp, color = t.dim))
                            Text(
                                stringResource(R.string.card_play_line, play.lineCount, play.hitCount),
                                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (play.hitCount > 0) t.gold else t.faint),
                            )
                        }
                    }
                    r.observation?.let { o ->
                        Text(
                            stringResource(R.string.card_observation) + " · " +
                                stringResource(if (o.specialZodiac) R.string.card_obs_hit else R.string.card_obs_miss) +
                                (if (o.flatZodiacs.isNotEmpty()) " · " + o.flatZodiacs.joinToString(" ") else "") +
                                (if (o.flatNumbers.isNotEmpty()) " · " + o.flatNumbers.joinToString(" ") { pad2(it) } else ""),
                            style = TextStyle(fontSize = 12.sp, color = t.faint),
                        )
                    }
                }
            }
        }

        // 平铺开奖 7 码（前 6 平码 + 特码）
        val draw = d.draw
        if (draw != null && draw.complete) {
            Spacer(Modifier.height(12.dp))
            RowDivider()
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.draw_panel_title), style = TextStyle(fontSize = 12.5.sp, color = t.dim))
            Spacer(Modifier.height(8.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val plus = 18.dp
                val gap = 6.dp
                val ballSize = min(32.dp, (maxWidth - plus - gap * 7) / 7)
                Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Top) {
                    for (i in 0 until 7) {
                        if (i == 6) {
                            Text(
                                "+",
                                Modifier.width(plus).padding(top = ballSize / 2 - 11.dp),
                                style = TextStyle(fontSize = 20.sp, color = t.faint, textAlign = TextAlign.Center),
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            val n = draw.numbers.getOrNull(i) ?: 0
                            val z = draw.zodiacs.getOrNull(i).orEmpty()
                            Ball(n, waveOf(n), ballSize, special = i == 6, dim = false)
                            Spacer(Modifier.height(4.dp))
                            val isZodHit = z in zodiacs
                            Text(
                                z,
                                style = TextStyle(
                                    fontSize = 12.sp,
                                    fontWeight = if (isZodHit) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isZodHit) t.gold else if (i == 6) t.text else t.dim,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FlatPlayComparisonRows(
    p: PredictionEntity,
    picks: Picks,
    result: ResultView?,
    draw: Draw?,
) {
    val t = tk
    Column(Modifier.fillMaxWidth()) {
        if (picks.special.isNotEmpty()) {
            val spHit = p.specialPass ?: (p.actual != null && p.actual in picks.special)
            val statusText = when {
                p.actual == null -> stringResource(R.string.wf_pending)
                spHit -> "${stringResource(R.string.wf_hit)} · ${pad2(p.actual)}"
                else -> "${stringResource(R.string.wf_miss)} · ${pad2(p.actual)}"
            }
            FlatPlayRow(
                label = "${stringResource(R.string.wf_special)}（${picks.special.size}码）",
                value = statusText,
                color = if (p.actual == null) t.faint else if (spHit) t.gold else t.live,
            )
        }
        if (picks.lianMa.isNotEmpty()) {
            val lmHits = if (draw != null && draw.complete) {
                picks.lianMa.count { grp -> grp.all { it in draw.normals } }
            } else {
                result?.plays?.filter { it.play == "lianMa" }?.sumOf { it.hitCount } ?: 0
            }
            val lmPass = p.lianMaPass ?: (lmHits > 0)
            val statusText = if (p.actual == null && draw == null) {
                stringResource(R.string.wf_pending)
            } else {
                stringResource(if (lmPass) R.string.wf_hit else R.string.wf_miss) + " · $lmHits/${picks.lianMa.size}"
            }
            FlatPlayRow(
                label = "${stringResource(R.string.wf_lianma)}（${picks.lianMa.size}组）",
                value = statusText,
                color = if (lmPass) t.gold else t.faint,
            )
        }
        if (picks.lianXiao.isNotEmpty()) {
            val lxHits = if (draw != null && draw.complete) {
                picks.lianXiao.count { grp -> grp.all { it in draw.zodiacs } }
            } else {
                result?.plays?.filter { it.play == "lianXiao" }?.sumOf { it.hitCount } ?: 0
            }
            val lxPass = p.lianXiaoPass ?: (lxHits > 0)
            val statusText = if (p.actual == null && draw == null) {
                stringResource(R.string.wf_pending)
            } else {
                stringResource(if (lxPass) R.string.wf_hit else R.string.wf_miss) + " · $lxHits/${picks.lianXiao.size}"
            }
            FlatPlayRow(
                label = "${stringResource(R.string.wf_lianxiao)}（${picks.lianXiao.size}组）",
                value = statusText,
                color = if (lxPass) t.gold else t.faint,
            )
        }
    }
}

@Composable
private fun FlatPlayRow(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    RowDivider()
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = TextStyle(fontSize = 13.sp, color = tk.dim))
        Text(value, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color))
    }
}

@Composable
private fun reviewPlayLabel(play: String, level: Int): String = stringResource(
    when (play) {
        "lianXiao" -> when (level) {
            2 -> R.string.play_lianxiao_2
            3 -> R.string.play_lianxiao_3
            4 -> R.string.play_lianxiao_4
            else -> R.string.play_lianxiao_5
        }
        "lianMa" -> if (level == 3) R.string.play_lianma_3 else R.string.play_lianma_2
        else -> R.string.card_play_special
    },
)

@Composable
private fun PoolRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            Modifier.width(dimensionResource(R.dimen.card_label_width)).padding(top = 7.dp, end = 6.dp),
            style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = tk.dim),
        )
        Box(Modifier.weight(1f)) { content() }
    }
}

/** 复制成纯文字：标题、结果、选号、复盘根因、详细分析、改善结论与经验提醒。 */
private fun copyText(ctx: Context, d: ReviewData, subtitle: String): String = buildString {
    fun s(id: Int) = ctx.getString(id)
    val c = s(R.string.sep_colon)
    val p = d.p
    append(s(R.string.review_title)).append(" · ").append(subtitle).append('\n')
    val vUi = resolveVerdictUi(p.verdict, p.specialPass, p.lianMaPass, p.lianXiaoPass)
    if (vUi != null) {
        val label = if (vUi.arg != null) ctx.getString(vUi.labelRes, vUi.arg) else ctx.getString(vUi.labelRes)
        append(label)
    } else {
        append(s(if (p.result == "win") R.string.card_result_win else R.string.card_result_loss))
    }
    p.actual?.let { a ->
        append('\n').append(s(R.string.drawn_special)).append(' ').append(pad2(a))
        d.specialZodiac?.takeIf { it.isNotBlank() }?.let { append(' ').append(it) }
    }
    val picks = runCatching { PicksParser.fromJson(p.picksJson) }.getOrNull()
    if (picks != null && !picks.isEmpty) {
        if (picks.special.isNotEmpty()) {
            append('\n').append(s(R.string.wf_special)).append(c).append(picks.special.joinToString(" ") { pad2(it) })
        }
        if (picks.lianMa.isNotEmpty()) {
            append('\n').append(s(R.string.wf_lianma)).append(c).append(picks.lianMa.joinToString("; ") { g -> g.joinToString("·") { pad2(it) } })
        }
        if (picks.lianXiao.isNotEmpty()) {
            append('\n').append(s(R.string.wf_lianxiao)).append(c).append(picks.lianXiao.joinToString("; ") { it.joinToString("-") })
        }
    } else if (ints(p.specialPool).isNotEmpty()) {
        append('\n').append(s(R.string.pool_special)).append(c).append(ints(p.specialPool).joinToString(" ") { pad2(it) })
    }
    if (d.r.rootCause.isNotBlank()) append("\n\n").append(s(R.string.sec_root)).append(c.trimEnd()).append("\n").append(d.r.rootCause)
    if (d.r.detail.isNotBlank()) append("\n\n").append(s(R.string.sec_detail)).append(c.trimEnd()).append("\n").append(d.r.detail)
    val ms = parseReviewMeasures(d.r.measuresJson)
    if (ms.isNotEmpty()) {
        append("\n\n").append(s(R.string.sec_measures)).append(c)
        ms.forEachIndexed { i, m -> append('\n').append(i + 1).append(". ").append(m) }
    }
    if (d.r.conclusion.isNotBlank()) append("\n\n").append(s(R.string.sec_conclusion)).append(c).append(d.r.conclusion)
    if (d.reminders.isNotEmpty()) {
        append("\n\n").append(s(R.string.wf_review_reminders)).append(c)
        d.reminders.forEach { rem -> append("\n• ").append(rem.text) }
    }
}
