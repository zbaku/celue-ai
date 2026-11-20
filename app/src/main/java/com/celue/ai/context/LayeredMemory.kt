package com.celue.ai.context

import java.security.MessageDigest

/**
 * 三层自动写入记忆层级：依托现有 Room v7 `memory.tags` 承载层级标识，零 DDL 迁移。
 */
enum class MemoryLayer(val tag: String) {
    /** L1 短期工作记忆：当前会话滚动摘要与状态快照。 */
    WORKING("layer:working"),

    /** L2 中期情景记忆：预测存单、开奖复盘、策略变更、会话摘要事件。 */
    EPISODIC("layer:episodic"),

    /** L3 长期经验与偏好：高密度经验教训与用户明确偏好。 */
    SEMANTIC("layer:semantic"),
    ;

    companion object {
        /** 解析外部输入层级参数；空白返回 null，未知值抛 [IllegalArgumentException]。 */
        fun fromArg(raw: String?): MemoryLayer? {
            val norm = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return when (norm) {
                "working", "l1", WORKING.tag -> WORKING
                "episodic", "l2", EPISODIC.tag -> EPISODIC
                "semantic", "l3", SEMANTIC.tag -> SEMANTIC
                else -> throw IllegalArgumentException("Unknown memory layer: $raw")
            }
        }

        /** 从标签集合解析所属层级（L3 优先，无层标签兼容返回 null）。 */
        fun fromTags(tags: List<String>): MemoryLayer? {
            val normTags = tags.map { it.trim().lowercase() }
            return when {
                SEMANTIC.tag in normTags -> SEMANTIC
                EPISODIC.tag in normTags -> EPISODIC
                WORKING.tag in normTags -> WORKING
                else -> null
            }
        }
    }
}

/**
 * 三层自动记忆的标签规范、确定性摘要模板与基于 `dedup:<key>` 的去重辅助（零额外 LLM 调用）。
 */
object LayeredMemory {
    const val MAX_MEMORY_CHARS = 800
    const val SEMANTIC_RANK_BOOST = 5.0
    const val WORKING_RANK_PENALTY = -0.5

    const val DEDUP_PREFIX = "dedup:"
    const val EVENT_PREFIX = "event:"
    const val KIND_PREFIX = "kind:"
    const val SESSION_PREFIX = "session:"
    const val PREDICTION_PREFIX = "prediction:"
    const val LESSON_PREFIX = "lesson:"

    fun workingSessionDedupKey(sessionId: Long): String = "working:session:$sessionId"

    fun sessionDedupKey(sessionId: Long): String = "session:$sessionId"

    fun predictionDedupKey(predictionId: Long): String = "prediction:$predictionId"

    fun reviewDedupKey(predictionId: Long): String = "review:$predictionId"

    fun strategyDedupKey(strategyId: Long, version: Int): String = "strategy:$strategyId:v$version"

    fun lessonDedupKey(lessonId: Long): String = "lesson:$lessonId"

    fun semanticContentDedupKey(lottery: String?, kind: String, text: String): String {
        val normLottery = normalizeLottery(lottery) ?: "all"
        val normKind = normalizeSemanticKind(kind)
        val normText = text.trim().replace(Regex("\\s+"), " ").lowercase()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$normKind|$normLottery|$normText".toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }
        return "semantic:$normKind:$normLottery:$digest"
    }

    fun normalizeEventType(eventType: String): String {
        val norm = eventType.trim().removePrefix(EVENT_PREFIX).trim().lowercase()
        require(norm.isNotEmpty()) { "eventType must not be blank" }
        return norm
    }

    fun normalizeSemanticKind(kind: String): String =
        kind.trim().removePrefix(KIND_PREFIX).trim().lowercase().ifEmpty { "lesson" }

    fun normalizeDedupTag(key: String): String {
        val clean = key.trim().removePrefix(DEDUP_PREFIX).trim()
        require(clean.isNotEmpty()) { "dedupKey must not be blank" }
        return "$DEDUP_PREFIX$clean"
    }

