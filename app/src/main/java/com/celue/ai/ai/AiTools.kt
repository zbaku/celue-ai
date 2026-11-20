package com.celue.ai.ai

import androidx.room.withTransaction
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.Tool
import com.celue.ai.ai.tools.DrawsTool
import com.celue.ai.ai.tools.StatsQueryTool
import com.celue.ai.ai.tools.ToolText
import com.celue.ai.ai.tools.WorkflowPastRow
import com.celue.ai.ai.tools.WorkflowText
import com.celue.ai.config.StrategyConfig
import com.celue.ai.config.memoryTopK
import com.celue.ai.context.ContextManager
import com.celue.ai.context.LayeredMemory
import com.celue.ai.context.MemoryLayer
import com.celue.ai.data.AppDatabase
import com.celue.ai.data.DrawRepository
import com.celue.ai.data.LessonEntity
import com.celue.ai.data.PredictionEntity
import com.celue.ai.data.PredictionStore
import com.celue.ai.data.ReviewEntity
import com.celue.ai.data.ReviewStore
import com.celue.ai.data.StrategyStore
import com.celue.ai.data.WorkflowStore
import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.Catalog
import com.celue.ai.quant.Cut
import com.celue.ai.quant.DrawSeries
import com.celue.ai.quant.Issue
import com.celue.ai.quant.Stats
import com.celue.ai.workflow.Judge
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParse
import com.celue.ai.workflow.PicksParser
import com.celue.ai.workflow.PlayStatus
import com.celue.ai.workflow.SaveFacts
import com.celue.ai.workflow.SaveGate
import com.fasterxml.jackson.databind.JsonNode
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 工具执行结果。 */
data class ToolOutcome(
    val content: String,
    val isError: Boolean = false,
    val summary: String = "",
)

/**
 * 8 个纯净工具（业务 6 个 + 记忆与底层辅助 2 个）：
 * `draws`、`past_predictions`、`reviews`、`lottery_stats`、`strategy`、`record_prediction`、`search_memory`、`read_tool_output`。
 * 每个工具只读取截止期（[TurnContext.cutoffs]）及以前的数据，并在存单、复盘与策略变更时自动沉淀 L2/L3 记忆。
 */
