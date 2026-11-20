package com.celue.ai.ui.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.App
import com.celue.ai.R
import com.celue.ai.data.LessonEntity
import com.celue.ai.data.ReviewRow
import com.celue.ai.data.StrategyRow
import com.celue.ai.data.StrategyVersionEntity
import com.celue.ai.lottery.Lottery
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.EmptyHint
import com.celue.ai.ui.kit.FieldLabel
import com.celue.ai.ui.kit.GlassCard
import com.celue.ai.ui.kit.GoldButton
import com.celue.ai.ui.kit.GoldSegmented
import com.celue.ai.ui.kit.InputBox
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.kit.PageTopBar
import com.celue.ai.ui.kit.Pill
import com.celue.ai.ui.kit.RowDivider
import com.celue.ai.ui.kit.RowGroup
import com.celue.ai.ui.kit.TopIcon
import com.celue.ai.ui.kit.TopTextButton
import com.celue.ai.ui.kit.dateLabel
import com.celue.ai.ui.kit.localDate
import com.celue.ai.ui.kit.lotteryLabel
import com.celue.ai.ui.theme.NumberFont
import com.celue.ai.ui.theme.tk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LOTTERY_CODES = Lottery.entries.map { it.code }

/** 期号怎么显示：三分彩只看后三位（和开奖页一致）。 */
internal fun shortExpect(lottery: String, expect: String): String =
    if (Lottery.of(lottery)?.isDaily == false) expect.takeLast(3) else expect

@Composable
internal fun whoText(s: ChangeSource): String = when (s) {
    ChangeSource.AiNew -> stringResource(R.string.who_ai_new)
    is ChangeSource.AiReview -> stringResource(R.string.who_ai_review, s.expect)
    ChangeSource.AiEdit -> stringResource(R.string.who_ai_edit)
    ChangeSource.UserNew -> stringResource(R.string.who_user_new)
    ChangeSource.UserEdit -> stringResource(R.string.who_user_edit)
}

/** 这一版来源复盘对应的期号。 */
internal suspend fun reviewExpect(v: StrategyVersionEntity): String? = withContext(Dispatchers.IO) {
    val c = App.c
    v.fromReviewId?.let { c.reviewStore.get(it) }?.let { c.predictionStore.get(it.predictionId) }?.let { shortExpect(it.lottery, it.expect) }
}

/** 灰色元信息一行（样稿 .smeta），右侧可放一个金色成绩或徽标。 */
@Composable
private fun MetaRow(
    items: List<String>,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEach { Text(it, style = TextStyle(fontSize = 13.sp, color = tk.faint), maxLines = 1) }
        if (trailingContent != null) {
            Spacer(Modifier.weight(1f))
            trailingContent()
        }
    }
}

// ───────── 策略列表（样稿 11） ─────────

