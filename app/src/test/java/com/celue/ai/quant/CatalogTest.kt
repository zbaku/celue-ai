package com.celue.ai.quant

import com.celue.ai.i18n.Lang
import com.celue.ai.lottery.NumberRules
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class CatalogTest {
    private val catalog = Catalog(TestData.rules)

    private fun refs(vararg groups: List<String>) = groups.map { g -> g.map { PureCondRef.parse(it) } }
    private fun apply(vararg groups: List<String>, lang: Lang = Lang.ZH) =
        catalog.applyPure(refs(*groups), 2026, lang)

    @Test fun orWithinAndAcross() {
        assertEquals(setOf(1, 2, 3, 4, 7, 8, 9), apply(listOf("红波", "蓝波"), listOf("0头")).numbers)
    }

    @Test fun orSeparatorRespectsLang() {
        val zh = apply(listOf("红波", "蓝波"), lang = Lang.ZH)
        val en = apply(listOf("红波", "蓝波"), lang = Lang.EN)
        assertEquals("[红波 或 蓝波]", zh.steps.single().first)
        assertEquals("[红波 OR 蓝波]", en.steps.single().first)
    }

    @Test fun notIsComplement() {
        assertEquals(PureCondRef("红波", true), PureCondRef.parse("非红波"))
        assertEquals(setOf(3, 4, 5, 6, 9), apply(listOf("非红波"), listOf("0头")).numbers)
    }

    @Test fun zodiacPairWithHeadTailWave() {
        val r = apply(listOf("牛鼠合"), listOf("0头", "1头"), listOf("2尾", "3尾"), listOf("蓝波"))
        assertTrue(r.numbers.isEmpty())
        assertEquals(4, r.steps[1].second)
        assertEquals(0, r.steps[2].second)
    }

    @Test fun zodiacPairNonEmpty() {
        assertEquals(setOf(6), apply(listOf("牛鼠合"), listOf("0头"), listOf("绿波")).numbers)
    }

    @Test fun emptyIntersectionStaysEmpty() {
        val r = apply(listOf("单"), listOf("双"))
        assertTrue(r.numbers.isEmpty())
        assertEquals(0, r.steps[1].second)
    }

    @Test fun noConditionIsAll() {
        val r = apply()
        assertEquals((1..49).toSet(), r.numbers)
        assertTrue(r.steps.isEmpty())
    }

    @Test fun unknownCategory() {
        assertFalse(catalog.isKnown("红色"))
        assertNull(catalog.numbers("红色", 2026))
        assertTrue(catalog.isKnown("红波") && catalog.isKnown("鼠") && catalog.isKnown("金"))
    }

    @Test fun lunarBoundaryRat() {
        assertEquals(setOf(6, 18, 30, 42), catalog.numbers("鼠", NumberRules.lunarYear(LocalDate.of(2026, 2, 16))))
        assertEquals(setOf(7, 19, 31, 43), catalog.numbers("鼠", NumberRules.lunarYear(LocalDate.of(2026, 2, 17))))
    }

    @Test fun catalogHas52PlusZodiacWuxing() {
        val byGroup = catalog.groups.toMap()
        assertEquals(
            listOf("单双", "大小", "尾数", "头数", "波色", "合单双", "合大小", "尾大小", "大小单双", "波色单双", "家禽野兽", "六合", "六冲", "生肖", "五行"),
            catalog.groups.map { it.first },
        )
        val fiftyTwo = catalog.fixedCategoryNames
        assertEquals(52, fiftyTwo.size)
        assertEquals(TestData.rules.categoryNames(), fiftyTwo.toSet())
        assertEquals(12, byGroup["生肖"]!!.size)
        assertEquals(listOf("金", "木", "水", "火", "土"), byGroup["五行"])
    }

    @Test fun dimensionIncludesSumBigSmall() {
        assertEquals(com.celue.ai.lottery.Dimension.SUM_BIG_SMALL, com.celue.ai.lottery.Dimension.of("合数大小"))
        val v = TestData.rules.valueOf(com.celue.ai.lottery.Dimension.SUM_BIG_SMALL, 1, LocalDate.of(2026, 6, 1))
        assertTrue(v in listOf("合大", "合小"))
    }

    @Test fun wuxingByTable() {
        val table = JSONObject(File("src/main/assets/wuxing.json").readText()).getJSONObject("对照表")
        val arr = table.getJSONObject("1996").getJSONObject("金").getJSONArray("numbers")
        val expected = (0 until arr.length()).map { arr.getInt(it) }.toSet()
        assertEquals(expected, catalog.numbers("金", 2026))
    }

    @Test fun ballInUsesZodiacLabelForZodiacCategories() {
        assertTrue(catalog.ballIn("家禽", 13, "马", 2026))
        assertTrue(catalog.ballIn("红波", 1, "马", 2026))
        // 2026 年按规则 7 是鼠，但历史球以接口标签为准
        assertFalse(catalog.ballIn("鼠", 7, "马", 2026))
        assertTrue(catalog.ballIn("马", 7, "马", 2026))
        assertFalse(catalog.ballIn("红色", 1, "马", 2026))
    }

    @Test fun comboSupportsNumberTokensWithoutPollutingCategoryLookup() {
        assertFalse(catalog.isKnown("02"))
        assertTrue(catalog.isComboTerm("02"))
        assertEquals(setOf(2, 9, 13), apply(listOf("02", "09", "13")).numbers)
        assertEquals(setOf(2, 13), apply(listOf("02", "09", "13"), listOf("非09")).numbers)
    }
}
