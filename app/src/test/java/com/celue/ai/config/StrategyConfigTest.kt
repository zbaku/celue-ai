package com.celue.ai.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StrategyConfigTest {

    private val example = """
        {
          "schemaVersion": 1,
          "context": {
            "maxRoundsBeforeSummary": 5,
            "toolOutputMaxChars": 32000,
            "summaryMaxChars": 200,
            "memoryTopK": 5,
            "maxInputTokens": 32000,
            "maxRecentMessages": 10
          }
        }
    """.trimIndent()

    /** 同样的值：键顺序倒过来、缩进不同。规范化后的哈希必须一样。 */
    private val reordered = """
        {"context":{"maxRecentMessages":10,"maxInputTokens":32000,"memoryTopK":5,"summaryMaxChars":200,"toolOutputMaxChars":32000,"maxRoundsBeforeSummary":5},
        "schemaVersion":1}
    """.trimIndent()

    @Test
    fun parsesExample() {
        val c = StrategyConfigs.parse(example)
        assertEquals(1, c.schemaVersion)
        assertEquals(5, c.context.maxRoundsBeforeSummary)
        assertEquals(32_000, c.context.toolOutputMaxChars)
        assertEquals(200, c.context.summaryMaxChars)
        assertEquals(5, c.context.memoryTopK)
        assertEquals(32_000, c.context.maxInputTokens)
        assertEquals(10, c.context.maxRecentMessages)
    }

    @Test
    fun ignoresLegacyEvAndGameplaysFieldsGracefully() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "ev": { "unitScale": 1000, "multipliers": { "special": 48000 } },
              "gameplays": { "enabled": ["special"], "specialPoolMax": 10 },
              "context": { "maxRoundsBeforeSummary": 5, "toolOutputMaxChars": 32000, "summaryMaxChars": 200, "memoryTopK": 5, "maxInputTokens": 32000, "maxRecentMessages": 10 }
            }
        """.trimIndent()
        val c = StrategyConfigs.parse(legacyJson)
        assertEquals(StrategyConfigs.parse(example), c)
    }

    @Test
    fun canonicalHashIsStableAcrossWhitespaceAndKeyOrder() {
        val a = StrategyConfigs.hash(StrategyConfigs.parse(example))
        val b = StrategyConfigs.hash(StrategyConfigs.parse(reordered))
        assertEquals(64, a.length)
        assertEquals(a, b)
    }

    @Test
    fun configHashChangesWhenAValueChanges() {
        val a = StrategyConfigs.hash(StrategyConfigs.parse(example))
        val b = StrategyConfigs.hash(StrategyConfigs.parse(example.replace("\"memoryTopK\": 5", "\"memoryTopK\": 6")))
        assertNotEquals(a, b)
    }

    @Test
    fun invalidConfigsFailClosed() {
        fun rejects(bad: String) = assertThrows(IllegalArgumentException::class.java) {
            StrategyConfigs.parse(bad)
        }
        rejects(example.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2"))
        rejects(example.replace("\"maxRoundsBeforeSummary\": 5", "\"maxRoundsBeforeSummary\": 0"))
        rejects(example.replace("\"toolOutputMaxChars\": 32000", "\"toolOutputMaxChars\": 0"))
        rejects(example.replace("\"summaryMaxChars\": 200", "\"summaryMaxChars\": -1"))
        rejects(example.replace("\"memoryTopK\": 5", "\"memoryTopK\": 0"))
        rejects(example.replace("\"maxInputTokens\": 32000", "\"maxInputTokens\": 0"))
        rejects(example.replace("\"maxRecentMessages\": 10", "\"maxRecentMessages\": 0"))
    }

    @Test
    fun shippedAssetParses() {
        val text = java.io.File("src/main/assets/config/strategy.json").readText()
        val c = StrategyConfigs.parse(text)
        assertEquals(1, c.schemaVersion)
        assertEquals(32_000, c.context.toolOutputMaxChars)
        assertEquals(5, c.context.memoryTopK)
    }
}