@Composable
fun StrategyListScreen(onOpenDrawer: () -> Unit, onOpen: (Long) -> Unit) {
    val c = App.c
    val list by c.strategyStore.observeRows().collectAsState(initial = null)
    var selectedTab by remember { mutableIntStateOf(0) }
    val lotteries = remember { listOf<String?>(null) + LOTTERY_CODES }
    val tabLabels = listOf(stringResource(R.string.filter_all)) + LOTTERY_CODES.map { lotteryLabel(it) }
    val curLottery = lotteries.getOrNull(selectedTab)

    val lessonsData by produceState<List<LessonEntity>>(emptyList(), curLottery) {
        value = withContext(Dispatchers.IO) {
            val entities = if (curLottery != null) {
                c.workflowStore.allLessons(curLottery)
            } else {
                LOTTERY_CODES.flatMap { c.workflowStore.allLessons(it) }
            }
            activeReminders(entities)
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PageTopBar(
            stringResource(R.string.nav_strategies),
            left = { TopIcon(LineIcons.menu, stringResource(R.string.cd_menu), onOpenDrawer) },
        )
        GoldSegmented(
            options = tabLabels,
            selected = selectedTab,
            onSelect = { selectedTab = it },
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        )

        val items = list ?: return@Column
        val filtered = remember(items, curLottery) {
            if (curLottery != null) items.filter { it.lottery == curLottery } else items
        }

        if (filtered.isEmpty() && lessonsData.isEmpty()) {
            EmptyHint(LineIcons.target, stringResource(R.string.strategy_empty_title), stringResource(R.string.strategy_empty_body))
            return@Column
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(filtered, key = { it.id }) { s -> StrategyCard(s) { onOpen(s.id) } }

            if (lessonsData.isNotEmpty()) {
                item(key = "lessons_$curLottery") {
                    LessonsSection(lottery = curLottery, lessons = lessonsData)
                }
            }
        }
    }
}

@Composable
private fun LessonsSection(
    lottery: String?,
    lessons: List<LessonEntity>,
) {
    val t = tk
    var expanded by remember(lottery) { mutableStateOf(true) }
    val titleLottery = lottery?.let { lotteryLabel(it) } ?: stringResource(R.string.filter_all)
    val headerTitle = stringResource(R.string.wf_lessons_header, titleLottery, lessons.size)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) {
        RowDivider()
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(headerTitle, style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = t.gold))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.wf_reminders_note), style = TextStyle(fontSize = 11.sp, color = t.faint))
                LineIcon(LineIcons.chevronDown, t.dim, 14.dp, Modifier.rotate(if (expanded) 180f else 0f))
            }
        }

        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                lessons.forEach { lesson ->
                    LessonRowView(lesson)
                }
            }
        }
    }
}

@Composable
private fun LessonRowView(lesson: LessonEntity) {
    val t = tk
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(t.raise)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            stringResource(R.string.wf_reminders),
            Modifier
                .padding(top = 1.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(t.gold.copy(alpha = 0.16f))
                .padding(horizontal = 5.dp, vertical = 1.dp),
            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = t.gold),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            lesson.text,
            Modifier.weight(1f),
            style = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, color = t.dim),
        )
    }
}

@Composable
private fun StrategyCard(s: StrategyRow, onClick: () -> Unit) {
    val t = tk
    GlassCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Text(
            s.name,
            style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (s.summary.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                s.summary,
                style = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, color = t.dim),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(10.dp))
        MetaRow(
            listOf(
                lotteryLabel(s.lottery),
                stringResource(R.string.version_n, s.currentVersion),
            ),
        )
    }
}

// ───────── 策略详情（样稿 12）：挑法打法平铺正文，往期复盘、修改记录是子页面 ─────────

