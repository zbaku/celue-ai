package com.celue.ai.ui.strategy

import org.json.JSONArray
import org.json.JSONObject

/** 一条选号/选肖明细。 */
data class PlayLine(
    val numbers: List<Int>,
    val zodiacs: List<String>,
    val hit: Boolean,
)

/** 一种玩法 + 层级：几注、中几注、本期净分、逐注明细。 */
data class PlayView(
    val play: String,
    val level: Int,
    val lineCount: Int,
    val hitCount: Int,
    val netMilli: Long,
    val lines: List<PlayLine>,
    val pass: Boolean? = null,
)

/** 观察字段：展示但不计分。 */
data class ObservationView(
    val specialZodiac: Boolean,
    val flatZodiacs: List<String>,
    val flatNumbers: List<Int>,
)

data class ResultView(
    val netMilli: Long,
    val plays: List<PlayView>,
    val observation: ObservationView?,
    val verdict: String? = null,
)

/** 解析 predictions.results_json / diagnosis_json 里的新口径；旧数据缺字段返回 null，界面退回旧展示。 */
object ResultParse {

    fun parse(json: String?): ResultView? {
        if (json.isNullOrBlank()) return null
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (!o.has("net") || !o.has("plays")) return null
        val playsJson = o.optJSONArray("plays") ?: return null
        val linesJson = o.optJSONArray("lines") ?: JSONArray()
        val lines = (0 until linesJson.length()).mapNotNull { linesJson.optJSONObject(it) }.map(::line)
        val plays = (0 until playsJson.length()).mapNotNull { playsJson.optJSONObject(it) }.map { p ->
            val play = p.optString("play")
            val level = p.optInt("level")
            val pass = if (p.has("pass")) p.optBoolean("pass") else null
            PlayView(
                play = play,
                level = level,
                lineCount = p.optInt("lines"),
                hitCount = p.optInt("hits"),
                netMilli = p.optLong("net"),
                lines = lines.filter { it.play == play && it.level == level }.map { it.line },
                pass = pass,
            )
        }
        val observation = o.optJSONObject("observation")?.let {
            ObservationView(
                specialZodiac = it.optBoolean("specialZodiac"),
                flatZodiacs = it.optJSONArray("flatZodiacs")?.let { a -> (0 until a.length()).map { i -> a.optString(i) } }.orEmpty(),
                flatNumbers = it.optJSONArray("flatNumbers")?.let { a -> (0 until a.length()).map { i -> a.optInt(i) } }.orEmpty(),
            )
        }
        val verdict = if (o.has("verdict")) o.optString("verdict").takeIf { it.isNotBlank() && it != "null" } else null
        return ResultView(
            netMilli = o.optLong("net"),
            plays = plays,
            observation = observation,
            verdict = verdict,
        )
    }

    private data class LocatedLine(val play: String, val level: Int, val line: PlayLine)

    private fun line(o: JSONObject): LocatedLine {
        fun ints(a: JSONArray?): List<Int> = a?.let { x -> (0 until x.length()).map { i -> x.optInt(i) } }.orEmpty()
        fun strings(a: JSONArray?): List<String> = a?.let { x -> (0 until x.length()).map { i -> x.optString(i) } }.orEmpty()
        return LocatedLine(
            play = o.optString("play"),
            level = o.optInt("level"),
            line = PlayLine(
                numbers = ints(o.optJSONArray("numbers")),
                zodiacs = strings(o.optJSONArray("zodiacs")),
                hit = o.optBoolean("hit"),
            ),
        )
    }
}
