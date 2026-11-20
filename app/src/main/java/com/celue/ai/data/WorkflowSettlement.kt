package com.celue.ai.data

import com.celue.ai.lottery.Draw
import com.celue.ai.workflow.DrawOutcome
import com.celue.ai.workflow.Judge
import com.celue.ai.workflow.Judgement
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import com.celue.ai.workflow.PlayStatus
import org.json.JSONArray
import org.json.JSONObject

data class WorkflowSettled(
    val prediction: PredictionEntity,
    val plays: List<PredictionPlayEntity>,
)

object WorkflowSettlement {

    private fun passColumnFor(status: PlayStatus): Boolean? = when (status) {
        PlayStatus.HIT -> true
        PlayStatus.MISS -> false
        PlayStatus.NOT_PLAYED -> null
    }

    fun settle(p: PredictionEntity, draw: Draw, now: Long): WorkflowSettled? {
        if (p.scheme != 2) return null
        if (p.verdict != null) return null
        if (p.result != "pending" || p.status != "pending") return null
        if (p.lottery != draw.lottery.code || p.expect != draw.expect || !draw.complete) return null

        val picks = runCatching { PicksParser.fromJson(p.picksJson) }.getOrNull() ?: return null
        val judgement = Judge.judge(picks, draw)

        // 沿用现有数据库列存储命中摘要；历史 "reward"/"punishment" 仅作旧数据兼容展示
        val outcomeCode = judgement.outcome.code
        val resultStr = when (judgement.outcome) {
            DrawOutcome.ANY_HIT -> "win"
            DrawOutcome.NO_HIT -> "loss"
            DrawOutcome.NOT_PLAYED -> "not_played"
        }

        val updatedPrediction = p.copy(
            verdict = outcomeCode,
            specialPass = passColumnFor(judgement.special.status),
            lianMaPass = passColumnFor(judgement.lianMa.status),
            lianXiaoPass = passColumnFor(judgement.lianXiao.status),
            result = resultStr,
            status = outcomeCode,
            actual = draw.special,
            settledAt = now,
            resultsJson = resultsJson(picks, judgement),
        )

        val playEntities = mutableListOf<PredictionPlayEntity>()
        if (picks.special.isNotEmpty()) {
            playEntities += PredictionPlayEntity(
                predictionId = p.id,
                play = "special",
                level = 0,
                picksJson = JSONArray(picks.special).toString(),
                lineCount = judgement.special.lines,
                hitCount = judgement.special.hits,
                netScoreMilli = 0,
            )
        }
        for (item in judgement.lianMaByLevel) {
            val levelPicks = picks.lianMa.filter { it.size == item.level }
            playEntities += PredictionPlayEntity(
                predictionId = p.id,
                play = "lianMa",
                level = item.level,
                picksJson = JSONArray(levelPicks.map { JSONArray(it) }).toString(),
                lineCount = item.lines,
                hitCount = item.hits,
                netScoreMilli = 0,
            )
        }
        for (item in judgement.lianXiaoByLevel) {
            val levelPicks = picks.lianXiao.filter { it.size == item.level }
            playEntities += PredictionPlayEntity(
                predictionId = p.id,
                play = "lianXiao",
                level = item.level,
                picksJson = JSONArray(levelPicks.map { JSONArray(it) }).toString(),
                lineCount = item.lines,
                hitCount = item.hits,
                netScoreMilli = 0,
            )
        }

        return WorkflowSettled(
            prediction = updatedPrediction,
            plays = playEntities,
        )
    }

    fun resultsJson(picks: Picks, j: Judgement): String {
        val root = JSONObject()
        root.put("net", 0)
        root.put("verdict", j.outcome.code)
        root.put("outcome", j.outcome.code)

        val playsArray = JSONArray()
        playsArray.put(
            JSONObject()
                .put("play", "special")
                .put("level", 0)
                .put("lines", j.special.lines)
                .put("hits", j.special.hits)
                .put("participated", j.special.participated)
                .put("status", j.special.status.code)
                .apply {
                    if (j.special.participated) put("hit", j.special.hit)
                },
        )
        for (item in j.lianMaByLevel) {
            playsArray.put(
                JSONObject()
                    .put("play", "lianMa")
                    .put("level", item.level)
                    .put("lines", item.lines)
                    .put("hits", item.hits)
                    .put("participated", true)
                    .put("status", item.status.code)
                    .put("hit", item.hit),
            )
        }
        if (j.lianMaByLevel.isEmpty()) {
            playsArray.put(
                JSONObject()
                    .put("play", "lianMa")
                    .put("level", 0)
                    .put("lines", 0)
                    .put("hits", 0)
                    .put("participated", false)
                    .put("status", PlayStatus.NOT_PLAYED.code),
            )
        }
        for (item in j.lianXiaoByLevel) {
            playsArray.put(
                JSONObject()
                    .put("play", "lianXiao")
                    .put("level", item.level)
                    .put("lines", item.lines)
                    .put("hits", item.hits)
                    .put("participated", true)
                    .put("status", item.status.code)
                    .put("hit", item.hit),
            )
        }
        if (j.lianXiaoByLevel.isEmpty()) {
            playsArray.put(
                JSONObject()
                    .put("play", "lianXiao")
                    .put("level", 0)
                    .put("lines", 0)
                    .put("hits", 0)
                    .put("participated", false)
                    .put("status", PlayStatus.NOT_PLAYED.code),
            )
        }
        root.put("plays", playsArray)
        root.put("lines", JSONArray())
        return root.toString()
    }
}
