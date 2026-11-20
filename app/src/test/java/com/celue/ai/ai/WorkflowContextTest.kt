package com.celue.ai.ai

import com.celue.ai.lottery.Lottery
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class WorkflowContextTest {

    @Test
    fun contextLineIncludesNowAndCutoffsWithoutWorkflowLeak() {
        val line = SystemPrompt.contextLine(
            now = LocalDateTime.of(2026, 11, 16, 12, 0),
            cutoffs = mapOf(Lottery.XINAO to "2026045"),
        )
        assertTrue(line.contains("[Now: 2026-11-16 12:00"))
        assertTrue(line.contains("[Cutoff: xinao 2026045 (target 2026046)]"))
        assertFalse(line.contains("[Workflow:"))
        assertFalse(line.contains("losing_streak"))
        assertFalse(line.contains("hard_rules"))
    }
}
