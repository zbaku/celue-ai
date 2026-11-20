package com.celue.ai.ai.tools

import com.celue.ai.ai.tools.ToolText.pad2
import com.celue.ai.i18n.Labels
import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.DrawSeries
import com.celue.ai.workflow.WorkflowAnomalyDetector

/**
 * 纯净历史开奖查询排版：截止期及以前的历史开奖表、目标期号，以及仅在异常时显示的完整性提醒。
 */
object DrawsTool {
    private val ISSUE = Regex("\\d{7,11}")

    fun defaultWave(n: Int): String = when (n) {
        1, 2, 7, 8, 12, 13, 18, 19, 23, 24, 29, 30, 34, 35, 40, 45, 46 -> "红"
        3, 4, 9, 10, 14, 15, 20, 25, 26, 31, 36, 37, 41, 42, 47, 48 -> "蓝"
        else -> "绿"
    }

    private fun waveLabel(waveZh: String, lang: Lang): String = if (lang == Lang.ZH) {
        "${waveZh}波"
    } else {
        when (waveZh) {
            "红" -> "Red"
            "蓝" -> "Blue"
            else -> "Green"
        }
    }

    fun text(
        series: DrawSeries,
        cutoffIssue: String,
        count: Int?,
        from: String?,
        to: String?,
        lang: Lang = Lang.ZH,
        rules: NumberRules? = null,
    ): String = buildString {
        fun m(key: String, vararg a: Any?) = Msg.t(lang, key, *a)
        val upto = series.draws.filter { it.issue.text <= cutoffIssue }
        val picked = if (from != null || to != null) {
            upto.filter { (from == null || it.issue.text >= from) && (to == null || it.issue.text <= to) }
        } else {
            upto.takeLast((count ?: 30).coerceIn(1, 300))
        }

        if (picked.isEmpty()) {
            append(m("draws.none", cutoffIssue))
            return@buildString
        }

        val lotteryName = m("lottery.${series.lottery.code}")
        val titleText = if (lang == Lang.ZH) {
            "# 【$lotteryName】历史开奖记录（近 ${picked.size} 期）"
        } else {
            "# [$lotteryName] Historical Draws (Past ${picked.size} Draws)"
        }
        append(titleText).append("\n\n")

        val drawsAnomaly = WorkflowAnomalyDetector.checkDrawsIntegrity(series)
        if (drawsAnomaly != null) {
            val alertBanner = if (lang == Lang.ZH) {
                "> ⚠️ **【开奖数据异常警告】**\n> ${drawsAnomaly.warningText}"
            } else {
                "> ⚠️ **[Draws Data Anomaly Warning]**\n> ${drawsAnomaly.warningText}"
            }
            append(alertBanner).append("\n\n")
        }

        val headers = if (lang == Lang.ZH) {
            listOf("期号", "日期", "平1-6 + 特码", "7码生肖", "特码属性")
        } else {
            listOf("Issue", "Date", "Flat 1-6 + Special", "Zodiacs", "Special Attrs")
        }

        val rows = picked.reversed().map { d ->
            val numbersText = d.numbers.take(6).joinToString(" ") { pad2(it) } + " + " + pad2(d.special)
            val zodiacsText = d.zodiacs.take(6).joinToString(",") + " + " + (d.zodiacs.getOrNull(6) ?: "")
            val attrsText = if (rules != null) {
                val info = rules.info(d.special, d.date)
                if (lang == Lang.ZH) {
                    "${info.zodiac}/${waveLabel(info.wave, lang)}/${info.oddEven}${info.bigSmall}/${info.wuxing}"
                } else {
                    val oe = if (info.oddEven == "单") "Odd" else "Even"
                    val bs = if (info.bigSmall == "大") "Big" else "Small"
                    "${info.zodiac}/${waveLabel(info.wave, lang)}/$oe-$bs/${info.wuxing}"
                }
            } else {
                val z = d.zodiacs.getOrNull(6) ?: ""
                val w = defaultWave(d.special)
                val oe = if (d.special % 2 == 1) (if (lang == Lang.ZH) "单" else "Odd") else (if (lang == Lang.ZH) "双" else "Even")
                val bs = if (d.special >= 25) (if (lang == Lang.ZH) "大" else "Big") else (if (lang == Lang.ZH) "小" else "Small")
                "$z/${waveLabel(w, lang)}/$oe$bs"
            }
            listOf(
                d.issue.text,
                d.date.toString(),
                numbersText,
                zodiacsText,
                attrsText,
            )
        }

        append("| ").append(headers.joinToString(" | ")).append(" |\n")
        append("| ").append(headers.joinToString(" | ") { ":---" }).append(" |\n")
        for (row in rows) {
            append("| ").append(row.joinToString(" | ")).append(" |\n")
        }

        val lo = picked.first().issue.text
        val hi = picked.last().issue.text
        val problems = series.problems.filter { p -> ISSUE.find(p.detail)?.value?.let { it in lo..hi } == true }
        if (problems.isNotEmpty()) {
            append("\n").append(m("draws.problems")).append(problems.joinToString(m("cat.groupSep")) { p ->
                Labels.problemKind(p.kind, lang) + " " + if (lang == Lang.ZH) p.detail else ISSUE.findAll(p.detail).joinToString("–") { it.value }
            }).append("\n")
        }

        val target = series.draws.firstOrNull { it.issue.text == cutoffIssue }?.issue?.next()?.text
        if (target != null) {
            append("\n").append(m("draws.cutoffTarget", cutoffIssue, target))
        } else {
            append("\n").append(m("draws.cutoff", cutoffIssue))
        }
    }
}