@Composable
fun StrategyDetailScreen(
    id: Long,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onReviews: () -> Unit,
    onChanges: () -> Unit,
    onUse: (String) -> Unit,
) {
    val t = tk
    val c = App.c
    val s by c.strategyStore.observeRow(id).collectAsState(initial = null)
    val reviews by c.reviewStore.observeForStrategy(id).collectAsState(initial = emptyList())
    val version = s?.currentVersion
    val latest by produceState<Pair<StrategyVersionEntity, ChangeSource>?>(null, id, version) {
        val v = version?.let { c.strategyStore.version(id, it) } ?: return@produceState
        value = v to changeSource(v, reviewExpect(v))
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PageTopBar(
            s?.name.orEmpty(),
            left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) },
            right = { TopIcon(LineIcons.squarePen, stringResource(R.string.cd_edit), onEdit) },
        )
        val st = s ?: return@Column
        val reminders by produceState<List<LessonEntity>>(emptyList(), st.lottery) {
            value = withContext(Dispatchers.IO) {
                val all = if (st.lottery == "all") {
                    LOTTERY_CODES.flatMap { c.workflowStore.allLessons(it) }
                } else {
                    c.workflowStore.allLessons(st.lottery)
                }
                activeReminders(all)
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            MetaRow(
                items = listOf(
                    lotteryLabel(st.lottery),
                    stringResource(R.string.version_n, st.currentVersion),
                    stringResource(R.string.updated_on, dateLabel(localDate(st.updatedAt), false)),
                ),
                trailingContent = {
                    val tagColor = if (t.dark) Color(0xFF3DD6C6) else Color(0xFF15806F)
                    Pill(stringResource(R.string.wf_method_tag), tagColor)
                },
            )

            Spacer(Modifier.height(14.dp))
            RowDivider()
            Spacer(Modifier.height(14.dp))

            Text(
                stringResource(R.string.sec_method),
                style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = t.gold),
            )
            Spacer(Modifier.height(8.dp))
            if (st.summary.isNotBlank()) {
                Text(st.summary, style = TextStyle(fontSize = 16.sp, lineHeight = 26.sp, color = t.text))
                Spacer(Modifier.height(10.dp))
            }
            MethodText(remember(st.method) { cleanMethodText(st.method) })

            if (reminders.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                RowDivider()
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.wf_lessons_header, "", reminders.size).trim(),
                        style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = t.gold),
                    )
                    Text(
                        stringResource(R.string.wf_reminders_note),
                        style = TextStyle(fontSize = 11.sp, color = t.faint),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    reminders.forEach { reminder ->
                        LessonRowView(reminder)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            RowGroup {
                val r0 = reviews.firstOrNull()
                val r0ResultText = if (r0 != null) {
                    val vUi = com.celue.ai.ui.chat.resolveVerdictUi(r0.verdict)
                    val resultPart = if (vUi != null) {
                        if (vUi.arg != null) stringResource(vUi.labelRes, vUi.arg) else stringResource(vUi.labelRes)
                    } else {
                        stringResource(if (r0.kind == "win") R.string.card_result_win else R.string.card_result_loss)
                    }
                    stringResource(R.string.sub_reviews_line, reviews.size, shortExpect(r0.lottery, r0.expect), resultPart)
                } else stringResource(R.string.sub_reviews_none)

                SubRow(
                    LineIcons.clipboardCheck,
                    stringResource(R.string.sub_reviews),
                    r0ResultText,
                    onReviews,
                )
                RowDivider()
                SubRow(
                    LineIcons.filePenLine,
                    stringResource(R.string.sub_changes),
                    latest?.let { (v, src) -> stringResource(R.string.sub_changes_line, v.version, dateLabel(localDate(v.createdAt), false), whoText(src)) }.orEmpty(),
                    onChanges,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
        val full = stringResource(
            when (Lottery.of(st.lottery)) {
                Lottery.AOMEN -> R.string.lottery_full_aomen
                Lottery.SANFEN -> R.string.lottery_full_sanfen
                else -> R.string.lottery_full_xinao
            },
        )
        val prompt = stringResource(R.string.use_strategy_prompt, st.id.toInt(), st.name, full)
        Box(Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp)) {
            GoldButton(stringResource(R.string.wf_use_strategy), onClick = { onUse(prompt) }, enabled = canUseStrategy(st))
        }
    }
}

/** 做法正文：段落 + 带圈序号列表（样稿 .prose ol）。 */
@Composable
fun MethodText(text: String, modifier: Modifier = Modifier) {
    val t = tk
    val parts = remember(text) { parseMethod(text) }
    val body = TextStyle(fontSize = 16.5.sp, lineHeight = 28.sp, color = t.text)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { p ->
            when (p) {
                is MethodPart.Para -> Text(p.text, style = body)
                is MethodPart.Item -> Row {
                    Box(Modifier.padding(top = 2.dp).size(24.dp).clip(CircleShape).background(t.raise2), contentAlignment = Alignment.Center) {
                        if (p.n != null) Text(p.n.toString(), style = TextStyle(fontFamily = NumberFont, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = t.gold))
                        else Box(Modifier.size(6.dp).clip(CircleShape).background(t.gold))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(p.text, Modifier.weight(1f), style = body)
                }
            }
        }
    }
}

/** 子页面入口一行（样稿 .sub）。 */
@Composable
private fun SubRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, line: String, onClick: () -> Unit) {
    val t = tk
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        LineIcon(icon, t.gold, 22.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = TextStyle(fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = t.text))
            if (line.isNotBlank()) {
                Text(line, Modifier.padding(top = 2.dp), style = TextStyle(fontSize = 13.sp, color = t.faint), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        LineIcon(LineIcons.chevronRight, t.faint, 17.dp)
    }
}

// ───────── 往期复盘（样稿 13） ─────────

@Composable
fun StrategyReviewsScreen(id: Long, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val c = App.c
    val s by c.strategyStore.observeRow(id).collectAsState(initial = null)
    val list by c.reviewStore.observeForStrategy(id).collectAsState(initial = null)
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PageTopBar(
            stringResource(R.string.sub_reviews),
            left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) },
            subtitle = s?.name,
        )
        val rows = list ?: return@Column
        if (rows.isEmpty()) {
            EmptyHint(LineIcons.clipboardCheck, stringResource(R.string.sub_reviews_none), stringResource(R.string.no_reviews_body))
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(rows, key = { it.id }) { r -> ReviewListRow(r) { onOpen(r.id) } }
        }
    }
}

