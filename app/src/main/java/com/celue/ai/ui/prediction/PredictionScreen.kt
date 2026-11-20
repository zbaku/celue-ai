package com.celue.ai.ui.prediction

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.App
import com.celue.ai.R
import com.celue.ai.data.PredictionEntity
import com.celue.ai.data.RejectionEntity
import com.celue.ai.lottery.Lottery
import com.celue.ai.ui.chat.PredictionCard
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.EmptyHint
import com.celue.ai.ui.kit.GoldSegmented
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.kit.PageTopBar
import com.celue.ai.ui.kit.TopIcon
import com.celue.ai.ui.kit.lotteryLabel
import com.celue.ai.ui.strategy.shortExpect
import com.celue.ai.ui.theme.tk
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * 预测记录（工作流改版）：
 * 顶部分彩种分段栏（新澳/澳门/三分彩）。
 * 每个彩种分段下包含最近出单拦截记录（SaveGate 折叠区）、往期预测单卡片。
 * 空列表亦保留拦截记录，EmptyHint 置于其后。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PredictionScreen(onOpenDrawer: () -> Unit, onOpenReview: (Long) -> Unit, onStartReview: (String) -> Unit) {
    val t = tk
    val c = App.c
    val all by c.predictionStore.observeAll().collectAsState(initial = null)
    var filter by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<PredictionEntity?>(null) }

    // 进页面、列表第一次读到后补一次开奖，顺带对奖
    val loaded = all != null
    LaunchedEffect(loaded) {
        if (!loaded) return@LaunchedEffect
        all.orEmpty().filter { it.status == "pending" }.mapNotNull { Lottery.of(it.lottery) }.distinct().forEach { runCatching { c.draws.refreshLatest(it) } }
        c.draws.settlePredictions()
    }

    val lotteries = Lottery.entries
    val curLottery = lotteries.getOrNull(filter)?.code ?: "xinao"
    val list = all.orEmpty().filter { it.lottery == curLottery }
    val labels = lotteries.associate { it.code to lotteryLabel(it.code) }
    val onReview = com.celue.ai.ui.chat.reviewAction(onOpenReview, onStartReview)

    val rejections by produceState<List<RejectionEntity>>(emptyList(), curLottery, all) {
        value = c.workflowStore.recentRejections(curLottery, 3)
    }
    var rejectionsExpanded by remember(curLottery) { mutableStateOf(true) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PageTopBar(stringResource(R.string.nav_predictions), left = { TopIcon(LineIcons.menu, stringResource(R.string.cd_menu), onOpenDrawer) })
        GoldSegmented(
            lotteries.map { lotteryLabel(it.code) },
            filter,
            { filter = it },
            Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        )

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 拒收记录 (SaveGate) 折叠区
            if (rejections.isNotEmpty()) {
                item(key = "rejections_$curLottery") {
                    RejectionsSection(
                        rejections = rejections,
                        expanded = rejectionsExpanded,
                        onToggle = { rejectionsExpanded = !rejectionsExpanded },
                    )
                }
            }

            // 2. 往期预测卡片或空提示
            if (list.isEmpty()) {
                item(key = "empty_$curLottery") {
                    EmptyHint(LineIcons.listChecks, stringResource(R.string.pred_empty_title), stringResource(R.string.pred_empty_body))
                }
            } else {
                items(list, key = { it.id }) { p ->
                    PredictionCard(
                        p.id,
                        Modifier.combinedClickable(remember { MutableInteractionSource() }, null, onClick = {}, onLongClick = { deleting = p }),
                        onReview = onReview,
                    )
                }
            }
        }
    }

    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = t.pop,
            title = { Text(stringResource(R.string.delete_pred_q), color = t.text) },
            text = { Text("${labels[p.lottery] ?: p.lottery} " + stringResource(R.string.issue_n, shortExpect(p.lottery, p.expect)), color = t.dim) },
            confirmButton = {
                TextButton({
                    scope.launch {
                        c.predictionStore.delete(p.id)
                        c.workflowStore.recompute(p.lottery)
                    }
                    deleting = null
                }) {
                    Text(stringResource(R.string.action_delete), color = t.live)
                }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.action_cancel), color = t.dim) } },
        )
    }
}

@Composable
private fun RejectionsSection(rejections: List<RejectionEntity>, expanded: Boolean, onToggle: () -> Unit) {
    val t = tk
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onToggle() }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.wf_rejections),
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = t.dim),
                )
                Text(
                    "(${rejections.size})",
                    style = TextStyle(fontSize = 11.sp, color = t.faint),
                )
            }
            LineIcon(LineIcons.chevronDown, t.dim, 14.dp, Modifier.rotate(if (expanded) 180f else 0f))
        }

        if (expanded) {
            rejections.forEach { r ->
                RejectionCard(r)
            }
        }
    }
}

@Composable
private fun RejectionCard(r: RejectionEntity) {
    val t = tk
    val reasons = remember(r.reasonsJson) {
        runCatching {
            val a = JSONArray(r.reasonsJson)
            (0 until a.length()).map { a.getString(it) }
        }.getOrDefault(emptyList())
    }
    val timeAgo = remember(r.createdAt) { formatRelativeTime(r.createdAt) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.card)
            .border(1.dp, t.line, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.wf_rejection_item, r.expect),
                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = t.live),
            )
            Text(timeAgo, style = TextStyle(fontSize = 11.sp, color = t.faint))
        }
        reasons.forEach { reason ->
            Text(
                "• $reason",
                style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, color = t.dim),
            )
        }
    }
}

private fun formatRelativeTime(millis: Long): String {
    val diff = System.currentTimeMillis() - millis
    val mins = (diff / 60_000).coerceAtLeast(1)
    return when {
        mins < 60 -> "${mins}分钟前"
        mins < 1440 -> "${mins / 60}小时前"
        else -> "${mins / 1440}天前"
    }
}
