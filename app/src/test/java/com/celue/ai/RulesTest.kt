package com.celue.ai

import com.celue.ai.lottery.Dimension
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.DrawParsing
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class RulesTest {
    private val rules = NumberRules(
        File("src/main/assets/number_rules.json").readText(),
        File("src/main/assets/wuxing.json").readText(),
    )

    @Test fun zodiacFollowsLunarYear() {
        // 2026 马年：1 = 马，6 = 牛，13 = 马
        assertEquals("马", NumberRules.zodiacOf(1, 2026))
        assertEquals("牛", NumberRules.zodiacOf(6, 2026))
        assertEquals("马", NumberRules.zodiacOf(13, 2026))
        // 春节前还算上一年（2026-02-17 春节）
        assertEquals(2025, NumberRules.lunarYear(LocalDate.of(2026, 2, 16)))
        assertEquals(2026, NumberRules.lunarYear(LocalDate.of(2026, 2, 17)))
        assertEquals("蛇", NumberRules.yearZodiac(2025))
    }

    @Test fun matchesRealDraw2026315() {
        // 新澳 2026315：06,09,25,27,33,22,48 → 牛,狗,马,龙,狗,鸡,羊（接口原值）
        val nums = listOf(6, 9, 25, 27, 33, 22, 48)
        val expect = listOf("牛", "狗", "马", "龙", "狗", "鸡", "羊")
        assertEquals(expect, nums.map { NumberRules.zodiacOf(it, 2026) })
        assertEquals(listOf("绿", "蓝", "蓝", "绿", "绿", "绿", "蓝"), nums.map { rules.wave(it) })
    }

    @Test fun wuxingUsesShiftedYear() {
        // 2026 查 1996 表：金 4,5,12,13…
        assertEquals("金", rules.wuxing(4, 2026))
        assertEquals("水", rules.wuxing(1, 2026))
        assertEquals("火", rules.wuxing(48, 2026))
    }

    @Test fun numberInfo() {
        val i = rules.info(48, LocalDate.of(2026, 11, 12))
        assertEquals("羊", i.zodiac)
        assertEquals("双", i.oddEven)
        assertEquals("大", i.bigSmall)
        assertEquals("4头", i.head)
        assertEquals("8尾", i.tail)
        assertEquals("家禽", i.beast)
        // 当年生肖（马）有 5 个号码，其余 4 个
        assertEquals(listOf(1, 13, 25, 37, 49), rules.numbersOfZodiac("马", LocalDate.of(2026, 11, 12)))
        assertEquals(listOf(6, 18, 30, 42), rules.numbersOfZodiac("牛", LocalDate.of(2026, 11, 12)))
    }

    @Test fun nextExpect() {
        assertEquals("2026316", DrawParsing.nextExpect(Lottery.XINAO, "2026315", "2026-11-11 21:32:32"))
        assertEquals("2027001", DrawParsing.nextExpect(Lottery.XINAO, "2026365", "2026-12-31 21:32:32"))
        assertEquals("20261112063", DrawParsing.nextExpect(Lottery.SANFEN, "20261112062", "2026-11-12 03:03:00"))
        assertEquals("20261113001", DrawParsing.nextExpect(Lottery.SANFEN, "20261112480", "2026-11-12 23:57:00"))
    }

    @Test fun parseAllThreeShapes() {
        val item = """{"expect":"2026315","openTime":"2026-11-11 21:32:32","openCode":"06,09,25,27,33,22,48","wave":"green,blue,blue,green,green,green,blue","zodiac":"牛,狗,馬,龍,狗,雞,羊"}"""
        val a = DrawParsing.parseList(Lottery.XINAO, "[$item]", rules)
        val b = DrawParsing.parseList(Lottery.SANFEN, """{"code":"S00000","data":[$item]}""", rules)
        val c = DrawParsing.parseList(Lottery.AOMEN, """{"result":true,"data":[$item,$item]}""", rules)
        assertEquals(1, a.size); assertEquals(1, b.size); assertEquals(2, c.size)
        val d = a.first()
        assertEquals(48, d.special)
        assertEquals("羊", d.specialZodiac)
        assertEquals(listOf("牛", "狗", "马", "龙", "狗", "鸡", "羊"), d.zodiacs)
        assertEquals("蓝", d.waves[6])
    }

    @Test fun parsePartialLiveDraw() {
        val live = """[{"expect":"2026316","openTime":"2026-11-12 21:32:32","openCode":"06,09,25,,,,","wave":"green,blue,blue,,,,","zodiac":"牛,狗,馬,,,,"}]"""
        val d = DrawParsing.parseList(Lottery.XINAO, live, rules).first()
        assertEquals(3, d.numbers.size)
        assertFalse(d.complete)
    }

    @Test fun settleOnlyBySpecial() {
        val d = Draw(Lottery.XINAO, "2026315", "2026-11-11 21:32:32", listOf(6, 9, 25, 27, 33, 22, 48), listOf("牛", "狗", "马", "龙", "狗", "鸡", "羊"), listOf())
        assertTrue(DrawParsing.isHit("号码", listOf("48", "01"), d, rules))
        assertFalse(DrawParsing.isHit("号码", listOf("06"), d, rules)) // 平码不算
        assertTrue(DrawParsing.isHit("生肖", listOf("马", "羊"), d, rules))
        assertTrue(DrawParsing.isHit("波色", listOf("蓝"), d, rules))
        assertTrue(DrawParsing.isHit("尾数", listOf("8尾"), d, rules))
        assertFalse(DrawParsing.isHit("单双", listOf("单"), d, rules))
        assertEquals("火", DrawParsing.specialValue("五行", d, rules))
    }

    @Test fun dimensionLookup() {
        assertEquals(Dimension.ZODIAC, Dimension.of("生肖"))
    }
}
