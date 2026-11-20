package com.celue.ai.data

import com.celue.ai.context.MemoryDoc
import com.celue.ai.context.MemoryRanker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 记忆库对外接口；业务不直接碰 FTS5 表。 */
interface MemoryStore {
    suspend fun addMemory(text: String, tags: List<String>, metadata: Map<String, String> = emptyMap()): Long

    suspend fun searchMemory(query: String, limit: Int = 5, tags: List<String> = emptyList()): List<MemoryHit>

    suspend fun deleteMemory(id: Long)

    suspend fun rebuildIndex()

    /** 本会话最新滚动摘要；实现可返回 null（没有摘要）。 */
    suspend fun latestSummary(sessionId: Long): MemoryHit? = null

    /** 按精确标签检索记忆（最新在前）；未覆写的假实现默认返回空列表。 */
    suspend fun findByTag(tag: String, limit: Int = 50): List<MemoryHit> = emptyList()
}

/** 以后可换远程 embedding（要花钱的接口等用户说「跑」）。 */
interface EmbeddingProvider {
    suspend fun embed(text: String): FloatArray
}

data class MemoryHit(
    val id: Long,
    val summary: String,
    val tags: List<String>,
    val score: Double,
    val sourceSessionId: Long?,
    val createdAt: Long,
)

/**
 * 默认实现：memory 主表 + memory_fts 关键词粗筛 + 本地 n-gram 打分排序。
 * 没有 FTS5 的 SQLite 构建不影响主库：写入/检索都 runCatching，失败退回 LIKE + 最近记忆。
 * 不联网、不算概率、不调付费接口。
 */
class SqliteFtsMemoryStore(private val db: AppDatabase) : MemoryStore {

    override suspend fun addMemory(text: String, tags: List<String>, metadata: Map<String, String>): Long {
        val tagText = tags.joinToString(",")
        val id = db.memory().insert(
            MemoryEntity(
                summary = text,
                tags = tagText,
                sourceSessionId = metadata["sessionId"]?.toLongOrNull(),
                sourcePredictionId = metadata["predictionId"]?.toLongOrNull(),
                createdAt = System.currentTimeMillis(),
            ),
        )
        withContext(Dispatchers.IO) {
            runCatching {
                db.openHelper.writableDatabase.execSQL(
                    "INSERT INTO memory_fts(rowid, summary, tags) VALUES (?, ?, ?)",
                    arrayOf<Any?>(id, text, tagText),
                )
            }
        }
        return id
    }

