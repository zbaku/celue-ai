package com.celue.ai.ui.chat

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.celue.ai.R
import com.celue.ai.data.PredictionEntity
import com.celue.ai.ui.theme.DarkTokens
import com.celue.ai.ui.theme.LightTokens
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PredictionCardCombinationTest {

    private fun appContext(locale: Locale): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        return base.createConfigurationContext(cfg)
    }

    private fun workflowPrediction(
        combinationId: Long? = null,
        basisStrategy: String = "",
        basisSpecial: String = "",
        basisJudgement: String = "近 30 期绿波连开 2 期后红蓝波切换频繁，结合 2/4/6 尾回补挑出均衡 6 码。",
    ): PredictionEntity {
        val picks = Picks(
            special = listOf(1, 9, 13, 25),
            lianMa = listOf(listOf(1, 9)),
            lianXiao = listOf(listOf("龙", "鼠")),
        )
        return PredictionEntity(
            id = 101L,
            lottery = "xinao",
            expect = "2026021",
            strategyId = 1L,
            strategyVersion = 2,
            combinationId = combinationId,
            scheme = 2,
            picksJson = PicksParser.toJson(picks),
            specialPool = "1,9,13,25",
            basisStrategy = basisStrategy,
            basisSpecial = basisSpecial,
            basisJudgement = basisJudgement,
            vendorId = "mock",
            model = "claude-sonnet",
            createdAt = 1_700_000_000_000L,
        )
    }

    private fun readSource(relativePath: String): String {
        val candidates = listOf(File(relativePath), File("app/$relativePath"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("Source file not found: $relativePath")
    }

    @Test
    fun `new prediction with only basisJudgement omits redundant judgement prefix and combo provenance`() {
        val zhCtx = appContext(Locale.SIMPLIFIED_CHINESE)
        val enCtx = appContext(Locale.US)
        val p = workflowPrediction(combinationId = null)

        val entries = basisEntries(p)
        assertEquals(1, entries.size)
        assertNull(entries[0].labelRes)
        assertEquals(p.basisJudgement, entries[0].text)

        val cardData = PredictionCardData(p, "双肖稳健", null, null, null)
        val zhCopy = copyText(zhCtx, cardData, "新澳", "双肖稳健 第 2 版")
        assertTrue(zhCopy.contains("推演依据和逻辑："))
        assertTrue(zhCopy.contains(p.basisJudgement))
        assertFalse("新预测单不应出现冗余「判断：」前缀", zhCopy.contains("判断："))
        assertFalse("新预测单不应输出组合溯源行", zhCopy.contains("组合："))
        assertTrue(zhCopy.contains("01 09 13 25"))
        assertTrue(zhCopy.contains("01·09"))
        assertTrue(zhCopy.contains("龙-鼠"))

        val enCopy = copyText(enCtx, cardData, "Xinao", "Steady v2")
        assertTrue(enCopy.contains("Deduction Basis:"))
        assertTrue(enCopy.contains(p.basisJudgement))
        assertFalse("New prediction should not emit Judgement prefix", enCopy.contains("Judgement:"))
        assertFalse("New prediction should not emit Combination provenance", enCopy.contains("Combination:"))
    }

    @Test
    fun `legacy prediction with 3-part basis and optional combinationId stays readable without crash`() {
        val zhCtx = appContext(Locale.SIMPLIFIED_CHINESE)
        val enCtx = appContext(Locale.US)
        val legacyThreePart = workflowPrediction(
            combinationId = 12L,
            basisStrategy = "双肖稳健",
            basisSpecial = "龙鼠活跃",
            basisJudgement = "证据充分",
        )

        val entries = basisEntries(legacyThreePart)
        assertEquals(3, entries.size)
        assertEquals(R.string.basis_strategy, entries[0].labelRes)
        assertEquals("双肖稳健", entries[0].text)
        assertEquals(R.string.basis_special, entries[1].labelRes)
        assertEquals("龙鼠活跃", entries[1].text)
        assertEquals(R.string.basis_judgement, entries[2].labelRes)
        assertEquals("证据充分", entries[2].text)

        val zhCopy = copyText(zhCtx, PredictionCardData(legacyThreePart, "双肖稳健", null, null, null), "新澳", "双肖稳健 第 2 版")
        assertTrue(zhCopy.contains("策略：双肖稳健"))
        assertTrue(zhCopy.contains("特码：龙鼠活跃"))
        assertTrue(zhCopy.contains("判断：证据充分"))
        assertFalse("即使历史单含 combinationId 也不再渲染量化组合漏斗文本", zhCopy.contains("组合：#12"))

        val enCopy = copyText(enCtx, PredictionCardData(legacyThreePart, "Steady", null, null, null), "Xinao", "Steady v2")
        assertTrue(enCopy.contains("Strategy: 双肖稳健"))
        assertTrue(enCopy.contains("Special: 龙鼠活跃"))
        assertTrue(enCopy.contains("Judgement: 证据充分"))
        assertFalse(enCopy.contains("Combination: #12"))

        // 局部缺失某一段或 scheme==1 旧单也能安全可读
        val partialLegacy = legacyThreePart.copy(basisSpecial = "", scheme = 1, verdict = null, picksJson = "")
        assertEquals(2, basisEntries(partialLegacy).size)
        val scheme1Copy = copyText(zhCtx, PredictionCardData(partialLegacy, "旧策略", null, null, null), "新澳", "旧策略 第 1 版")
        assertTrue(scheme1Copy.contains("01 09 13 25"))
        assertFalse(scheme1Copy.contains("特码：龙鼠活跃"))
    }

    @Test
    fun `bilingual resources and dark light tokens match simplified workflow`() {
        val zhCtx = appContext(Locale.SIMPLIFIED_CHINESE)
        val enCtx = appContext(Locale.US)

        assertEquals("推演依据和逻辑", zhCtx.getString(R.string.tag_basis))
        assertEquals("Deduction Basis", enCtx.getString(R.string.tag_basis))
        assertEquals("简介与挑法打法", zhCtx.getString(R.string.sec_method))
        assertEquals("Summary & Method", enCtx.getString(R.string.sec_method))
        assertEquals("经验提醒", zhCtx.getString(R.string.wf_review_reminders))
        assertEquals("Experience Reminders", enCtx.getString(R.string.wf_review_reminders))
        assertEquals("使用此策略", zhCtx.getString(R.string.wf_use_strategy))
        assertEquals("Use this strategy", enCtx.getString(R.string.wf_use_strategy))
        assertEquals("详细分析", zhCtx.getString(R.string.sec_detail))
        assertEquals("Detailed analysis", enCtx.getString(R.string.sec_detail))
        assertEquals("改善结论", zhCtx.getString(R.string.sec_conclusion))
        assertEquals("Improvement conclusion", enCtx.getString(R.string.sec_conclusion))

        assertNotNull(DarkTokens.raise)
        assertNotNull(LightTokens.raise)
        assertTrue(DarkTokens.dark && !LightTokens.dark)
    }

    @Test
    fun `ui sources are decoupled from quant Combination RuleParser StrategyShape and card-wrapped reviews`() {
        val cardSrc = readSource("src/main/java/com/celue/ai/ui/chat/PredictionCard.kt")
        assertFalse(cardSrc.contains("com.celue.ai.quant.Combination"))
        assertFalse(cardSrc.contains("combinationStore"))
        assertFalse(cardSrc.contains("WorkflowCombinationSection"))
        assertFalse(cardSrc.contains("diagText"))
        assertFalse(cardSrc.contains("diagOf"))
        assertTrue(cardSrc.contains("var basisExpanded by remember(id)"))
        assertTrue(cardSrc.contains("produceState<PredictionCardData?>(null, id, row?.result, row?.actual, reviewId)"))

        val reviewSrc = readSource("src/main/java/com/celue/ai/ui/strategy/ReviewScreen.kt")
        assertFalse(reviewSrc.contains("GlassCard"))
        assertFalse(reviewSrc.contains("RowGroup"))
        assertFalse(reviewSrc.contains("diagText"))
        assertFalse(reviewSrc.contains("diagOf"))
        assertFalse(reviewSrc.contains("p.rank"))
        assertFalse(reviewSrc.contains("decision"))
        assertFalse(reviewSrc.contains("isWrittenStatus"))
        assertFalse("ReviewScreen 不应再调用 ResultParse.netText", reviewSrc.contains("ResultParse.netText"))
        assertFalse(reviewSrc.contains("客观"))

        val strategySrc = readSource("src/main/java/com/celue/ai/ui/strategy/StrategyScreens.kt")
        assertFalse(strategySrc.contains("RuleParser"))
        assertFalse(strategySrc.contains("RuleParse"))
        assertFalse(strategySrc.contains("StrategyShape"))
        assertFalse(strategySrc.contains("FourItemsPreview"))
        assertFalse(strategySrc.contains("decisionText"))
        assertFalse(strategySrc.contains("wf_legacy_strategy"))
        assertFalse(strategySrc.contains("wf_auto_validation"))
        assertFalse(strategySrc.contains("wf_hard_rules"))
        assertFalse(strategySrc.contains("st.ruleJson != null"))
    }

    @Test
    fun `specialZodiacs deduplicates in rank order and zodiac row precedes special row`() {
        val zodiacs = specialZodiacs(listOf(45, 24, 26, 40, 29, 9, 13, 28, 19, 16), 2026)
        assertEquals(listOf("狗", "羊", "蛇", "兔", "虎", "马", "鼠"), zodiacs)

        val src = readSource("src/main/java/com/celue/ai/ui/chat/PredictionCard.kt")
        val wfStart = src.indexOf("internal fun WorkflowPicksSection")
        val zodiacPos = src.indexOf("if (coveredZodiacs.isNotEmpty())", wfStart)
        val specialPos = src.indexOf("if (picks.special.isNotEmpty())", wfStart)
        assertTrue("生肖胶囊行应位于特码行上方", zodiacPos in 1 until specialPos)
        assertTrue("特码球下方应标注对应生肖", src.indexOf("NumberRules.zodiacOf(num, lunarYear)", specialPos) > specialPos)
    }

    @Test
    fun `copyText and UI remove stock net-score and drag terminology`() {
        val zhCtx = appContext(Locale.SIMPLIFIED_CHINESE)
        val enCtx = appContext(Locale.US)
        val legacyWithNet = workflowPrediction(null).copy(
            scheme = 1,
            verdict = null,
            result = "win",
            netScoreMilli = 46_000L,
            picksJson = "",
        )
        val legacyResult = com.celue.ai.ui.strategy.ResultView(
            netMilli = 46_000L,
            plays = listOf(
                com.celue.ai.ui.strategy.PlayView(
                    play = "special",
                    level = 0,
                    lineCount = 3,
                    hitCount = 1,
                    netMilli = 46_000L,
                    lines = emptyList(),
                ),
            ),
            observation = null,
        )
        val zhCopy = copyText(zhCtx, PredictionCardData(legacyWithNet, "旧策略", null, null, legacyResult), "新澳", "旧策略 第 1 版")
        val enCopy = copyText(enCtx, PredictionCardData(legacyWithNet, "Legacy", null, null, legacyResult), "Xinao", "Legacy v1")
        assertFalse("复制文本不应再输出本期净分", zhCopy.contains("净分"))
        assertFalse("复制文本不应再输出 +46.0 净分", zhCopy.contains("+46.0"))
        assertFalse("English copy should not contain Period net", enCopy.contains("net", ignoreCase = true))
        assertTrue("复制文本应包含命中次数/总组数", zhCopy.contains("1/3"))

        val cardSrc = readSource("src/main/java/com/celue/ai/ui/chat/PredictionCard.kt")
        assertFalse("PredictionCard 不应再渲染最大负贡献", cardSrc.contains("最大负贡献"))
        assertFalse("PredictionCard 不应再渲染本期净分块", cardSrc.contains("R.string.card_net"))
    }
}
