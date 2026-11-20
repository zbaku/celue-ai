package com.celue.ai.ui.chat

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.App
import com.celue.ai.R
import com.celue.ai.data.PredictionEntity
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.NumberRules
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.Ball
import com.celue.ai.ui.kit.GlassCard
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.kit.Pill
import com.celue.ai.ui.kit.lotteryLabel
import com.celue.ai.ui.kit.waveOf
import com.celue.ai.ui.strategy.ObservationView
import com.celue.ai.ui.strategy.PlayLine
import com.celue.ai.ui.strategy.PlayView
import com.celue.ai.ui.strategy.ResultParse
import com.celue.ai.ui.strategy.ResultView
import com.celue.ai.ui.theme.NumberFont
import com.celue.ai.ui.theme.tk
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

/** 预测卡要的全部数据：预测单 + 策略名 + 开奖 + 逐玩法结果。 */
data class PredictionCardData(
    val p: PredictionEntity,
    val strategyName: String?,
    val reviewId: Long?,
    val draw: Draw?,
    val result: ResultView?,
)

suspend fun loadPredictionCard(id: Long): PredictionCardData? = withContext(Dispatchers.IO) {
    val c = App.c
    val p = c.db.predictions().get(id) ?: return@withContext null
    val name = p.strategyId?.let { c.strategyStore.get(it)?.name }
    val draw = p.actual?.let { c.draws.find(p.lottery, p.expect) }
    PredictionCardData(
        p = p,
        strategyName = name,
        reviewId = c.reviewStore.byPrediction(p.id)?.id,
        draw = draw,
        result = ResultParse.parse(p.resultsJson),
    )
}

private fun ints(csv: String) = csv.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..49 }
private fun pad(n: Int) = n.toString().padStart(2, '0')