@Composable
private fun ReviewListRow(r: ReviewRow, onClick: () -> Unit) {
    val t = tk
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.raise).clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.issue_n, shortExpect(r.lottery, r.expect)), style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text))
            Spacer(Modifier.width(8.dp))
            val vUi = com.celue.ai.ui.chat.resolveVerdictUi(r.verdict)
            val (resultLabel, resultColor) = if (vUi != null) {
                val label = if (vUi.arg != null) stringResource(vUi.labelRes, vUi.arg) else stringResource(vUi.labelRes)
                val color = when (vUi.tone) {
                    com.celue.ai.ui.chat.VerdictUiTone.POSITIVE -> t.gold
                    com.celue.ai.ui.chat.VerdictUiTone.NEGATIVE -> t.live
                    com.celue.ai.ui.chat.VerdictUiTone.NEUTRAL -> t.faint
                }
                label to color
            } else {
                stringResource(if (r.kind == "win") R.string.card_result_win else R.string.card_result_loss) to (if (r.kind == "win") t.gold else t.live)
            }
            Text(
                resultLabel,
                style = TextStyle(fontSize = 13.sp, color = resultColor),
            )
            Spacer(Modifier.weight(1f))
            // 开奖日期（三分彩带时刻）；本机没有这期开奖记录时退回复盘写入日期
            val drawn = r.drawTime?.let { com.celue.ai.lottery.NumberRules.parseTime(it) }
            val date = when {
                drawn == null -> dateLabel(localDate(r.updatedAt), false)
                Lottery.of(r.lottery)?.isDaily == false -> dateLabel(drawn.toLocalDate(), false) + " " + drawn.toLocalTime().toString().take(5)
                else -> dateLabel(drawn.toLocalDate(), false)
            }
            Text(date, style = TextStyle(fontSize = 13.sp, color = t.faint))
            Spacer(Modifier.width(4.dp))
            LineIcon(LineIcons.chevronRight, t.faint, 16.dp)
        }
        if (r.rootCause.isNotBlank()) {
            Text(
                r.rootCause, Modifier.padding(top = 6.dp),
                style = TextStyle(fontSize = 14.5.sp, lineHeight = 23.sp, color = t.dim), maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ───────── 修改记录（样稿 14） ─────────

@Composable
fun StrategyChangesScreen(id: Long, onBack: () -> Unit) {
    val t = tk
    val c = App.c
    val s by c.strategyStore.observeRow(id).collectAsState(initial = null)
    val rows by produceState<List<Pair<StrategyVersionEntity, ChangeSource>>?>(null, id, s?.updatedAt) {
        value = withContext(Dispatchers.IO) { c.strategyStore.versions(id).reversed().map { it to changeSource(it, reviewExpect(it)) } }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PageTopBar(
            stringResource(R.string.sub_changes),
            left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) },
            subtitle = s?.name,
        )
        val list = rows ?: return@Column
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp)) {
            RowGroup {
                list.forEachIndexed { i, (v, src) ->
                    if (i > 0) RowDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.version_n, v.version), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.gold))
                            Spacer(Modifier.width(8.dp))
                            Text(whoText(src), Modifier.weight(1f), style = TextStyle(fontSize = 13.5.sp, color = t.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(dateLabel(localDate(v.createdAt), false), style = TextStyle(fontSize = 13.sp, color = t.faint))
                        }
                        val what = v.reason.ifBlank { v.summary }
                        if (what.isNotBlank()) {
                            Text(what, Modifier.padding(top = 6.dp), style = TextStyle(fontSize = 15.5.sp, lineHeight = 25.sp, color = t.text))
                        }
                    }
                }
            }
        }
    }
}

