package com.celue.ai.ai

import com.celue.ai.lottery.Lottery
import com.celue.ai.quant.Issue
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 系统提示词保持固定不变（便于提示缓存）；当前时间放在每条用户消息前的隐藏块里。 */
object SystemPrompt {
    private val FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm EEEE", Locale.US)

    /** 每条用户消息前附带的上下文（界面不显示）：当前时间，以及各彩种这一回合的推演截止期和目标期。 */
    fun contextLine(
        now: LocalDateTime = LocalDateTime.now(),
        cutoffs: Map<Lottery, String> = emptyMap(),
    ): String {
        val head = "[Now: ${now.format(FMT)}]"
        val parts = Lottery.entries.mapNotNull { l ->
            cutoffs[l]?.let { c -> "${l.code} $c (target ${Issue(c, l).next().text})" }
        }
        return if (parts.isEmpty()) head else "$head[Cutoff: ${parts.joinToString("; ")}]"
    }
}
