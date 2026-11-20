package com.celue.ai.ai

import com.celue.ai.i18n.Lang
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.Assert.assertEquals
import org.junit.Test

class ToolArgsLineTest {
    private fun json(s: String) = ObjectMapper().readTree(s)

    @Test fun chineseLine() {
        assertEquals("新澳 · 统计 · 2 条提醒 · 12 字", toolArgsLine(json("""{"lottery":"xinao","action":"stats","reminders":["a","b"],"reason":"十二个字的修改原因说明了"}"""), Lang.ZH))
    }

    @Test fun englishLineHasNoChinese() {
        val line = toolArgsLine(json("""{"lottery":"sanfen","action":"combos","delete_reminder_ids":[1],"basis":{},"strategy_id":7}"""), Lang.EN)
        assertEquals("Sanfen · combos · retire 1 reminders · basis · #7", line)
    }

    @Test fun allActiveActionsResolveInZhAndEn() {
        val actions = listOf(
            "catalog", "stats", "trend", "relation", "combos",
            "follow", "cooccur", "repeat", "switch", "list", "view",
            "create", "revise", "write",
        )
        for (act in actions) {
            val zh = toolArgsLine(json("""{"action":"$act","strategy_id":26,"version":1}"""), Lang.ZH)
            val en = toolArgsLine(json("""{"action":"$act","strategy_id":26,"version":1}"""), Lang.EN)
            org.junit.Assert.assertTrue("ZH action $act missing translation: $zh", zh.contains("#26") && !zh.startsWith(" ·"))
            org.junit.Assert.assertTrue("EN action $act missing translation: $en", en.contains("#26") && !en.startsWith(" ·"))
        }
        assertEquals("统计 · #26 · 1", toolArgsLine(json("""{"action":"stats","strategy_id":26,"version":1}"""), Lang.ZH))
        assertEquals("stats · #26 · 1", toolArgsLine(json("""{"action":"stats","strategy_id":26,"version":1}"""), Lang.EN))
    }

    @Test fun v6ResetArgsResolveCleanly() {
        val zhReview = toolArgsLine(
            json("""{"action":"write","prediction_id":9,"reminders":["注意重号"],"delete_reminder_ids":[3,4]}"""),
            Lang.ZH,
        )
        org.junit.Assert.assertTrue(zhReview, zhReview.contains("#9"))
        org.junit.Assert.assertTrue(zhReview, zhReview.contains("1 条提醒") && zhReview.contains("停用 2 条"))

        val zhPred = toolArgsLine(
            json("""{"lottery":"xinao","expect":"2026316","strategy_id":5,"version":2,"basis":"特码看热肖连码防连号"}"""),
            Lang.ZH,
        )
        org.junit.Assert.assertTrue(zhPred, zhPred.contains("新澳") && zhPred.contains("2026316") && zhPred.contains("#5") && zhPred.contains("10 字"))
    }
}
