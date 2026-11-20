package com.celue.ai.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MsgTest {
    private val placeholder = Regex("\\{\\d+}")

    /** 每张表的键一样多、一样名，同一条消息的占位符一致；加新语言时这条测试会告诉你漏了哪条。 */
    @Test fun tablesComplete() {
        val zh = MsgZh.table
        for ((lang, table) in Msg.tables) {
            assertEquals("${lang} 缺：${zh.keys - table.keys}，多：${table.keys - zh.keys}", zh.keys, table.keys)
            for ((k, v) in table) assertEquals("$lang $k 的占位符", placeholder.findAll(zh[k]!!).map { it.value }.toSet(), placeholder.findAll(v).map { it.value }.toSet())
        }
    }

    @Test fun fillsArguments() {
        assertEquals("复盘 #5", Msg.t(Lang.ZH, "t.s.review", 5))
        assertEquals("Review #5", Msg.t(Lang.EN, "t.s.review", 5))
        assertEquals("输出编号", Msg.t(Lang.ZH, "t.what.id"))
        assertEquals("output id", Msg.t(Lang.EN, "t.what.id"))
        assertEquals("检索关键词", Msg.t(Lang.ZH, "t.what.query"))
        assertEquals("search query", Msg.t(Lang.EN, "t.what.query"))
    }

    @Test fun englishTableHasNoDisclaimerWords() {
        for (v in MsgEn.table.values) for (w in listOf("random", "probabilit", "luck", "chance", "risk")) assertFalse("$w in: $v", v.lowercase().contains(w))
        for (v in MsgZh.table.values) for (w in listOf("随机", "概率", "运气", "风险")) assertFalse("$w in: $v", v.contains(w))
    }

    @Test fun stepLabels() {
        assertEquals("condition group 1 [红波 or 绿波]", Labels.step("条件第 1 组 [红波 或 绿波]", Lang.EN))
        assertEquals("kill: listed numbers", Labels.step("杀号 指定号码", Lang.EN))
        assertEquals("kill: 遗漏(特码) < 3", Labels.step("杀号 遗漏(特码) < 3", Lang.EN))
        assertEquals("条件第 1 组 [红波 或 绿波]", Labels.step("条件第 1 组 [红波 或 绿波]", Lang.ZH))
        assertTrue(Labels.trendHeader("波色", Lang.EN).isNotBlank())
    }
}
