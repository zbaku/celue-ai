package com.celue.ai.workflow

import com.celue.ai.lottery.NumberRules
import org.json.JSONArray
import org.json.JSONObject

data class Picks(
    val special: List<Int> = emptyList(),
    val lianMa: List<List<Int>> = emptyList(),
    val lianXiao: List<List<String>> = emptyList(),
) {
    val isEmpty: Boolean get() = special.isEmpty() && lianMa.isEmpty() && lianXiao.isEmpty()

    fun canonical(): String = buildString {
        append("special:")
        append(special.sorted().joinToString(","))
        append("\nlianMa:")
        append(lianMa.map { it.sorted() }.sortedWith { a, b ->
            for (i in 0 until minOf(a.size, b.size)) {
                val c = a[i].compareTo(b[i])
                if (c != 0) return@sortedWith c
            }
            a.size.compareTo(b.size)
        }.joinToString(";") { it.joinToString(",") })
        append("\nlianXiao:")
        append(lianXiao.map { it.sorted() }.sortedWith { a, b ->
            for (i in 0 until minOf(a.size, b.size)) {
                val c = a[i].compareTo(b[i])
                if (c != 0) return@sortedWith c
            }
            a.size.compareTo(b.size)
        }.joinToString(";") { it.joinToString(",") })
    }
}

sealed interface PicksParse {
    data class Ok(val picks: Picks) : PicksParse
    data class Bad(val errors: List<String>) : PicksParse
}

object PicksParser {
    const val MAX_SPECIAL = 10
    const val MAX_LIAN_MA = 6
    const val MAX_LIAN_XIAO = 6

    fun parse(
        special: List<Int>,
        lianMa: List<List<Int>>,
        lianXiao: List<List<String>>,
    ): PicksParse {
        val errors = mutableListOf<String>()
        val cleanLianMa = lianMa.filter { it.isNotEmpty() }
        val cleanLianXiao = lianXiao.map { g -> g.map { it.trim() }.filter { it.isNotEmpty() } }.filter { it.isNotEmpty() }

        // 1. 全空检查
        if (special.isEmpty() && cleanLianMa.isEmpty() && cleanLianXiao.isEmpty()) {
            return PicksParse.Bad(listOf("预测单号码全空，至少需要投注一种玩法"))
        }

        // 2. 特码检查：1–49，无重复号码（不查 10 个上限，上限在 SaveGate 查）
        val invalidSpecial = special.filter { it !in 1..49 }
        if (invalidSpecial.isNotEmpty()) {
            errors += "特码包含不在 1–49 范围的号码：$invalidSpecial"
        }
        val duplicateSpecial = special.groupBy { it }.filter { it.value.size > 1 }.keys
        if (duplicateSpecial.isNotEmpty()) {
            errors += "特码包含重复号码：$duplicateSpecial"
        }

        // 3. 连码检查：每组 2–3 个号码，号码在 1–49，组内不重复，组间不重复
        val seenLianMaGroups = mutableSetOf<Set<Int>>()
        cleanLianMa.forEachIndexed { idx, group ->
            val gIdx = idx + 1
            if (group.size !in 2..3) {
                errors += "连码第 $gIdx 组号码个数必须在 2–3 个，实际为 ${group.size} 个：$group"
            }
            val invalidNums = group.filter { it !in 1..49 }
            if (invalidNums.isNotEmpty()) {
                errors += "连码第 $gIdx 组包含不在 1–49 范围的号码：$invalidNums"
            }
            val dupInGroup = group.groupBy { it }.filter { it.value.size > 1 }.keys
            if (dupInGroup.isNotEmpty()) {
                errors += "连码第 $gIdx 组组内有重复号码：$dupInGroup"
            }
            val groupSet = group.toSet()
            if (group.size in 2..3 && dupInGroup.isEmpty()) {
                if (groupSet in seenLianMaGroups) {
                    errors += "连码第 $gIdx 组与前面其他组重复：$group"
                } else {
                    seenLianMaGroups += groupSet
                }
            }
        }

        // 4. 连肖检查：每组 2–5 个生肖，繁体先转简体，必须是 ZODIACS，组内不重复，组间不重复
        val normalizedLianXiao = mutableListOf<List<String>>()
        val seenLianXiaoGroups = mutableSetOf<Set<String>>()
        cleanLianXiao.forEachIndexed { idx, group ->
            val gIdx = idx + 1
            val simplifiedGroup = group.map { NumberRules.simplify(it.trim()) }
            if (simplifiedGroup.size !in 2..5) {
                errors += "连肖第 $gIdx 组生肖个数必须在 2–5 个，实际为 ${simplifiedGroup.size} 个：$group"
            }
            val unknownZodiacs = simplifiedGroup.filter { it !in NumberRules.ZODIACS }
            if (unknownZodiacs.isNotEmpty()) {
                errors += "连肖第 $gIdx 组包含未知生肖：$unknownZodiacs，可用生肖：${NumberRules.ZODIACS}"
            }
            val dupInGroup = simplifiedGroup.groupBy { it }.filter { it.value.size > 1 }.keys
            if (dupInGroup.isNotEmpty()) {
                errors += "连肖第 $gIdx 组组内有重复生肖：$dupInGroup"
            }
            val groupSet = simplifiedGroup.toSet()
            if (simplifiedGroup.size in 2..5 && unknownZodiacs.isEmpty() && dupInGroup.isEmpty()) {
                if (groupSet in seenLianXiaoGroups) {
                    errors += "连肖第 $gIdx 组与前面其他组重复：$simplifiedGroup"
                } else {
                    seenLianXiaoGroups += groupSet
                }
            }
            normalizedLianXiao += simplifiedGroup
        }

        if (errors.isNotEmpty()) {
            return PicksParse.Bad(errors)
        }

        return PicksParse.Ok(
            Picks(
                special = special,
                lianMa = cleanLianMa,
                lianXiao = normalizedLianXiao,
            )
        )
    }

    fun toJson(p: Picks): String {
        val root = JSONObject()
        root.put("special", JSONArray(p.special))
        val lianMaArr = JSONArray()
        for (g in p.lianMa) {
            lianMaArr.put(JSONArray(g))
        }
        root.put("lianMa", lianMaArr)
        val lianXiaoArr = JSONArray()
        for (g in p.lianXiao) {
            lianXiaoArr.put(JSONArray(g))
        }
        root.put("lianXiao", lianXiaoArr)
        return root.toString()
    }

    fun fromJson(text: String): Picks {
        val root = JSONObject(text)
        val spArr = root.optJSONArray("special") ?: JSONArray()
        val special = (0 until spArr.length()).map { spArr.getInt(it) }

        val lmArr = root.optJSONArray("lianMa") ?: JSONArray()
        val lianMa = (0 until lmArr.length()).map { i ->
            val gArr = lmArr.getJSONArray(i)
            (0 until gArr.length()).map { gArr.getInt(it) }
        }

        val lxArr = root.optJSONArray("lianXiao") ?: JSONArray()
        val lianXiao = (0 until lxArr.length()).map { i ->
            val gArr = lxArr.getJSONArray(i)
            (0 until gArr.length()).map { gArr.getString(it) }
        }

        return Picks(special = special, lianMa = lianMa, lianXiao = lianXiao)
    }
}