    override suspend fun searchMemory(query: String, limit: Int, tags: List<String>): List<MemoryHit> {
        val q = query.trim()
        if (q.isBlank() || limit <= 0) return emptyList()
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() }
        val pool = LinkedHashMap<Long, MemoryEntity>()
        withContext(Dispatchers.IO) {
            // 1) FTS5 粗筛（特殊符号已清洗转义；语法或无 FTS5 构建时静默跳过）。
            val ftsIds = ftsSearch(q, limit * 4)
            if (ftsIds.isNotEmpty()) db.memory().byIds(ftsIds).forEach { pool[it.id] = it }

            // 2) LIKE 回退：整句 + 清洗后的关键词各查一次，防止引号/括号/星号等干扰子串命中。
            val likeLimit = maxOf(limit * 4, 20)
            db.memory().searchLike(q, likeLimit).forEach { pool[it.id] = it }
            extractSearchTerms(q).take(6).forEach { token ->
                db.memory().searchLike(token, likeLimit).forEach { pool[it.id] = it }
            }

            // 3) 带标签过滤时补充精确标签候选，避免历史 L2/L3 记忆被大量近期记录挤出 RECENT_POOL。
            if (cleanTags.isNotEmpty()) {
                findEntitiesByTags(cleanTags, LIKE_SCAN_LIMIT).forEach { pool[it.id] = it }
            }

            // 4) 最近记忆兜底，保证新经验能参与排序。
            db.memory().recent(RECENT_POOL).forEach { pool[it.id] = it }
        }
        val docs = pool.values.map { it.toDoc() }
        return MemoryRanker.rank(q, docs, limit, cleanTags)
    }

    override suspend fun deleteMemory(id: Long) {
        db.memory().delete(id)
        withContext(Dispatchers.IO) {
            runCatching { db.openHelper.writableDatabase.execSQL("DELETE FROM memory_fts WHERE rowid = ?", arrayOf<Any?>(id)) }
        }
    }

    override suspend fun latestSummary(sessionId: Long): MemoryHit? =
        db.memory().latestSummary(sessionId)?.toHit(score = 1.0)

    override suspend fun findByTag(tag: String, limit: Int): List<MemoryHit> {
        val wanted = tag.trim()
        if (wanted.isEmpty() || limit <= 0) return emptyList()
        val matches = withContext(Dispatchers.IO) {
            findEntitiesByTags(listOf(wanted), limit)
        }
        return matches.map { it.toHit(score = 1.0) }
    }

    override suspend fun rebuildIndex() {
        withContext(Dispatchers.IO) {
            runCatching {
                val all = db.memory().all()
                val w = db.openHelper.writableDatabase
                w.beginTransaction()
                try {
                    w.execSQL("DELETE FROM memory_fts")
                    all.forEach { m ->
                        w.execSQL(
                            "INSERT INTO memory_fts(rowid, summary, tags) VALUES (?, ?, ?)",
                            arrayOf<Any?>(m.id, m.summary, m.tags),
                        )
                    }
                    w.setTransactionSuccessful()
                } finally {
                    w.endTransaction()
                }
            }
        }
    }

    /** 生成安全的 FTS5 MATCH 表达式；剥离特殊符号并用双引号包裹，纯标点返回 null。 */
    internal fun buildFtsMatch(query: String): String? {
        val terms = extractSearchTerms(query).map { it.replace("\"", "\"\"") }.filter { it.isNotBlank() }
        if (terms.isEmpty()) return null
        return terms.joinToString(" OR ") { "\"$it\"" }
    }

    /** FTS5 MATCH；先清洗特殊符号再双引号包裹，任何异常都当没有结果并回退 LIKE。 */
    private fun ftsSearch(query: String, limit: Int): List<Long> {
        val match = buildFtsMatch(query) ?: return emptyList()
        return runCatching {
            db.query(
                "SELECT rowid FROM memory_fts WHERE memory_fts MATCH ? ORDER BY rank LIMIT ?",
                arrayOf<Any?>(match, limit),
            ).use { c ->
                buildList { while (c.moveToNext()) add(c.getLong(0)) }
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun findEntitiesByTags(requiredTags: List<String>, limit: Int): List<MemoryEntity> {
        val clean = requiredTags.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return emptyList()
        // 优先用高区分度标签做 SQL LIKE 初筛，避免先按彩种等高频标签截断在 LIKE_SCAN_LIMIT。
        val anchor = clean.firstOrNull {
            it.startsWith("dedup:", ignoreCase = true) ||
                it.startsWith("lesson:", ignoreCase = true) ||
                it.startsWith("layer:", ignoreCase = true) ||
                it.startsWith("strategy:", ignoreCase = true)
        } ?: clean.first()
        val candidates = db.memory().searchLike(anchor, LIKE_SCAN_LIMIT)
        val source = if (candidates.size >= LIKE_SCAN_LIMIT) db.memory().all() else candidates
        return source
            .filter { entity ->
                val entityTags = parseTags(entity.tags)
                clean.all { req -> entityTags.any { it.equals(req, ignoreCase = true) } }
            }
            .sortedWith(compareByDescending<MemoryEntity> { it.createdAt }.thenByDescending { it.id })
            .take(limit)
    }

    /** 剥离 FTS5 运算符与标点（引号、括号、*、:、- 等），保留有效词条与汉字片段。 */
    internal fun extractSearchTerms(query: String): List<String> {
        val tokens = SEARCH_TERM_REGEX.findAll(query).map { it.value }.distinct().toList()
        val meaningful = tokens.filter { tok -> tok.length >= 2 || tok.any { it in '\u4e00'..'\u9fff' } }
        return if (meaningful.isNotEmpty()) meaningful else tokens
    }

    private fun parseTags(raw: String): List<String> =
        raw.split(",").map { it.trim() }.filter { it.isNotBlank() }

    private fun MemoryEntity.toHit(score: Double) = MemoryHit(
        id = id,
        summary = summary,
        tags = parseTags(tags),
        score = score,
        sourceSessionId = sourceSessionId,
        createdAt = createdAt,
    )

    private fun MemoryEntity.toDoc() = MemoryDoc(
        id = id,
        text = summary,
        tags = parseTags(tags),
        createdAt = createdAt,
        sourceSessionId = sourceSessionId,
    )

    private companion object {
        const val RECENT_POOL = 200
        const val LIKE_SCAN_LIMIT = 200
        val SEARCH_TERM_REGEX = Regex("[A-Za-z0-9\\u4e00-\\u9fff]+")
    }
}