// ───────── 编辑策略（样稿 16）：改名称、摘要和挑法打法正文 ─────────

@Composable
fun StrategyEditScreen(id: Long?, onBack: () -> Unit, onDeleted: () -> Unit) {
    val t = tk
    if (id == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageTopBar(stringResource(R.string.strategy_new_title), left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) })
            EmptyHint(LineIcons.target, stringResource(R.string.strategy_new_title), stringResource(R.string.strategy_new_by_ai))
        }
        return
    }
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("") }
    var lottery by remember { mutableStateOf("xinao") }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        App.c.strategyStore.row(id)?.let { name = it.name; summary = it.summary; method = it.method; lottery = it.lottery }
    }
    val valid = name.isNotBlank() && method.isNotBlank()
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        PageTopBar(
            stringResource(R.string.edit_strategy),
            left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) },
            right = {
                TopTextButton(stringResource(R.string.action_save), enabled = valid, onClick = {
                    scope.launch {
                        App.c.strategyStore.updateText(id, name.trim(), lottery, summary.trim(), method.trim())
                        onBack()
                    }
                })
            },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            FieldLabel(stringResource(R.string.field_name))
            InputBox(name, { name = it }, placeholder = stringResource(R.string.hint_name))
            FieldLabel(stringResource(R.string.field_lottery))
            Text(lotteryLabel(lottery), Modifier.padding(top = 6.dp), style = TextStyle(fontSize = 16.sp, color = t.text))
            FieldLabel(stringResource(R.string.field_summary))
            InputBox(summary, { summary = it }, placeholder = stringResource(R.string.hint_summary))
            FieldLabel(stringResource(R.string.field_method))
            InputBox(method, { method = it }, placeholder = stringResource(R.string.hint_method), singleLine = false, minHeight = 190.dp)
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.strategy_new_by_ai), style = TextStyle(fontSize = 12.5.sp, lineHeight = 19.sp, color = t.faint))
            Row(
                Modifier.padding(top = 16.dp).clip(RoundedCornerShape(10.dp)).clickable { confirm = true }.padding(horizontal = 2.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(LineIcons.trash2, t.live, 17.dp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.delete_strategy), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = t.live))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = t.pop,
            title = { Text(stringResource(R.string.delete_strategy_q), color = t.text) },
            text = { Text(stringResource(R.string.delete_strategy_body), color = t.dim) },
            confirmButton = {
                TextButton({ confirm = false; scope.launch { App.c.strategyStore.delete(id); onDeleted() } }) {
                    Text(stringResource(R.string.action_delete), color = t.live)
                }
            },
            dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.action_cancel), color = t.dim) } },
        )
    }
}
