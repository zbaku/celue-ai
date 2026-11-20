package com.celue.ai.context

import com.celue.ai.data.MemoryHit
import com.celue.ai.data.MemoryStore
import com.celue.ai.data.ToolOutputStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/** read_tool_output 的一页。 */
data class ToolOutputPage(
    val id: Long,
    val text: String,
    val offset: Int,
    val totalChars: Int,
    val hasMore: Boolean,
)

/**
 * 上下文管理器：记忆读写、工具输出截断与分页。摘要与请求装配在此之上逐步接入。
 * 不直接碰 FTS5 表；记忆全走 [MemoryStore]，输出全文走 [ToolOutputStore]。
 */
class ContextManager(
    private val memory: MemoryStore,
    private val outputs: ToolOutputStore,
    private val conversations: ConversationSource? = null,
    private val budget: TokenBudget = TokenBudget(),
    val toolOutputMaxChars: Int = ToolOutputClamp.DEFAULT_MAX_CHARS,
    private val memoryTopK: Int = 5,
) {

    /** 超过 maxChars 时先持久化再截断；持久化失败时绝不截断成不可恢复文本。 */
    suspend fun clampToolOutput(
        sessionId: Long?,
        toolName: String,
        output: String,
        maxChars: Int = toolOutputMaxChars,
    ): ClampedOutput {
        if (output.length <= maxChars) {
            return ClampedOutput(output, null, null, output.length, false)
        }
        val id = persistOutput(sessionId, toolName, output)
            ?: return ClampedOutput(output, null, null, output.length, false)
        val head = output.take(ToolOutputClamp.HEAD.coerceAtMost((maxChars / 2).coerceAtLeast(1)))
        val tail = output.takeLast(ToolOutputClamp.TAIL.coerceAtMost((maxChars / 2).coerceAtLeast(1)))
        val marker = "\n…[${output.length} chars; outputId=$id; use read_tool_output(id, offset) to page]\n"
        return ClampedOutput(head + marker + tail, null, id, output.length, true)
    }

    /**
     * 为工具结果准备请求展示与持久化元数据：
     * - 当前回合默认按 [maxChars] 返回（默认 `Int.MAX_VALUE` 即全量直传）。
     * - 对非错误且超过 [persistMinChars] 的大输出调用 [ToolOutputStore.save] 获取稳定 `outputId`，
     *   保证后续历史回合压缩后可通过 `read_tool_output` 完整取回。
     */
    suspend fun prepareToolOutput(
        sessionId: Long?,
        toolName: String,
        output: String,
        isError: Boolean = false,
        maxChars: Int = toolOutputMaxChars,
        persistMinChars: Int = DEFAULT_PERSIST_MIN_CHARS,
    ): ClampedOutput {
        val clamped = clampToolOutput(sessionId, toolName, output, maxChars)
        if (clamped.outputId != null || isError || output.length <= persistMinChars) {
            return clamped
        }
        val id = persistOutput(sessionId, toolName, output)
        return clamped.copy(outputId = id)
    }

    /** 持久化原始工具输出并返回正数 outputId；失败或非法 ID 返回 null。 */
    suspend fun persistOutput(sessionId: Long?, toolName: String, output: String): Long? = try {
        outputs.save(sessionId, toolName, output).takeIf { it > 0L }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    /** 没有这条输出（或 id 不存在）返回 null；offset 越界返回空页。 */
    suspend fun readToolOutput(id: Long, offset: Int = 0, limit: Int = 2_000): ToolOutputPage? {
        if (id <= 0L) return null
        val row = outputs.get(id) ?: return null
        val total = row.text.length
        val start = offset.coerceIn(0, total)
        val safeLimit = limit.coerceAtLeast(1).toLong()
        val end = minOf(total.toLong(), start.toLong() + safeLimit).toInt()
        return ToolOutputPage(id, row.text.substring(start, end), start, total, end < total)
    }

    private val dedupMutex = Mutex()

    companion object {
        const val DEFAULT_PERSIST_MIN_CHARS = 400
    }

    suspend fun searchMemory(
        query: String,
        limit: Int = memoryTopK,
        tags: List<String> = emptyList(),
        layer: MemoryLayer? = null,
    ): List<MemoryHit> {
        val effectiveTags = if (layer == null || tags.any { it.trim().equals(layer.tag, ignoreCase = true) }) {
            tags
        } else {
            tags + layer.tag
        }
        return memory.searchMemory(query, limit, effectiveTags)
    }

    suspend fun saveMemory(
        summary: String,
        tags: List<String>,
        sessionId: Long? = null,
        predictionId: Long? = null,
    ): Long = memory.addMemory(
        summary,
        tags,
        buildMap {
            sessionId?.let { put("sessionId", it.toString()) }
            predictionId?.let { put("predictionId", it.toString()) }
        },
    )

    /** 自动写入 L2 情景/事件记忆（预测存单 / 复盘 / 策略变更 / 会话摘要），支持按 `dedup:<key>` 替换防重复。 */
    suspend fun recordEpisodicEvent(
        eventType: String,
        lottery: String?,
        summary: String,
        extraTags: List<String> = emptyList(),
        sessionId: Long? = null,
        predictionId: Long? = null,
        dedupKey: String? = null,
    ): Long {
        val cleanSummary = summary.trim().take(LayeredMemory.MAX_MEMORY_CHARS)
        if (cleanSummary.isEmpty()) return 0L
        val normEvent = LayeredMemory.normalizeEventType(eventType)
        val normLottery = LayeredMemory.normalizeLottery(lottery)
        val dedupTag = dedupKey?.trim()?.takeIf { it.isNotEmpty() }?.let { LayeredMemory.normalizeDedupTag(it) }
        val tags = LayeredMemory.mergeTags(
            listOfNotNull(
                MemoryLayer.EPISODIC.tag,
                "${LayeredMemory.EVENT_PREFIX}$normEvent",
                normLottery,
                sessionId?.takeIf { it > 0L }?.let { "${LayeredMemory.SESSION_PREFIX}$it" },
                predictionId?.takeIf { it > 0L }?.let { "${LayeredMemory.PREDICTION_PREFIX}$it" },
                dedupTag,
            ),
            extraTags,
        )
        val metadata = buildMap {
            sessionId?.takeIf { it > 0L }?.let { put("sessionId", it.toString()) }
            predictionId?.takeIf { it > 0L }?.let { put("predictionId", it.toString()) }
        }
        return if (dedupTag != null) {
            replaceByDedupTags(listOf(dedupTag), cleanSummary, tags, metadata)
        } else {
            memory.addMemory(cleanSummary, tags, metadata)
        }
    }

    /** 自动写入 L3 长期经验/偏好记忆，支持按 `lesson:<id>` 或内容哈希去重替换。 */
    suspend fun recordSemanticLesson(
        lottery: String?,
        kind: String,
        text: String,
        lessonId: Long? = null,
        sessionId: Long? = null,
    ): Long {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return 0L
        val normKind = LayeredMemory.normalizeSemanticKind(kind)
        val normLottery = LayeredMemory.normalizeLottery(lottery)
        val formatted = LayeredMemory.formatSemanticLesson(normLottery, normKind, cleanText)
        val lessonTag = lessonId?.takeIf { it > 0L }?.let { "${LayeredMemory.LESSON_PREFIX}$it" }
        val dedupKey = lessonId?.takeIf { it > 0L }?.let { LayeredMemory.lessonDedupKey(it) }
            ?: LayeredMemory.semanticContentDedupKey(normLottery, normKind, cleanText)
        val dedupTag = LayeredMemory.normalizeDedupTag(dedupKey)
        val tags = LayeredMemory.mergeTags(
            listOfNotNull(
                MemoryLayer.SEMANTIC.tag,
                "${LayeredMemory.KIND_PREFIX}$normKind",
                normLottery,
                sessionId?.takeIf { it > 0L }?.let { "${LayeredMemory.SESSION_PREFIX}$it" },
                lessonTag,
                dedupTag,
            ),
        )
        val metadata = buildMap {
            sessionId?.takeIf { it > 0L }?.let { put("sessionId", it.toString()) }
        }
        return replaceByDedupTags(listOfNotNull(dedupTag, lessonTag), formatted, tags, metadata)
    }

    /** 停用经验提醒时同步清理 L3 对应 `lesson:<id>` 条目。 */
    suspend fun retireSemanticLesson(lessonId: Long) {
        if (lessonId <= 0L) return
        val lessonTag = "${LayeredMemory.LESSON_PREFIX}$lessonId"
        val dedupTag = LayeredMemory.normalizeDedupTag(LayeredMemory.lessonDedupKey(lessonId))
        dedupMutex.withLock {
            val ids = buildSet {
                memory.findByTag(lessonTag, limit = 100).forEach { add(it.id) }
                memory.findByTag(dedupTag, limit = 100).forEach { add(it.id) }
            }
            ids.forEach { memory.deleteMemory(it) }
        }
    }

    /** 本会话最新滚动摘要（含 `[STATE]`），没有返回 null。 */
    suspend fun latestSummaryText(sessionId: Long): String? = memory.latestSummary(sessionId)?.summary

    /**
     * 距上次摘要满 5 个用户回合、输入估算 ≥70%、或 force 时生成滚动摘要：
     * 1) 写入 L1 工作记忆（`layer:working` + `summary` + `session:<id>` + `to:<msgId>`，按会话替换防堆积）；
     * 2) 同步沉淀去重的 L2 会话情景记忆（`layer:episodic` + `event:session` + `session:<id>`）。
     */
    suspend fun summarizeIfNeeded(
        sessionId: Long,
        force: Boolean = false,
        estimatedInputTokens: Int = 0,
        maxInputTokens: Int = budget.maxInputTokens,
    ): SummaryResult? {
        val source = conversations ?: return null
        val last = memory.latestSummary(sessionId)
        val boundary = last?.tags?.firstOrNull { it.startsWith("to:") }
            ?.removePrefix("to:")?.toLongOrNull() ?: 0L
        val allMessages = source.messages(sessionId)
            .filter { it.role == "user" || it.role == "assistant" }
        val fresh = allMessages.filter { it.id > boundary }
        val userTurns = fresh.count { it.role == "user" }
        if (fresh.isEmpty()) return null
        if (!SummaryPolicy.shouldSummarize(userTurns, estimatedInputTokens, maxInputTokens, force)) return null

        val narrative = narrate(fresh.takeLast(10))
        val state = source.state(sessionId)
        val text = buildString {
            append(narrative)
            if (state != null) append('\n').append(StateBlock.render(state))
        }
        val workingDedupTag = LayeredMemory.normalizeDedupTag(LayeredMemory.workingSessionDedupKey(sessionId))
        val workingTags = LayeredMemory.mergeTags(
            listOf(
                MemoryLayer.WORKING.tag,
                "summary",
                "${LayeredMemory.SESSION_PREFIX}$sessionId",
                "to:${fresh.last().id}",
                "rounds:$userTurns",
                workingDedupTag,
            ),
        )
        val id = replaceByDedupTags(
            dedupLookupTags = listOf(workingDedupTag),
            text = text,
            tags = workingTags,
            metadata = mapOf("sessionId" to sessionId.toString()),
        ) {
            memory.findByTag("${LayeredMemory.SESSION_PREFIX}$sessionId", limit = 100)
                .filter { "summary" in it.tags }
                .map { it.id }
        }

        val sessionSummary = LayeredMemory.formatSessionEpisodic(
            sessionId = sessionId,
            narrative = narrate(allMessages.takeLast(10)),
            state = state,
            userTurns = allMessages.count { it.role == "user" },
            fromMsgId = allMessages.first().id,
            toMsgId = fresh.last().id,
        )
        val sessionExtraTags = listOfNotNull(
            state?.strategyId?.takeIf { it > 0L }?.let { "strategy:$it" },
        )
        recordEpisodicEvent(
            eventType = "session",
            lottery = state?.lottery,
            summary = sessionSummary,
            extraTags = sessionExtraTags,
            sessionId = sessionId,
            dedupKey = LayeredMemory.sessionDedupKey(sessionId),
        )

        return SummaryResult(text, id, fresh.first().id, fresh.last().id)
    }

    private suspend fun replaceByDedupTags(
        dedupLookupTags: List<String>,
        text: String,
        tags: List<String>,
        metadata: Map<String, String>,
        extraOldIds: suspend () -> List<Long> = { emptyList() },
    ): Long = dedupMutex.withLock {
        val oldIds = buildSet {
            addAll(extraOldIds())
            dedupLookupTags.forEach { lookup ->
                memory.findByTag(lookup, limit = 100).forEach { add(it.id) }
            }
        }
        val newId = memory.addMemory(text, tags, metadata)
        oldIds.filter { it != newId }.forEach { memory.deleteMemory(it) }
        newId
    }

    /** 抽取式压缩：每轮取用户和回复各一段，总长不超过 200 字；要点靠状态块补。 */
    private fun narrate(messages: List<SummaryMessage>): String {
        val parts = messages.map { m ->
            "${if (m.role == "user") "问" else "答"}：${m.text.replace(Regex("\\s+"), " ").take(30)}"
        }
        var out = parts.joinToString("；")
        if (out.length > 200) out = out.take(200) + "…"
        return out
    }
}
