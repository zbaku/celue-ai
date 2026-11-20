package com.celue.ai.data

import org.json.JSONObject

/**
 * 历史 `combination` 表 JSON 只读兼容解码（供历史 `scheme=1` 预测单缺失 `specialPool` 时兜底读取）。
 */
data class LegacyCombinationPools(
    val cutoffIssue: String,
    val targetIssue: String,
    val special: List<Int>,
    val numbers: List<Int>,
    val zodiacs: List<String>,
)

object QuantCodec {

    fun decodePools(json: String): LegacyCombinationPools {
        val o = JSONObject(json)
        fun ints(key: String): List<Int> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).mapNotNull { i -> a.optInt(i, -1).takeIf { it in 1..49 } }
        }
        fun strings(key: String): List<String> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { it.isNotBlank() } }
        }
        return LegacyCombinationPools(
            cutoffIssue = o.optString("cutoffIssue", ""),
            targetIssue = o.optString("targetIssue", ""),
            special = ints("special"),
            numbers = ints("numbers"),
            zodiacs = strings("zodiacs"),
        )
    }

    fun decodeSpecialPool(json: String): List<Int> = decodePools(json).special
}