/**
 * 预测卡：顶栏彩种期号 + 结果徽标 + 复制；依据折叠；选号与各玩法命中详情；开奖 7 球。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PredictionCard(id: Long, modifier: Modifier = Modifier, onReview: ((PredictionCardData) -> Unit)? = null) {
    val row by remember(id) { App.c.predictionStore.observe(id) }.collectAsState(initial = null)
    val reviewId by remember(id) { App.c.reviewStore.observeIdFor(id) }.collectAsState(initial = null)
    val data by produceState<PredictionCardData?>(null, id, row?.result, row?.actual, reviewId) { value = loadPredictionCard(id) }
    val d = data ?: return
    val t = tk
    val p = d.p
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }

    val lottery = lotteryLabel(p.lottery)
    val version = p.strategyVersion?.let { stringResource(R.string.version_n, it) }.orEmpty()
    val strategyLine = listOfNotNull(d.strategyName?.let { "$it $version".trim() }, p.model.ifBlank { null }).joinToString(" · ")

    val ly = remember(d.p.createdAt, d.draw?.openTime) {
        val dStr = d.draw?.openTime
        if (dStr != null) runCatching { NumberRules.dateOf(dStr) }.map { NumberRules.lunarYear(it) }.getOrDefault(2026)
        else NumberRules.lunarYear(LocalDate.now())
    }

    val isWorkflow = p.scheme == 2 || p.verdict != null || p.picksJson.isNotBlank()
    val picks = remember(p.picksJson) { runCatching { PicksParser.fromJson(p.picksJson) }.getOrNull() }
    val basis = remember(p.basisStrategy, p.basisSpecial, p.basisJudgement) { basisEntries(p) }

    GlassCard(modifier.fillMaxWidth(), padding = 16.dp) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    stringResource(R.string.card_title, lottery, p.expect),
                    style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text),
                )
                Spacer(Modifier.width(8.dp))
                VerdictChip(p, d.result)
                if (p.attempt > 1) {
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.card_attempt, p.attempt), style = TextStyle(fontSize = 11.sp, color = t.faint))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).clickable {
                        clipboard.setText(AnnotatedString(copyText(ctx, d, lottery, strategyLine)))
                        copied = true
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(copied, label = "copy") { done ->
                        LineIcon(if (done) LineIcons.copyCheck else LineIcons.copy, if (done) t.gold else t.dim, 17.dp)
                    }
                }
            }
        }

        if (strategyLine.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(strategyLine, style = TextStyle(fontSize = 13.sp, color = t.dim))
        }

        if (!p.isLatest) {
            Spacer(Modifier.height(8.dp))
            Text(
                p.supersededBy?.let { stringResource(R.string.card_superseded_by, it) } ?: stringResource(R.string.card_result_superseded),
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(t.raise).padding(horizontal = 10.dp, vertical = 7.dp),
                style = TextStyle(fontSize = 12.5.sp, color = t.faint),
            )
        }

        val hasBasis = basis.isNotEmpty()
        if (hasBasis) {
            Spacer(Modifier.height(10.dp))
            var basisExpanded by remember(id) { mutableStateOf(false) }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.raise)
                    .padding(10.dp).animateContentSize(),
            ) {
                Row(
                    Modifier.fillMaxWidth().clickable { basisExpanded = !basisExpanded }.padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.tag_basis),
                                Modifier.clip(RoundedCornerShape(4.dp)).background(t.raise2).padding(horizontal = 4.dp, vertical = 1.dp),
                                style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = t.text),
                            )
                            Spacer(Modifier.width(6.dp))
                            val summaryBasis = listOf(p.basisSpecial, p.basisStrategy, p.basisJudgement).firstOrNull { it.isNotBlank() }.orEmpty()
                            Text(summaryBasis, style = TextStyle(fontSize = 11.5.sp, color = t.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(if (basisExpanded) R.string.card_collapse else R.string.card_expand),
                                style = TextStyle(fontSize = 11.sp, color = t.gold, fontWeight = FontWeight.SemiBold),
                            )
                            Spacer(Modifier.width(2.dp))
                            LineIcon(LineIcons.chevronDown, t.gold, 12.dp, Modifier.rotate(if (basisExpanded) 180f else 0f))
                        }
                    }
                    if (basisExpanded) {
                        Spacer(Modifier.height(6.dp))
                        Column(Modifier.fillMaxWidth().padding(top = 4.dp, start = 2.dp, end = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            basis.forEach { e ->
                                Text(
                                    buildAnnotatedString {
                                        if (e.labelRes != null) {
                                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = t.text)) { append(stringResource(e.labelRes)) }
                                            append("  ")
                                        }
                                        append(e.text)
                                    },
                                    style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, color = t.dim),
                                )
                            }
                        }
                    }
            }
        }

        if (isWorkflow) {
            // 新预测：选号区（特码球、生肖汇总、连码组、连肖组）
            if (picks != null && !picks.isEmpty) {
                Spacer(Modifier.height(10.dp))
                WorkflowPicksSection(picks, d.draw, p.actual, ly)
            }
            // 新预测：三玩法过线判定行（特码、连码、连肖）
            if (p.verdict != null || d.result?.verdict != null || (d.draw != null && d.draw.complete)) {
                Spacer(Modifier.height(10.dp))
                WorkflowPlaysTable(p, picks, d.result, d.draw)
            }
        } else {
            // 旧预测（verdict == null）保留旧展示
            val zodiacs = p.zodiacPool.split(",").map { it.trim() }.filter { it.isNotBlank() }
            val specials = ints(p.specialPool)
            if (zodiacs.isNotEmpty() || specials.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.raise).padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.bento_zodiac_numbers), style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = t.gold))
                        if (d.draw != null) {
                            Text(
                                stringResource(R.string.hit_zodiacs_summary, zodiacs.count { it in d.draw.zodiacs }, zodiacs.size),
                                style = TextStyle(fontSize = 11.5.sp, color = t.faint),
                            )
                        }
                    }
                    if (zodiacs.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            zodiacs.forEach { z ->
                                val hit = d.draw != null && z in d.draw.zodiacs
                                Text(
                                    z,
                                    Modifier.clip(RoundedCornerShape(8.dp)).background(if (hit) t.gold else t.raise2)
                                        .padding(horizontal = 11.dp, vertical = 5.dp),
                                    style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (hit) t.onGold else t.text),
                                )
                            }
                        }
                    }
                    if (specials.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.pool_special), style = TextStyle(fontSize = 11.sp, color = t.faint))
                        Spacer(Modifier.height(5.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            specials.forEach { num ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Ball(num, waveOf(num), size = 32.dp, special = p.actual != null && num == p.actual, dim = false)
                                    Text(
                                        NumberRules.zodiacOf(num, ly),
                                        style = TextStyle(fontSize = 10.5.sp, color = if (p.actual != null && num == p.actual) t.gold else t.dim),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            PlaysPanel(d)
            d.result?.observation?.let { ObservationRow(it) }
        }

        if (p.actual != null) DrawResultPanel(d, onReview)
    }
}

internal enum class VerdictUiTone { POSITIVE, NEGATIVE, NEUTRAL }

internal data class VerdictUi(val labelRes: Int, val tone: VerdictUiTone, val arg: Int? = null)

internal fun resolveVerdictUi(
    verdict: String?,
    specialPass: Boolean? = null,
    lianMaPass: Boolean? = null,
    lianXiaoPass: Boolean? = null,
): VerdictUi? {
    val hitCount = (if (specialPass == true) 1 else 0) + (if (lianMaPass == true) 1 else 0) + (if (lianXiaoPass == true) 1 else 0)
    return when (verdict?.lowercase()) {
        "hit" -> VerdictUi(R.string.wf_outcome_hit, VerdictUiTone.POSITIVE)
        "miss" -> VerdictUi(R.string.wf_outcome_miss, VerdictUiTone.NEGATIVE)
        "not_played" -> VerdictUi(R.string.wf_not_played, VerdictUiTone.NEUTRAL)
        "reward" -> VerdictUi(R.string.wf_reward_n, VerdictUiTone.POSITIVE, hitCount)
        "punishment" -> VerdictUi(R.string.wf_punish_n, VerdictUiTone.NEGATIVE, hitCount)
        else -> null
    }
}

@Composable
private fun VerdictChip(p: PredictionEntity, result: ResultView?) {
    val t = tk
    val verdict = p.verdict ?: result?.verdict
    val ui = resolveVerdictUi(verdict, p.specialPass, p.lianMaPass, p.lianXiaoPass)
    if (ui != null) {
        val text = if (ui.arg != null) stringResource(ui.labelRes, ui.arg) else stringResource(ui.labelRes)
        val (bg, border, color) = when (ui.tone) {
            VerdictUiTone.POSITIVE -> Triple(t.gold.copy(alpha = 0.18f), t.gold, t.gold)
            VerdictUiTone.NEGATIVE -> Triple(t.live.copy(alpha = 0.18f), t.live, t.live)
            VerdictUiTone.NEUTRAL -> Triple(t.raise, t.line, t.dim)
        }
        Text(
            text,
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(bg)
                .border(1.dp, border, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 2.dp),
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = color),
        )
    } else if (p.scheme == 2 && (p.result == "pending" || p.status == "pending")) {
        Text(
            stringResource(R.string.wf_pending),
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(t.raise)
                .border(1.dp, t.line, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 2.dp),
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = t.dim),
        )
    } else {
        ResultChip(p.result)
    }
}

internal fun specialZodiacs(special: List<Int>, lunarYear: Int): List<String> =
    special.map { NumberRules.zodiacOf(it, lunarYear) }.distinct()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkflowPicksSection(
    picks: Picks,
    draw: Draw?,
    actual: Int?,
    lunarYear: Int = draw?.openTime?.let {
        runCatching { NumberRules.lunarYear(NumberRules.dateOf(it)) }.getOrNull()
    } ?: NumberRules.lunarYear(LocalDate.now()),
) {
    val t = tk
    val coveredZodiacs = remember(picks.special, lunarYear) { specialZodiacs(picks.special, lunarYear) }
    val actualZodiac = draw?.specialZodiac ?: actual?.let { NumberRules.zodiacOf(it, lunarYear) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (coveredZodiacs.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(
                    stringResource(R.string.wf_play_line, stringResource(R.string.wf_zodiac), coveredZodiacs.size.toString()) + ":",
                    Modifier.width(62.dp).padding(top = 4.dp),
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = t.faint),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    coveredZodiacs.forEach { z ->
                        val hit = actualZodiac != null && actualZodiac == z
                        PickChip(z, hit)
                    }
                }
            }
        }
        if (picks.special.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(
                    stringResource(R.string.wf_play_line, stringResource(R.string.wf_special), picks.special.size.toString()) + ":",
                    Modifier.width(62.dp).padding(top = 6.dp),
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = t.faint),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    picks.special.forEach { num ->
                        val hit = (actual != null && num == actual) || (draw?.special != null && num == draw.special)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Ball(n = num, wave = waveOf(num), size = 28.dp, special = hit)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                NumberRules.zodiacOf(num, lunarYear),
                                style = TextStyle(
                                    fontSize = 10.5.sp,
                                    fontWeight = if (hit) FontWeight.Bold else FontWeight.Normal,
                                    color = if (hit) t.gold else t.dim,
                                ),
                            )
                        }
                    }
                }
            }
        }
        if (picks.lianMa.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(
                    stringResource(R.string.wf_play_line, stringResource(R.string.wf_lianma), picks.lianMa.size.toString()) + ":",
                    Modifier.width(62.dp).padding(top = 4.dp),
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = t.faint),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    picks.lianMa.forEach { group ->
                        val hit = draw != null && draw.complete && group.all { it in draw.normals }
                        PickChip(group.joinToString("·") { pad(it) }, hit)
                    }
                }
            }
        }
        if (picks.lianXiao.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(
                    stringResource(R.string.wf_play_line, stringResource(R.string.wf_lianxiao), picks.lianXiao.size.toString()) + ":",
                    Modifier.width(62.dp).padding(top = 4.dp),
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = t.faint),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    picks.lianXiao.forEach { group ->
                        val hit = draw != null && draw.complete && group.all { it in draw.zodiacs }
                        PickChip(group.joinToString("-"), hit)
                    }
                }
            }
        }
    }
}

@Composable
private fun PickChip(text: String, hit: Boolean) {
    val t = tk
    val bg = if (hit) t.gold.copy(alpha = 0.12f) else t.raise
    val border = if (hit) t.gold else t.line
    val textColor = if (hit) t.gold else t.text
    Text(
        text + if (hit) " ✓" else "",
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textColor),
    )
}

@Composable
internal fun WorkflowPlaysTable(
    p: PredictionEntity,
    picks: Picks?,
    result: ResultView?,
    draw: Draw?,
) {
    val t = tk
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(t.raise)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 1. 特码（未参与标为 NOT_PLAYED，不计为失败）
        val specialEmpty = picks?.special.isNullOrEmpty()
        val specialHit = !specialEmpty && p.actual != null && p.actual in picks!!.special
        val specialHitFlag = if (specialEmpty) null else (p.specialPass ?: specialHit)
        PlayTableRow(
            name = stringResource(R.string.wf_special),
            score = if (specialEmpty) stringResource(R.string.wf_not_played)
                    else if (specialHit) stringResource(R.string.wf_special_hit, pad(p.actual!!))
                    else stringResource(R.string.wf_special_miss),
            tag = when (specialHitFlag) {
                null -> stringResource(R.string.wf_not_played)
                true -> stringResource(R.string.wf_hit)
                false -> stringResource(R.string.wf_miss)
            },
            hitState = specialHitFlag,
        )

        // 2. 连码（未参与标为 NOT_PLAYED，不计为失败；移除 80% 过线阈值）
        val lmEmpty = picks?.lianMa.isNullOrEmpty()
        val lmLines = picks?.lianMa?.size ?: 0
        val lmHits = if (draw != null && draw.complete && picks != null) picks.lianMa.count { it.all { n -> n in draw.normals } }
                     else result?.plays?.filter { it.play == "lianMa" }?.sumOf { it.hitCount } ?: 0
        val lmHitFlag = if (lmEmpty) null else (p.lianMaPass ?: (lmHits > 0))
        val lmPct = if (lmLines > 0) String.format(Locale.US, "%.1f%%", lmHits * 100.0 / lmLines) else "0%"
        PlayTableRow(
            name = stringResource(R.string.wf_lianma),
            score = if (lmEmpty) stringResource(R.string.wf_not_played)
                    else stringResource(R.string.wf_lines_hits, lmHits, lmLines, lmPct),
            tag = when (lmHitFlag) {
                null -> stringResource(R.string.wf_not_played)
                true -> stringResource(R.string.wf_hit)
                false -> stringResource(R.string.wf_miss)
            },
            hitState = lmHitFlag,
        )

        // 3. 连肖（未参与标为 NOT_PLAYED，不计为失败；移除 80% 过线阈值）
        val lxEmpty = picks?.lianXiao.isNullOrEmpty()
        val lxLines = picks?.lianXiao?.size ?: 0
        val lxHits = if (draw != null && draw.complete && picks != null) picks.lianXiao.count { it.all { z -> z in draw.zodiacs } }
                     else result?.plays?.filter { it.play == "lianXiao" }?.sumOf { it.hitCount } ?: 0
        val lxHitFlag = if (lxEmpty) null else (p.lianXiaoPass ?: (lxHits > 0))
        val lxPct = if (lxLines > 0) String.format(Locale.US, "%.1f%%", lxHits * 100.0 / lxLines) else "0%"
        PlayTableRow(
            name = stringResource(R.string.wf_lianxiao),
            score = if (lxEmpty) stringResource(R.string.wf_not_played)
                    else stringResource(R.string.wf_lines_hits, lxHits, lxLines, lxPct),
            tag = when (lxHitFlag) {
                null -> stringResource(R.string.wf_not_played)
                true -> stringResource(R.string.wf_hit)
                false -> stringResource(R.string.wf_miss)
            },
            hitState = lxHitFlag,
        )
    }
}

@Composable
private fun PlayTableRow(name: String, score: String, tag: String, hitState: Boolean?) {
    val t = tk
    val passBg = Color(0x333DD68C)
    val passColor = Color(0xFF3DD68C)
    val failBg = t.live.copy(alpha = 0.2f)
    val failColor = t.live
    val tagBg = when (hitState) {
        true -> passBg
        false -> failBg
        null -> t.line.copy(alpha = 0.25f)
    }
    val tagColor = when (hitState) {
        true -> passColor
        false -> failColor
        null -> t.dim
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = t.dim))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(score, style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = t.text))
            Text(
                tag,
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(tagBg)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = tagColor),
            )
        }
    }
}

@Composable
private fun ResultChip(result: String) {
    val t = tk
    val label = stringResource(
        when (result) {
            "win" -> R.string.card_result_win
            "loss" -> R.string.card_result_loss
            "superseded" -> R.string.card_result_superseded
            else -> R.string.status_pending
        },
    )
    Pill(label, if (result == "win") t.gold else if (result == "loss") t.live else t.dim)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaysPanel(d: PredictionCardData) {
    val t = tk
    val result = d.result ?: return
    Spacer(Modifier.height(10.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.raise).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.sec_plays), style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = t.gold))
        result.plays.forEach { play ->
            PlayRow(play)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayRow(play: PlayView) {
    val t = tk
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(playLabelText(play.play, play.level), style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = t.text))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.card_play_line, play.lineCount, play.hitCount),
                style = TextStyle(fontSize = 11.5.sp, color = if (play.hitCount > 0) t.gold else t.faint),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            play.lines.forEach { line -> PlayLineText(line) }
        }
    }
}

@Composable
private fun PlayLineText(line: PlayLine) {
    val t = tk
    val text = if (line.zodiacs.isNotEmpty()) line.zodiacs.joinToString("-") else line.numbers.joinToString("·") { pad(it) }
    Text(
        text + if (line.hit) " ✓" else "",
        style = TextStyle(fontSize = 12.sp, fontWeight = if (line.hit) FontWeight.Bold else FontWeight.Normal, color = if (line.hit) t.gold else t.dim),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObservationRow(o: ObservationView) {
    val t = tk
    Spacer(Modifier.height(8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.raise).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(stringResource(R.string.card_observation), style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = t.faint))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.card_obs_special_zodiac), Modifier.width(60.dp), style = TextStyle(fontSize = 12.sp, color = t.dim))
            Text(
                stringResource(if (o.specialZodiac) R.string.card_obs_hit else R.string.card_obs_miss),
                style = TextStyle(fontSize = 12.sp, color = if (o.specialZodiac) t.gold else t.faint),
            )
        }
        if (o.flatZodiacs.isNotEmpty()) {
            Row {
                Text(stringResource(R.string.card_obs_flat_zodiacs), Modifier.width(60.dp), style = TextStyle(fontSize = 12.sp, color = t.dim))
                Text(o.flatZodiacs.joinToString(" "), style = TextStyle(fontSize = 12.sp, color = t.text))
            }
        }
        if (o.flatNumbers.isNotEmpty()) {
            Row {
                Text(stringResource(R.string.card_obs_flat_numbers), Modifier.width(60.dp), style = TextStyle(fontSize = 12.sp, color = t.dim))
                Text(o.flatNumbers.joinToString(" ") { pad(it) }, style = TextStyle(fontSize = 12.sp, color = t.text))
            }
        }
    }
}

@Composable
private fun playLabelText(kind: String, level: Int): String = stringResource(
    when (kind) {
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
private fun DrawResultPanel(d: PredictionCardData, onReview: ((PredictionCardData) -> Unit)?) {
    val t = tk
    val p = d.p
    val actual = p.actual ?: return
    val draw = d.draw
    val specials = ints(p.specialPool)
    val zodiacs = p.zodiacPool.split(",").map { it.trim() }.filter { it.isNotBlank() }

    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(t.line))
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.draw_panel_title), style = TextStyle(fontSize = 12.sp, color = t.dim))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onReview != null) {
                Row(
                    Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp)).clickable { onReview(d) }.padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.review_link), style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = t.gold))
                    LineIcon(LineIcons.chevronRight, t.gold, 14.dp)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    if (draw != null && draw.complete) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            draw.numbers.take(7).forEachIndexed { i, n ->
                val z = draw.zodiacs.getOrNull(i).orEmpty()
                val isHit = n in specials
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Ball(n, waveOf(n), 28.dp, special = i == 6 || isHit, dim = false)
                    Text(
                        z,
                        style = TextStyle(fontSize = 10.5.sp, color = if (z in zodiacs) t.gold else if (i == 6) t.text else t.dim),
                    )
                }
            }
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.drawn_special), style = TextStyle(fontSize = 13.sp, color = t.dim))
            Spacer(Modifier.width(8.dp))
            Ball(actual, waveOf(actual), size = 26.dp, special = true)
            Spacer(Modifier.width(6.dp))
            Text(d.draw?.specialZodiac.orEmpty(), style = TextStyle(fontSize = 13.5.sp, color = t.text))
        }
    }
}

/** 卡上「复盘 ›」：有复盘就打开复盘页，没有就把一句发起复盘的话交给 [onStart]（不自动发送，发送要花钱）。 */
@Composable
fun reviewAction(onOpenReview: (Long) -> Unit, onStart: (String) -> Unit): (PredictionCardData) -> Unit {
    val fmt = stringResource(R.string.review_prompt)
    val labels = com.celue.ai.lottery.Lottery.entries.associate { it.code to lotteryLabel(it.code) }
    return { d ->
        val rid = d.reviewId
        if (rid != null) onOpenReview(rid)
        else onStart(String.format(fmt, labels[d.p.lottery] ?: d.p.lottery, com.celue.ai.ui.strategy.shortExpect(d.p.lottery, d.p.expect), d.p.id))
    }
}

