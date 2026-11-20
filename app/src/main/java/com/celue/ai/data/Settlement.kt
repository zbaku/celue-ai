package com.celue.ai.data

import com.celue.ai.lottery.Draw
import org.json.JSONArray
import org.json.JSONObject

/** 历史 `scheme=1` 兼容对奖结果：更新后的预测单 + `prediction_plays` 明细。 */
data class SettledPrediction(
    val prediction: PredictionEntity,
    val plays: List<PredictionPlayEntity>,
)

/** 历史 `scheme=1` 旧单兼容对奖：只按 `specialPool` 判定命中并回填开奖特码，不依赖任何旧规则/评分/诊断引擎。 */
object Settlement {

    fun settle(
        p: PredictionEntity,
        draw: Draw,
        now: Long,
        fallbackSpecialPool: List<Int> = emptyList(),
    ): PredictionEntity? = settleDetailed(p, draw, now, fallbackSpecialPool)?.prediction

    fun settleDetailed(
        p: PredictionEntity,
        draw: Draw,
        now: Long,
        fallbackSpecialPool: List<Int> = emptyList(),
    ): SettledPrediction? {
        if (p.result != "pending" || p.status != "pending") return null
        if (p.lottery != draw.lottery.code || p.expect != draw.expect || !draw.complete) return null
        val special = draw.special ?: return null

        val pool = p.specialPool.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .ifEmpty { fallbackSpecialPool }

        val hit = special in pool
        val status = if (hit) "hit" else "miss"
        val result = if (hit) "win" else "loss"

        val plays = if (pool.isNotEmpty()) {
            listOf(
                PredictionPlayEntity(
                    predictionId = p.id,
                    play = "special",
                    level = 0,
                    picksJson = JSONArray(pool.map { JSONArray(listOf(it)) }).toString(),
                    lineCount = pool.size,
                    hitCount = if (hit) 1 else 0,
                    netScoreMilli = 0,
                ),
            )
        } else {
            emptyList()
        }

        val updated = p.copy(
            status = status,
            result = result,
            actual = special,
            rank = null,
            diagnosisJson = null,
            resultsJson = resultsJson(pool, special),
            netScoreMilli = 0,
            settledAt = now,
        )
        return SettledPrediction(updated, plays)
    }

    private fun resultsJson(pool: List<Int>, actualSpecial: Int): String {
        val hitCount = if (actualSpecial in pool) 1 else 0
        val lines = JSONArray().apply {
            for (n in pool) {
                put(
                    JSONObject()
                        .put("play", "special")
                        .put("level", 0)
                        .put("numbers", JSONArray(listOf(n)))
                        .put("zodiacs", JSONArray())
                        .put("hit", n == actualSpecial)
                        .put("m", 0L)
                        .put("net", 0L),
                )
            }
        }
        val plays = JSONArray().apply {
            if (pool.isNotEmpty()) {
                put(
                    JSONObject()
                        .put("play", "special")
                        .put("level", 0)
                        .put("lines", pool.size)
                        .put("hits", hitCount)
                        .put("net", 0L),
                )
            }
        }
        return JSONObject()
            .put("net", 0L)
            .put("lines", lines)
            .put("plays", plays)
            .toString()
    }
}
