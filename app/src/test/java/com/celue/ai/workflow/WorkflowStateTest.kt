package com.celue.ai.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowStateTest {

    @Test
    fun consecutiveMissesTrackHistoryWithoutMustSwitch() {
        val s0 = WorkflowStateMath.fold(emptyList())
        assertEquals(0, s0.losingStreak)
        assertFalse(s0.mustSwitch)
        assertFalse(s0.requiresDiagnosis)
        assertNull(s0.originalStrategyId)

        // 1 次未命中 -> streak = 1, mustSwitch = false, requiresDiagnosis = false
        val s1 = WorkflowStateMath.fold(listOf(
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 101L),
        ))
        assertEquals(1, s1.losingStreak)
        assertFalse(s1.mustSwitch)
        assertFalse(s1.requiresDiagnosis)
        assertEquals(101L, s1.originalStrategyId)

        // 连续多次未命中 -> 绝不触发 mustSwitch，仅置 requiresDiagnosis=true
        val s2 = WorkflowStateMath.fold(listOf(
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 101L),
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 102L),
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 102L),
        ))
        assertEquals(3, s2.losingStreak)
        assertFalse("连败不得再触发强制换策略 mustSwitch", s2.mustSwitch)
        assertTrue("连续未命中应要求完整策略诊断", s2.requiresDiagnosis)
        assertEquals(102L, s2.originalStrategyId)

        // 命中或主动换策略后连败计数归零；NOT_PLAYED 不增加也不清零
        val sNotPlayed = WorkflowStateMath.fold(listOf(
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 101L),
            StateEvent.Observed(DrawOutcome.NOT_PLAYED, strategyId = 101L),
        ))
        assertEquals(1, sNotPlayed.losingStreak)

        val s3 = WorkflowStateMath.fold(listOf(
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 101L),
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 102L),
            StateEvent.Observed(DrawOutcome.ANY_HIT, strategyId = 103L),
        ))
        assertEquals(0, s3.losingStreak)
        assertFalse(s3.mustSwitch)
        assertNull(s3.originalStrategyId)

        val s4 = WorkflowStateMath.fold(listOf(
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 101L),
            StateEvent.Observed(DrawOutcome.NO_HIT, strategyId = 102L),
            StateEvent.Switched,
        ))
        assertEquals(0, s4.losingStreak)
        assertFalse(s4.mustSwitch)
        assertNull(s4.originalStrategyId)

        // 兼容历史 reward/punishment 字符串解析
        assertEquals(DrawOutcome.ANY_HIT, WorkflowStateMath.outcomeFromVerdictText("reward"))
        assertEquals(DrawOutcome.NO_HIT, WorkflowStateMath.outcomeFromVerdictText("punishment"))
        assertEquals(DrawOutcome.ANY_HIT, WorkflowStateMath.outcomeFromVerdictText("hit"))
        assertEquals(DrawOutcome.NO_HIT, WorkflowStateMath.outcomeFromVerdictText("miss"))
    }
}