class AiTools(
    private val draws: DrawRepository,
    private val rules: NumberRules,
    private val db: AppDatabase,
    private val strategies: StrategyStore,
    private val predictions: PredictionStore,
    private val reviews: ReviewStore,
    private val context: ContextManager,
    private val config: StrategyConfig?,
    private val workflow: WorkflowStore = WorkflowStore(db),
    statsFactory: ((Catalog, Stats) -> StatsQueryTool)? = null,
) {
    data class Spec(
        val name: String,
        val title: String,
        val description: String,
        val properties: Map<String, Any>,
        val required: List<String>,
    )

    private val catalog = Catalog(rules)
    private val stats = Stats(catalog)
    private val statsTool = statsFactory?.invoke(catalog, stats) ?: StatsQueryTool(catalog, stats)

    val specs: List<Spec> get() = SPECS

    fun title(name: String): String = SPECS.firstOrNull { it.name == name }?.title ?: name

    /** eager=true 时开启工具参数流式（只对官方 Anthropic 发）。 */
    fun definitions(eager: Boolean): List<Tool> = SPECS.map { s ->
        val props = Tool.InputSchema.Properties.builder().apply {
            s.properties.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) }
        }.build()
        Tool.builder()
            .name(s.name)
            .description(s.description)
            .inputSchema(Tool.InputSchema.builder().properties(props).required(s.required).build())
            .apply { if (eager) eagerInputStreaming(true) }
            .build()
    }

    // ───────── 执行 ─────────

    /** 回合开始：刷新开奖、定下各彩种的推演截止期，记下这一回合的语种。 */
    suspend fun beginTurn(sessionId: Long, vendorId: String, model: String, lang: Lang = Lang.ZH): TurnContext =
        TurnContext(sessionId, vendorId, model, draws.snapshot(), lang)

    suspend fun execute(name: String, input: JsonNode?, ctx: TurnContext): ToolOutcome {
        val lang = ctx.lang
        if (input == null) return ToolOutcome(Msg.t(lang, "t.badJson"), true, Msg.t(lang, "t.s.badArgs"))
        return try {
            val o = JSONObject(input.toString())
            when (name) {
                "draws" -> draws(o, ctx)
                "past_predictions" -> pastPredictions(o, ctx)
                "reviews" -> reviews(o, ctx)
                "lottery_stats" -> lotteryStats(o, ctx)
                "strategy" -> strategy(o, ctx)
                "record_prediction" -> record(o, ctx)
                "search_memory" -> searchMemory(o, lang)
                "read_tool_output" -> readToolOutput(o, lang)
                else -> ToolOutcome(Msg.t(lang, "t.unknownTool", name), true, Msg.t(lang, "t.s.unknownTool"))
            }
        } catch (_: JSONException) {
            ToolOutcome(Msg.t(lang, "t.badJson"), true, Msg.t(lang, "t.s.badArgs"))
        } catch (e: IllegalArgumentException) {
            ToolOutcome(e.message ?: Msg.t(lang, "t.s.badArgs"), true, Msg.t(lang, "t.s.badArgs"))
        } catch (e: IllegalStateException) {
            ToolOutcome(e.message ?: Msg.t(lang, "t.s.cannotRun"), true, Msg.t(lang, "t.s.cannotRun"))
        } catch (e: Exception) {
            ToolOutcome(Msg.t(lang, "t.error", e.message ?: e.javaClass.simpleName), true, Msg.t(lang, "t.s.error"))
        }
    }

    private fun m(lang: Lang, key: String, vararg a: Any?) = Msg.t(lang, key, *a)
    private fun title(l: Lottery, lang: Lang) = m(lang, "lottery.${l.code}")
    private fun short(l: Lottery, lang: Lang) = m(lang, "lottery.short.${l.code}")

    private fun lotteryOf(o: JSONObject, lang: Lang): Lottery =
        Lottery.of(ToolText.str(o, "lottery")) ?: throw IllegalArgumentException(m(lang, "t.lotteryBad"))

    private suspend fun cutOf(l: Lottery, ctx: TurnContext): Pair<DrawSeries, Cut> {
        val cutoff = ctx.cutoffs[l] ?: throw IllegalStateException(m(ctx.lang, "t.noData", title(l, ctx.lang)))
        val series = draws.seriesAt(l, cutoff)
        if (series.draws.isEmpty()) throw IllegalStateException(m(ctx.lang, "t.noData", title(l, ctx.lang)))
        return series to Cut(series, series.draws.size)
    }

    private fun required(o: JSONObject, key: String, lang: Lang): String =
        ToolText.str(o, key) ?: throw IllegalArgumentException(m(lang, "t.missing", key, m(lang, "t.what.$key")))

    private fun requiredId(o: JSONObject, key: String, lang: Lang): Long =
        ToolText.int(o, key, lang)?.toLong() ?: throw IllegalArgumentException(m(lang, "t.missing", key, m(lang, "t.what.$key")))

    // ── 1. 查询开奖 ──
    private suspend fun draws(o: JSONObject, ctx: TurnContext): ToolOutcome {
        val lang = ctx.lang
        val l = lotteryOf(o, lang)
        val (series, cut) = cutOf(l, ctx)
        val text = DrawsTool.text(
            series = series,
            cutoffIssue = cut.cutoff.issue.text,
            count = ToolText.int(o, "count", lang),
            from = ToolText.str(o, "from"),
            to = ToolText.str(o, "to"),
            lang = lang,
            rules = rules,
        )
        return ToolOutcome(text, summary = m(lang, "t.s.draws", short(l, lang), cut.cutoff.issue))
    }

    // ── 2. 往期预测 ──
    private suspend fun pastPredictions(o: JSONObject, ctx: TurnContext): ToolOutcome {
        val lang = ctx.lang
        draws.settlePredictions()
        val lot = ToolText.str(o, "lottery")?.let {
            Lottery.of(it)?.code ?: throw IllegalArgumentException(m(lang, "t.lotteryBad"))
        }
        val sid = ToolText.int(o, "strategy_id", lang)?.toLong()
        val limit = (ToolText.int(o, "limit", lang) ?: 10).coerceIn(1, 50)
        val list = predictions.all()
            .filter { (lot == null || it.lottery == lot) && (sid == null || it.strategyId == sid) }
            .take(limit)
        if (list.isEmpty()) {
            return ToolOutcome(m(lang, "t.past.none"), summary = m(lang, "t.s.count", 0))
        }
        val names = strategies.rowsIncludingCandidates().associate { it.id to it.name }
        val reviewed = reviews.reviewedIds().toSet()
        val seriesByLot = list.mapNotNull { Lottery.of(it.lottery) }.distinct().associateWith { l ->
            ctx.cutoffs[l]?.let { draws.seriesAt(l, it) }
        }
        val isZh = lang == Lang.ZH
        val workflowRows = list.map { p ->
            val picks = runCatching { PicksParser.fromJson(p.picksJson) }.getOrNull()
            val l = Lottery.of(p.lottery)
            val series = l?.let { seriesByLot[it] }
            val draw = series?.draws?.firstOrNull { it.issue.text == p.expect }?.let { d ->
                Draw(l, d.issue.text, d.date.toString(), d.numbers.toList(), d.zodiacs.toList(), emptyList())
            }
            val judgement = if (picks != null && draw != null) Judge.judge(picks, draw) else null
            val playsSummary = if (picks != null) {
                val sp = when (judgement?.special?.status) {
                    PlayStatus.HIT -> if (isZh) "特:命中" else "Sp:Hit"
                    PlayStatus.MISS -> if (isZh) "特:未中" else "Sp:Miss"
                    PlayStatus.NOT_PLAYED -> if (isZh) "特:未参与" else "Sp:N/A"
                    null -> if (picks.special.isEmpty()) {
                        if (isZh) "特:未参与" else "Sp:N/A"
                    } else when (p.specialPass) {
                        true -> if (isZh) "特:命中" else "Sp:Hit"
                        false -> if (isZh) "特:未中" else "Sp:Miss"
                        null -> if (isZh) "特:${picks.special.size}码" else "Sp:${picks.special.size}"
                    }
                }
                val lm = if (picks.lianMa.isEmpty()) {
                    if (isZh) "连码:未参与" else "LM:N/A"
                } else if (judgement != null) {
                    if (isZh) "连码:${judgement.lianMa.hits}/${judgement.lianMa.lines}" else "LM:${judgement.lianMa.hits}/${judgement.lianMa.lines}"
                } else {
                    if (isZh) "连码:${picks.lianMa.size}组" else "LM:${picks.lianMa.size}"
                }
                val lx = if (picks.lianXiao.isEmpty()) {
                    if (isZh) "连肖:未参与" else "LX:N/A"
                } else if (judgement != null) {
                    if (isZh) "连肖:${judgement.lianXiao.hits}/${judgement.lianXiao.lines}" else "LX:${judgement.lianXiao.hits}/${judgement.lianXiao.lines}"
                } else {
                    if (isZh) "连肖:${picks.lianXiao.size}组" else "LX:${picks.lianXiao.size}"
                }
                "$sp / $lm / $lx"
            } else {
                when (p.specialPass) {
                    true -> if (isZh) "特:命中" else "Sp:Hit"
                    false -> if (isZh) "特:未中" else "Sp:Miss"
                    null -> if (isZh) "特:未参与" else "Sp:N/A"
                }
            }
            WorkflowPastRow(p, p.strategyId?.let(names::get), p.id in reviewed, playsSummary)
        }
        val text = WorkflowText.pastPredictions(workflowRows, lang)
        return ToolOutcome(text, summary = m(lang, "t.s.count", list.size))
    }

    // ── 3. 往期复盘 ──
    private suspend fun reviews(o: JSONObject, ctx: TurnContext): ToolOutcome = when (val action = ToolText.str(o, "action")) {
        "list" -> {
            val lang = ctx.lang
            val lot = ToolText.str(o, "lottery")?.let {
                Lottery.of(it)?.code ?: throw IllegalArgumentException(m(lang, "t.lotteryBad"))
            }
            val sid = ToolText.int(o, "strategy_id", lang)?.toLong()
            val list = reviews.list(lot, sid, (ToolText.int(o, "limit", lang) ?: 10).coerceIn(1, 30))
            val activeReminders = if (lot != null) {
                workflow.activeLessons(lot)
            } else {
                Lottery.entries.flatMap { workflow.activeLessons(it.code) }
            }
            if (list.isEmpty() && activeReminders.isEmpty()) {
                ToolOutcome(m(lang, "t.rv.none"), summary = m(lang, "t.s.count", 0))
            } else {
                val text = buildString {
                    if (list.isNotEmpty()) {
                        append(list.joinToString("\n\n") { r -> reviewText(r, lang) })
                    }
                    if (activeReminders.isNotEmpty()) {
                        if (isNotEmpty()) append("\n\n")
                        append(if (lang == Lang.ZH) "当前文字经验提醒：" else "Active experience reminders:")
                        for (rem in activeReminders) {
                            append("\n- #${rem.id} [${rem.lottery}] ${rem.text}")
                        }
                    }
                }
                ToolOutcome(text, summary = m(lang, "t.s.count", list.size))
            }
        }
        "write" -> {
            val lang = ctx.lang
            draws.settlePredictions()
            val pid = requiredId(o, "prediction_id", lang)
            val p = db.predictions().get(pid) ?: throw IllegalArgumentException(m(lang, "t.pred.missing", pid))
            if (p.status == "pending" || (p.result == "pending" && p.verdict == null)) {
                throw IllegalArgumentException(m(lang, "t.rv.pending", pid, p.expect))
            }
            val kind = ToolText.str(o, "kind")?.takeIf { it == "win" || it == "loss" } ?: when (p.verdict?.lowercase()) {
                "reward", "hit", "win" -> "win"
                else -> when (p.result.lowercase()) {
                    "win", "hit" -> "win"
                    else -> "loss"
                }
            }
            val rootCause = required(o, "root_cause", lang)
            val detail = required(o, "detail", lang)
            val conclusion = required(o, "conclusion", lang)

            val reminderTexts = extractReminderTexts(o)
            val deleteReminderIds = (
                ToolText.ints(o, "delete_reminder_ids", lang)
                    ?: ToolText.ints(o, "delete_lesson_ids", lang)
                    ?: emptyList()
                ).map { it.toLong() }.distinct()
            val deleteReason = ToolText.str(o, "delete_reason")
                ?: if (lang == Lang.ZH) "复盘停用" else "Retired in review"

            val now = System.currentTimeMillis()
            val reviewEntity = ReviewEntity(
                predictionId = pid,
                kind = kind,
                decision = "keep",
                newReason = null,
                searchId = null,
                rootCause = rootCause,
                detail = detail,
                measuresJson = "[]",
                conclusion = conclusion,
                createdAt = now,
                updatedAt = now,
            )

            val (rid, insertedLessonIds) = db.withTransaction {
                val savedRid = reviews.save(reviewEntity)
                val newIds = if (reminderTexts.isNotEmpty()) {
                    db.lessons().insertAll(
                        reminderTexts.map { text ->
                            LessonEntity(
                                lottery = p.lottery,
                                kind = "reminder",
                                text = text,
                                specJson = null,
                                active = true,
                                triggerCount = 0,
                                createdReviewId = savedRid,
                                createdAt = now,
                            )
                        },
                    )
                } else {
                    emptyList()
                }
                if (deleteReminderIds.isNotEmpty()) {
                    workflow.deleteLessons(deleteReminderIds, savedRid, deleteReason, now)
                }
                savedRid to newIds
            }

            // 自动沉淀 L2 复盘事件记忆 + L3 长期经验记忆 / 停用清理
            val reviewSummary = LayeredMemory.formatReviewEpisodic(
                lottery = p.lottery,
                expect = p.expect,
                predictionId = pid,
                kind = kind,
                rootCause = rootCause,
                detail = detail,
                conclusion = conclusion,
                strategyId = p.strategyId,
                strategyVersion = p.strategyVersion,
            )
            runCatching {
                context.recordEpisodicEvent(
                    eventType = "review",
                    lottery = p.lottery,
                    summary = reviewSummary,
                    extraTags = listOfNotNull(
                        p.strategyId?.let { "strategy:$it" },
                        p.strategyVersion?.let { "version:$it" },
                        "expect:${p.expect}",
                        "kind:$kind",
                    ),
                    sessionId = ctx.sessionId.takeIf { it > 0L },
                    predictionId = pid,
                    dedupKey = LayeredMemory.reviewDedupKey(pid),
                )
            }
            insertedLessonIds.zip(reminderTexts).forEach { (lessonId, reminderText) ->
                runCatching {
                    context.recordSemanticLesson(
                        lottery = p.lottery,
                        kind = "lesson",
                        text = reminderText,
                        lessonId = lessonId,
                        sessionId = ctx.sessionId.takeIf { it > 0L },
                    )
                }
            }
            deleteReminderIds.forEach { lessonId ->
                runCatching { context.retireSemanticLesson(lessonId) }
            }

            ToolOutcome(
                WorkflowText.reviewSaved(rid, pid, insertedLessonIds.size, deleteReminderIds.size, lang),
                summary = m(lang, "t.s.review", rid),
            )
        }
        else -> throw IllegalArgumentException(m(ctx.lang, "t.actionBad", "list, write", action))
    }

    private fun extractReminderTexts(o: JSONObject): List<String> {
        val out = ArrayList<String>()
        o.optJSONArray("reminders")?.let { arr ->
            for (i in 0 until arr.length()) {
                val raw = arr.opt(i)
                if (raw != null && raw != JSONObject.NULL) {
                    val s = if (raw is JSONObject) ToolText.str(raw, "text").orEmpty() else raw.toString()
                    s.trim().takeIf { it.isNotEmpty() }?.let(out::add)
                }
            }
        }
        o.optJSONArray("lessons")?.let { arr ->
            for (i in 0 until arr.length()) {
                val raw = arr.opt(i)
                val s = when (raw) {
                    is JSONObject -> ToolText.str(raw, "text").orEmpty()
                    null, JSONObject.NULL -> ""
                    else -> raw.toString()
                }
                s.trim().takeIf { it.isNotEmpty() }?.let(out::add)
            }
        }
        return out.distinct()
    }

    private fun reviewText(r: ReviewEntity, lang: Lang): String = buildString {
        append(m(lang, "t.rv.head", r.id, r.predictionId, fmt(r.updatedAt))).append('\n')
        append(if (lang == Lang.ZH) "结果类型：${r.kind}" else "Kind: ${r.kind}").append('\n')
        append(m(lang, "t.rv.root", r.rootCause)).append('\n')
        append(m(lang, "t.rv.detail", r.detail))
        val ms = runCatching { JSONArray(r.measuresJson) }.getOrNull()
        if (ms != null && ms.length() > 0) {
            append('\n').append(m(lang, "t.rv.measures"))
            for (i in 0 until ms.length()) {
                val x = ms.optJSONObject(i) ?: continue
                append('\n').append(m(lang, "t.rv.item", i + 1, x.optString("content"), x.optString("status")))
            }
        }
        append('\n').append(m(lang, "t.rv.conclusion", r.conclusion))
    }

    // ── 4. 数据统计（原 quant 净化为 lottery_stats） ──
    private suspend fun lotteryStats(o: JSONObject, ctx: TurnContext): ToolOutcome {
        val lang = ctx.lang
        val l = lotteryOf(o, lang)
        val (_, cut) = cutOf(l, ctx)
        val text = statsTool.execute(cut, o, lang)
        val summary = when (ToolText.str(o, "action")) {
            "catalog" -> m(lang, "t.s.catalog")
            "trend" -> m(lang, "t.s.trend", short(l, lang))
            "relation" -> m(lang, "t.s.relation", short(l, lang))
            "combos" -> m(lang, "t.s.combos", short(l, lang))
            else -> m(lang, "t.s.stats", short(l, lang))
        }
        return ToolOutcome(text, summary = summary)
    }

    // ── 5. 策略方案 ──
    private suspend fun strategy(o: JSONObject, ctx: TurnContext): ToolOutcome {
        val lang = ctx.lang
        return when (val action = ToolText.str(o, "action")) {
            "list" -> {
                val filterLot = ToolText.str(o, "lottery")?.let {
                    Lottery.of(it)?.code ?: throw IllegalArgumentException(m(lang, "t.lotteryBad"))
                }
                val rows = strategies.rowsIncludingCandidates()
                if (rows.isEmpty()) {
                    ToolOutcome(m(lang, "t.st.empty"), summary = m(lang, "t.s.count", 0))
                } else if (filterLot != null) {
                    val lotLabel = short(Lottery.of(filterLot)!!, lang)
                    val matched = rows.filter { it.lottery == filterLot }
                    val others = rows.filter { it.lottery != filterLot }
                    val text = buildString {
                        if (lang == Lang.ZH) {
                            append("【$lotLabel 策略（${matched.size} 条）】\n")
                            if (matched.isEmpty()) append("暂无。") else append(WorkflowText.strategyList(matched, lang))
                            if (others.isNotEmpty()) {
                                append("\n\n【其他彩种策略】\n")
                                append(WorkflowText.strategyList(others, lang))
                            }
                        } else {
                            append("[$lotLabel Strategies (${matched.size})]\n")
                            if (matched.isEmpty()) append("None.") else append(WorkflowText.strategyList(matched, lang))
                            if (others.isNotEmpty()) {
                                append("\n\n[Other Lotteries]\n")
                                append(WorkflowText.strategyList(others, lang))
                            }
                        }
                    }
                    ToolOutcome(text, summary = m(lang, "t.s.count", matched.size))
                } else {
                    ToolOutcome(WorkflowText.strategyList(rows, lang), summary = m(lang, "t.s.count", rows.size))
                }
            }
            "view" -> {
                val id = requiredId(o, "strategy_id", lang)
                val reqVer = ToolText.int(o, "version", lang)
                val row = if (reqVer != null) {
                    strategies.versionRow(id, reqVer) ?: throw IllegalArgumentException(m(lang, "t.st.noVersion", id, reqVer))
                } else {
                    strategies.rowAny(id) ?: throw IllegalArgumentException(m(lang, "t.st.missing", id))
                }
                val versions = strategies.allVersions(id)
                val viewedVer = reqVer ?: row.currentVersion
                ToolOutcome(WorkflowText.strategyView(row, versions, lang), summary = m(lang, "t.s.strategy", id, viewedVer))
            }
            "create" -> {
                val name = required(o, "name", lang)
                val lottery = ToolText.str(o, "lottery")?.let { Lottery.of(it)?.code }
                    ?: throw IllegalArgumentException(m(lang, "t.st.lotteryBad"))
                val method = required(o, "method", lang)
                val summary = ToolText.str(o, "summary").orEmpty()
                val reason = ToolText.str(o, "reason") ?: m(lang, "t.st.firstReason")
                val id = strategies.createText(
                    name = name,
                    lottery = lottery,
                    source = "ai",
                    summary = summary,
                    method = method,
                    author = ctx.author(),
                    reason = reason,
                )
                val episodicSummary = LayeredMemory.formatStrategyEpisodic(
                    action = "create",
                    lottery = lottery,
                    strategyId = id,
                    strategyName = name,
                    version = 1,
                    summary = summary,
                    method = method,
                    reason = reason,
                )
                runCatching {
                    context.recordEpisodicEvent(
                        eventType = "strategy",
                        lottery = lottery,
                        summary = episodicSummary,
                        extraTags = listOf("strategy:$id", "version:1"),
                        sessionId = ctx.sessionId.takeIf { it > 0L },
                        dedupKey = LayeredMemory.strategyDedupKey(id, 1),
                    )
                }
                ToolOutcome(WorkflowText.strategyCreated(id, 1, name, lang), summary = m(lang, "t.s.strategy", id, 1))
            }
            "revise" -> {
                val id = requiredId(o, "strategy_id", lang)
                val method = required(o, "method", lang)
                val summary = ToolText.str(o, "summary")
                val reason = ToolText.str(o, "reason").orEmpty()
                val fromReview = ToolText.int(o, "from_review_id", lang)?.toLong()
                if (fromReview != null && db.reviews().get(fromReview) == null) {
                    throw IllegalArgumentException(m(lang, "t.rv.missing", fromReview))
                }
                val st = strategies.getAny(id) ?: throw IllegalArgumentException(m(lang, "t.st.missing", id))
                val cur = strategies.version(id, st.currentVersion)
                val v = strategies.reviseText(
                    id = id,
                    method = method,
                    summary = summary,
                    reason = reason,
                    fromReviewId = fromReview,
                    author = ctx.author(),
                )
                val episodicSummary = LayeredMemory.formatStrategyEpisodic(
                    action = "revise",
                    lottery = st.lottery,
                    strategyId = id,
                    strategyName = st.name,
                    version = v,
                    summary = summary ?: cur?.summary.orEmpty(),
                    method = method,
                    reason = reason,
                )
                runCatching {
                    context.recordEpisodicEvent(
                        eventType = "strategy",
                        lottery = st.lottery,
                        summary = episodicSummary,
                        extraTags = listOf("strategy:$id", "version:$v"),
                        sessionId = ctx.sessionId.takeIf { it > 0L },
                        dedupKey = LayeredMemory.strategyDedupKey(id, v),
                    )
                }
                ToolOutcome(WorkflowText.strategyRevised(id, v, lang), summary = m(lang, "t.s.strategy", id, v))
            }
            else -> throw IllegalArgumentException(m(lang, "t.actionBad", "list, view, create, revise", action))
        }
    }

    // ── 6. 记录预测（4 条底线 + 自动写 L2 记忆） ──
    private suspend fun record(o: JSONObject, ctx: TurnContext): ToolOutcome {
        val lang = ctx.lang
        val l = lotteryOf(o, lang)
        val strategyId = requiredId(o, "strategy_id", lang)
        val version = ToolText.int(o, "version", lang)
            ?: throw IllegalArgumentException(m(lang, "t.missing", "version", m(lang, "t.what.version")))
        val basisText = extractBasisText(o, lang)

        val special = ToolText.ints(o, "special", lang) ?: emptyList()
        val lianMa = ToolText.groups(o, "lian_ma", example = "[[35,17],[35,37]]") { raw, gIdx, itemIdx ->
            ToolText.parseInt(raw)
                ?: throw IllegalArgumentException("连码第 $gIdx 组第 $itemIdx 项必须为 1–49 整数，实际为：$raw")
        }
        val lianXiao = ToolText.groups(o, "lian_xiao", example = "[[\"狗\",\"马\"],[\"马\",\"鸡\"]]") { raw, _, _ ->
            raw.toString().trim().ifEmpty { null }
        }

        val picks = if (special.isEmpty() && lianMa.isEmpty() && lianXiao.isEmpty()) {
            Picks()
        } else {
            val parse = PicksParser.parse(special, lianMa, lianXiao)
            if (parse is PicksParse.Bad) {
                val hint = "\n格式示例：special=[12,18,24]，lian_ma=[[35,17],[35,37]]，lian_xiao=[[\"狗\",\"马\"],[\"马\",\"鸡\"]]（不投请省略或传 []，勿传 [[]]）。"
                throw IllegalArgumentException(parse.errors.joinToString("\n") + hint)
            }
            (parse as PicksParse.Ok).picks
        }

        val (_, cut) = cutOf(l, ctx)
        val turnTargetIssue = Issue(cut.cutoff.issue.text, l).next().text

        draws.refreshLatest(l, force = true)
        val latest = draws.cached(l, 1).firstOrNull()?.expect ?: throw IllegalStateException(m(lang, "t.noLatest", title(l, lang)))
        val latestTargetIssue = Issue(latest, l).next().text

        val st = strategies.getAny(strategyId)
        val sv = if (st != null) strategies.version(strategyId, version) else null
        val existing = db.predictions().byIssue(l.code, latestTargetIssue)

        val facts = SaveFacts(
            picks = picks,
            lottery = l.code,
            strategyId = strategyId,
            version = version,
            strategyExists = st != null,
            versionExists = sv != null,
            strategyDisabled = st?.status == "disabled",
            strategyLottery = st?.lottery,
            existingPredictionId = existing?.id,
            turnTargetIssue = turnTargetIssue,
            latestTargetIssue = latestTargetIssue,
        )

        val rejections = SaveGate.check(facts)
        if (rejections.isNotEmpty()) {
            val rejectionReasons = rejections.map { r -> WorkflowText.rejectionText(r, lang) }
            workflow.recordRejection(l.code, latestTargetIssue, strategyId, null, rejectionReasons)
            return ToolOutcome(
                WorkflowText.rejections(rejections, lang),
                isError = true,
                summary = m(lang, "t.s.record_rejected", rejections.size),
            )
        }

        val stNonNull = st!!
        val p = PredictionEntity(
            lottery = l.code,
            expect = latestTargetIssue,
            strategyId = strategyId,
            strategyVersion = version,
            categoryId = null,
            combinationId = null,
            scheme = 2,
            switched = false,
            picksJson = PicksParser.toJson(picks),
            specialPool = picks.special.joinToString(","),
            basisStrategy = "",
            basisSpecial = "",
            basisJudgement = basisText,
            vendorId = ctx.vendorId,
            model = ctx.model,
            sessionId = ctx.sessionId,
            createdAt = System.currentTimeMillis(),
        )
        val id = predictions.saveNew(p)
        workflow.recompute(l.code)

        val episodicSummary = LayeredMemory.formatPredictionEpisodic(
            lottery = l.code,
            expect = latestTargetIssue,
            strategyName = stNonNull.name,
            strategyId = strategyId,
            strategyVersion = version,
            special = picks.special.map { ToolText.pad2(it) },
            lianMa = picks.lianMa.map { grp -> grp.map { ToolText.pad2(it) } },
            lianXiao = picks.lianXiao,
            basis = basisText,
        )
        runCatching {
            context.recordEpisodicEvent(
                eventType = "prediction",
                lottery = l.code,
                summary = episodicSummary,
                extraTags = listOf("strategy:$strategyId", "version:$version", "expect:$latestTargetIssue"),
                sessionId = ctx.sessionId.takeIf { it > 0L },
                predictionId = id,
                dedupKey = LayeredMemory.predictionDedupKey(id),
            )
        }

        val text = WorkflowText.recordSaved(
            id = id,
            lottery = short(l, lang),
            expect = latestTargetIssue,
            strategyId = strategyId,
            version = version,
            name = stNonNull.name,
            picks = picks,
            lang = lang,
        )
        return ToolOutcome(text, summary = m(lang, "t.s.record", id, short(l, lang), latestTargetIssue))
    }

    private fun extractBasisText(o: JSONObject, lang: Lang): String {
        if (!o.has("basis") || o.isNull("basis")) {
            throw IllegalArgumentException(m(lang, "t.missing", "basis", m(lang, "t.what.basis")))
        }
        return when (val raw = o.opt("basis")) {
            is JSONObject -> {
                val parts = listOf("data", "conditions", "groups", "merge", "summary", "strategy", "special", "judgement")
                    .mapNotNull { k -> ToolText.str(raw, k) }
                val text = if (parts.isEmpty()) raw.toString().trim() else parts.joinToString("；")
                text.ifBlank { throw IllegalArgumentException(m(lang, "t.missing", "basis", m(lang, "t.what.basis"))) }
            }
            else -> raw?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException(m(lang, "t.missing", "basis", m(lang, "t.what.basis")))
        }
    }

    // ── 7. 检索记忆 ──
    private suspend fun searchMemory(o: JSONObject, lang: Lang): ToolOutcome {
        val query = required(o, "query", lang)
        val tags = ToolText.strings(o, "tags").orEmpty()
        val layer = MemoryLayer.fromArg(ToolText.str(o, "layer"))
        val limit = (ToolText.int(o, "limit", lang) ?: (config?.memoryTopK() ?: 5)).coerceIn(1, 20)
        val hits = context.searchMemory(query, limit, tags, layer)
        val content = if (hits.isEmpty()) {
            m(lang, "t.mem.none")
        } else {
            buildString {
                append(m(lang, "t.mem.head", hits.size))
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                hits.forEach { h ->
                    append("\n").append(
                        m(
                            lang, "t.mem.item", h.id, h.tags.joinToString(","),
                            fmt.format(Date(h.createdAt)), h.summary,
                        ),
                    )
                }
            }
        }
        return ToolOutcome(content, summary = m(lang, "t.s.memory", hits.size))
    }

    // ── 8. 读取工具全文 ──
    private suspend fun readToolOutput(o: JSONObject, lang: Lang): ToolOutcome {
        val id = requiredId(o, "id", lang)
        val offset = (ToolText.int(o, "offset", lang) ?: 0).coerceAtLeast(0)
        val limit = (ToolText.int(o, "limit", lang) ?: 2_000).coerceIn(1, 5_000)
        val page = context.readToolOutput(id, offset, limit)
            ?: throw IllegalArgumentException(m(lang, "t.out.none", id))
        val end = page.offset + page.text.length
        val content = buildString {
            append(m(lang, "t.out.page", id, page.offset, end, page.totalChars))
            append("\n").append(page.text)
            if (page.hasMore) append("\n").append(m(lang, "t.out.more", end))
        }
        return ToolOutcome(content, summary = m(lang, "t.s.output", id))
    }

    private fun fmt(ms: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))

    companion object {
        private val lotteryProp = mapOf(
            "type" to "string",
            "enum" to listOf("xinao", "aomen", "sanfen"),
            "description" to "彩种：xinao / aomen / sanfen",
        )
        private fun idProp(d: String) = mapOf("type" to "integer", "description" to d)
        private fun textProp(d: String) = mapOf("type" to "string", "description" to d)

        val SPECS: List<Spec> = listOf(
            Spec(
                name = "draws",
                title = "查询开奖",
                description = "查询历史开奖记录与目标期号。",
                properties = mapOf(
                    "lottery" to lotteryProp,
                    "count" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 300, "description" to "近期条数，默认 30"),
                    "from" to textProp("起始期号（与 to 配合）"),
                    "to" to textProp("结束期号"),
                ),
                required = listOf("lottery"),
            ),
            Spec(
                name = "past_predictions",
                title = "往期预测",
                description = "查询往期预测号码、推演依据逻辑与结算状态。",
                properties = mapOf(
                    "lottery" to lotteryProp,
                    "strategy_id" to idProp("策略 ID"),
                    "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 50, "description" to "条数，默认 10"),
                ),
                required = emptyList(),
            ),
            Spec(
                name = "reviews",
                title = "往期复盘",
                description = "查询或写入已开奖预测单的复盘与文字提醒。",
                properties = mapOf(
                    "action" to mapOf("type" to "string", "enum" to listOf("list", "write"), "description" to "动作：list / write"),
                    "lottery" to lotteryProp,
                    "strategy_id" to idProp("list：策略 ID"),
                    "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 30, "description" to "list：条数，默认 10"),
                    "prediction_id" to idProp("write：预测单 ID"),
                    "root_cause" to textProp("write：复盘根因"),
                    "detail" to textProp("write：详细分析"),
                    "conclusion" to textProp("write：改进结论"),
                    "reminders" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "write：新增文字经验提醒"),
                    "delete_reminder_ids" to mapOf("type" to "array", "items" to mapOf("type" to "integer"), "description" to "write：停用的提醒 ID 列表"),
                ),
                required = listOf("action"),
            ),
            Spec(
                name = "lottery_stats",
                title = "数据统计",
                description = "查询六合彩历史统计数据。",
                properties = mapOf(
                    "lottery" to lotteryProp,
                    "action" to mapOf(
                        "type" to "string",
                        "enum" to listOf("catalog", "stats", "trend", "relation", "combos"),
                        "description" to "动作：catalog / stats / trend / relation / combos",
                    ),
                    "subjects" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "统计对象列表"),
                    "pos" to textProp("位置：特码 / 平1–平6 / 平码 / 7码"),
                    "pos_b" to textProp("第二个位置"),
                    "windows" to mapOf("type" to "array", "items" to mapOf("type" to "integer", "minimum" to 0), "description" to "stats：窗口期数数组，0 为全历史"),
                    "count" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 100, "description" to "trend：期数"),
                    "type" to textProp("trend：zodiac；relation：follow / cooccur / repeat / switch"),
                    "a" to textProp("relation：对象 A"),
                    "b" to textProp("relation：对象 B"),
                    "k" to mapOf("type" to "integer", "minimum" to 1, "description" to "relation：间隔期数"),
                    "window" to mapOf("type" to "integer", "minimum" to 0, "description" to "relation / combos：窗口期数"),
                    "conditions" to mapOf("type" to "array", "items" to emptyMap<String, Any>(), "description" to "combos(condition)：条件组"),
                    "combo_mode" to mapOf(
                        "type" to "string",
                        "enum" to listOf("condition", "cooccur", "lianma", "lianxiao"),
                        "description" to "combos 模式：condition / cooccur / lianma / lianxiao",
                    ),
                    "objects" to mapOf("type" to "array", "items" to emptyMap<String, Any>(), "description" to "combos(cooccur/lianma/lianxiao)：对象数组或二维对象组"),
                ),
                required = listOf("lottery", "action"),
            ),
            Spec(
                name = "strategy",
                title = "策略方案",
                description = "管理策略方案的挑法打法与改版记录。",
                properties = mapOf(
                    "action" to mapOf("type" to "string", "enum" to listOf("list", "view", "create", "revise"), "description" to "动作：list / view / create / revise"),
                    "lottery" to lotteryProp,
                    "strategy_id" to idProp("view / revise：策略 ID"),
                    "version" to mapOf("type" to "integer", "minimum" to 1, "description" to "view：版本号"),
                    "name" to textProp("create：策略名称"),
                    "summary" to textProp("策略简介"),
                    "method" to textProp("create / revise：挑法打法正文"),
                    "reason" to textProp("revise：修改原因"),
                    "from_review_id" to idProp("revise：来源复盘 ID"),
                ),
                required = listOf("action"),
            ),
            Spec(
                name = "record_prediction",
                title = "记录预测",
                description = "在用户确认后保存本期预测单。",
                properties = mapOf(
                    "lottery" to lotteryProp,
                    "strategy_id" to idProp("策略 ID"),
                    "version" to mapOf("type" to "integer", "minimum" to 1, "description" to "策略版本号"),
                    "special" to mapOf("type" to "array", "items" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 49), "description" to "特码选号，最多 10 个"),
                    "lian_ma" to mapOf("type" to "array", "items" to mapOf("type" to "array", "items" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 49)), "description" to "连码，最多 6 组，每组 2–3 码"),
                    "lian_xiao" to mapOf("type" to "array", "items" to mapOf("type" to "array", "items" to mapOf("type" to "string")), "description" to "连肖，最多 6 组，每组 2–5 肖"),
                    "basis" to textProp("推演依据和逻辑"),
                ),
                required = listOf("lottery", "strategy_id", "version", "basis"),
            ),
            Spec(
                name = "search_memory",
                title = "检索记忆",
                description = "检索跨会话分层记忆。",
                properties = mapOf(
                    "query" to textProp("检索关键词"),
                    "tags" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "标签过滤"),
                    "layer" to mapOf("type" to "string", "enum" to listOf("working", "episodic", "semantic"), "description" to "记忆层级：working / episodic / semantic"),
                    "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 20, "description" to "条数，默认 5"),
                ),
                required = listOf("query"),
            ),
            Spec(
                name = "read_tool_output",
                title = "读取工具全文",
                description = "按 outputId 分页读取被压缩的历史工具输出。",
                properties = mapOf(
                    "id" to idProp("输出 ID"),
                    "offset" to mapOf("type" to "integer", "minimum" to 0, "description" to "起始字符位置，默认 0"),
                    "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 5000, "description" to "返回字符数，默认 2000"),
                ),
                required = listOf("id"),
            ),
        )
    }
}

