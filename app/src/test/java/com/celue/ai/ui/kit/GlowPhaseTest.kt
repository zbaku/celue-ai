package com.celue.ai.ui.kit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlowPhaseTest {
    @Test fun goesThereAndBack() {
        assertEquals(0f, glowPhase(0, 16000), 1e-4f)
        assertEquals(1f, glowPhase(16000, 16000), 1e-4f)
        assertEquals(0f, glowPhase(32000, 16000), 1e-4f)
        assertEquals(glowPhase(4000, 16000), glowPhase(28000, 16000), 1e-4f)
    }

    @Test fun easesAndStaysInRange() {
        val mid = glowPhase(8000, 16000)
        assertTrue(mid in 0.5f..1f)
        (0L..64000L step 250).forEach { assertTrue(glowPhase(it, 18000) in 0f..1f) }
    }
}
