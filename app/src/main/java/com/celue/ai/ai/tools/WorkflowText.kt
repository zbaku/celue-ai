package com.celue.ai.ai.tools

import com.celue.ai.data.PredictionEntity
import com.celue.ai.data.StrategyRow
import com.celue.ai.data.StrategyVersionEntity
import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import com.celue.ai.lottery.Lottery
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import com.celue.ai.workflow.SaveRejection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WorkflowPastRow(
    val p: PredictionEntity,
    val strategyName: String?,
    val reviewed: Boolean,
    val playsSummary: String = "—",
)

object WorkflowText {

    private fun m(lang: Lang, key: String, vararg a: Any?) = Msg.t(lang, key, *a)

    private fun lotteryName(code: String, lang: Lang) =
        if (code == "all") m(lang, "t.st.all") else Lottery.of(code)?.let { Msg.t(lang, "lottery.short.${it.code}") } ?: code

    private fun fmt(ms: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))

    fun strategyList(
        rows: List<StrategyRow>,
        lang: Lang = Lang.ZH,
    ): String {
        if (rows.isEmpty()) return m(lang, "t.st.empty")
        val headers = listOf(
            m(lang, "t.st.h.id"),
            m(lang, "bt.h.name"),
            m(lang, "t.st.h.lottery"),
            m(lang, "t.st.h.version"),
            m(lang, "t.st.h.source"),
            m(lang, "t.st.h.state"),
            m(lang, "t.st.h.summary"),
        )
        val data = rows.map { r ->
            val stateKey = when {
                r.status == "locked" -> "t.st.locked"
                r.status == "candidate" -> "t.st.candidate"
                r.disabled || r.status == "disabled" -> "t.st.disabled"
                else -> "t.st.active"
            }
            listOf(
                "#${r.id}",
                r.name,
                lotteryName(r.lottery, lang),
                m(lang, "t.st.version", r.currentVersion),
                m(lang, if (r.source == "ai") "t.st.ai" else "t.st.user"),
                m(lang, stateKey),
                r.summary,
            )
        }
        return ToolText.table(headers, data)
    }

    fun strategyView(
        row: StrategyRow,
        versions: List<StrategyVersionEntity>,
        lang: Lang = Lang.ZH,
    ): String = buildString {
        append(
            m(
                lang, "t.st.viewHeadWorkflow",
                row.id, row.name, lotteryName(row.lottery, lang), row.currentVersion,
                m(lang, if (row.source == "ai") "t.st.ai" else "t.st.user"),
            ),
        ).append('\n')

        val versionHeaders = listOf(
            m(lang, "t.st.h.version"),
            m(lang, "t.st.h.state"),
            m(lang, "t.st.h.summary"),
            m(lang, "t.st.h.review"),
            m(lang, "t.st.h.reason"),
            m(lang, "t.st.h.author"),
            m(lang, "t.st.h.time"),
        )
        val versionRows = versions.map { v ->
            val vState = when (v.status) {
                "locked" -> m(lang, "t.st.locked")
                "candidate" -> m(lang, "t.st.candidate")
                "retired", "expired" -> if (lang == Lang.ZH) "历史" else v.status
                else -> m(lang, "t.st.active")
            }
            listOf(
                m(lang, "t.st.version", v.version),
                vState,
                v.summary,
                v.fromReviewId?.let { "#$it" } ?: "—",
                v.reason.ifBlank { "—" },
                v.author,
                fmt(v.createdAt),
            )
        }
        append(ToolText.table(versionHeaders, versionRows))
        append("\n\n").append(m(lang, "t.st.method")).append('\n').append(row.method)
    }

    fun strategyCreated(id: Long, version: Int, name: String, lang: Lang = Lang.ZH): String =
        m(lang, "t.st.createdWorkflow", id, version, name)

    fun strategyRevised(id: Long, version: Int, lang: Lang = Lang.ZH): String =
        m(lang, "t.st.revisedWorkflow", id, version)

    private fun formatBasis(p: PredictionEntity): String {
        val strat = p.basisStrategy.trim()
        val spec = p.basisSpecial.trim()
        val judge = p.basisJudgement.trim()
        val raw = if (strat.isEmpty() && spec.isEmpty()) {
            judge.ifEmpty { "—" }
        } else {
            listOf(strat, spec, judge).filter { it.isNotEmpty() }.joinToString("；").ifEmpty { "—" }
        }
        return raw.replace(Regex("\\s+"), " ").replace("|", "｜")
    }

    fun pastPredictions(rows: List<WorkflowPastRow>, lang: Lang = Lang.ZH): String = buildString {
        val isZh = lang == Lang.ZH
        val notPlayed = if (isZh) "未参与" else "Not played"
        val headers = listOf(
            m(lang, "draws.h.issue"),
            m(lang, "rr.h.pred"),
            m(lang, "rr.h.strategy"),
            if (isZh) "特码" else "Special",
            if (isZh) "连码" else "LianMa",
            if (isZh) "连肖" else "LianXiao",
            if (isZh) "各玩法结算" else "Plays",
            m(lang, "rr.h.result"),
            m(lang, "rr.h.actual"),
            m(lang, "rr.h.review"),
            if (isZh) "推演依据和逻辑" else "Deduction Basis",
        )
        val data = rows.map { r ->
            val p = r.p
            val picks = runCatching { PicksParser.fromJson(p.picksJson) }.getOrNull()
            val specialText = when {
                picks != null && picks.special.isNotEmpty() ->
                    picks.special.joinToString(" ") { ToolText.pad2(it) }
                p.specialPool.isNotBlank() ->
                    p.specialPool.split(",")
                        .filter { it.isNotBlank() }
                        .mapNotNull { it.trim().toIntOrNull() }
                        .joinToString(" ") { ToolText.pad2(it) }
                        .ifBlank { notPlayed }
                else -> notPlayed
            }
            val lianMaText = if (picks != null && picks.lianMa.isNotEmpty()) {
                picks.lianMa.joinToString("; ") { g -> g.joinToString("-") { ToolText.pad2(it) } }
            } else {
                notPlayed
            }
            val lianXiaoText = if (picks != null && picks.lianXiao.isNotEmpty()) {
                picks.lianXiao.joinToString("; ") { g -> g.joinToString("+") }
            } else {
                notPlayed
            }
            val resultCell = when (p.verdict) {
                "hit" -> if (isZh) "有命中" else "Hit"
                "miss" -> if (isZh) "未命中" else "Miss"
                "not_played" -> notPlayed
                "reward" -> if (isZh) "有命中(历史:奖)" else "Hit(Legacy:Reward)"
                "punishment" -> if (isZh) "未命中(历史:惩)" else "Miss(Legacy:Punish)"
                else -> when (p.result) {
                    "win", "hit" -> m(lang, "rr.win")
                    "loss", "miss" -> m(lang, "rr.loss")
                    "not_played" -> notPlayed
                    "superseded" -> m(lang, "rr.superseded")
                    else -> m(lang, "rr.pending")
                }
            }
            listOf(
                p.expect,
                "#${p.id}",
                p.strategyId?.let { m(lang, "rr.strategyCell", it, r.strategyName.orEmpty(), p.strategyVersion ?: "?").replace("  ", " ") } ?: m(lang, "bt.none"),
                specialText,
                lianMaText,
                lianXiaoText,
                r.playsSummary,
                resultCell,
                p.actual?.let { ToolText.pad2(it) } ?: "—",
                if (p.result == "pending" && p.verdict == null) "—" else m(lang, if (r.reviewed) "rr.reviewed" else "rr.unreviewed"),
                formatBasis(p),
            )
        }
        append(ToolText.table(headers, data))
        val todo = rows.filter { !it.reviewed && it.p.result != "superseded" && (it.p.result != "pending" || it.p.verdict != null) }.map { "#${it.p.id}" }
        if (todo.isNotEmpty()) append('\n').append(m(lang, "rr.todo", todo.joinToString(m(lang, "list.sep"))))
    }

    fun recordSaved(
        id: Long,
        lottery: String,
        expect: String,
        strategyId: Long,
        version: Int,
        name: String,
        picks: Picks,
        lang: Lang = Lang.ZH,
    ): String = buildString {
        append(m(lang, "t.rec.workflowSaved", id, lottery, expect)).append('\n')
        append(m(lang, "t.rec.workflowStrategy", strategyId, version, name)).append('\n')
        append(m(lang, "t.rec.workflowPicks", picks.special.size, ToolText.nums(picks.special), picks.lianMa.size, picks.lianXiao.size))
    }

    fun rejectionText(r: SaveRejection, lang: Lang = Lang.ZH): String = when (r) {
        is SaveRejection.NoPicks -> m(lang, "t.rec.rej.noPicks")
        is SaveRejection.TooMany -> m(lang, "t.rec.rej.tooMany", r.play, r.max, r.actual)
        is SaveRejection.IssueAlreadySaved -> m(lang, "t.rec.rej.issueAlreadySaved", r.predictionId)
        is SaveRejection.StrategyNotFound -> m(lang, "t.rec.rej.strategyNotFound", r.strategyId, r.version)
        is SaveRejection.WrongLottery -> m(lang, "t.rec.rej.wrongLottery", r.strategyLottery, r.lottery)
        is SaveRejection.IssueMismatch -> m(lang, "t.rec.rej.issueMismatch", r.turnTargetIssue, r.latestTargetIssue)
    }

    fun rejections(reasons: List<SaveRejection>, lang: Lang = Lang.ZH): String = buildString {
        append(m(lang, "t.rec.rejectedHead", reasons.size))
        for (r in reasons) {
            append("\n- ").append(rejectionText(r, lang))
        }
    }

    fun reviewSaved(
        reviewId: Long,
        predictionId: Long,
        lessonsAdded: Int,
        lessonsDeleted: Int,
        lang: Lang = Lang.ZH,
    ): String = m(lang, "t.rv.workflowSaved", reviewId, predictionId, lessonsAdded, lessonsDeleted)
}
