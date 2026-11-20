package com.celue.ai.workflow

import com.celue.ai.lottery.Draw

/**
 * 单个玩法结算参与与命中状态：
 * - HIT: 参与且至少命中 1 注/1 码
 * - MISS: 参与但 0 命中
 * - NOT_PLAYED: 未参与该玩法（不得记为失败）
 */
enum class PlayStatus(val code: String) {
    HIT("hit"),
    MISS("miss"),
    NOT_PLAYED("not_played"),
}

/**
 * 整期预测的开奖命中摘要（仅作历史事实记录，不再作为“奖/惩”或自动换策略门槛）。
 */
enum class DrawOutcome(val code: String) {
    ANY_HIT("hit"),
    NO_HIT("miss"),
    NOT_PLAYED("not_played"),
}

data class PlayResult(
    val play: String,
    val level: Int,
    val lines: Int,
    val hits: Int,
    val status: PlayStatus,
) {
    val participated: Boolean get() = status != PlayStatus.NOT_PLAYED
    val hit: Boolean get() = status == PlayStatus.HIT
}

data class PlayGroupResult(
    val lines: Int,
    val hits: Int,
    val status: PlayStatus,
) {
    val participated: Boolean get() = status != PlayStatus.NOT_PLAYED
    val hit: Boolean get() = status == PlayStatus.HIT
}

data class Judgement(
    val special: PlayResult,
    val lianMa: PlayGroupResult,
    val lianXiao: PlayGroupResult,
    val lianMaByLevel: List<PlayResult>,
    val lianXiaoByLevel: List<PlayResult>,
    val outcome: DrawOutcome,
) {
    val participatedPlayCount: Int
        get() = (if (special.participated) 1 else 0) +
            (if (lianMa.participated) 1 else 0) +
            (if (lianXiao.participated) 1 else 0)

    val hitPlayCount: Int
        get() = (if (special.hit) 1 else 0) +
            (if (lianMa.hit) 1 else 0) +
            (if (lianXiao.hit) 1 else 0)

    val totalLines: Int get() = special.lines + lianMa.lines + lianXiao.lines
    val totalHits: Int get() = special.hits + lianMa.hits + lianXiao.hits
}

object Judge {
    private fun statusOf(hits: Int, lines: Int): PlayStatus = when {
        lines <= 0 -> PlayStatus.NOT_PLAYED
        hits > 0 -> PlayStatus.HIT
        else -> PlayStatus.MISS
    }

    fun judge(picks: Picks, draw: Draw): Judgement {
        // 1. 特码结算：未提供特码注记为 NOT_PLAYED，不计为失败
        val specialLines = if (picks.special.isNotEmpty()) 1 else 0
        val specialHits = if (specialLines > 0 && draw.special != null && draw.special in picks.special) 1 else 0
        val specialStatus = statusOf(specialHits, specialLines)
        val specialResult = PlayResult(
            play = "特码",
            level = 1,
            lines = specialLines,
            hits = specialHits,
            status = specialStatus,
        )

        // 2. 连码结算：只认前 6 个平码（draw.normals，不含特码）；未提供记为 NOT_PLAYED
        val normalSet = draw.normals.toSet()
        val lianMaLines = picks.lianMa.size
        var lianMaHits = 0
        val lianMaByLevelMap = mutableMapOf<Int, Pair<Int, Int>>() // level -> (lines, hits)

        for (group in picks.lianMa) {
            val level = group.size
            val isHit = group.isNotEmpty() && group.all { it in normalSet }
            if (isHit) lianMaHits++
            val cur = lianMaByLevelMap[level] ?: (0 to 0)
            lianMaByLevelMap[level] = (cur.first + 1) to (cur.second + if (isHit) 1 else 0)
        }
        val lianMaGroupResult = PlayGroupResult(
            lines = lianMaLines,
            hits = lianMaHits,
            status = statusOf(lianMaHits, lianMaLines),
        )
        val lianMaByLevel = lianMaByLevelMap.entries.sortedBy { it.key }.map { (lvl, pair) ->
            val (lines, hits) = pair
            PlayResult(
                play = if (lvl == 2) "二中二" else if (lvl == 3) "三中三" else "${lvl}连码",
                level = lvl,
                lines = lines,
                hits = hits,
                status = statusOf(hits, lines),
            )
        }

        // 3. 连肖结算：认 7 个生肖（draw.zodiacs）；未提供记为 NOT_PLAYED
        val zodiacSet = draw.zodiacs.toSet()
        val lianXiaoLines = picks.lianXiao.size
        var lianXiaoHits = 0
        val lianXiaoByLevelMap = mutableMapOf<Int, Pair<Int, Int>>() // level -> (lines, hits)

        for (group in picks.lianXiao) {
            val level = group.size
            val isHit = group.isNotEmpty() && group.all { it in zodiacSet }
            if (isHit) lianXiaoHits++
            val cur = lianXiaoByLevelMap[level] ?: (0 to 0)
            lianXiaoByLevelMap[level] = (cur.first + 1) to (cur.second + if (isHit) 1 else 0)
        }
        val lianXiaoGroupResult = PlayGroupResult(
            lines = lianXiaoLines,
            hits = lianXiaoHits,
            status = statusOf(lianXiaoHits, lianXiaoLines),
        )
        val lianXiaoByLevel = lianXiaoByLevelMap.entries.sortedBy { it.key }.map { (lvl, pair) ->
            val (lines, hits) = pair
            PlayResult(
                play = "${lvl}连肖",
                level = lvl,
                lines = lines,
                hits = hits,
                status = statusOf(hits, lines),
            )
        }

        val participatedStatuses = listOf(specialStatus, lianMaGroupResult.status, lianXiaoGroupResult.status)
            .filter { it != PlayStatus.NOT_PLAYED }
        val outcome = when {
            participatedStatuses.isEmpty() -> DrawOutcome.NOT_PLAYED
            participatedStatuses.any { it == PlayStatus.HIT } -> DrawOutcome.ANY_HIT
            else -> DrawOutcome.NO_HIT
        }

        return Judgement(
            special = specialResult,
            lianMa = lianMaGroupResult,
            lianXiao = lianXiaoGroupResult,
            lianMaByLevel = lianMaByLevel,
            lianXiaoByLevel = lianXiaoByLevel,
            outcome = outcome,
        )
    }
}
