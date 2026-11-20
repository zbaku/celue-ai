package com.celue.ai.ai

import com.celue.ai.i18n.Lang
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery

/**
 * 一个用户回合的上下文。cutoffs 是回合开始时各彩种最新已开奖的一期（推演截止期）：
 * 回合里所有工具都只用截止期及以前的数据，中途开了新一期也不掺进来。
 * lang：这一回合回复和工具结果用的语种，按用户这条消息判断。
 */
data class TurnContext(
    val sessionId: Long,
    val vendorId: String,
    val model: String,
    val cutoffs: Map<Lottery, String>,
    val lang: Lang = Lang.ZH,
) {
    /** 写进策略版本、预测单的「谁做的」。 */
    fun author(): String = "ai:$vendorId/$model"
}

/** 工具取数的窗口：期号不晚于截止期的最后 limit 期，按期号升序。同一截止期取到的永远是同一批。 */
object SeriesWindow {
    fun at(all: List<Draw>, cutoff: String, limit: Int): List<Draw> =
        all.filter { it.expect <= cutoff }.sortedBy { it.expect }.takeLast(limit)
}
