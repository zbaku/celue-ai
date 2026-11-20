package com.celue.ai.ai

import com.celue.ai.data.MessageEntity

/**
 * 只在「发请求」时按用户回合边界压缩已完成历史回合中的大型工具结果，数据库原文不动。
 * - 当前进行中的用户回合（含所有连续工具调用，不受 3 次限制）完整保留，绝不丢弃或替换成占位文本。
 * - 已完成的历史回合中的大结果（非错误、超过 [MIN_COMPACT_CHARS]）仅当具备有效持久化 `outputId` 时，
 *   才替换为带稳定 `outputId` 的占位提示；没有 `outputId` 时保留原文，避免永久丢失。
 */
object HistoryCompactor {
    const val MIN_COMPACT_CHARS = 400

    /**
     * 识别当前用户回合起点下标：
     * 1. 找到最后一条包含 [SBlock.Text] 的 user 消息，获取其 `turnId` 并回退到该 `turnId` 的首条消息
     *    （既保护同 `turnId` 内多条用户文本前的工具结果，也保留 retry 跨 `turnId` 续接时的原始提问后上下文）；
     * 2. 若历史消息中不存在带正文的用户消息，则按最后一条消息的 `turnId` 边界识别当前回合。
     */
    internal fun currentTurnStartIndex(decoded: List<Pair<MessageEntity, List<SBlock>>>): Int {
        val lastUserTextIdx = decoded.indexOfLast { (m, blocks) ->
            m.role == "user" && blocks.any { it is SBlock.Text }
        }
        if (lastUserTextIdx >= 0) {
            val userTurnId = decoded[lastUserTextIdx].first.turnId
            val turnStart = decoded.indexOfFirst { (m, _) -> m.turnId == userTurnId }
            return if (turnStart in 0 until lastUserTextIdx) turnStart else lastUserTextIdx
        }
        val lastTurnId = decoded.lastOrNull()?.first?.turnId ?: return 0
        return decoded.indexOfFirst { (m, _) -> m.turnId == lastTurnId }.coerceAtLeast(0)
    }

    fun compact(
        messages: List<MessageEntity>,
        minCompactChars: Int = MIN_COMPACT_CHARS,
        resolveOutputId: ((MessageEntity, SBlock.ToolResult) -> Long?)? = null,
    ): List<MessageEntity> {
        if (messages.isEmpty()) return messages
        val decoded = messages.map { it to Blocks.decode(it.blocksJson) }
        val currentTurnStart = currentTurnStartIndex(decoded)
        if (currentTurnStart <= 0) return messages

        return decoded.mapIndexed { msgIdx, (m, blocks) ->
            if (msgIdx >= currentTurnStart) return@mapIndexed m
            val next = blocks.map { b ->
                if (b is SBlock.ToolResult && !b.isError && b.content.length > minCompactChars) {
                    val id = b.outputId?.takeIf { it > 0L } ?: resolveOutputId?.invoke(m, b)?.takeIf { it > 0L }
                    if (id != null) {
                        b.copy(content = placeholder(id), outputId = id)
                    } else {
                        b
                    }
                } else {
                    b
                }
            }
            if (next == blocks) m else m.copy(blocksJson = Blocks.encode(next))
        }
    }

    /** 异步版压缩：允许为缺少 `outputId` 的历史回合结果按需持久化并获取稳定 `outputId`。 */
    suspend fun compactWithResolver(
        messages: List<MessageEntity>,
        minCompactChars: Int = MIN_COMPACT_CHARS,
        resolveOutputId: suspend (MessageEntity, SBlock.ToolResult, String) -> Long?,
    ): List<MessageEntity> {
        if (messages.isEmpty()) return messages
        val decoded = messages.map { it to Blocks.decode(it.blocksJson) }
        val currentTurnStart = currentTurnStartIndex(decoded)
        if (currentTurnStart <= 0) return messages

        val toolNames = buildMap {
            decoded.forEach { (_, blocks) ->
                blocks.filterIsInstance<SBlock.ToolUse>().forEach { put(it.id, it.name) }
            }
        }
        val resolvedIds = HashMap<Pair<Int, String>, Long>()
        decoded.forEachIndexed { msgIdx, (m, blocks) ->
            if (msgIdx >= currentTurnStart) return@forEachIndexed
            blocks.forEach { b ->
                if (b is SBlock.ToolResult && !b.isError && b.content.length > minCompactChars && b.outputId == null) {
                    val id = resolveOutputId(m, b, toolNames[b.toolUseId].orEmpty())?.takeIf { it > 0L }
                    if (id != null) resolvedIds[msgIdx to b.toolUseId] = id
                }
            }
        }

        return decoded.mapIndexed { msgIdx, (m, blocks) ->
            if (msgIdx >= currentTurnStart) return@mapIndexed m
            val next = blocks.map { b ->
                if (b is SBlock.ToolResult && !b.isError && b.content.length > minCompactChars) {
                    val id = b.outputId?.takeIf { it > 0L } ?: resolvedIds[msgIdx to b.toolUseId]
                    if (id != null) {
                        b.copy(content = placeholder(id), outputId = id)
                    } else {
                        b
                    }
                } else {
                    b
                }
            }
            if (next == blocks) m else m.copy(blocksJson = Blocks.encode(next))
        }
    }

    fun placeholder(outputId: Long): String =
        "[tools output compacted; full outputId=$outputId; use read_tool_output(id=$outputId, offset=0)]"
}
