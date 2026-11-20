package com.celue.ai.quant

import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import com.celue.ai.lottery.NumberRules

private val COND_TRAD = mapOf(
    '單' to '单', '雙' to '双', '頭' to '头', '獸' to '兽', '數' to '数', '紅' to '红', '綠' to '绿',
    '藍' to '蓝', '豬' to '猪', '馬' to '马', '雞' to '鸡', '龍' to '龙', '衝' to '冲', '沖' to '冲',
)

internal fun simplifyCondChars(text: String): String =
    text.trim().map { COND_TRAD[it] ?: it }.joinToString("")

internal fun parseCondToken(text: String): Pair<String, Boolean> {
    val t = simplifyCondChars(text)
    return if (t.startsWith("非")) t.drop(1).trim() to true else t to false
}

/** 纯统计组合条件里的一个分类或号码；negate = true 表示「非」（在 1–49 里取补集）。 */
data class PureCondRef(val name: String, val negate: Boolean = false) {
    val text: String get() = if (negate) "非$name" else name

    companion object {
        fun parse(text: String): PureCondRef {
            val (name, negate) = parseCondToken(text)
            return PureCondRef(name, negate)
        }
    }
}

/** 纯统计组合条件求值结果：最终交集号码 + 每步（条件组标签, 剩余号码数）。 */
data class PureCondResult(val numbers: Set<Int>, val steps: List<Pair<String, Int>>)

/** 组合分类目录：number_rules.json 的 52 类（13 组：合单双/合大小独立分组）加生肖、五行。 */
class Catalog(private val rules: NumberRules) {
    val groups: List<Pair<String, List<String>>> = listOf(
        "单双" to listOf("单", "双"),
        "大小" to listOf("大", "小"),
        "尾数" to (0..9).map { "${it}尾" },
        "头数" to (0..4).map { "${it}头" },
        "波色" to listOf("红波", "蓝波", "绿波"),
        "合单双" to listOf("合单", "合双"),
        "合大小" to listOf("合大", "合小"),
        "尾大小" to listOf("尾大", "尾小"),
        "大小单双" to listOf("大单", "小单", "大双", "小双"),
        "波色单双" to listOf("红单", "红双", "蓝单", "蓝双", "绿单", "绿双"),
        "家禽野兽" to listOf("家禽", "野兽"),
        "六合" to listOf("牛鼠合", "猪虎合", "狗兔合", "龙鸡合", "猴蛇合", "马羊合"),
        "六冲" to listOf("马鼠冲", "牛羊冲", "猴虎冲", "兔鸡冲", "龙狗冲", "猪蛇冲"),
        "生肖" to NumberRules.ZODIACS,
        "五行" to WUXING,
    )

    /** 固定 52 个分类（不含按年换号的生肖、五行）。 */
    val fixedCategoryNames: List<String> =
        groups.filter { it.first !in setOf("生肖", "五行") }.flatMap { it.second }

    private val known: Set<String> = groups.flatMap { it.second }.toSet()
    /** 工具会并行调用，缓存要并发安全。 */
    private val cache = java.util.concurrent.ConcurrentHashMap<Pair<String, Int>, Long>()

    fun isKnown(name: String): Boolean = name in known

    /** 解析单个 1–49 号码词（如 "02"、"2"）；用于 combos 等按号码集过滤场景。 */
    fun numberOf(name: String): Int? = name.trim().toIntOrNull()?.takeIf { it in 1..49 }

    /** combos 条件里允许写分类名或 1–49 号码。 */
    fun isComboTerm(name: String): Boolean = isKnown(name) || numberOf(name) != null

    /** 写错名字时的提示：和它有相同字的分组连同组里的正确名字；一个都不沾就列出全部分组。 */
    fun suggest(name: String, lang: Lang = Lang.ZH): String {
        val chars = name.toSet()
        val near = groups.filter { (g, names) -> (names + g).any { s -> s.any { it in chars } } }
        val list = (near.ifEmpty { groups }).joinToString(Msg.t(lang, "cat.groupSep")) { (g, names) -> Msg.t(lang, "cat.group", g, names.joinToString(Msg.t(lang, "list.sep"))) }
        return Msg.t(lang, if (near.isEmpty()) "cat.all" else "cat.near") + list
    }

