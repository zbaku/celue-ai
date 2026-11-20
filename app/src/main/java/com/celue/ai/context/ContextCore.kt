package com.celue.ai.context

/** 一次请求的上下文预算。 */
data class TokenBudget(
    val maxInputTokens: Int = 32_000,
    val reserveOutputTokens: Int = 4_096,
    val summaryTargetChars: Int = 200,
    val recentRounds: Int = 5,
)

/** 工具输出超过阈值时：全文落文件，返回头尾和路径。 */
data class ClampedOutput(
    val text: String,
    val filePath: String?,
    val outputId: Long?,
    val originalChars: Int,
    val truncated: Boolean,
)

/** 摘要结果：摘要文字、覆盖到的消息边界。 */
data class SummaryResult(
    val summary: String,
    val memoryId: Long,
    val coveredFromMessageId: Long,
    val coveredToMessageId: Long,
)

/** 状态块输入：全部由程序从配置/数据库拷贝，模型不生成。 */
data class StateInput(
    val lottery: String,
    val cutoff: String,
    val strategyId: Long?,
    val strategyVersion: Int?,
    val k: Int?,
    val unresolved: String?,
)

/** 摘要输入：一条已落库消息的纯文本（隐藏上下文行已去掉）。 */
data class SummaryMessage(val id: Long, val role: String, val text: String, val createdAt: Long)

/** 摘要/状态块的取数来源；ContextManager 不直接依赖 Room，测试可换假实现。 */
interface ConversationSource {
    suspend fun messages(sessionId: Long): List<SummaryMessage>
    suspend fun state(sessionId: Long): StateInput?
}

/** 上下文装配结果；只读。 */
data class ContextBundle(
    val systemPrompt: String,
    val rollingSummary: String?,
    val stateBlock: String,
    val recentMessages: List<String>,
    val memories: List<String>,
    val toolDefs: List<String>,
    val estimatedInputTokens: Int,
    val droppedRecent: Int,
    val droppedMemories: Int,
)

object TokenEstimator {
    /** 字符启发式：4 字符 ≈ 1 token。 */
    fun estimate(texts: List<String>): Int = (texts.sumOf { it.length } + 3) / 4
}

object ToolOutputClamp {
    const val DEFAULT_MAX_CHARS = Int.MAX_VALUE
    const val HEAD = 1_000
    const val TAIL = 1_000

    /**
     * 超过 [maxChars] 时把全文交给 [save]（返回路径），返回头尾和路径。
     * 不超过原样返回，不落文件。默认不再截断（maxChars = Int.MAX_VALUE）。
     */
    fun clamp(
        output: String,
        maxChars: Int = DEFAULT_MAX_CHARS,
        outputId: Long? = null,
        save: (String) -> String?,
    ): ClampedOutput {
        if (output.length <= maxChars) {
            return ClampedOutput(output, null, outputId, output.length, false)
        }
        val path = save(output)
        val head = output.take(minOf(HEAD, maxChars / 2))
        val tail = output.takeLast(minOf(TAIL, maxChars / 2))
        val marker = "\n…[${output.length} chars; full output: ${path ?: "unavailable"}; outputId=${outputId ?: "-"}]\n"
        return ClampedOutput(head + marker + tail, path, outputId, output.length, true)
    }
}

object SummaryPolicy {
    const val ROUNDS_BEFORE_SUMMARY = 5
    const val TOKEN_RATIO_PERCENT = 70

    /** 距上次摘要 ≥5 轮，或估算输入 ≥ 上限的 70%，或用户明确要求。 */
    fun shouldSummarize(
        roundsSinceSummary: Int,
        estimatedInputTokens: Int,
        maxInputTokens: Int,
        force: Boolean = false,
    ): Boolean = force ||
        roundsSinceSummary >= ROUNDS_BEFORE_SUMMARY ||
        estimatedInputTokens.toLong() * 100 >= maxInputTokens.toLong() * TOKEN_RATIO_PERCENT
}

object StateBlock {
    /** `[STATE]` 块：固定字段、固定顺序；模型摘要缺字段时用它补齐。 */
    fun render(s: StateInput): String = buildString {
        append("[STATE] lottery=").append(s.lottery)
        append("; cutoff=").append(s.cutoff)
        append("; strategy=").append(s.strategyId?.let { "#$it v${s.strategyVersion ?: "?"}" } ?: "—")
        append("; k=").append(s.k?.toString() ?: "—")
        append("; 未解决=").append(s.unresolved?.takeIf { it.isNotBlank() } ?: "—")
    }
}

object ContextAssembler {
    /**
     * 超预算时先丢最老的原文，再丢最老的记忆；系统提示词、摘要、状态块、工具定义永不丢。
     * 仍超预算就按现有内容返回，调用方需知道估算只是启发式。
     */
    fun assemble(
        systemPrompt: String,
        rollingSummary: String?,
        stateBlock: String,
        recentMessages: List<String>,
        memories: List<String>,
        toolDefs: List<String>,
        budget: TokenBudget,
    ): ContextBundle {
        val available = (budget.maxInputTokens - budget.reserveOutputTokens).coerceAtLeast(1)
        var recent = recentMessages.toMutableList()
        var mems = memories.toMutableList()
        var droppedRecent = 0
        var droppedMemories = 0

        fun estimate(): Int = TokenEstimator.estimate(
            listOfNotNull(systemPrompt, rollingSummary, stateBlock) + recent + mems + toolDefs,
        )

        while (estimate() > available && recent.isNotEmpty()) {
            recent.removeAt(0)
            droppedRecent++
        }
        while (estimate() > available && mems.isNotEmpty()) {
            mems.removeAt(0)
            droppedMemories++
        }
        return ContextBundle(
            systemPrompt = systemPrompt,
            rollingSummary = rollingSummary,
            stateBlock = stateBlock,
            recentMessages = recent,
            memories = mems,
            toolDefs = toolDefs,
            estimatedInputTokens = estimate(),
            droppedRecent = droppedRecent,
            droppedMemories = droppedMemories,
        )
    }
}
