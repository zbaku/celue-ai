package com.celue.ai.quant

import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import java.io.File
import java.time.LocalDate

/** 单测用的数据工具：读真实开奖 CSV、造合成开奖。 */
object TestData {
    val rules: NumberRules by lazy {
        NumberRules(File("src/main/assets/number_rules.json").readText(), File("src/main/assets/wuxing.json").readText())
    }

    /** 读 test/resources/draws/<name>.csv（接口原样）。 */
    fun csv(name: String, lottery: Lottery): List<Draw> {
        val text = TestData::class.java.getResource("/draws/$name.csv")!!.readText()
        return text.lines().drop(1).filter { it.isNotBlank() }.map { line ->
            val f = parseCsvLine(line)
            val numbers = f[2].split(",").filter { it.isNotBlank() }.map { it.trim().toInt() }
            val zodiacs = NumberRules.simplify(f[3]).split(",").map { it.trim() }
            Draw(lottery, f[0], f[1], numbers, zodiacs, emptyList())
        }
    }

    fun xinao(): DrawSeries = DrawSeries.build(Lottery.XINAO, csv("xinao", Lottery.XINAO))
    fun aomen(): DrawSeries = DrawSeries.build(Lottery.AOMEN, csv("aomen", Lottery.AOMEN))

    /** 合成一期日开奖：生肖按开奖日期的农历年推算。 */
    fun draw(issue: String, date: String, vararg numbers: Int, lottery: Lottery = Lottery.XINAO): Draw {
        val ly = NumberRules.lunarYear(LocalDate.parse(date))
        return Draw(lottery, issue, "$date 21:32:32", numbers.toList(), numbers.map { NumberRules.zodiacOf(it, ly) }, emptyList())
    }

    /**
     * 合成一串连续日开奖：特码依次取 specials，平码填不与特码重复的号。
     * 期号从 startIssue 起逐期 +1，日期从 startDate 起逐日 +1。
     */
    fun specials(vararg specials: Int, startIssue: String = "2026001", startDate: String = "2026-03-01"): DrawSeries {
        var issue = Issue(startIssue, Lottery.XINAO)
        var date = LocalDate.parse(startDate)
        val draws = specials.map { sp ->
            val normals = (40..49).filter { it != sp }.take(6)
            val d = draw(issue.text, date.toString(), *(normals + sp).toIntArray())
            issue = issue.next(); date = date.plusDays(1)
            d
        }
        return DrawSeries.build(Lottery.XINAO, draws)
    }

    private fun parseCsvLine(line: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out.add(sb.toString()); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}
