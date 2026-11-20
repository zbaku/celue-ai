package com.celue.ai.lottery

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 号码的全部属性。 */
data class NumberInfo(
    val number: Int,
    val zodiac: String,
    val wave: String,
    val wuxing: String,
    val oddEven: String,
    val bigSmall: String,
    val sumOddEven: String,
    val head: String,
    val tail: String,
    val beast: String,
    val sumBigSmall: String = "",
)

/** 统计 / 对奖用的维度。 */
enum class Dimension(val label: String, val values: List<String>) {
    ZODIAC("生肖", NumberRules.ZODIACS),
    WAVE("波色", listOf("红", "蓝", "绿")),
    ODD_EVEN("单双", listOf("单", "双")),
    BIG_SMALL("大小", listOf("大", "小")),
    TAIL("尾数", (0..9).map { "${it}尾" }),
    HEAD("头数", (0..4).map { "${it}头" }),
    WUXING("五行", listOf("金", "木", "水", "火", "土")),
    BEAST("家禽野兽", listOf("家禽", "野兽")),
    SUM_ODD_EVEN("合数单双", listOf("合单", "合双")),
    SUM_BIG_SMALL("合数大小", listOf("合大", "合小"));

    companion object {
        fun of(s: String?): Dimension? = entries.firstOrNull { it.label == s || it.name.equals(s, true) }
    }
}

/**
 * 号码规则：生肖按农历年推算（1 号 = 当年生肖，往前倒推），
 * 波色 / 单双 / 大小 / 合数 / 头尾 / 家禽野兽 取自 number_rules.json，五行取自 wuxing.json。
 */
class NumberRules(rulesJson: String, wuxingJson: String) {

    private val categories: Map<String, Set<Int>>
    private val zodiacGroups: Map<String, Set<String>>
    private val wuxingTable: Map<Int, Map<Int, String>> // 年 -> (号码 -> 五行)

    init {
        val cats = JSONObject(rulesJson).getJSONObject("分类")
        val numbers = HashMap<String, Set<Int>>()
        val groups = HashMap<String, Set<String>>()
        for (key in cats.keys()) {
            val obj = cats.getJSONObject(key)
            obj.optJSONArray("号码")?.let { arr -> numbers[key] = (0 until arr.length()).map { arr.getInt(it) }.toSet() }
            obj.optJSONArray("生肖")?.let { arr -> groups[key] = (0 until arr.length()).map { arr.getString(it) }.toSet() }
        }
        categories = numbers
        zodiacGroups = groups

        val table = JSONObject(wuxingJson).getJSONObject("对照表")
        val wx = HashMap<Int, Map<Int, String>>()
        for (year in table.keys()) {
            val yObj = table.getJSONObject(year)
            val m = HashMap<Int, String>()
            for (element in yObj.keys()) {
                val arr = yObj.getJSONObject(element).getJSONArray("numbers")
                for (i in 0 until arr.length()) m[arr.getInt(i)] = element
            }
            wx[year.toInt()] = m
        }
        wuxingTable = wx
    }

    private fun inCat(cat: String, n: Int) = categories[cat]?.contains(n) == true

    /** number_rules.json 里全部 52 类的名字（号码类和生肖类）。 */
    fun categoryNames(): Set<String> = categories.keys + zodiacGroups.keys

    /** 号码类分类的号码；不是号码类返回 null。 */
    fun categoryNumbers(name: String): Set<Int>? = categories[name]

    /** 生肖类分类（家禽野兽、六合、六冲）的生肖；不是生肖类返回 null。 */
    fun categoryZodiacs(name: String): Set<String>? = zodiacGroups[name]

    /** 某个农历年里属于这个五行的号码。 */
    fun wuxingNumbers(element: String, lunarYear: Int): Set<Int> = (1..49).filter { wuxing(it, lunarYear) == element }.toSet()

    fun wave(n: Int): String = when {
        inCat("红波", n) -> "红"
        inCat("蓝波", n) -> "蓝"
        else -> "绿"
    }

    fun wuxing(n: Int, lunarYear: Int): String {
        var y = lunarYear
        while (y > 2025) y -= 30
        while (y < 1976) y += 30
        return wuxingTable[y]?.get(n) ?: "?"
    }

    fun beastOf(zodiac: String): String = if (zodiacGroups["家禽"]?.contains(zodiac) == true) "家禽" else "野兽"

