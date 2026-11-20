package com.celue.ai.ai.tools

import com.celue.ai.i18n.Lang
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.Catalog
import com.celue.ai.quant.Cut
import com.celue.ai.quant.DrawSeries
import com.celue.ai.quant.Pos
import com.celue.ai.quant.PureCondRef
import com.celue.ai.quant.QuantCombos
import com.celue.ai.quant.Stats
import com.celue.ai.quant.Subject
import com.celue.ai.quant.TestData
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsQueryToolTest {
    private val catalog = Catalog(TestData.rules)
    private val stats = Stats(catalog)
    private val combos = QuantCombos(catalog)
    private val tool = StatsQueryTool(catalog, stats, combos)

    private val forbiddenTerms = listOf(
        "综合分",
        "排行",
        "Top",
        "TOP",
        "建议",
        "置信度",
        "抬升度",
        "Lift",
        "理论基准",
        "随机基准",
        "欲出",
        "概率",
        "风险",
        "随机",
        "Score",
        "Rank",
        "Baseline",
        "Recommend",
        "random",
        "probabilit",
        "luck",
        "chance",
        "risk",
    )

    private fun assertNoForbiddenTerms(text: String) {
        val lower = text.lowercase()
        for (term in forbiddenTerms) {
            val hit = if (term.all { it.code < 128 } && term.any { it.isLowerCase() }) {
                lower.contains(term)
            } else {
                text.contains(term)
            }
            assertFalse("输出不应包含禁用词「$term」：\n$text", hit)
        }
    }

    @Test
    fun catalog_uses_target_lunar_year_dynamically() {
        // 2026-02-15 开奖，目标日 2026-02-16（春节前一天），农历仍属 2025 蛇年：01 为蛇（5 码：01 13 25 37 49）
        val series2025 = DrawSeries.build(
            Lottery.XINAO,
            listOf(TestData.draw("2026046", "2026-02-15", 1, 2, 3, 4, 5, 6, 7)),
        )
        val cut2025 = Cut(series2025, 1)
        assertEquals(2025, cut2025.targetLunarYear)

        val out2025 = tool.execute(cut2025, JSONObject("""{"action": "catalog"}"""))
        assertTrue("2025 农历年应标明 2025 年（蛇年）：\n$out2025", out2025.contains("2025") && out2025.contains("蛇年"))
        assertTrue("2025 年 01 应属蛇（5 码）：\n$out2025", out2025.contains("蛇 01 13 25 37 49"))

        // 2026-02-16 开奖，目标日 2026-02-17（正月初一），农历切换为 2026 马年：01 为马（5 码：01 13 25 37 49）
        val series2026 = DrawSeries.build(
            Lottery.XINAO,
            listOf(TestData.draw("2026047", "2026-02-16", 1, 2, 3, 4, 5, 6, 7)),
        )
        val cut2026 = Cut(series2026, 1)
        assertEquals(2026, cut2026.targetLunarYear)

        val out2026 = tool.execute(cut2026, JSONObject("""{"action": "catalog"}"""))
        assertTrue("2026 农历年应标明 2026 年（马年）：\n$out2026", out2026.contains("2026") && out2026.contains("马年"))
        assertTrue("2026 年 01 应属马（5 码）：\n$out2026", out2026.contains("马 01 13 25 37 49"))
        assertNoForbiddenTerms(out2025)
        assertNoForbiddenTerms(out2026)
    }

    @Test
    fun stats_trend_relation_contain_no_scores_rankings_or_advice() {
        val xinao = TestData.xinao()
        val cut = Cut(xinao, xinao.indexOf("2026314") + 1)

        val statsOut = tool.execute(
            cut,
            JSONObject("""{"action": "stats", "subjects": ["绿波", "蓝波", "红波", "羊"], "windows": [10, 30]}"""),
        )
        assertNoForbiddenTerms(statsOut)
        // 验证按传入自然顺序展示，且不含名次/欲出评分导向
        val idxGreen = statsOut.indexOf("\n绿波 | ")
        val idxBlue = statsOut.indexOf("\n蓝波 | ")
        val idxRed = statsOut.indexOf("\n红波 | ")
        assertTrue("stats 应保持自然输入顺序：\n$statsOut", idxGreen in 0 until idxBlue && idxBlue < idxRed)
        assertFalse("stats 不应含名次列：\n$statsOut", statsOut.contains("名次"))

        val trendOut = tool.execute(cut, JSONObject("""{"action": "trend", "count": 5}"""))
        assertNoForbiddenTerms(trendOut)
        assertTrue("trend 应含最近期号 2026314：\n$trendOut", trendOut.contains("2026314"))

        val trendZodiacOut = tool.execute(cut, JSONObject("""{"action": "trend", "type": "zodiac", "count": 5}"""))
        assertNoForbiddenTerms(trendZodiacOut)
        assertTrue("zodiac trend 应含最近期号 2026314：\n$trendZodiacOut", trendZodiacOut.contains("2026314"))

        val followSingle = tool.execute(
            cut,
            JSONObject("""{"action": "relation", "type": "follow", "a": "鼠", "b": "羊", "window": 100}"""),
        )
        assertNoForbiddenTerms(followSingle)
        val f = stats.follow(cut, Subject.Zod("鼠"), Subject.Zod("羊"), Pos.SPECIAL, 100, 1)
        assertTrue("follow 应含准确次数 ${f.joint}/${f.condition}：\n$followSingle", followSingle.contains("${f.joint}/${f.condition}"))

        val followGroup = tool.execute(
            cut,
            JSONObject("""{"action": "relation", "type": "follow", "a": "鼠", "b": "全部生肖", "window": 100}"""),
        )
        assertNoForbiddenTerms(followGroup)

        val cooccurGroup = tool.execute(
            cut,
            JSONObject("""{"action": "relation", "type": "cooccur", "a": "鼠", "b": "全部生肖", "pos": "7码", "window": 50}"""),
        )
        assertNoForbiddenTerms(cooccurGroup)

        val repeatOut = tool.execute(
            cut,
            JSONObject("""{"action": "relation", "type": "repeat", "a": "全部生肖", "pos": "7码", "window": 50}"""),
        )
        assertNoForbiddenTerms(repeatOut)

        val switchOut = tool.execute(
            cut,
            JSONObject("""{"action": "relation", "type": "switch", "subjects": ["单", "双"], "window": 30}"""),
        )
        assertNoForbiddenTerms(switchOut)

        // 英文输出同样不含禁用词
        val enRelation = tool.execute(
            cut,
            JSONObject("""{"action": "relation", "type": "follow", "a": "鼠", "b": "全部生肖", "window": 100}"""),
            Lang.EN,
        )
        assertNoForbiddenTerms(enRelation)
    }

    @Test
    fun combos_condition_mode_returns_matching_numbers_and_history_counts() {
        // 手动构造 5 期序列：红波∩单 = {01, 07, 13, 19, 23, 29, 35, 45}
        // 特码依次开出：01(命中), 02(未中), 07(命中), 03(未中), 04(未中) -> 全历史/近5期出现 2 期，当前遗漏 2 期
        val series = TestData.specials(1, 2, 7, 3, 4)
        val cut = Cut(series, series.draws.size)

        val pureRes = catalog.applyPure(
            listOf(listOf(PureCondRef("红波")), listOf(PureCondRef("单"))),
            cut.targetLunarYear,
        )
        assertEquals(setOf(1, 7, 13, 19, 23, 29, 35, 45), pureRes.numbers)
        assertEquals(2, pureRes.steps.size)
        assertEquals(8, pureRes.steps[1].second)

        val directCondition = combos.pureCondition(
            cut,
            listOf(listOf(PureCondRef("红波")), listOf(PureCondRef("单"))),
            Pos.SPECIAL,
            window = 5,
        )
        assertEquals(2, directCondition.windowPeriods)
        assertEquals(2, directCondition.currentMiss)

        // 省略 combo_mode 且传 conditions 时默认走 condition 模式
        val out = tool.execute(
            cut,
            JSONObject("""{"action": "combos", "conditions": [["红波"], ["单"]], "pos": "特码", "window": 5, "strategy_id": 1}"""),
        )
        assertNoForbiddenTerms(out)
        assertTrue("应列出交集 8 个号码：\n$out", out.contains("01 07 13 19 23 29 35 45"))
        assertTrue("应包含窗口出现 2/5 期：\n$out", out.contains("2/5"))
        assertTrue("应包含当前遗漏 2 期：\n$out", out.contains("当前遗漏") && out.contains("2"))
        assertFalse("不应包含策略对照 alignment：\n$out", out.contains("策略规则条件对照") || out.contains("对照策略"))
    }

    @Test
    fun combos_lianma_and_lianxiao_modes_return_exact_cooccur_periods() {
        // 构造跨越 2025 蛇年 -> 2026 马年春节边界的 4 期开奖（2026-02-17 为大年初一）
        // 第1期 2026-02-15 (2025蛇年): 号码 [1(蛇), 2(龙), 3(兔), 4(虎), 5(牛), 6(鼠), 特=7(猪)]
        // 第2期 2026-02-16 (2025蛇年): 号码 [1(蛇), 2(龙), 10(猴), 11(羊), 12(马), 14(龙), 特=15(兔)]
        // 第3期 2026-02-17 (2026马年): 号码 [1(马), 2(蛇), 3(龙), 4(兔), 5(虎), 6(牛), 特=7(鼠)]
        // 第4期 2026-02-18 (2026马年): 号码 [1(马), 8(猪), 9(狗), 10(鸡), 11(猴), 12(羊), 特=2(蛇)]
        val draws = listOf(
            TestData.draw("2026046", "2026-02-15", 1, 2, 3, 4, 5, 6, 7),
            TestData.draw("2026047", "2026-02-16", 1, 2, 10, 11, 12, 14, 15),
            TestData.draw("2026048", "2026-02-17", 1, 2, 3, 4, 5, 6, 7),
            TestData.draw("2026049", "2026-02-18", 1, 8, 9, 10, 11, 12, 2),
        )
        val series = DrawSeries.build(Lottery.XINAO, draws)
        val cut = Cut(series, series.draws.size)

        // lianma: [1, 2] 在平码(前6码)同出：第1、2、3期命中，第4期 2 在特码不算平码 -> 共 3 期，当前遗漏 1 期
        val lmDirect = combos.pureLianMa(cut, listOf(1, 2), window = 4)
        assertEquals(3, lmDirect.periods)
        assertEquals(1, lmDirect.currentMiss)

        val lmOut = tool.execute(
            cut,
            JSONObject("""{"action": "combos", "combo_mode": "lianma", "objects": ["01", "02"], "window": 4}"""),
        )
        assertNoForbiddenTerms(lmOut)
        assertTrue("连码 01·02 应命中 3/4 期：\n$lmOut", lmOut.contains("3/4"))
        assertTrue("连码 01·02 当前遗漏应为 1：\n$lmOut", lmOut.contains("当前遗漏") && lmOut.contains("1"))

        // lianxiao: ["蛇", "龙"] 在 7 码同出：
        // 第1期(2025): 01=蛇, 02=龙 -> 命中
        // 第2期(2025): 01=蛇, 02=龙 -> 命中
        // 第3期(2026): 02=蛇, 03=龙 -> 命中
        // 第4期(2026): 01=马, 08=猪, 09=狗, 10=鸡, 11=猴, 12=羊, 特02=蛇 (无龙) -> 未中
        // 共 3 期，当前遗漏 1 期
        val lxSnakeDragon = combos.pureLianXiao(cut, listOf("蛇", "龙"), window = 4)
        assertEquals(3, lxSnakeDragon.periods)
        assertEquals(1, lxSnakeDragon.currentMiss)

        // lianxiao: ["蛇", "马"] 在 7 码同出：
        // 第1期(2025): 有01=蛇，无马 -> 未中
        // 第2期(2025): 有01=蛇, 12=马 -> 命中
        // 第3期(2026): 有02=蛇, 01=马 -> 命中
        // 第4期(2026): 有02=蛇, 01=马 -> 命中
        // 共 3 期，当前遗漏 0 期
        val lxSnakeHorse = combos.pureLianXiao(cut, listOf("蛇", "马"), window = 4)
        assertEquals(3, lxSnakeHorse.periods)
        assertEquals(0, lxSnakeHorse.currentMiss)

        val lxOut = tool.execute(
            cut,
            JSONObject("""{"action": "combos", "combo_mode": "lianxiao", "objects": ["蛇", "马"], "window": 4}"""),
        )
        assertNoForbiddenTerms(lxOut)
        assertTrue("连肖 蛇+马 应命中 3/4 期：\n$lxOut", lxOut.contains("3/4"))
        assertTrue("连肖 蛇+马 目标农历年应动态展示 2026 马年：\n$lxOut", lxOut.contains("2026"))

        // 验证无索引彩种 sanfen 走安全遍历计算不抛异常
        val sanfenDraws = listOf(
            Draw(Lottery.SANFEN, "20261119001", "2026-11-19 00:03:00", listOf(1, 2, 3, 4, 5, 6, 7), emptyList(), emptyList()),
            Draw(Lottery.SANFEN, "20261119002", "2026-11-19 00:06:00", listOf(1, 8, 9, 10, 11, 12, 2), emptyList(), emptyList()),
        )
        val sanfenCut = Cut(DrawSeries.build(Lottery.SANFEN, sanfenDraws), 2)
        val sfLm = tool.execute(sanfenCut, JSONObject("""{"action": "combos", "combo_mode": "lianma", "objects": [1, 2], "window": 2}"""))
        assertTrue("sanfen 连码应正常统计 1/2 期：\n$sfLm", sfLm.contains("1/2"))
        val sfCo = tool.execute(sanfenCut, JSONObject("""{"action": "combos", "combo_mode": "cooccur", "objects": ["红波", "单"], "pos": "特码", "window": 2}"""))
        assertTrue("sanfen cooccur 应正常统计 1/2 期：\n$sfCo", sfCo.contains("1/2"))
    }

    @Test
    fun rejects_removed_actions_panel_overview_evaluate() {
        val series = TestData.specials(1, 2, 3)
        val cut = Cut(series, series.draws.size)

        for (removed in listOf("panel", "overview", "evaluate", "backtest", "")) {
            assertThrows("action=$removed 应被拒绝", IllegalArgumentException::class.java) {
                tool.execute(cut, JSONObject().put("action", removed))
            }
        }
    }

    @Test
    fun combos_cooccur_and_multi_group_preserve_input_order_without_ranking() {
        val draws = listOf(
            TestData.draw("2026046", "2026-02-15", 1, 2, 3, 4, 5, 6, 7),
            TestData.draw("2026047", "2026-02-16", 1, 2, 10, 11, 12, 14, 15),
            TestData.draw("2026048", "2026-02-17", 1, 2, 3, 4, 5, 6, 7),
            TestData.draw("2026049", "2026-02-18", 8, 9, 10, 11, 12, 13, 14),
        )
        val cut = Cut(DrawSeries.build(Lottery.XINAO, draws), draws.size)

        // 第一组命中 0 次 ([8, 9] 仅第4期)，第二组命中 3 次 ([1, 2] 第1/2/3期) -> 必须严格保持输入顺序而不重排
        val lmMulti = tool.execute(
            cut,
            JSONObject("""{"action": "combos", "combo_mode": "lianma", "objects": [[8, 9], [1, 2]], "window": 4}"""),
        )
        assertNoForbiddenTerms(lmMulti)
        val idxFirst = lmMulti.indexOf("08·09")
        val idxSecond = lmMulti.indexOf("01·02")
        assertTrue("多组连码应保持输入顺序而不按命中数排行：\n$lmMulti", idxFirst in 0 until idxSecond)
        assertTrue("08·09 命中 1/4：\n$lmMulti", lmMulti.contains("1/4"))
        assertTrue("01·02 命中 3/4：\n$lmMulti", lmMulti.contains("3/4"))

        // cooccur 模式查双位置：pos=平码(有10), pos_b=特码(有15) -> 第2期命中 1/4
        val coCross = tool.execute(
            cut,
            JSONObject("""{"action": "combos", "combo_mode": "cooccur", "objects": ["10", "15"], "pos": "平码", "pos_b": "特码", "window": 4}"""),
        )
        assertNoForbiddenTerms(coCross)
        assertTrue("cooccur 双位置应命中 1/4：\n$coCross", coCross.contains("1/4"))
    }

    @Test
    fun combos_condition_conflict_and_lunar_year_filter() {
        val series2025 = DrawSeries.build(
            Lottery.XINAO,
            listOf(TestData.draw("2026046", "2026-02-15", 2, 3, 4, 5, 6, 7, 1)),
        )
        val cut2025 = Cut(series2025, 1)
        val series2026 = DrawSeries.build(
            Lottery.XINAO,
            listOf(TestData.draw("2026047", "2026-02-16", 2, 3, 4, 5, 6, 7, 1)),
        )
        val cut2026 = Cut(series2026, 1)

        // [["蛇"], ["01"]] 在 2025 蛇年有交集 01，在 2026 马年交集为空
        val out2025 = tool.execute(cut2025, JSONObject("""{"action": "combos", "conditions": [["蛇"], ["01"]]}"""))
        val out2026 = tool.execute(cut2026, JSONObject("""{"action": "combos", "conditions": [["蛇"], ["01"]]}"""))
        assertTrue("2025 年蛇 ∩ 01 应命中 01：\n$out2025", out2025.contains("01 (共 1 码)"))
        assertTrue("2026 年蛇 ∩ 01 应为空：\n$out2026", out2026.contains("无 (共 0 码)"))

        // 互斥条件不放宽、不补号
        val conflict = tool.execute(cut2026, JSONObject("""{"action": "combos", "conditions": [["红波"], ["蓝波"]]}"""))
        assertNoForbiddenTerms(conflict)
        assertTrue("互斥条件交集应为 0 码：\n$conflict", conflict.contains("共 0 码"))
    }

    @Test
    fun sanfen_all_five_actions_execute_safely_without_quant_index() {
        val sanfenDraws = listOf(
            Draw(Lottery.SANFEN, "20261119001", "2026-11-19 00:03:00", listOf(1, 2, 3, 4, 5, 6, 7), emptyList(), emptyList()),
            Draw(Lottery.SANFEN, "20261119002", "2026-11-19 00:06:00", listOf(1, 2, 9, 10, 11, 12, 19), emptyList(), emptyList()),
            Draw(Lottery.SANFEN, "20261119003", "2026-11-19 00:09:00", listOf(1, 8, 9, 10, 11, 12, 2), emptyList(), emptyList()),
        )
        val sanfenCut = Cut(DrawSeries.build(Lottery.SANFEN, sanfenDraws), 3)

        val catalogOut = tool.execute(sanfenCut, JSONObject("""{"action": "catalog"}"""))
        val statsOut = tool.execute(sanfenCut, JSONObject("""{"action": "stats", "subjects": ["红波", "鼠"], "windows": [0, 3]}"""))
        val trendOut = tool.execute(sanfenCut, JSONObject("""{"action": "trend", "count": 3}"""))
        val relOut = tool.execute(sanfenCut, JSONObject("""{"action": "relation", "type": "follow", "a": "鼠", "b": "全部生肖", "window": 3}"""))
        val condOut = tool.execute(sanfenCut, JSONObject("""{"action": "combos", "conditions": [["红波"], ["单"]], "window": 3}"""))
        val lxOut = tool.execute(sanfenCut, JSONObject("""{"action": "combos", "combo_mode": "lianxiao", "objects": ["马", "蛇"], "window": 3}"""))

        for (out in listOf(catalogOut, statsOut, trendOut, relOut, condOut, lxOut)) {
            assertNoForbiddenTerms(out)
            assertTrue(out.isNotBlank())
        }
        assertTrue(statsOut, statsOut.contains("全历史(3期)"))
        assertTrue(condOut, condOut.contains("2/3"))
    }

    @Test
    fun combos_validation_and_english_output() {
        val series = TestData.specials(1, 2, 3)
        val cut = Cut(series, series.draws.size)

        // 连码个数越界 / 重复 / 号码越界
        assertThrows(IllegalArgumentException::class.java) {
            tool.execute(cut, JSONObject("""{"action": "combos", "combo_mode": "lianma", "objects": [1]}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            tool.execute(cut, JSONObject("""{"action": "combos", "combo_mode": "lianma", "objects": [1, 2, 3, 4]}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            tool.execute(cut, JSONObject("""{"action": "combos", "combo_mode": "lianma", "objects": [1, 1]}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            tool.execute(cut, JSONObject("""{"action": "combos", "combo_mode": "lianma", "objects": [1, 50]}"""))
        }

        // 连肖个数越界 / 重复 / 非法生肖
        assertThrows(IllegalArgumentException::class.java) {
            tool.execute(cut, JSONObject("""{"action": "combos", "combo_mode": "lianxiao", "objects": ["鼠"]}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            tool.execute(cut, JSONObject("""{"action": "combos", "combo_mode": "lianxiao", "objects": ["鼠", "牛", "虎", "兔", "龙", "蛇"]}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            tool.execute(cut, JSONObject("""{"action": "combos", "combo_mode": "lianxiao", "objects": ["鼠", "鼠"]}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            tool.execute(cut, JSONObject("""{"action": "combos", "combo_mode": "lianma", "objects": [[], [1, 2]]}"""))
        }

        // 英文输出全动作检查无禁用词与条件组 OR 分隔
        for (req in listOf(
            """{"action": "catalog"}""",
            """{"action": "stats", "subjects": ["红波", "鼠"], "windows": [3]}""",
            """{"action": "trend", "count": 2}""",
            """{"action": "trend", "type": "zodiac", "count": 2}""",
            """{"action": "relation", "type": "follow", "a": "鼠", "b": "全部生肖", "window": 3}""",
            """{"action": "relation", "type": "cooccur", "a": "鼠", "b": "全部生肖", "pos": "7码", "window": 3}""",
            """{"action": "relation", "type": "repeat", "a": "全部生肖", "pos": "7码", "window": 3}""",
            """{"action": "relation", "type": "switch", "subjects": ["单", "双"], "window": 3}""",
            """{"action": "combos", "conditions": [["红波", "蓝波"], ["单"]], "window": 3}""",
            """{"action": "combos", "combo_mode": "lianma", "objects": [40, 41], "window": 3}""",
            """{"action": "combos", "combo_mode": "lianxiao", "objects": ["马", "蛇"], "window": 3}""",
        )) {
            val enOut = tool.execute(cut, JSONObject(req), Lang.EN)
            assertNoForbiddenTerms(enOut)
            assertTrue(enOut.isNotBlank())
            if (req.contains("红波")) {
                assertFalse("英文输出不应出现中文「或」：\n$enOut", enOut.contains(" 或 "))
            }
        }
    }
}
