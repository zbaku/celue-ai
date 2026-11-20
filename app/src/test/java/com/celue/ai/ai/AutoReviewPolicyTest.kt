package com.celue.ai.ai

import com.celue.ai.data.PredictionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoReviewPolicyTest {
    private fun p(
        id: Long,
        scheme: Int = 2,
        verdict: String? = "punishment",
        status: String = "settled",
        createdAt: Long = 100,
        vendor: String = "anthropic",
        model: String = "claude-opus-5-5",
    ) = PredictionEntity(
        id = id,
        lottery = "sanfen",
        expect = "20261112${300 + id}",
        specialPool = "1,2",
        status = status,
        scheme = scheme,
        verdict = verdict,
        vendorId = vendor,
        model = model,
        createdAt = createdAt,
    )

    @Test
    fun ignoresLegacyScheme1AndUnjudgedScheme2() {
        val legacySettled = p(1, scheme = 1, verdict = null, status = "hit", createdAt = 100)
        val scheme2Unjudged = p(2, scheme = 2, verdict = null, status = "settled", createdAt = 200)
        val scheme2JudgedReward = p(3, scheme = 2, verdict = "reward", status = "settled", createdAt = 300)
        val scheme2JudgedPunishment = p(4, scheme = 2, verdict = "punishment", status = "settled", createdAt = 400)

        val picked = AutoReviewPolicy.pick(
            all = listOf(legacySettled, scheme2Unjudged, scheme2JudgedReward, scheme2JudgedPunishment),
            reviewed = emptySet(),
            attempted = emptySet(),
            since = 0,
        )

        assertEquals("只挑 scheme=2 且 verdict != null 的单", listOf(4L, 3L), picked.map { it.id })
    }

    @Test
    fun picksSettledUnreviewedNewSinceNewestFirstAtMostThree() {
        val all = listOf(
            p(1, scheme = 2, verdict = "reward", createdAt = 100),
            p(2, scheme = 2, verdict = "punishment", createdAt = 200),
            p(3, scheme = 2, verdict = null, createdAt = 300), // 未判定
            p(4, scheme = 2, verdict = "punishment", createdAt = 400),
            p(5, scheme = 2, verdict = "reward", createdAt = 500),
            p(6, scheme = 2, verdict = "punishment", createdAt = 600),
            p(7, scheme = 2, verdict = "punishment", createdAt = 50),
        )
        val picked = AutoReviewPolicy.pick(all, reviewed = setOf(5L), attempted = setOf(2L), since = 90)
        // 7 早于开关打开；3 没判定；5 已复盘；2 自动试过
        assertEquals(listOf(6L, 4L, 1L), picked.map { it.id })
        assertEquals(listOf(6L), AutoReviewPolicy.pick(all, setOf(5L), setOf(2L), since = 90, limit = 1).map { it.id })
    }

    @Test
    fun reviewerIsTheModelThatMadeThePredictionWhenItStillHasAKey() {
        val keys = setOf("anthropic", "deepseek")
        assertEquals("anthropic" to "claude-opus-5-5", AutoReviewPolicy.reviewer(p(1, createdAt = 1), { it in keys }, "deepseek", "deepseek-v4-pro"))
        assertEquals("deepseek" to "deepseek-v4-pro", AutoReviewPolicy.reviewer(p(1, createdAt = 1, vendor = "kimi"), { it in keys }, "deepseek", "deepseek-v4-pro"))
        assertEquals("deepseek" to "deepseek-v4-pro", AutoReviewPolicy.reviewer(p(1, createdAt = 1, model = ""), { it in keys }, "deepseek", "deepseek-v4-pro"))
        assertNull(AutoReviewPolicy.reviewer(p(1, createdAt = 1, vendor = "kimi"), { it in keys }, "zhipu", "glm-5.1"))
    }

    @Test
    fun vendorIdCompatibilityAllowsBlankFormalAndExcludesMockWithFallbackReviewer() {
        val blankVendor = p(1, createdAt = 100, vendor = "", model = "")
        val formalVendor = p(2, createdAt = 200, vendor = "custom", model = "custom-model")
        val mockVendor = p(3, createdAt = 300, vendor = "mock", model = "mock-model")

        val picked = AutoReviewPolicy.pick(
            all = listOf(blankVendor, formalVendor, mockVendor),
            reviewed = emptySet(),
            attempted = emptySet(),
            since = 0,
        )

        assertEquals(listOf(2L, 1L), picked.map { it.id })

        val keys = setOf("deepseek", "custom")
        assertEquals(
            "deepseek" to "deepseek-v4-pro",
            AutoReviewPolicy.reviewer(blankVendor, { it in keys }, "deepseek", "deepseek-v4-pro"),
        )
        assertEquals(
            "custom" to "custom-model",
            AutoReviewPolicy.reviewer(formalVendor, { it in keys }, "deepseek", "deepseek-v4-pro"),
        )
    }

    @Test
    fun orphanAutoReviewedWithoutDbReviewRemainsEligibleForRetry() {
        val orphanPred = p(10L, scheme = 2, verdict = "miss", createdAt = 500)
        val reviewedPred = p(11L, scheme = 2, verdict = "hit", createdAt = 400)
        val reviewed = setOf(11L)
        val attemptedFromSettings = setOf(10L, 11L)

        val validAttempted = AutoReviewPolicy.validAttempted(attemptedFromSettings, reviewed)
        val picked = AutoReviewPolicy.pick(
            all = listOf(orphanPred, reviewedPred),
            reviewed = reviewed,
            attempted = validAttempted,
            since = 0L,
        )
        assertEquals("仅标记了 autoReviewed 但无复盘记录的孤儿预测单必须允许自动重试", listOf(10L), picked.map { it.id })
    }
}
