package com.celue.ai.data

import org.junit.Assert.assertEquals
import org.junit.Test

class QuantCodecTest {

    @Test fun decodesLegacyCombinationPools() {
        val legacyJson = """
            {
              "ruleHash": "abc123",
              "dataVersion": "dv1",
              "cutoffIssue": "2026314",
              "targetIssue": "2026315",
              "steps": [{"label": "条件第 1 组 [红波]", "left": 17, "removed": [3, 4]}],
              "ranking": [{"n": 5, "z": "龙", "total": 1.5, "parts": [1.5], "raw": [null]}],
              "special": [5, 13, 48],
              "numbers": [5, 13, 25, 48],
              "zodiacs": ["龙", "马", "羊"],
              "removedBy": [[3, "杀号"]],
              "gameplay": {"erLian": [["龙", "马"]], "erZhongEr": [[5, 13]]}
            }
        """.trimIndent()

        val pools = QuantCodec.decodePools(legacyJson)
        assertEquals("2026314", pools.cutoffIssue)
        assertEquals("2026315", pools.targetIssue)
        assertEquals(listOf(5, 13, 48), pools.special)
        assertEquals(listOf(5, 13, 25, 48), pools.numbers)
        assertEquals(listOf("龙", "马", "羊"), pools.zodiacs)
        assertEquals(listOf(5, 13, 48), QuantCodec.decodeSpecialPool(legacyJson))
    }

    @Test fun decodesMinimalLegacyJsonWithoutGameplayOrSteps() {
        val minimalJson = """{"special":[1,48]}"""
        val pools = QuantCodec.decodePools(minimalJson)
        assertEquals("", pools.cutoffIssue)
        assertEquals("", pools.targetIssue)
        assertEquals(listOf(1, 48), pools.special)
        assertEquals(emptyList<Int>(), pools.numbers)
        assertEquals(emptyList<String>(), pools.zodiacs)
    }
}
