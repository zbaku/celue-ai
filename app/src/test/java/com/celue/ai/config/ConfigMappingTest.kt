package com.celue.ai.config

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ConfigMappingTest {

    private val config = StrategyConfigs.parse(File("src/main/assets/config/strategy.json").readText())

    @Test fun contextLimits() {
        val b = config.contextBudget()
        assertEquals(32_000, b.maxInputTokens)
        assertEquals(200, b.summaryTargetChars)
        assertEquals(5, b.recentRounds)
        assertEquals(32_000, config.toolOutputMaxChars())
        assertEquals(5, config.memoryTopK())
    }
}