private val ACTIONS = setOf("catalog", "stats", "trend", "relation", "combos", "follow", "cooccur", "repeat", "switch", "list", "view", "create", "revise", "write")
private val LONG_TEXT = setOf("method", "summary", "reason", "root_cause", "detail", "conclusion")

/** 给工具卡片显示用：把参数 JSON 变成一行，按界面语言。 */
fun toolArgsLine(input: JsonNode?, lang: Lang = Lang.ui()): String {
    input ?: return ""
    val parts = ArrayList<String>()
    input.properties().forEach { (k, v) ->
        val value = when {
            k == "lottery" -> Lottery.of(v.asText())?.let { Msg.t(lang, "ui.lottery.${it.code}") } ?: v.asText()
            k == "action" || k == "type" -> if (v.asText() in ACTIONS) Msg.t(lang, "ui.act.${v.asText()}") else v.asText()
            k == "basis" -> if (v.isTextual) Msg.t(lang, "ui.args.chars", v.asText().length) else Msg.t(lang, "ui.args.basis")
            k == "special" -> Msg.t(lang, "ui.args.special", v.size())
            k == "lian_ma" -> Msg.t(lang, "ui.args.lian_ma", v.size())
            k == "lian_xiao" -> Msg.t(lang, "ui.args.lian_xiao", v.size())
            k == "reminders" -> Msg.t(lang, "ui.args.reminders", v.size())
            k == "delete_reminder_ids" -> Msg.t(lang, "ui.args.delete_reminders", v.size())
            k in LONG_TEXT -> Msg.t(lang, "ui.args.chars", v.asText().length)
            k.endsWith("_id") -> "#${v.asText()}"
            v.isArray -> v.joinToString(" ") { it.asText() }
            v.isObject -> ""
            else -> v.asText()
        }
        if (value.isNotBlank()) parts += value
    }
    return parts.joinToString(" · ")
}
