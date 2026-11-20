package com.celue.ai.context

import com.celue.ai.data.MemoryHit

/** 记忆检索的输入：只留排序需要的字段。 */
data class MemoryDoc(
    val id: Long,
    val text: String,
    val tags: List<String>,
    val createdAt: Long,
    val sourceSessionId: Long? = null,
)

/**
 * 本地记忆排序：中文按字符 bigram、英文按单词匹配；不联网、不算概率。
 * 检索集由 MemoryStore 给出（FTS 或 LIKE 粗筛），这里只负责打分排序。
 */
object MemoryRanker {

    private val cjkRun = Regex("[\\u4e00-\\u9fff]+")
    private val latinWord = Regex("[a-z0-9]+")

    fun rank(
        query: String,
        items: List<MemoryDoc>,
        limit: Int,
        tags: List<String> = emptyList(),
        layer: MemoryLayer? = null,
    ): List<MemoryHit> {
        val normQuery = normalize(query)
        if (normQuery.isBlank() || limit <= 0) return emptyList()
        val qTokens = tokens(normQuery)
        if (qTokens.isEmpty()) return emptyList()
        val compactQuery = normQuery.replace(" ", "")
        val wantedTags = buildList {
            tags.forEach { add(normalize(it)) }
            if (layer != null) add(layer.tag)
        }.filter { it.isNotBlank() }.distinct()

        return items.asSequence()
            .filter { doc -> wantedTags.all { t -> doc.tags.any { normalize(it) == t } } }
            .mapNotNull { doc ->
                val text = normalize(doc.text + " " + doc.tags.joinToString(" "))
                val textTokens = tokens(text)
                val compactText = text.replace(" ", "")
                var score = 0.0
                // 完整短语命中，按短语在原文中的占比加权：短而准的记忆排在前面。
                if (compactQuery.length >= 2 && compactText.contains(compactQuery)) {
                    score += 10.0 * compactQuery.length / compactText.length.coerceAtLeast(compactQuery.length)
                }
                var matched = 0
                for (t in qTokens) {
                    if (t in textTokens) {
                        score += t.length + 1.0
                        matched++
                    }
                }
                // 命中太少（例如只有一个单字）不算相关。
                if (matched == 0) return@mapNotNull null
                score += doc.tags.count { tag ->
                    val n = normalize(tag)
                    n.isNotBlank() && (n in qTokens || compactQuery.contains(n))
                } * 2.0
                // L3 长期经验排序加成；无层标签旧数据保持中性（0.0），确保历史记忆照常召回。
                score = (score + LayeredMemory.layerRankBoost(doc.tags)).coerceAtLeast(0.1)
                MemoryHit(
                    id = doc.id,
                    summary = doc.text,
                    tags = doc.tags,
                    score = score,
                    sourceSessionId = doc.sourceSessionId,
                    createdAt = doc.createdAt,
                )
            }
            .sortedWith(compareByDescending<MemoryHit> { it.score }.thenByDescending { it.createdAt }.thenByDescending { it.id })
            .take(limit)
            .toList()
    }

    private fun normalize(s: String): String = s.lowercase().trim()

    /** 连续的汉字切成 bigram（单字成 run 时保留单字）；英文数字按单词。 */
    private fun tokens(s: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (m in cjkRun.findAll(s)) {
            val run = m.value
            if (run.length == 1) out += run
            else for (i in 0 until run.length - 1) out += run.substring(i, i + 2)
        }
        for (m in latinWord.findAll(s)) out += m.value
        return out
    }
}
