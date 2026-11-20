package com.celue.ai.workflow

sealed interface SaveRejection {
    data object NoPicks : SaveRejection
    data class TooMany(val play: String, val max: Int, val actual: Int) : SaveRejection
    data class IssueAlreadySaved(val predictionId: Long) : SaveRejection
    data class StrategyNotFound(val strategyId: Long, val version: Int) : SaveRejection
    data class WrongLottery(val strategyLottery: String, val lottery: String) : SaveRejection
    data class IssueMismatch(val turnTargetIssue: String, val latestTargetIssue: String) : SaveRejection
}

data class SaveFacts(
    val picks: Picks,
    val lottery: String,
    val strategyId: Long,
    val version: Int,
    val strategyExists: Boolean = true,
    val versionExists: Boolean = true,
    val strategyDisabled: Boolean = false,
    val strategyLottery: String? = null,
    val existingPredictionId: Long? = null,
    val turnTargetIssue: String = "",
    val latestTargetIssue: String = "",
)

/**
 * 预测入库 4 条数据防错底线：
 * 1. 号码非空与玩法数量上限（特码 ≤ 10、连码 ≤ 6 组、连肖 ≤ 6 组）；
 * 2. 同彩种同期仅一单；
 * 3. 策略及版本存在、未停用且归属匹配当前彩种；
 * 4. 期号对齐（防止开奖跨期推进后误存旧推演）。
 */
object SaveGate {
    fun check(facts: SaveFacts): List<SaveRejection> {
        val rejections = mutableListOf<SaveRejection>()

        // 1. 号码合法与上限
        if (facts.picks.isEmpty) {
            rejections += SaveRejection.NoPicks
        }
        if (facts.picks.special.size > PicksParser.MAX_SPECIAL) {
            rejections += SaveRejection.TooMany("特码", PicksParser.MAX_SPECIAL, facts.picks.special.size)
        }
        if (facts.picks.lianMa.size > PicksParser.MAX_LIAN_MA) {
            rejections += SaveRejection.TooMany("连码", PicksParser.MAX_LIAN_MA, facts.picks.lianMa.size)
        }
        if (facts.picks.lianXiao.size > PicksParser.MAX_LIAN_XIAO) {
            rejections += SaveRejection.TooMany("连肖", PicksParser.MAX_LIAN_XIAO, facts.picks.lianXiao.size)
        }

        // 2. 同彩种同期一单
        if (facts.existingPredictionId != null) {
            rejections += SaveRejection.IssueAlreadySaved(facts.existingPredictionId)
        }

        // 3. 策略归属存在
        if (!facts.strategyExists || !facts.versionExists || facts.strategyDisabled) {
            rejections += SaveRejection.StrategyNotFound(facts.strategyId, facts.version)
        } else if (
            facts.strategyLottery != null &&
            facts.strategyLottery != "all" &&
            facts.strategyLottery != facts.lottery
        ) {
            rejections += SaveRejection.WrongLottery(strategyLottery = facts.strategyLottery, lottery = facts.lottery)
        }

        // 4. 期号对齐
        if (
            facts.turnTargetIssue.isNotBlank() &&
            facts.latestTargetIssue.isNotBlank() &&
            facts.turnTargetIssue != facts.latestTargetIssue
        ) {
            rejections += SaveRejection.IssueMismatch(
                turnTargetIssue = facts.turnTargetIssue,
                latestTargetIssue = facts.latestTargetIssue,
            )
        }

        return rejections
    }
}