/** 复制成纯文字：彩种期号、命中判定、策略版本、依据、选号、逐玩法命中、观察。 */
internal fun copyText(ctx: Context, d: PredictionCardData, lottery: String, strategyLine: String): String {
    val p = d.p
    fun s(id: Int): String = ctx.getString(id)
    val c = s(R.string.sep_colon)
    val isWf = p.scheme == 2 || p.verdict != null || p.picksJson.isNotBlank()
    return buildString {
        append(ctx.getString(R.string.card_title, lottery, p.expect)).append('\n')
        val vUi = resolveVerdictUi(p.verdict, p.specialPass, p.lianMaPass, p.lianXiaoPass)
        if (vUi != null) {
            val label = if (vUi.arg != null) ctx.getString(vUi.labelRes, vUi.arg) else ctx.getString(vUi.labelRes)
            append(label).append('\n')
        } else {
            append(
                when (p.result) {
                    "win" -> s(R.string.card_result_win)
                    "loss" -> s(R.string.card_result_loss)
                    "superseded" -> s(R.string.card_result_superseded)
                    else -> s(if (isWf) R.string.wf_pending else R.string.status_pending)
                },
            ).append('\n')
        }
        if (strategyLine.isNotBlank()) append(s(R.string.card_strategy)).append(c).append(strategyLine).append('\n')
        val basis = basisEntries(p)
        if (basis.isNotEmpty()) {
            append(s(R.string.card_basis)).append(c.trimEnd()).append("\n")
            basis.forEach { e ->
                if (e.labelRes != null) append(s(e.labelRes)).append(c)
                append(e.text).append('\n')
            }
        }
        if (isWf) {
            val picks = runCatching { PicksParser.fromJson(p.picksJson) }.getOrNull()
            if (picks != null) {
                if (picks.special.isNotEmpty()) {
                    append(s(R.string.wf_special)).append(c).append(picks.special.joinToString(" ") { pad(it) }).append('\n')
                }
                if (picks.lianMa.isNotEmpty()) {
                    append(s(R.string.wf_lianma)).append(c).append(picks.lianMa.joinToString("; ") { g -> g.joinToString("·") { pad(it) } }).append('\n')
                }
                if (picks.lianXiao.isNotEmpty()) {
                    append(s(R.string.wf_lianxiao)).append(c).append(picks.lianXiao.joinToString("; ") { g -> g.joinToString("-") }).append('\n')
                }
            }
        } else {
            if (p.zodiacPool.isNotBlank()) append(s(R.string.pool_zodiac)).append(c).append(p.zodiacPool.replace(",", " ")).append('\n')
            if (p.specialPool.isNotBlank()) append(s(R.string.pool_special)).append(c).append(ints(p.specialPool).joinToString(" ") { pad(it) }).append('\n')
        }
        d.result?.plays?.forEach { play ->
            val lines = play.lines.joinToString(" ") { l ->
                (if (l.zodiacs.isNotEmpty()) l.zodiacs.joinToString("-") else l.numbers.joinToString("·") { pad(it) }) + if (l.hit) "✓" else ""
            }
            append(play.play).append(' ').append(play.level.toString()).append(c)
                .append("${play.hitCount}/${play.lineCount} ").append(lines).append('\n')
        }
        d.result?.observation?.let { o ->
            append(s(R.string.card_observation)).append(c)
                .append(s(if (o.specialZodiac) R.string.card_obs_hit else R.string.card_obs_miss))
            if (o.flatZodiacs.isNotEmpty()) append(" · ").append(o.flatZodiacs.joinToString(" "))
            if (o.flatNumbers.isNotEmpty()) append(" · ").append(o.flatNumbers.joinToString(" ") { pad(it) })
            append('\n')
        }
    }.trimEnd()
}

/** 依据的一段：labelRes 为空表示不带前缀（新单只有 basisJudgement）。 */
internal data class BasisEntry(val labelRes: Int?, val text: String)

/** 新单只有 basisJudgement → 单段无前缀；旧三段 → 全部非空段带前缀。 */
internal fun basisEntries(p: PredictionEntity): List<BasisEntry> {
    val onlyJudgement = p.basisStrategy.isBlank() && p.basisSpecial.isBlank()
    if (onlyJudgement) return if (p.basisJudgement.isBlank()) emptyList() else listOf(BasisEntry(null, p.basisJudgement))
    return listOf(
        BasisEntry(R.string.basis_strategy, p.basisStrategy),
        BasisEntry(R.string.basis_special, p.basisSpecial),
        BasisEntry(R.string.basis_judgement, p.basisJudgement),
    ).filter { it.text.isNotBlank() }
}
