package com.celue.ai.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveGateTest {

    @Test
    fun sealedRejectionsContainOnlyFourBaselineRuleTypes() {
        val names = SaveRejection::class.sealedSubclasses.mapNotNull { it.simpleName }.toSet()
        assertEquals(
            setOf(
                "NoPicks",
                "TooMany",
                "IssueAlreadySaved",
                "StrategyNotFound",
                "WrongLottery",
                "IssueMismatch",
            ),
            names,
        )
    }

    @Test
    fun passesWhenAllFourBaselineRulesAreValid() {
        val facts = validFacts()
        assertTrue("合法预测单应放行", SaveGate.check(facts).isEmpty())

        val allLotteryCompat = validFacts().copy(strategyLottery = "all")
        assertTrue("历史通用彩种策略(all)应兼容放行", SaveGate.check(allLotteryCompat).isEmpty())
    }

    @Test
    fun rejectsEmptyPicksAndPlayLimits() {
        val empty = SaveGate.check(validFacts().copy(picks = Picks()))
        assertTrue("空选号应被 NoPicks 拒绝", empty.any { it is SaveRejection.NoPicks })

        val tooManySpecial = SaveGate.check(validFacts().copy(picks = Picks(special = (1..11).toList())))
        assertTrue(
            "特码超 10 码应被 TooMany 拒绝",
            tooManySpecial.any { it is SaveRejection.TooMany && it.play == "特码" && it.max == 10 && it.actual == 11 },
        )

        val tooManyLianMa = SaveGate.check(
            validFacts().copy(picks = Picks(special = listOf(1), lianMa = (1..7).map { listOf(it, it + 10) })),
        )
        assertTrue(
            "连码超 6 组应被 TooMany 拒绝",
            tooManyLianMa.any { it is SaveRejection.TooMany && it.play == "连码" && it.max == 6 && it.actual == 7 },
        )

        val tooManyLianXiao = SaveGate.check(
            validFacts().copy(picks = Picks(special = listOf(1), lianXiao = (1..7).map { listOf("鼠", "牛") })),
        )
        assertTrue(
            "连肖超 6 组应被 TooMany 拒绝",
            tooManyLianXiao.any { it is SaveRejection.TooMany && it.play == "连肖" && it.max == 6 && it.actual == 7 },
        )
    }

    @Test
    fun rejectsDuplicatePredictionForSameLotteryAndIssue() {
        val rej = SaveGate.check(validFacts().copy(existingPredictionId = 888L))
        assertEquals(1, rej.size)
        assertTrue(rej.single() is SaveRejection.IssueAlreadySaved)
        assertEquals(888L, (rej.single() as SaveRejection.IssueAlreadySaved).predictionId)
    }

    @Test
    fun rejectsMissingStrategyVersionDisabledOrWrongLottery() {
        val missingStrat = SaveGate.check(validFacts().copy(strategyExists = false))
        assertTrue(
            "策略不存在应被 StrategyNotFound 拒绝",
            missingStrat.any { it is SaveRejection.StrategyNotFound && it.strategyId == 100L },
        )

        val missingVer = SaveGate.check(validFacts().copy(versionExists = false, version = 9))
        assertTrue(
            "策略版本不存在应被 StrategyNotFound 拒绝",
            missingVer.any { it is SaveRejection.StrategyNotFound && it.strategyId == 100L && it.version == 9 },
        )

        val disabledStrat = SaveGate.check(validFacts().copy(strategyDisabled = true))
        assertTrue(
            "已停用策略应被 StrategyNotFound 拒绝",
            disabledStrat.any { it is SaveRejection.StrategyNotFound && it.strategyId == 100L },
        )

        val wrongLottery = SaveGate.check(validFacts().copy(lottery = "xinao", strategyLottery = "aomen"))
        assertTrue(
            "跨彩种策略应被 WrongLottery 拒绝",
            wrongLottery.any { it is SaveRejection.WrongLottery && it.strategyLottery == "aomen" && it.lottery == "xinao" },
        )
    }

    @Test
    fun rejectsIssueMismatchWhenTargetAdvanced() {
        val rej = SaveGate.check(
            validFacts().copy(
                lottery = "sanfen",
                strategyLottery = "sanfen",
                turnTargetIssue = "20261119002",
                latestTargetIssue = "20261119003",
            ),
        )
        assertEquals(1, rej.size)
        val mismatch = rej.single() as SaveRejection.IssueMismatch
        assertEquals("20261119002", mismatch.turnTargetIssue)
        assertEquals("20261119003", mismatch.latestTargetIssue)
    }

    @Test
    fun returnsAllApplicableBaselineViolationsAtOnce() {
        val facts = SaveFacts(
            picks = Picks(special = (1..11).toList()),
            lottery = "xinao",
            strategyId = 100L,
            version = 1,
            strategyExists = true,
            versionExists = true,
            strategyDisabled = false,
            strategyLottery = "aomen",
            existingPredictionId = 555L,
            turnTargetIssue = "2026315",
            latestTargetIssue = "2026316",
        )
        val rej = SaveGate.check(facts)
        assertEquals(4, rej.size)
        assertTrue(rej.any { it is SaveRejection.TooMany })
        assertTrue(rej.any { it is SaveRejection.WrongLottery })
        assertTrue(rej.any { it is SaveRejection.IssueAlreadySaved })
        assertTrue(rej.any { it is SaveRejection.IssueMismatch })
    }

    private fun validFacts() = SaveFacts(
        picks = Picks(
            special = listOf(1, 7, 13),
            lianMa = listOf(listOf(4, 5)),
            lianXiao = listOf(listOf("鼠", "牛")),
        ),
        lottery = "xinao",
        strategyId = 100L,
        version = 1,
        strategyExists = true,
        versionExists = true,
        strategyDisabled = false,
        strategyLottery = "xinao",
        existingPredictionId = null,
        turnTargetIssue = "2026316",
        latestTargetIssue = "2026316",
    )
}
