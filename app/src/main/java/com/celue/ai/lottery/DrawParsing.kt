package com.celue.ai.lottery

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** 开奖数据解析、期号推算、对奖：纯函数，便于单测。 */
object DrawParsing {
    /** 接口外形：数组 / {data:[...]} / {result, data:[...]} / 三分彩历史 {data:{records:[...]}}。 */
    fun parseList(lottery: Lottery, body: String, rules: NumberRules): List<Draw> {
        val t = body.trim()
        val arr: JSONArray = when {
            t.startsWith("[") -> JSONArray(t)
            else -> JSONObject(t).let { o -> o.optJSONArray("data") ?: o.optJSONObject("data")?.optJSONArray("records") } ?: JSONArray()
        }
        return (0 until arr.length()).mapNotNull { i -> parseItem(lottery, arr.optJSONObject(i), rules) }
    }

    private fun parseItem(lottery: Lottery, o: JSONObject?, rules: NumberRules): Draw? {
        o ?: return null
        val expect = o.optString("expect").takeIf { it.isNotBlank() } ?: return null
        val codes = o.optString("openCode").split(",").map { it.trim() }
        val numbers = codes.takeWhile { it.isNotEmpty() }.mapNotNull { it.toIntOrNull() }.filter { it in 1..49 }
        val zodiacs = NumberRules.simplify(o.optString("zodiac")).split(",").map { it.trim() }.take(numbers.size)
        val waves = o.optString("wave").split(",").map {
            when (it.trim()) { "red" -> "红"; "blue" -> "蓝"; "green" -> "绿"; else -> "" }
        }.take(numbers.size)
        val zFixed = numbers.mapIndexed { idx, n ->
            zodiacs.getOrNull(idx)?.takeIf { it in NumberRules.ZODIACS }
                ?: NumberRules.zodiacOf(n, NumberRules.lunarYear(NumberRules.dateOf(o.optString("openTime"))))
        }
        val wFixed = numbers.mapIndexed { idx, n -> waves.getOrNull(idx)?.takeIf { it.isNotEmpty() } ?: rules.wave(n) }
        return Draw(lottery, expect, o.optString("openTime"), numbers, zFixed, wFixed)
    }

    fun nextExpect(l: Lottery, expect: String, openTime: String): String {
        return if (l.isDaily) {
            val year = expect.take(4)
            val seq = expect.drop(4).toIntOrNull() ?: 0
            val nextDate = NumberRules.dateOf(openTime).plusDays(1)
            if (nextDate.year.toString() != year) "${nextDate.year}001" else year + (seq + 1).toString().padStart(3, '0')
        } else {
            val date = expect.take(8)
            val seq = expect.drop(8).toIntOrNull() ?: 0
            val perDay = 24 * 60 / l.intervalMinutes
            if (seq >= perDay) {
                val d = LocalDate.parse("${date.take(4)}-${date.substring(4, 6)}-${date.substring(6, 8)}").plusDays(1)
                "%04d%02d%02d001".format(d.year, d.monthValue, d.dayOfMonth)
            } else date + (seq + 1).toString().padStart(3, '0')
        }
    }

    fun specialValue(kind: String, d: Draw, rules: NumberRules): String {
        val sp = d.special ?: return ""
        if (kind == "号码") return NumberRules.pad(sp)
        val dim = Dimension.of(kind) ?: return ""
        return rules.valueOf(dim, sp, NumberRules.dateOf(d.openTime), d.specialZodiac)
    }

    fun isHit(kind: String, picks: List<String>, d: Draw, rules: NumberRules): Boolean {
        val sp = d.special ?: return false
        return if (kind == "号码") picks.mapNotNull { it.trim().toIntOrNull() }.contains(sp)
        else specialValue(kind, d, rules) in picks.map { it.trim() }
    }
}
