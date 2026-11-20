package com.celue.ai.workflow

@Deprecated("仅作 Migration6To7 历史 v6->v7 数据迁移兼容接口；运行时与主链路严禁使用")
enum class Verdict { REWARD, PUNISHMENT }

data class LotteryState(
    val losingStreak: Int = 0,
    /**
     * 遗留 DB 列兼容保留，运行时始终为 false：不再存在连续失利自动/强制换策略。
     * （仅 Migration6To7 历史升级路径会按原始 v6->v7 逻辑折叠写入旧库列，运行时忽略该字段。）
     */
    val mustSwitch: Boolean = false,
    val originalStrategyId: Long? = null,
) {
    /** 连续未命中（>= 2 期）：历史诊断信号，触发完整策略诊断与重新决策（允许自主选择 KEEP）。 */
    val requiresDiagnosis: Boolean get() = losingStreak >= 2
}

sealed interface StateEvent {
    /** 运行时结算事件：不产生强制换策略。 */
    data class Observed(val outcome: DrawOutcome, val strategyId: Long) : StateEvent

    @Deprecated("仅作 Migration6To7 历史 v6->v7 数据迁移兼容；运行时请使用 Observed")
    data class Judged(val verdict: Verdict, val strategyId: Long) : StateEvent

    data object Switched : StateEvent
}

object WorkflowStateMath {
    fun outcomeFromVerdictText(verdict: String?): DrawOutcome? = when (verdict?.trim()?.lowercase()) {
        "hit", "win", "reward" -> DrawOutcome.ANY_HIT
        "miss", "loss", "punishment" -> DrawOutcome.NO_HIT
        "not_played" -> DrawOutcome.NOT_PLAYED
        else -> null
    }

    @Suppress("DEPRECATION")
    fun fold(events: List<StateEvent>): LotteryState {
        var streak = 0
        var legacyMustSwitch = false
        var lastMissStrategyId: Long? = null

        for (e in events) {
            when (e) {
                is StateEvent.Switched -> {
                    streak = 0
                    legacyMustSwitch = false
                    lastMissStrategyId = null
                }
                is StateEvent.Observed -> {
                    when (e.outcome) {
                        DrawOutcome.ANY_HIT -> {
                            streak = 0
                            legacyMustSwitch = false
                            lastMissStrategyId = null
                        }
                        DrawOutcome.NO_HIT -> {
                            streak += 1
                            lastMissStrategyId = e.strategyId
                        }
                        DrawOutcome.NOT_PLAYED -> Unit
                    }
                }
                is StateEvent.Judged -> {
                    // 仅用于保持 Migration6To7 历史 v6->v7 数据转换原始行为
                    when (e.verdict) {
                        Verdict.REWARD -> {
                            streak = 0
                            legacyMustSwitch = false
                            lastMissStrategyId = null
                        }
                        Verdict.PUNISHMENT -> {
                            streak += 1
                            legacyMustSwitch = streak >= 2
                            lastMissStrategyId = e.strategyId
                        }
                    }
                }
            }
        }

        return LotteryState(
            losingStreak = streak,
            mustSwitch = legacyMustSwitch,
            originalStrategyId = lastMissStrategyId,
        )
    }
}
