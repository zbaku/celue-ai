package com.celue.ai.ai

import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.DrawSeries
import com.celue.ai.quant.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class TurnContextTest {

    @Test fun contextLineShowsCutoffAndTarget() {
        val line = SystemPrompt.contextLine(
            LocalDateTime.parse("2026-11-12T21:31:00"),
            mapOf(Lottery.XINAO to "2026315", Lottery.SANFEN to "20261112480"),
        )
        assertEquals("[Now: 2026-11-12 21:31 Thursday][Cutoff: xinao 2026315 (target 2026316); sanfen 20261112480 (target 20261113001)]", line)
        assertFalse(line, Regex("[\\u4e00-\\u9fff]").containsMatchIn(line))
    }

    @Test fun seriesStopsAtCutoff() {
        val raw = TestData.csv("xinao", Lottery.XINAO)
        val fakes = (316..318).map { TestData.draw("2026$it", "2026-11-${it - 304}", 1, 2, 3, 4, 5, 6, 7) }
        val all = SeriesWindow.at(raw + fakes, "2026315", 3000)
        assertEquals("2026315", all.last().expect)
        assertEquals(730, all.size)
        assertEquals(all.map { it.expect }.sorted(), all.map { it.expect })
        val window = SeriesWindow.at(raw + fakes, "2026315", 100)
        assertEquals(100, window.size)
        assertEquals("2026315", window.last().expect)
        assertEquals("2026315", DrawSeries.build(Lottery.XINAO, window).draws.last().issue.text)
    }

    @Test fun authorNamesVendorAndModel() {
        assertEquals("ai:custom/mock-model", TurnContext(1, "custom", "mock-model", emptyMap()).author())
    }
}
