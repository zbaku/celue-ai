package com.celue.ai.workflow

import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.DrawSeries
import com.celue.ai.quant.Issue

/**
 * 开奖数据异常防御探测器 (Draws Integrity Defense)：
 * 包含重复期号、跳期缺期、不完整开奖等；发生时禁止在异常开奖数据上继续推演。
 */
data class DrawsAnomaly(
    val hasDuplicates: Boolean = false,
    val hasGaps: Boolean = false,
    val hasIncomplete: Boolean = false,
    val duplicateIssues: List<String> = emptyList(),
    val gapDetails: List<String> = emptyList(),
    val incompleteDetails: List<String> = emptyList(),
    val warningText: String,
    val prohibitsInference: Boolean = true,
)

/**
 * 工作流异常探测器 (Workflow Anomaly Detector)。
 * 提供开奖数据完整性静态检测。
 */
object WorkflowAnomalyDetector {

    /**
     * 检查开奖原始列表的完整性与连续性（重复、跳期缺期、不完整）。
     */
    fun checkDrawsIntegrity(draws: List<Draw>, lottery: Lottery): DrawsAnomaly? {
        if (draws.isEmpty()) return null

        val duplicates = mutableListOf<String>()
        val gaps = mutableListOf<String>()
        val incomplete = mutableListOf<String>()

        // 1. 重复检测
        val issueGroups = draws.groupBy { it.expect.trim() }
        for ((issue, list) in issueGroups) {
            if (list.size > 1) {
                duplicates += issue
            }
        }

        // 2. 不完整检测
        for (d in draws) {
            val issueParsed = Issue.parse(d.expect, lottery)
            val timeParsed = NumberRules.parseTime(d.openTime)
            val nums = d.numbers
            if (issueParsed == null) {
                incomplete += "${d.expect}: 期号格式不合规"
            } else if (timeParsed == null) {
                incomplete += "${d.expect}: 开奖时间无法识别 (${d.openTime})"
            } else if (nums.size != 7 || nums.any { it !in 1..49 } || nums.toSet().size != 7) {
                incomplete += "${d.expect}: 号码不符合7个不重复1-49球号规范 (${nums.joinToString(",")})"
            }
        }

        // 3. 排序并检测跳期缺期 (基于有效期号)
        val validIssues = draws.mapNotNull { Issue.parse(it.expect, lottery) }.distinct().sorted()
        for (i in 1 until validIssues.size) {
            val prev = validIssues[i - 1]
            val cur = validIssues[i]
            if (!cur.isNextOf(prev)) {
                val firstMissing = prev.next().text
                gaps += "从 ${prev.text} 到 ${cur.text} 存在跳期缺期 (缺失起始期号: $firstMissing)"
            }
        }

        val hasDuplicates = duplicates.isNotEmpty()
        val hasGaps = gaps.isNotEmpty()
        val hasIncomplete = incomplete.isNotEmpty()

        if (!hasDuplicates && !hasGaps && !hasIncomplete) {
            return null
        }

        val warningMsg = buildString {
            append("【开奖数据异常警报】检测到开奖历史数据存在严重完整性问题：")
            if (hasDuplicates) {
                append("发现重复期号 ${duplicates.distinct().joinToString(", ")}; ")
            }
            if (hasGaps) {
                append("发现跳期缺期 ${gaps.joinToString("; ")}; ")
            }
            if (hasIncomplete) {
                append("发现不完整开奖记录 ${incomplete.joinToString("; ")}; ")
            }
            append("禁止在此类存在异常的历史数据上继续推演，请在补齐或修复开奖数据后再操作！")
        }

        return DrawsAnomaly(
            hasDuplicates = hasDuplicates,
            hasGaps = hasGaps,
            hasIncomplete = hasIncomplete,
            duplicateIssues = duplicates.distinct(),
            gapDetails = gaps,
            incompleteDetails = incomplete,
            warningText = warningMsg,
            prohibitsInference = true,
        )
    }

    /**
     * 检查 DrawSeries 完整性与连续性。
     */
    fun checkDrawsIntegrity(series: DrawSeries): DrawsAnomaly? {
        val problems = series.problems
        if (problems.isEmpty()) return null

        val duplicates = problems.filter { it.kind == "重复" || it.kind == "冲突" }.map { it.detail }
        val gaps = problems.filter { it.kind == "缺期" }.map { it.detail }
        val incomplete = problems.filter { it.kind == "不完整" || it.kind == "期号与日期不符" || it.kind == "生肖不符" }.map { it.detail }

        val hasDuplicates = duplicates.isNotEmpty()
        val hasGaps = gaps.isNotEmpty()
        val hasIncomplete = incomplete.isNotEmpty()

        if (!hasDuplicates && !hasGaps && !hasIncomplete) return null

        val warningMsg = buildString {
            append("【开奖数据异常警报】检测到开奖序列存在问题：")
            if (hasDuplicates) append("重复/冲突记录: ${duplicates.joinToString("; ")}; ")
            if (hasGaps) append("跳期缺期: ${gaps.joinToString("; ")}; ")
            if (hasIncomplete) append("不完整数据: ${incomplete.joinToString("; ")}; ")
            append("禁止在此类存在异常的历史数据上继续推演，请在补齐或修复开奖数据后再操作！")
        }

        return DrawsAnomaly(
            hasDuplicates = hasDuplicates,
            hasGaps = hasGaps,
            hasIncomplete = hasIncomplete,
            duplicateIssues = duplicates,
            gapDetails = gaps,
            incompleteDetails = incomplete,
            warningText = warningMsg,
            prohibitsInference = true,
        )
    }
}
