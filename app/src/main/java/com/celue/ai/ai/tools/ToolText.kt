package com.celue.ai.ai.tools

import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/** 工具结果排版和取参的小工具。结果给模型看，用紧凑的「|」分隔表格，不用大段 JSON。 */
object ToolText {
    fun table(header: List<String>, rows: List<List<String>>): String =
        (listOf(header) + rows).joinToString("\n") { it.joinToString(" | ") }

    /** 整数不带小数，其余保留 2 位；算不出来写「无数据」。 */
    fun num(d: Double?, lang: Lang = Lang.ZH): String = when {
        d == null -> Msg.t(lang, "tt.noData")
        d == Math.rint(d) && abs(d) < 1e15 -> d.toLong().toString()
        else -> String.format(Locale.US, "%.2f", d)
    }

    fun pad2(n: Int): String = n.toString().padStart(2, '0')

    fun nums(list: Collection<Int>): String = list.joinToString(" ") { pad2(it) }

    fun strings(o: JSONObject, key: String): List<String>? = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.get(it).toString().trim() } }

    fun ints(o: JSONObject, key: String, lang: Lang = Lang.ZH): List<Int>? = o.optJSONArray(key)?.let { a ->
        (0 until a.length()).map { i ->
            parseInt(a.get(i)) ?: throw IllegalArgumentException(Msg.t(lang, "tt.intsItem", key, i + 1, a.get(i)))
        }
    }

    /** 严格解析整数（允许整数数字或纯整数字符串，拒绝 12.5 等带小数数值）。 */
    fun parseInt(raw: Any?): Int? = when (raw) {
        null, JSONObject.NULL -> null
        is Int -> raw
        is Long -> if (raw in Int.MIN_VALUE..Int.MAX_VALUE) raw.toInt() else null
        is Number -> raw.toDouble().let { d ->
            if (d == Math.rint(d) && d in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) d.toInt() else null
        }
        else -> raw.toString().trim().toIntOrNull()
    }

    /**
     * 解析二维组合数组：兼容 `[[]]`/`[[], [...]]` 空内层占位数组以及一维单组简写（如 `["狗","马"]`），
     * 并在结构或元素非法时给出带标准示例的明确报错。
     */
    fun <T> groups(
        o: JSONObject,
        key: String,
        example: String,
        parseItem: (raw: Any, groupIndex: Int, itemIndex: Int) -> T?,
    ): List<List<T>> {
        if (!o.has(key) || o.isNull(key)) return emptyList()
        val arr = o.optJSONArray(key)
            ?: throw IllegalArgumentException("$key 必须是二维数组（如 $example），不投请省略或传 []")
        if (arr.length() == 0) return emptyList()

        val first = arr.get(0)
        if (first !is JSONArray) {
            val single = parseGroupItems(arr, key, example, groupIndex = 1, parseItem)
            return if (single.isEmpty()) emptyList() else listOf(single)
        }

        val result = ArrayList<List<T>>(arr.length())
        for (i in 0 until arr.length()) {
            val g = arr.optJSONArray(i)
                ?: throw IllegalArgumentException("$key 第 ${i + 1} 组必须是数组（如 $example）")
            val parsed = parseGroupItems(g, key, example, groupIndex = i + 1, parseItem)
            if (parsed.isNotEmpty()) result += parsed
        }
        return result
    }

    private fun <T> parseGroupItems(
        arr: JSONArray,
        key: String,
        example: String,
        groupIndex: Int,
        parseItem: (raw: Any, groupIndex: Int, itemIndex: Int) -> T?,
    ): List<T> {
        val items = ArrayList<T>(arr.length())
        for (j in 0 until arr.length()) {
            val raw = arr.get(j)
            if (raw == JSONObject.NULL) continue
            if (raw is JSONArray || raw is JSONObject) {
                throw IllegalArgumentException("$key 第 $groupIndex 组第 ${j + 1} 项嵌套格式错误，请使用二维数组（如 $example）")
            }
            parseItem(raw, groupIndex, j + 1)?.let { items += it }
        }
        return items
    }

    fun int(o: JSONObject, key: String, lang: Lang = Lang.ZH): Int? = if (!o.has(key) || o.isNull(key)) null else
        (o.get(key) as? Number)?.toInt() ?: o.get(key).toString().trim().toIntOrNull() ?: throw IllegalArgumentException(Msg.t(lang, "tt.int", key, o.get(key)))

    fun str(o: JSONObject, key: String): String? = if (!o.has(key) || o.isNull(key)) null else o.get(key).toString().trim().ifEmpty { null }

    fun array(o: JSONObject, key: String): JSONArray? = o.optJSONArray(key)
}