    fun normalizeLottery(lottery: String?): String? =
        lottery?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    /** 合并标签并保持插入顺序去重。 */
    fun mergeTags(vararg groups: Iterable<String?>): List<String> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<String>()
        for (group in groups) {
            for (raw in group) {
                val tag = raw?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                if (seen.add(tag.lowercase())) {
                    out += tag
                }
            }
        }
        return out
    }

    /** L3 长期经验给予排序加成；L1 工作记忆轻微让位；无层标签旧数据保持 0.0 中性召回。 */
    fun layerRankBoost(tags: List<String>): Double = when (MemoryLayer.fromTags(tags)) {
        MemoryLayer.SEMANTIC -> SEMANTIC_RANK_BOOST
        MemoryLayer.WORKING -> WORKING_RANK_PENALTY
        MemoryLayer.EPISODIC, null -> 0.0
    }

    fun formatSessionEpisodic(
        sessionId: Long,
        narrative: String,
        state: StateInput?,
        userTurns: Int,
        fromMsgId: Long,
        toMsgId: Long,
    ): String = buildString {
        append("[会话摘要] session=#").append(sessionId)
        if (state != null) {
            append(" 彩种=").append(state.lottery)
            append(" 截止=").append(state.cutoff)
            if (state.strategyId != null) {
                append(" 策略=#").append(state.strategyId).append(" v").append(state.strategyVersion ?: "?")
            }
            state.unresolved?.takeIf { it.isNotBlank() }?.let { append(" 待办=").append(it) }
        }
        append(" 轮次=").append(userTurns)
        append(" 消息=").append(fromMsgId).append("..").append(toMsgId)
        if (narrative.isNotBlank()) append(" 要点=").append(compactLine(narrative, 260))
    }.take(MAX_MEMORY_CHARS)

    fun formatPredictionEpisodic(
        lottery: String,
        expect: String,
        strategyName: String?,
        strategyId: Long?,
        strategyVersion: Int?,
        special: List<String>,
        lianMa: List<List<String>>,
        lianXiao: List<List<String>>,
        basis: String,
    ): String = buildString {
        append("[预测存单] 彩种=").append(lottery.trim())
        append(" 期号=").append(expect.trim())
        if (strategyId != null || !strategyName.isNullOrBlank()) {
            append(" 策略=")
            if (!strategyName.isNullOrBlank()) append(strategyName.trim())
            if (strategyId != null) {
                append("(#").append(strategyId).append(strategyVersion?.let { " v$it" }.orEmpty()).append(")")
            }
        }
        if (special.isNotEmpty()) append(" 特码=").append(special.joinToString(","))
        if (lianMa.isNotEmpty()) append(" 连码=").append(lianMa.joinToString(" / ") { it.joinToString(",") })
        if (lianXiao.isNotEmpty()) append(" 连肖=").append(lianXiao.joinToString(" / ") { it.joinToString(",") })
        if (basis.isNotBlank()) append(" 依据=").append(compactLine(basis, 240))
    }.take(MAX_MEMORY_CHARS)

    fun formatReviewEpisodic(
        lottery: String,
        expect: String,
        predictionId: Long,
        kind: String,
        rootCause: String,
        detail: String,
        conclusion: String,
        strategyId: Long? = null,
        strategyVersion: Int? = null,
    ): String = buildString {
        append("[开奖复盘] 彩种=").append(lottery.trim())
        append(" 期号=").append(expect.trim())
        append(" 预测=#").append(predictionId)
        if (strategyId != null) {
            append(" 策略=#").append(strategyId)
            if (strategyVersion != null) append(" v").append(strategyVersion)
        }
        append(" 结果=").append(kind.trim())
        if (rootCause.isNotBlank()) append(" 根因=").append(compactLine(rootCause, 120))
        if (detail.isNotBlank()) append(" 分析=").append(compactLine(detail, 220))
        if (conclusion.isNotBlank()) append(" 结论=").append(compactLine(conclusion, 180))
    }.take(MAX_MEMORY_CHARS)

    fun formatStrategyEpisodic(
        action: String,
        lottery: String,
        strategyId: Long,
        strategyName: String,
        version: Int,
        summary: String,
        method: String,
        reason: String? = null,
    ): String = buildString {
        val label = if (action.trim().equals("revise", ignoreCase = true)) "策略改版" else "新建策略"
        append("[").append(label).append("] 彩种=").append(lottery.trim())
        append(" 策略=#").append(strategyId).append("(").append(strategyName.trim()).append(") v").append(version)
        if (summary.isNotBlank()) append(" 简介=").append(compactLine(summary, 120))
        if (method.isNotBlank()) append(" 做法=").append(compactLine(method, 260))
        if (!reason.isNullOrBlank()) append(" 原因=").append(compactLine(reason, 120))
    }.take(MAX_MEMORY_CHARS)

    fun formatSemanticLesson(lottery: String?, kind: String, text: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) return ""
        val normKind = normalizeSemanticKind(kind)
        val normLottery = normalizeLottery(lottery)
        val label = if (normKind == "pref") "用户偏好" else "长期经验"
        val header = if (normLottery != null) "[$label·$normLottery]" else "[$label]"
        val body = if (clean.startsWith("[$label]") || clean.startsWith("[$label·")) clean else "$header $clean"
        return body.take(MAX_MEMORY_CHARS)
    }

    private fun compactLine(raw: String, maxChars: Int): String =
        raw.replace(Regex("\\s+"), " ").trim().take(maxChars)
}
