package com.celue.ai.data

import com.celue.ai.ai.Blocks
import com.celue.ai.ai.SBlock
import com.celue.ai.context.ConversationSource
import com.celue.ai.context.StateInput
import com.celue.ai.context.SummaryMessage

/** 从 Room 取摘要输入：消息纯文本（去掉隐藏上下文行）和状态块字段。 */
class RoomConversationSource(private val db: AppDatabase) : ConversationSource {

    override suspend fun messages(sessionId: Long): List<SummaryMessage> =
        db.messages().forSession(sessionId).mapNotNull { m ->
            if (m.role != "user" && m.role != "assistant") return@mapNotNull null
            val text = Blocks.decode(m.blocksJson)
                .filterIsInstance<SBlock.Text>()
                .filter { !it.hidden }
                .joinToString(" ") { it.text }
                .replace(Regex("\\s+"), " ")
                .trim()
            text.takeIf { it.isNotBlank() }?.let { SummaryMessage(m.id, m.role, it, m.createdAt) }
        }

    override suspend fun state(sessionId: Long): StateInput {
        val p = db.predictions().latestForSession(sessionId)
        val strategy = p?.strategyId?.let { db.strategies().get(it) }
        val lottery = p?.lottery ?: strategy?.lottery ?: "xinao"
        val cutoff = db.draws().recent(lottery, 1).firstOrNull()?.expect ?: "—"
        val k = p?.specialPool?.split(",")?.count { it.isNotBlank() }?.takeIf { it > 0 }
        val unresolved = db.predictions().pendingIdsForSession(sessionId).take(5)
            .joinToString("、") { "#$it" }.ifBlank { null }
        return StateInput(
            lottery = lottery,
            cutoff = cutoff,
            strategyId = strategy?.id,
            strategyVersion = p?.strategyVersion,
            k = k,
            unresolved = unresolved,
        )
    }
}
