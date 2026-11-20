package com.celue.ai.ai.tools

import com.celue.ai.ai.tools.ToolText.num
import com.celue.ai.ai.tools.ToolText.nums
import com.celue.ai.ai.tools.ToolText.pad2
import com.celue.ai.ai.tools.ToolText.table
import com.celue.ai.i18n.Labels
import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import com.celue.ai.lottery.NumberRules
import com.celue.ai.quant.Catalog
import com.celue.ai.quant.Cut
import com.celue.ai.quant.Metric
import com.celue.ai.quant.Pos
import com.celue.ai.quant.PureCondRef
import com.celue.ai.quant.PureCooccurStats
import com.celue.ai.quant.QuantCombos
import com.celue.ai.quant.Stats
import com.celue.ai.quant.Subject
import com.celue.ai.quant.simplifyCondChars
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 纯数据统计工具（对应 `lottery_stats`）：只做纯统计计算和排版，不含打分、排行榜、理论基准、
 * 抬升度（Lift）、置信度评价、宏观测算面板（panel/overview）或机械出号（evaluate）。
 */
class StatsQueryTool(
    val catalog: Catalog,
    val stats: Stats,
    private val combos: QuantCombos = QuantCombos(catalog),
) {
    /** 统一调度入口：仅允许 catalog、stats、trend、relation、combos 五个动作。 */
    fun execute(cut: Cut, input: JSONObject, lang: Lang = Lang.ZH): String =
        when (val action = ToolText.str(input, "action")) {
            "catalog" -> catalog(cut.targetLunarYear, lang)
            "stats" -> stats(cut, input, lang)
            "trend" -> trend(cut, input, lang)
            "relation" -> relation(cut, input, lang)
            "combos" -> combos(cut, input, lang)
            else -> throw IllegalArgumentException(
                if (lang == Lang.ZH) {
                    "action 仅支持 catalog、stats、trend、relation、combos，收到：「${action ?: ""}」"
                } else {
                    "action must be one of catalog, stats, trend, relation, combos; got \"${action ?: ""}\""
                },
            )
        }

    /** 属性目录对照表：15 组分类名称、波色号段、以及按目标期农历年动态解析的生肖与五行号码。 */
    fun catalog(targetLunarYear: Int, lang: Lang = Lang.ZH): String = buildString {
        val sep = Msg.t(lang, "list.sep")
        val groupSep = Msg.t(lang, "cat.groupSep")
        append(Msg.t(lang, "q.catalog.head")).append('\n')
        catalog.groups.forEach { (g, names) ->
            append(Msg.t(lang, "q.catalog.group", g, names.joinToString(sep))).append('\n')
        }
        append('\n')
        append(
            listOf("红波", "蓝波", "绿波").joinToString(groupSep) { w ->
                "$w ${nums(catalog.numbers(w, targetLunarYear)!!.sorted())}"
            },
        ).append('\n')
        append(Msg.t(lang, "q.catalog.year", targetLunarYear, NumberRules.yearZodiac(targetLunarYear))).append('\n')
        append(
            NumberRules.ZODIACS.joinToString(groupSep) { z ->
                "$z ${nums(catalog.numbers(z, targetLunarYear)!!.sorted())}"
            },
        ).append('\n')
        append(
            Catalog.WUXING.joinToString(groupSep) { w ->
                "$w ${nums(catalog.numbers(w, targetLunarYear)!!.sorted())}"
            },
        )
    }

    /** 单维纯统计表：严格保留自然输入顺序，列明出现期数、出现次数、最大遗漏、平均遗漏、当前遗漏与连开。 */
    fun stats(cut: Cut, input: JSONObject, lang: Lang = Lang.ZH): String {
        val rawSubjects = extractStringList(input, "subjects")
            ?: extractStringList(input, "subject")
            ?: throw IllegalArgumentException(Msg.t(lang, "q.subjectsMissing"))
        val subjects = rawSubjects.flatMap { raw ->
            val t = raw.trim()
            val p = Pos.of(t)
            if (p != null && t in setOf("平码", "特码", "7码")) {
                val latest = cut.series.draws[cut.end - 1]
                p.idx.map { Subject.Num(latest.numbers[it]) }
            } else {
                resolveSubjectGroup(raw, lang)
            }
        }.distinct()
        if (subjects.isEmpty()) throw IllegalArgumentException(Msg.t(lang, "q.subjectsEmpty"))

        val pos = posOf(input, lang, "pos") ?: Pos.SPECIAL
        val windows = extractWindows(input, lang).distinct()
        if (windows.isEmpty() || windows.any { it < 0 }) {
            throw IllegalArgumentException(Msg.t(lang, "q.windowsBad"))
        }

        val rows = stats.tableNatural(cut, subjects, pos, windows)
        val isZh = lang == Lang.ZH
        val metricGroupSuffix = if (isZh) " 期数/次数/最大遗漏/平均遗漏" else " Period/Count/MaxMiss/AvgMiss"
        val header = listOf(Msg.t(lang, "q.h.subject")) + windows.map { w ->
            val spanW = stats.span(cut, w)
            windowLabel(w, spanW, lang) + metricGroupSuffix
        } + listOf(Msg.t(lang, "q.h.miss"), if (isZh) "连开" else "Streak")

        val metrics = listOf(Metric.PERIODS, Metric.COUNT, Metric.MAX_MISS, Metric.AVG_MISS)
        val body = rows.map { r ->
            listOf(r.subject.label) + windows.map { w ->
                metrics.joinToString("/") { m -> num(r.values[m to w], lang) }
            } + listOf(
                num(r.values[Metric.MISS to null], lang),
                num(r.values[Metric.STREAK to null], lang),
            )
        }
        val title = if (isZh) {
            "截止 ${cut.cutoff.issue.text}，位置：${pos.label}（历史共 ${cut.end} 期，按输入顺序展示）："
        } else {
            "Cutoff ${cut.cutoff.issue.text}, position: ${pos.label} (${cut.end} draws, input order):"
        }
        return title + "\n" + table(header, body)
    }

    /** 历史走势：按新→旧展示最近 count 期的号码、生肖与各属性，或 type="zodiac" 的 7 码生肖走势。 */
    fun trend(cut: Cut, input: JSONObject, lang: Lang = Lang.ZH): String {
        val rawCount = ToolText.int(input, "count", lang) ?: 20
        if (rawCount < 1) throw IllegalArgumentException(Msg.t(lang, "q.positive", "count"))
        val count = rawCount.coerceAtMost(100)
        val isZh = lang == Lang.ZH

        return when (val type = ToolText.str(input, "type")?.lowercase()) {
            null -> {
                val pos = posOf(input, lang, "pos") ?: Pos.SPECIAL
                val rows = stats.trend(cut, pos, count)
                val attrs = rows.firstOrNull()?.attrs?.keys?.toList() ?: emptyList()
                val body = rows.map { r ->
                    listOf(
                        r.issue,
                        r.numbers.joinToString(",") { pad2(it) },
                        r.zodiacs.joinToString(","),
                    ) + attrs.map { r.attrs[it].orEmpty() }
                }
                val header = listOf(
                    Msg.t(lang, "draws.h.issue"),
                    Msg.t(lang, "q.h.numbers"),
                    Msg.t(lang, "q.h.zodiac"),
                ) + attrs.map { Labels.trendHeader(it, lang) }
                val head = if (isZh) {
                    "走势（${pos.label}，近 ${rows.size} 期，新→旧，截止 ${cut.cutoff.issue.text}）："
                } else {
                    "Trend (${pos.label}, last ${rows.size}, newest first, cutoff ${cut.cutoff.issue.text}):"
                }
                head + "\n" + table(header, body)
            }
            "zodiac" -> {
                val actual = minOf(count, cut.end)
                val draws = cut.series.draws
                val header = if (isZh) {
                    listOf("期号", "平1–平6生肖", "特码生肖")
                } else {
                    listOf("Issue", "Flat 1–6 Zodiacs", "Special Zodiac")
                }
                val body = (cut.end - 1 downTo cut.end - actual).map { i ->
                    val d = draws[i]
                    listOf(d.issue.text, d.zodiacs.take(6).joinToString(","), d.zodiacs[6])
                }
                val head = if (isZh) {
                    "生肖走势（近 $actual 期，新→旧，截止 ${cut.cutoff.issue.text}）："
                } else {
                    "Zodiac Trend (last $actual, newest first, cutoff ${cut.cutoff.issue.text}):"
                }
                head + "\n" + table(header, body)
            }
            else -> throw IllegalArgumentException(
                if (isZh) "trend 的 type 仅支持省略或 zodiac，收到：「$type」"
                else "trend type must be omitted or zodiac, got \"$type\"",
            )
        }
    }

    /** 历史关联纯统计：只报原始次数与比例，不含理论基准、抬升度（Lift）、排行或置信度评价。 */
    fun relation(cut: Cut, input: JSONObject, lang: Lang = Lang.ZH): String {
        val pos = posOf(input, lang, "pos") ?: Pos.SPECIAL
        val posB = posOf(input, lang, "pos_b") ?: pos
        val posText = if (posB == pos) pos.label else Msg.t(lang, "q.posPair", pos.label, posB.label)
        val window = ToolText.int(input, "window", lang) ?: 100
        if (window < 0) throw IllegalArgumentException(Msg.t(lang, "q.windowsBad"))
        val spanN = stats.span(cut, window)
        val spanText = windowLabel(window, spanN, lang)
        val isZh = lang == Lang.ZH

        fun kParam(): Int = (ToolText.int(input, "k", lang) ?: 1).also {
            if (it < 1) throw IllegalArgumentException(Msg.t(lang, "q.positive", "k"))
        }

        val lastDraw = cut.series.draws[cut.end - 1]
        val lastZod = lastDraw.zodiacs[6]

        fun resolveA(raw: String): List<Subject> {
            val t = raw.trim()
            Pos.of(t)?.let { p -> return p.idx.map { Subject.Num(lastDraw.numbers[it]) }.distinct() }
            return resolveSubjectGroup(t, lang)
        }

        fun many(key: String): List<Subject>? = extractStringList(input, key)?.flatMap { resolveSubjectGroup(it, lang) }?.distinct()

        fun relationPairs(): Pair<List<Subject>, List<Subject>> {
            val rawA = ToolText.str(input, "a") ?: ToolText.str(input, "subject")
            val rawSubs = extractStringList(input, "subjects")
            return if (rawA != null) {
                val aSubs = resolveA(rawA).ifEmpty { listOf(Subject.Zod(lastZod)) }
                aSubs to (many("b") ?: groupOf(aSubs.first(), lang))
            } else if (rawSubs != null) {
                if (rawSubs.size == 1 && !rawSubs[0].startsWith("全部") &&
                    catalog.groups.none { it.first == rawSubs[0] } &&
                    !Catalog.CLASS_GROUPS.containsKey(rawSubs[0])
                ) {
                    val aSubs = resolveA(rawSubs[0]).ifEmpty { listOf(Subject.Zod(lastZod)) }
                    aSubs to (many("b") ?: groupOf(aSubs.first(), lang))
                } else {
                    listOf(Subject.Zod(lastZod)) to rawSubs.flatMap { resolveSubjectGroup(it, lang) }.distinct()
                }
            } else {
                val aSub = Subject.Zod(lastZod)
                listOf(aSub) to (many("b") ?: groupOf(aSub, lang))
            }
        }

        fun renderFollow(a: Subject, bs: List<Subject>, kk: Int): String {
            if (bs.isEmpty()) throw IllegalArgumentException(Msg.t(lang, "q.subjectsEmpty"))
            if (bs.size == 1) {
                val b = bs.single()
                val f = stats.follow(cut, a, b, pos, posB, window, kk)
                if (f.condition == 0) {
                    return if (isZh) {
                        "$spanText（$posText）：${a.label} 出现 ${f.appearances} 次，之后隔 $kk 期的可配对样本为 0 次，无数据。"
                    } else {
                        "$spanText ($posText): ${a.label} appeared ${f.appearances} times; 0 pairable draws $kk draws later — no data."
                    }
                }
                val rate = pct(f.joint, f.condition)
                return if (isZh) {
                    "$spanText（$posText）：${a.label} 出现 ${f.appearances} 次（可配对 ${f.condition} 次），隔 $kk 期 ${b.label} 出现 ${f.joint} 次（比例 $rate，${f.joint}/${f.condition}）。"
                } else {
                    "$spanText ($posText): ${a.label} appeared ${f.appearances} times (${f.condition} pairable); $kk draws later ${b.label} appeared ${f.joint} times (rate $rate, ${f.joint}/${f.condition})."
                }
            }
            val rows = bs.map { b -> b to stats.follow(cut, a, b, pos, posB, window, kk) }
            val first = rows.first().second
            if (first.condition == 0) {
                return if (isZh) {
                    "$spanText（$posText）：${a.label} 出现 ${first.appearances} 次，之后隔 $kk 期的可配对样本为 0 次，无数据。"
                } else {
                    "$spanText ($posText): ${a.label} appeared ${first.appearances} times; 0 pairable draws $kk draws later — no data."
                }
            }
            val headers = if (isZh) listOf("对象", "次数", "比例") else listOf("Subject", "Times", "Rate")
            val body = rows.map { (b, f) ->
                val rate = if (f.condition == 0) Msg.t(lang, "tt.noData") else "${pct(f.joint, f.condition)} (${f.joint}/${f.condition})"
                listOf(b.label, f.joint.toString(), rate)
            }
            val head = if (isZh) {
                "$spanText（$posText）：${a.label} 出现 ${first.appearances} 次（可配对 ${first.condition} 次），隔 $kk 期各对象出现统计："
            } else {
                "$spanText ($posText): ${a.label} appeared ${first.appearances} times (${first.condition} pairable); $kk draws later occurrences:"
            }
            return head + "\n" + table(headers, body)
        }

        fun renderCooccur(a: Subject, bs: List<Subject>): String {
            if (bs.isEmpty()) throw IllegalArgumentException(Msg.t(lang, "q.subjectsEmpty"))
            if (bs.size == 1) {
                val b = bs.single()
                val times = stats.coOccur(cut, a, b, pos, posB, window)
                val rate = pct(times, spanN)
                return if (isZh) {
                    "$spanText（$posText）：${a.label} 与 ${b.label} 同期共现 $times 期（比例 $rate，$times/$spanN）。"
                } else {
                    "$spanText ($posText): ${a.label} and ${b.label} co-occurred in $times draws (rate $rate, $times/$spanN)."
                }
            }
            val targets = bs.filter { it != a }
            if (targets.isEmpty()) throw IllegalArgumentException(Msg.t(lang, "q.subjectsEmpty"))
            val headers = if (isZh) listOf("对象", "次数", "比例") else listOf("Subject", "Times", "Rate")
            val body = targets.map { b ->
                val times = stats.coOccur(cut, a, b, pos, posB, window)
                listOf(b.label, times.toString(), "${pct(times, spanN)} ($times/$spanN)")
            }
            val head = if (isZh) {
                "$spanText（$posText）：与 ${a.label} 同期共现统计（共 $spanN 期）："
            } else {
                "$spanText ($posText): Co-occurrence with ${a.label} ($spanN draws):"
            }
            return head + "\n" + table(headers, body)
        }

        return when (val type = ToolText.str(input, "type")) {
            "follow" -> {
                val kk = kParam()
                val (aList, bs) = relationPairs()
                if (aList.size == 1) renderFollow(aList.single(), bs, kk)
                else aList.joinToString("\n\n") { a -> "### ${a.label}\n" + renderFollow(a, bs, kk) }
            }
            "cooccur" -> {
                val (aList, bs) = relationPairs()
                if (aList.size == 1) renderCooccur(aList.single(), bs)
                else aList.joinToString("\n\n") { a -> "### ${a.label}\n" + renderCooccur(a, bs) }
            }
            "repeat" -> {
                val kk = kParam()
                val subjects = (extractStringList(input, "a")?.flatMap(::resolveA)
                    ?: extractStringList(input, "subjects")?.flatMap(::resolveA)
                    ?: extractStringList(input, "subject")?.flatMap(::resolveA)
                    ?: listOf(Subject.Zod(lastZod))).distinct()
                if (subjects.size == 1) {
                    val s = subjects.single()
                    val f = stats.follow(cut, s, s, pos, pos, window, kk)
                    if (f.condition == 0) {
                        if (isZh) {
                            "$spanText（${pos.label}）：${s.label} 出现 ${f.appearances} 次，隔 $kk 期可配对 0 次，重开 0 次（无数据）。"
                        } else {
                            "$spanText (${pos.label}): ${s.label} appeared ${f.appearances} times, 0 pairable $kk draws later, 0 repeats (no data)."
                        }
                    } else {
                        val rate = pct(f.joint, f.condition)
                        if (isZh) {
                            "$spanText（${pos.label}）：${s.label} 出现 ${f.appearances} 次（可配对 ${f.condition} 次），隔 $kk 期重开 ${f.joint} 次（比例 $rate，${f.joint}/${f.condition}）。"
                        } else {
                            "$spanText (${pos.label}): ${s.label} appeared ${f.appearances} times (${f.condition} pairable), repeated $kk draws later ${f.joint} times (rate $rate, ${f.joint}/${f.condition})."
                        }
                    }
                } else {
                    val headers = if (isZh) listOf("对象", "重开次数", "出现/可配对", "比例") else listOf("Subject", "Repeats", "App/Pair", "Rate")
                    val body = subjects.map { s ->
                        val f = stats.follow(cut, s, s, pos, pos, window, kk)
                        val rate = if (f.condition == 0) Msg.t(lang, "tt.noData") else "${pct(f.joint, f.condition)} (${f.joint}/${f.condition})"
                        listOf(s.label, f.joint.toString(), "${f.appearances}/${f.condition}", rate)
                    }
                    val head = if (isZh) {
                        "$spanText（${pos.label}）：隔 $kk 期重开统计（k = 1 为连续两期）："
                    } else {
                        "$spanText (${pos.label}): Reappearance $kk draws later (k = 1 means consecutive):"
                    }
                    head + "\n" + table(headers, body)
                }
            }
            "switch" -> {
                val rawSubs = extractStringList(input, "subjects")
                    ?: extractStringList(input, "subject")
                    ?: throw IllegalArgumentException(Msg.t(lang, "q.switchSubjects"))
                val subjects = rawSubs.flatMap { resolveSubjectGroup(it, lang) }.distinct()
                if (subjects.isEmpty()) throw IllegalArgumentException(Msg.t(lang, "q.subjectsEmpty"))
                val r = stats.switches(cut, subjects, pos, window)
                    ?: throw IllegalArgumentException(Msg.t(lang, "q.switchPos", pos.label))
                val from = cut.end - spanN
                val validPairs = (from + 1 until cut.end).count { cut.series.sameRun(it - 1, it) }
                val head = if (isZh) {
                    "$spanText（${pos.label}）：${subjects.joinToString("/") { it.label }} 相邻两期切换 ${r.total} 次（有效相邻期对 $validPairs 对，切换比例 ${pct(r.total, validPairs)}）。"
                } else {
                    "$spanText (${pos.label}): ${subjects.joinToString("/") { it.label }} switched ${r.total} times across $validPairs adjacent pairs (switch rate ${pct(r.total, validPairs)})."
                }
                val headers = if (isZh) listOf("对象", "切入次数", "占切换比例") else listOf("Subject", "Switched-In", "Share")
                val body = subjects.map { s ->
                    val c = r.byState[s] ?: 0
                    val share = if (r.total == 0) Msg.t(lang, "tt.noData") else "${pct(c, r.total)} ($c/${r.total})"
                    listOf(s.label, c.toString(), share)
                }
                head + "\n" + table(headers, body)
            }
            else -> throw IllegalArgumentException(Msg.t(lang, "q.typeBad", type))
        }
    }

    /** 纯组合统计：支持 condition / cooccur / lianma / lianxiao 四种模式；无打分、无排行榜、无策略对照。 */
    fun combos(cut: Cut, input: JSONObject, lang: Lang = Lang.ZH): String {
        val rawMode = ToolText.str(input, "combo_mode")?.lowercase()
        val mode = rawMode ?: when {
            input.has("conditions") && !input.isNull("conditions") -> "condition"
            input.has("objects") && !input.isNull("objects") -> "cooccur"
            else -> throw IllegalArgumentException(
                if (lang == Lang.ZH) "combos 需要指定 combo_mode（condition/cooccur/lianma/lianxiao）或传入 conditions"
                else "combos requires combo_mode (condition/cooccur/lianma/lianxiao) or conditions",
            )
        }
        return when (mode) {
            "condition" -> combosCondition(cut, input, lang)
            "cooccur" -> combosCooccur(cut, input, lang)
            "lianma" -> combosLianMa(cut, input, lang)
            "lianxiao" -> combosLianXiao(cut, input, lang)
            else -> throw IllegalArgumentException(
                if (lang == Lang.ZH) "combo_mode 仅支持 condition、cooccur、lianma、lianxiao，收到：「$mode」"
                else "combo_mode must be condition, cooccur, lianma, or lianxiao; got \"$mode\"",
            )
        }
    }

    private fun combosCondition(cut: Cut, input: JSONObject, lang: Lang): String {
        val condGroups = parsePureCondGroups(input, lang)
        if (condGroups.isEmpty()) throw IllegalArgumentException(Msg.t(lang, "rule.condEmpty", "conditions"))
        val pos = posOf(input, lang, "pos") ?: Pos.SPECIAL
        val window = extractComboWindow(input, lang)
        val res = combos.pureCondition(cut, condGroups, pos, window, lang)
        val isZh = lang == Lang.ZH
        val ly = cut.targetLunarYear
        val sortedNums = res.numbers.sorted()
        val numsText = if (sortedNums.isEmpty()) (if (isZh) "无" else "None") else nums(sortedNums)
        val condExpr = condGroups.joinToString(if (isZh) " 且 " else " AND ") { grp ->
            grp.joinToString(if (isZh) " 或 " else " OR ", "[", "]") { it.text }
        }
        val zodiacCovered = sortedNums.map { NumberRules.zodiacOf(it, ly) }.distinct()
        val zodCoverText = if (zodiacCovered.isEmpty()) {
            if (isZh) "无" else "None"
        } else {
            zodiacCovered.joinToString(" ") { z ->
                val matchZ = sortedNums.filter { NumberRules.zodiacOf(it, ly) == z }.map { pad2(it) }
                "$z(${matchZ.joinToString(",")})"
            }
        }
        val spanText = windowLabel(window, res.windowSpan, lang)
        val stepHeaders = if (isZh) listOf("步骤", "条件组", "剩余数") else listOf("Step", "Condition Group", "Remaining")
        val stepBody = res.steps.mapIndexed { idx, (label, left) ->
            listOf(if (isZh) "第 ${idx + 1} 步" else "Step ${idx + 1}", label, left.toString())
        }

        return buildString {
            if (isZh) {
                append("# 组合条件统计（截止期：${cut.cutoff.issue.text}，目标农历 ${ly} 年 ${NumberRules.yearZodiac(ly)}年）\n")
                append("- 条件表达式: $condExpr\n")
                append("- 统计位置: ${pos.label} | 统计窗口: $spanText\n")
                append("- 交集号码清单: $numsText (共 ${sortedNums.size} 码)\n")
                append("- 生肖覆盖（农历 ${ly} 年）: $zodCoverText (共 ${zodiacCovered.size} 肖)\n")
                append("- 历史出现与遗漏: 窗口内出现 ${res.windowPeriods}/${res.windowSpan} 期（占比 ${pct(res.windowPeriods, res.windowSpan)}，球次 ${res.windowCount}），全历史出现 ${res.allPeriods}/${res.totalDraws} 期，当前遗漏 ${res.currentMiss} 期，窗口最大遗漏 ${res.maxMissInWindow} 期，当前连开 ${res.streak} 期\n\n")
                append("## 条件筛选步骤\n")
            } else {
                append("# Condition Combination Stats (Cutoff: ${cut.cutoff.issue.text}, Target Lunar Year $ly)\n")
                append("- Conditions: $condExpr\n")
                append("- Position: ${pos.label} | Window: $spanText\n")
                append("- Matching Numbers: $numsText (total ${sortedNums.size})\n")
                append("- Zodiac Coverage (Lunar $ly): $zodCoverText (total ${zodiacCovered.size})\n")
                append("- History & Miss: Window hits ${res.windowPeriods}/${res.windowSpan} (${pct(res.windowPeriods, res.windowSpan)}, balls ${res.windowCount}), All-time hits ${res.allPeriods}/${res.totalDraws}, Current Miss ${res.currentMiss}, Window Max Miss ${res.maxMissInWindow}, Streak ${res.streak}\n\n")
                append("## Filter Steps\n")
            }
            append(table(stepHeaders, stepBody))

            if (sortedNums.isNotEmpty()) {
                append("\n\n")
                append(if (isZh) "## 交集号码明细（按号升序，位置：${pos.label}）\n" else "## Matching Numbers Detail (Ascending, Position: ${pos.label})\n")
                val headers = if (isZh) {
                    listOf("号码", "生肖", "波色", "当前遗漏", "${spanText}期数")
                } else {
                    listOf("Number", "Zodiac", "Wave", "Miss", "Hits ($spanText)")
                }
                val body = sortedNums.map { n ->
                    val z = NumberRules.zodiacOf(n, ly)
                    val rawW = when {
                        catalog.ballIn("红波", n, z, ly) -> "红波"
                        catalog.ballIn("蓝波", n, z, ly) -> "蓝波"
                        else -> "绿波"
                    }
                    val w = if (isZh) rawW else when (rawW) {
                        "红波" -> "Red"
                        "蓝波" -> "Blue"
                        else -> "Green"
                    }
                    val missVal = stats.metric(cut, Subject.Num(n), pos, Metric.MISS, null)?.toInt() ?: 0
                    val pWinVal = stats.metric(cut, Subject.Num(n), pos, Metric.PERIODS, res.windowSpan)?.toInt() ?: 0
                    listOf(pad2(n), z, w, missVal.toString(), pWinVal.toString())
                }
                append(table(headers, body))
            }
        }
    }

    private fun combosCooccur(cut: Cut, input: JSONObject, lang: Lang): String {
        val rawGroups = extractObjectGroups(input, lang)
        val pos = posOf(input, lang, "pos") ?: Pos.ALL
        val posB = posOf(input, lang, "pos_b")
        val window = extractComboWindow(input, lang)
        val isZh = lang == Lang.ZH

        val results = rawGroups.map { tokens ->
            val subjects = tokens.map { resolveSingleSubject(it, lang) }
            if (posB != null && subjects.size != 2) {
                throw IllegalArgumentException(
                    if (isZh) "指定 pos_b 时每组对象数量必须为 2，实际为 ${subjects.size}"
                    else "pos_b requires exactly 2 objects per group, got ${subjects.size}",
                )
            }
            val posList = if (posB != null) listOf(pos, posB) else listOf(pos)
            val stat = combos.pureCooccur(cut, subjects, posList, window)
            val label = subjects.joinToString(" + ") { it.label }
            val posLabel = if (posList.size == 1) posList[0].label else posList.joinToString(" & ") { it.label }
            Triple(label, posLabel, stat)
        }
        return formatCooccurReport(
            title = if (isZh) {
                "# 多对象同期同出统计（截止期：${cut.cutoff.issue.text}，窗口：${windowLabel(window, results.first().third.windowSpan, lang)}）"
            } else {
                "# Multi-Object Co-occurrence Stats (Cutoff: ${cut.cutoff.issue.text}, Window: ${windowLabel(window, results.first().third.windowSpan, lang)})"
            },
            groupHeader = if (isZh) "组合对象" else "Objects",
            rows = results.map { (label, posLabel, stat) -> CooccurRow(label, posLabel, stat) },
            lang = lang,
        )
    }

    private fun combosLianMa(cut: Cut, input: JSONObject, lang: Lang): String {
        val explicitPos = posOf(input, lang, "pos")
        if (explicitPos != null && explicitPos != Pos.NORMAL) {
            throw IllegalArgumentException(
                if (lang == Lang.ZH) "连码（lianma）固定统计平码前 6 球（平码），不支持位置「${explicitPos.label}」"
                else "lianma always evaluates flat balls (平码), unsupported position \"${explicitPos.label}\"",
            )
        }
        val rawGroups = extractObjectGroups(input, lang)
        val window = extractComboWindow(input, lang)
        val isZh = lang == Lang.ZH

        val rows = rawGroups.map { tokens ->
            val numbers = tokens.map { tok ->
                tok.toIntOrNull()?.takeIf { it in 1..49 }
                    ?: throw IllegalArgumentException(
                        if (lang == Lang.ZH) "连码号码必须是 1–49 整数，收到：「$tok」"
                        else "lianma numbers must be integers in 1..49, got \"$tok\"",
                    )
            }
            val stat = combos.pureLianMa(cut, numbers, window)
            val label = numbers.joinToString("·") { pad2(it) }
            CooccurRow(label, Pos.NORMAL.label, stat)
        }
        return formatCooccurReport(
            title = if (isZh) {
                "# 连码平码同期同出统计（截止期：${cut.cutoff.issue.text}，窗口：${windowLabel(window, rows.first().stat.windowSpan, lang)}）"
            } else {
                "# LianMa Flat-Ball Co-occurrence Stats (Cutoff: ${cut.cutoff.issue.text}, Window: ${windowLabel(window, rows.first().stat.windowSpan, lang)})"
            },
            groupHeader = if (isZh) "连码组合" else "Numbers",
            rows = rows,
            lang = lang,
        )
    }

    private fun combosLianXiao(cut: Cut, input: JSONObject, lang: Lang): String {
        val explicitPos = posOf(input, lang, "pos")
        if (explicitPos != null && explicitPos != Pos.ALL) {
            throw IllegalArgumentException(
                if (lang == Lang.ZH) "连肖（lianxiao）固定统计 7 码（全部 7 球），不支持位置「${explicitPos.label}」"
                else "lianxiao always evaluates all 7 balls (7码), unsupported position \"${explicitPos.label}\"",
            )
        }
        val rawGroups = extractObjectGroups(input, lang)
        val window = extractComboWindow(input, lang)
        val isZh = lang == Lang.ZH
        val ly = cut.targetLunarYear

        val rows = rawGroups.map { tokens ->
            val zodiacs = tokens.map { NumberRules.simplify(it.trim()) }
            val stat = combos.pureLianXiao(cut, zodiacs, window)
            val label = zodiacs.joinToString("+")
            CooccurRow(label, Pos.ALL.label, stat)
        }
        val targetZodiacLine = rows.flatMap { it.stat.objects }.distinct().joinToString("；") { s ->
            val z = s.label
            val zNums = catalog.numbers(z, ly)?.sorted()?.let(::nums).orEmpty()
            "$z($zNums)"
        }
        val base = formatCooccurReport(
            title = if (isZh) {
                "# 连肖 7 码同期同出统计（截止期：${cut.cutoff.issue.text}，目标农历 ${ly} 年 ${NumberRules.yearZodiac(ly)}年，窗口：${windowLabel(window, rows.first().stat.windowSpan, lang)}）"
            } else {
                "# LianXiao 7-Ball Co-occurrence Stats (Cutoff: ${cut.cutoff.issue.text}, Target Lunar Year $ly, Window: ${windowLabel(window, rows.first().stat.windowSpan, lang)})"
            },
            groupHeader = if (isZh) "连肖组合" else "Zodiacs",
            rows = rows,
            lang = lang,
        )
        return if (isZh) {
            "$base\n- 目标农历 ${ly} 年对应号码：$targetZodiacLine"
        } else {
            "$base\n- Target Lunar Year $ly Zodiac Numbers: $targetZodiacLine"
        }
    }

    private data class CooccurRow(val label: String, val posLabel: String, val stat: PureCooccurStats)

    private fun formatCooccurReport(
        title: String,
        groupHeader: String,
        rows: List<CooccurRow>,
        lang: Lang,
    ): String {
        val isZh = lang == Lang.ZH
        val headers = if (isZh) {
            listOf(groupHeader, "位置", "窗口同出期数", "窗口比例", "全历史同出", "当前遗漏", "窗口最大遗漏", "当前连开")
        } else {
            listOf(groupHeader, "Pos", "Window Hits", "Window Rate", "All-Time Hits", "Current Miss", "Max Miss", "Streak")
        }
        val body = rows.map { (label, posLabel, s) ->
            listOf(
                label,
                posLabel,
                "${s.periods}/${s.windowSpan}",
                pct(s.periods, s.windowSpan),
                "${s.allPeriods}/${s.totalDraws}",
                s.currentMiss.toString(),
                s.maxMissInWindow.toString(),
                s.streak.toString(),
            )
        }
        return title + "\n" + table(headers, body)
    }

    private fun extractObjectGroups(input: JSONObject, lang: Lang): List<List<String>> {
        val key = when {
            input.has("objects") && !input.isNull("objects") -> "objects"
            input.has("subjects") && !input.isNull("subjects") -> "subjects"
            else -> throw IllegalArgumentException(
                if (lang == Lang.ZH) "缺少 objects（组合对象数组，如 [\"01\", \"02\"] 或 [\"鼠\", \"牛\"]）"
                else "Missing objects array (e.g. [\"01\", \"02\"] or [\"鼠\", \"牛\"])",
            )
        }
        val arr = input.optJSONArray(key)
            ?: throw IllegalArgumentException(
                if (lang == Lang.ZH) "$key 必须是数组"
                else "$key must be an array",
            )
        if (arr.length() == 0) {
            throw IllegalArgumentException(
                if (lang == Lang.ZH) "$key 不能为空"
                else "$key cannot be empty",
            )
        }
        val first = arr.opt(0)
        return if (first is JSONArray) {
            val out = ArrayList<List<String>>(arr.length())
            for (i in 0 until arr.length()) {
                val sub = arr.optJSONArray(i)
                    ?: throw IllegalArgumentException(
                        if (lang == Lang.ZH) "$key 第 ${i + 1} 组必须是数组"
                        else "$key group ${i + 1} must be an array",
                    )
                val items = (0 until sub.length()).mapNotNull { j ->
                    val v = sub.opt(j)
                    if (v == null || v == JSONObject.NULL) null else v.toString().trim().takeIf { it.isNotEmpty() }
                }
                if (items.isEmpty()) {
                    throw IllegalArgumentException(
                        if (lang == Lang.ZH) "$key 第 ${i + 1} 组不能为空"
                        else "$key group ${i + 1} cannot be empty",
                    )
                }
                out += items
            }
            if (out.isEmpty()) throw IllegalArgumentException(if (lang == Lang.ZH) "$key 不能为空" else "$key cannot be empty")
            out
        } else {
            val single = (0 until arr.length()).mapNotNull { i ->
                val v = arr.opt(i)
                if (v == null || v == JSONObject.NULL) null else v.toString().trim().takeIf { it.isNotEmpty() }
            }
            if (single.isEmpty()) throw IllegalArgumentException(if (lang == Lang.ZH) "$key 不能为空" else "$key cannot be empty")
            listOf(single)
        }
    }

    private fun parsePureCondGroups(input: JSONObject, lang: Lang): List<List<PureCondRef>> {
        val raw = input.opt("conditions") ?: return emptyList()
        val out = ArrayList<List<PureCondRef>>()
        fun parseRef(rawText: String, path: String): PureCondRef {
            val ref = PureCondRef.parse(rawText)
            if (!catalog.isComboTerm(ref.name)) {
                throw IllegalArgumentException(Msg.t(lang, "rule.catUnknown", path, ref.name, catalog.suggest(ref.name, lang)))
            }
            return ref
        }
        if (raw !is JSONArray) {
            throw IllegalArgumentException(Msg.t(lang, "rule.condShape", "conditions"))
        }
        for (i in 0 until raw.length()) {
            when (val item = raw.opt(i)) {
                is JSONArray -> {
                    val group = ArrayList<PureCondRef>()
                    for (j in 0 until item.length()) {
                        val s = item.optString(j)
                        if (s.isNotBlank()) group += parseRef(s, "conditions[$i][$j]")
                    }
                    if (group.isNotEmpty()) out += group
                }
                is String -> if (item.isNotBlank()) out += listOf(parseRef(item, "conditions[$i]"))
                null, JSONObject.NULL -> Unit
                else -> throw IllegalArgumentException(Msg.t(lang, "rule.condShape", "conditions"))
            }
        }
        return out
    }

    private fun groupOf(a: Subject, lang: Lang): List<Subject> = when (a) {
        is Subject.Num -> (1..49).map { Subject.Num(it) }
        is Subject.Zod -> NumberRules.ZODIACS.map { Subject.Zod(it) }
        is Subject.Cat -> catalog.groups.firstOrNull { a.name in it.second }?.second?.map { Subject.Cat(it) }
            ?: throw IllegalArgumentException(Msg.t(lang, "q.subjectKeyMissing", "b"))
    }

    private fun posOf(input: JSONObject, lang: Lang, key: String): Pos? {
        val p = ToolText.str(input, key) ?: return null
        return Pos.of(p) ?: throw IllegalArgumentException(
            Msg.t(lang, "rule.posUnknown", p, Pos.entries.joinToString(Msg.t(lang, "list.sep")) { it.label }),
        )
    }

    private fun resolveSingleSubject(raw: String, lang: Lang): Subject {
        val t = NumberRules.simplify(simplifyCondChars(raw))
        t.toIntOrNull()?.let { n ->
            return if (n in 1..49) Subject.Num(n) else throw IllegalArgumentException(Msg.t(lang, "q.numberRange", t))
        }
        if (t in NumberRules.ZODIACS) return Subject.Zod(t)
        if (catalog.isKnown(t)) return Subject.Cat(t)
        throw IllegalArgumentException(Msg.t(lang, "q.subjectUnknown", t) + catalog.suggest(t, lang))
    }

    private fun resolveSubjectGroup(raw: String, lang: Lang): List<Subject> {
        val t = NumberRules.simplify(simplifyCondChars(raw))
        t.toIntOrNull()?.let { n ->
            return if (n in 1..49) listOf(Subject.Num(n)) else throw IllegalArgumentException(Msg.t(lang, "q.numberRange", t))
        }
        if (t == "全部号码") return (1..49).map { Subject.Num(it) }
        if (t == "全部生肖") return NumberRules.ZODIACS.map { Subject.Zod(it) }
        if (t == "合数" || t == "全部合数") return listOf("合单", "合双", "合大", "合小").map { Subject.Cat(it) }
        if (t in NumberRules.ZODIACS) return listOf(Subject.Zod(t))
        if (catalog.isKnown(t)) return listOf(Subject.Cat(t))
        val rawGroup = if (t.startsWith("全部")) t.drop(2).trim() else t
        val groupKey = when (rawGroup) {
            "尾" -> "尾数"
            "头" -> "头数"
            else -> rawGroup
        }
        catalog.groups.firstOrNull { it.first == groupKey }?.let { (_, names) ->
            return names.map { if (it in NumberRules.ZODIACS) Subject.Zod(it) else Subject.Cat(it) }
        }
        Catalog.CLASS_GROUPS[groupKey]?.let { names ->
            return names.map { if (it in NumberRules.ZODIACS) Subject.Zod(it) else Subject.Cat(it) }
        }
        throw IllegalArgumentException(Msg.t(lang, "q.subjectUnknown", t) + catalog.suggest(t, lang))
    }

    private fun extractStringList(o: JSONObject, key: String): List<String>? {
        if (!o.has(key) || o.isNull(key)) return null
        val value = o.opt(key) ?: return null
        return when (value) {
            is JSONArray -> (0 until value.length()).mapNotNull { idx ->
                val item = value.opt(idx)
                if (item == null || item == JSONObject.NULL) null else item.toString()
            }
            is String -> listOf(value)
            else -> listOf(value.toString())
        }
    }

    private fun extractWindows(input: JSONObject, lang: Lang): List<Int> {
        val raw = when {
            input.has("windows") && !input.isNull("windows") -> input.opt("windows")
            input.has("window") && !input.isNull("window") -> input.opt("window")
            else -> return listOf(3, 10, 30, 100)
        }
        return when (raw) {
            is JSONArray -> (0 until raw.length()).map { i ->
                ToolText.parseInt(raw.get(i)) ?: throw IllegalArgumentException(Msg.t(lang, "q.windowsBad"))
            }
            is Number, is String -> listOf(ToolText.parseInt(raw) ?: throw IllegalArgumentException(Msg.t(lang, "q.windowsBad")))
            else -> throw IllegalArgumentException(Msg.t(lang, "q.windowsBad"))
        }
    }

    private fun extractComboWindow(input: JSONObject, lang: Lang): Int {
        val raw = when {
            input.has("window") && !input.isNull("window") -> input.opt("window")
            input.has("windows") && !input.isNull("windows") -> {
                val v = input.opt("windows")
                if (v is JSONArray && v.length() > 0) v.get(0) else v
            }
            else -> return 100
        }
        val parsed = ToolText.parseInt(raw) ?: throw IllegalArgumentException(Msg.t(lang, "q.windowsBad"))
        if (parsed < 0) throw IllegalArgumentException(Msg.t(lang, "q.windowsBad"))
        return parsed
    }

    private fun windowLabel(requested: Int, actual: Int, lang: Lang): String = when {
        requested == 0 -> if (lang == Lang.ZH) "全历史(${actual}期)" else "all history ($actual draws)"
        actual < requested -> Msg.t(lang, "q.windowShort", requested, actual)
        else -> Msg.t(lang, "q.window", requested)
    }

    private fun pct(numerator: Int, denominator: Int): String =
        if (denominator <= 0) "0.0%" else String.format(Locale.US, "%.1f%%", numerator * 100.0 / denominator)
}