    fun info(n: Int, at: LocalDate = LocalDate.now()): NumberInfo {
        val ly = lunarYear(at)
        val z = zodiacOf(n, ly)
        return NumberInfo(
            number = n,
            zodiac = z,
            wave = wave(n),
            wuxing = wuxing(n, ly),
            oddEven = if (inCat("单", n)) "单" else "双",
            bigSmall = if (inCat("大", n)) "大" else "小",
            sumOddEven = if (inCat("合单", n)) "合单" else "合双",
            head = "${n / 10}头",
            tail = "${n % 10}尾",
            beast = beastOf(z),
            sumBigSmall = if (inCat("合大", n)) "合大" else "合小",
        )
    }

    /** 某个号码在某维度上的取值。drawZodiac 不为空时以开奖接口给的生肖为准。 */
    fun valueOf(dim: Dimension, n: Int, at: LocalDate, drawZodiac: String? = null): String {
        val ly = lunarYear(at)
        val z = drawZodiac ?: zodiacOf(n, ly)
        return when (dim) {
            Dimension.ZODIAC -> z
            Dimension.WAVE -> wave(n)
            Dimension.ODD_EVEN -> if (inCat("单", n)) "单" else "双"
            Dimension.BIG_SMALL -> if (inCat("大", n)) "大" else "小"
            Dimension.TAIL -> "${n % 10}尾"
            Dimension.HEAD -> "${n / 10}头"
            Dimension.WUXING -> wuxing(n, ly)
            Dimension.BEAST -> beastOf(z)
            Dimension.SUM_ODD_EVEN -> if (inCat("合单", n)) "合单" else "合双"
            Dimension.SUM_BIG_SMALL -> if (inCat("合大", n)) "合大" else "合小"
        }
    }

    /** 当年某生肖对应的全部号码。 */
    fun numbersOfZodiac(zodiac: String, at: LocalDate = LocalDate.now()): List<Int> {
        val ly = lunarYear(at)
        return (1..49).filter { zodiacOf(it, ly) == zodiac }
    }

    companion object {
        val ZODIACS = listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马", "羊", "猴", "鸡", "狗", "猪")

        private val TRAD = mapOf('馬' to '马', '龍' to '龙', '豬' to '猪', '雞' to '鸡')

        fun simplify(s: String): String = buildString { s.forEach { append(TRAD[it] ?: it) } }

        /** 农历新年（正月初一）日期。 */
        private val LUNAR_NEW_YEAR: Map<Int, LocalDate> = mapOf(
            2018 to "2018-02-16", 2019 to "2019-02-05", 2020 to "2020-01-25", 2021 to "2021-02-12",
            2022 to "2022-02-01", 2023 to "2023-01-22", 2024 to "2024-02-10", 2025 to "2025-01-29",
            2026 to "2026-02-17", 2027 to "2027-02-06", 2028 to "2028-01-26", 2029 to "2029-02-13",
            2030 to "2030-02-03", 2031 to "2031-01-23", 2032 to "2032-02-11", 2033 to "2033-01-31",
            2034 to "2034-02-19", 2035 to "2035-02-08", 2036 to "2036-01-28", 2037 to "2037-02-15",
            2038 to "2038-02-04", 2039 to "2039-01-24", 2040 to "2040-02-12",
        ).mapValues { LocalDate.parse(it.value) }

        fun lunarYear(d: LocalDate): Int {
            val cny = LUNAR_NEW_YEAR[d.year] ?: LocalDate.of(d.year, 2, 5)
            return if (d.isBefore(cny)) d.year - 1 else d.year
        }

        fun yearZodiac(lunarYear: Int): String = ZODIACS[Math.floorMod(lunarYear - 4, 12)]

        fun zodiacOf(n: Int, lunarYear: Int): String {
            val yi = Math.floorMod(lunarYear - 4, 12)
            return ZODIACS[Math.floorMod(yi - (n - 1), 12)]
        }

        private val TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        fun parseTime(s: String): LocalDateTime? = runCatching { LocalDateTime.parse(s.trim(), TIME_FMT) }.getOrNull()

        fun dateOf(openTime: String): LocalDate = parseTime(openTime)?.toLocalDate() ?: LocalDate.now()

        fun pad(n: Int) = n.toString().padStart(2, '0')
    }
}