    /** 某个农历年里这个分类的号码；生肖类按农历年换号，五行查表。未知名字返回 null。 */
    fun numbers(name: String, lunarYear: Int): Set<Int>? = mask(name, lunarYear)?.let(::toSet)

    /**
     * 历史开奖里的一个球是否属于这个分类：生肖类看接口给的生肖标签，五行按那一期的农历年，其余看号码。
     * 未知名字返回 false。
     */
    fun ballIn(name: String, number: Int, zodiacLabel: String, lunarYear: Int): Boolean {
        rules.categoryNumbers(name)?.let { return number in it }
        rules.categoryZodiacs(name)?.let { return zodiacLabel in it }
        if (name in NumberRules.ZODIACS) return zodiacLabel == name
        if (name in WUXING) return number in rules.wuxingNumbers(name, lunarYear)
        return false
    }

    /** 纯统计条件交集求值：组内「或」、组间「且」、「非」取补集；按目标农历年解析生肖与五行。 */
    fun applyPure(groups: List<List<PureCondRef>>, lunarYear: Int, lang: Lang = Lang.ZH): PureCondResult {
        var cur = ALL
        val steps = ArrayList<Pair<String, Int>>(groups.size)
        val orSep = if (lang == Lang.ZH) " 或 " else " OR "
        for (group in groups) {
            cur = cur and groupMask(group, lunarYear, { it.name }, { it.negate })
            val label = group.joinToString(orSep, "[", "]") { it.text }
            steps += label to java.lang.Long.bitCount(cur)
        }
        return PureCondResult(toSet(cur), steps)
    }

    private inline fun <T> groupMask(
        group: List<T>,
        lunarYear: Int,
        nameOf: (T) -> String,
        negateOf: (T) -> Boolean,
    ): Long {
        var union = 0L
        for (ref in group) {
            val name = nameOf(ref)
            val m = mask(name, lunarYear) ?: numberOf(name)?.let { 1L shl it } ?: 0L
            union = union or (if (negateOf(ref)) ALL and m.inv() else m)
        }
        return union
    }

    /** 号码集合用 Long 位集合：第 n 位代表号码 n。 */
    private fun mask(name: String, lunarYear: Int): Long? {
        if (name !in known) return null
        return cache.getOrPut(name to lunarYear) {
            val set: Set<Int> = rules.categoryNumbers(name)
                ?: rules.categoryZodiacs(name)?.let { zs -> (1..49).filter { NumberRules.zodiacOf(it, lunarYear) in zs }.toSet() }
                ?: if (name in NumberRules.ZODIACS) (1..49).filter { NumberRules.zodiacOf(it, lunarYear) == name }.toSet()
                else rules.wuxingNumbers(name, lunarYear)
            set.fold(0L) { acc, n -> acc or (1L shl n) }
        }
    }

    private fun toSet(mask: Long): Set<Int> = (1..49).filter { mask and (1L shl it) != 0L }.toSet()

    companion object {
        val WUXING = listOf("金", "木", "水", "火", "土")

        /** 指标前可加的分类组（每组把 1–49 不重不漏地分开，阶段 6.1）。合数拆成「合单双」与「合大小」两套独立分组，合数本身两套混在一起，不作单一前缀。 */
        val CLASS_GROUPS: Map<String, List<String>> = linkedMapOf(
            "生肖" to NumberRules.ZODIACS,
            "尾数" to (0..9).map { "${it}尾" },
            "头数" to (0..4).map { "${it}头" },
            "波色" to listOf("红波", "蓝波", "绿波"),
            "五行" to WUXING,
            "单双" to listOf("单", "双"),
            "大小" to listOf("大", "小"),
            "合单双" to listOf("合单", "合双"),
            "合大小" to listOf("合大", "合小"),
            "家禽野兽" to listOf("家禽", "野兽"),
            "六合" to listOf("牛鼠合", "猪虎合", "狗兔合", "龙鸡合", "猴蛇合", "马羊合"),
            "六冲" to listOf("马鼠冲", "牛羊冲", "猴虎冲", "兔鸡冲", "龙狗冲", "猪蛇冲"),
            "尾大小" to listOf("尾大", "尾小"),
            "大小单双" to listOf("大单", "小单", "大双", "小双"),
            "波色单双" to listOf("红单", "红双", "蓝单", "蓝双", "绿单", "绿双"),
        )
        private val ALL: Long = (1..49).fold(0L) { acc, n -> acc or (1L shl n) }
    }
}
