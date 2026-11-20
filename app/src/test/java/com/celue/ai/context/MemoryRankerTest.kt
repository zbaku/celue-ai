package com.celue.ai.context

import com.celue.ai.data.MemoryHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRankerTest {

    private fun doc(id: Long, text: String, tags: String = "", at: Long = id) =
        MemoryDoc(id, text, tags.split(",").filter { it.isNotBlank() }, at)

    @Test fun exactPhraseRanksFirst() {
        val items = listOf(
            doc(1, "新澳 遗漏 权重 调整 后 验证段 转正", "新澳,策略"),
            doc(2, "澳门 连肖 覆盖 不足", "澳门"),
            doc(3, "新澳 遗漏 权重 调整", "新澳"),
        )
        val hits = MemoryRanker.rank("新澳 遗漏 权重", items, 5)
        assertEquals(3L, hits.first().id)
        assertEquals(1L, hits[1].id)
        assertTrue(hits[0].score > hits[1].score)
    }

    @Test fun chineseBigramsMatchPartialText() {
        val items = listOf(
            doc(1, "连肖覆盖不足导致验证段净分为负"),
            doc(2, "特码排名靠后，杀号过严"),
            doc(3, "权重调整后回撤仍然超过两成"),
        )
        val hits = MemoryRanker.rank("连肖覆盖", items, 3)
        assertEquals(1L, hits.first().id)
        assertTrue(hits.first().score > 0.0)
    }

    @Test fun tagMatchAddsScore() {
        val items = listOf(
            doc(1, "同一段回测结论", "新澳,特码"),
            doc(2, "同一段回测结论", "澳门,连肖"),
        )
        val hits = MemoryRanker.rank("回测结论", items, 2, tags = listOf("澳门"))
        assertEquals(2L, hits.first().id)
    }

    @Test fun emptyQueryReturnsEmpty() {
        assertEquals(emptyList<MemoryHit>(), MemoryRanker.rank(" ", listOf(doc(1, "x")), 5))
    }

    @Test fun unrelatedExcludedAndLimitApplied() {
        val items = listOf(doc(1, "权重 调整"), doc(2, "权重 回测"), doc(3, "完全无关"))
        val hits = MemoryRanker.rank("权重", items, 1)
        assertEquals(1, hits.size)
        assertEquals(2L, hits.first().id) // 同分按时间倒序
    }

    @Test fun recencyBreaksTies() {
        val items = listOf(doc(1, "权重 回测", at = 10), doc(2, "权重 回测", at = 20))
        assertEquals(2L, MemoryRanker.rank("权重", items, 2).first().id)
    }

    @Test fun latinWordsCaseInsensitive() {
        val items = listOf(doc(1, "EV drawdown gate failed"), doc(2, "other note"))
        val hits = MemoryRanker.rank("ev DRAWDOWN", items, 1)
        assertEquals(1L, hits.first().id)
    }
}
