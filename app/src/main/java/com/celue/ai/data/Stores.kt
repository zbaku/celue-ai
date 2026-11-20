package com.celue.ai.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/**
 * 策略存取。纯挑法文字创建/改版与只读兼容；已移除旧量化规则与候选激活状态机。
 */
class StrategyStore(private val db: AppDatabase) {

    fun observeRows(): Flow<List<StrategyRow>> = db.strategies().observeRows()

    fun observeRow(id: Long): Flow<StrategyRow?> = db.strategies().observeRow(id)

    suspend fun rows(): List<StrategyRow> = db.strategies().rows()

    /** 返回包含历史遗留 candidate 状态在内的全部非 mock 策略，供新工作流列表展示与改版。 */
    suspend fun rowsIncludingCandidates(): List<StrategyRow> =
        db.strategies().debugAllRows().filter { it.source != "mock" }

    suspend fun row(id: Long): StrategyRow? = db.strategies().row(id)

    /** 新建纯挑法策略 + 第 1 版（即建即 active，无 ruleJson / ruleHash）。 */
    suspend fun createText(
        name: String,
        lottery: String,
        source: String,
        summary: String,
        method: String,
        author: String,
        reason: String = "",
    ): Long = db.withTransaction {
        val now = System.currentTimeMillis()
        val id = db.strategies().insert(
            StrategyEntity(
                name = name,
                lottery = lottery,
                source = source,
                status = "active",
                currentVersion = 1,
                categoryId = null,
                createdAt = now,
                updatedAt = now,
            ),
        )
        db.strategyVersions().insert(
            StrategyVersionEntity(
                strategyId = id,
                version = 1,
                status = "active",
                summary = summary,
                method = method,
                ruleJson = null,
                ruleHash = null,
                mergeMode = "manual",
                reason = reason,
                author = author,
                createdAt = now,
            ),
        )
        id
    }

    /**
     * 纯挑法改版：直接生成下一版并置为 `active`（旧 `locked`/`candidate` 策略也可正常改版并恢复为 `active`）。
     * 返回新生成的版本号。
     */
    suspend fun reviseText(
        id: Long,
        method: String,
        summary: String? = null,
        reason: String = "",
        fromReviewId: Long? = null,
        author: String,
    ): Int = db.withTransaction {
        val s = db.strategies().getAny(id) ?: throw IllegalArgumentException("没有编号为 $id 的策略")
        if (s.status == "disabled") {
            throw IllegalStateException("策略 #$id 已停用，不可改版")
        }
        val cur = db.strategyVersions().get(id, s.currentVersion)
        val nextVersion = db.strategyVersions().maxVersion(id) + 1
        val now = System.currentTimeMillis()
        if (cur != null && cur.status in setOf("active", "locked", "candidate")) {
            db.strategyVersions().update(cur.copy(status = "retired", lockedAt = null, lockReviewId = null))
        }
        db.strategyVersions().insert(
            StrategyVersionEntity(
                strategyId = id,
                version = nextVersion,
                status = "active",
                summary = summary ?: cur?.summary.orEmpty(),
                method = method,
                ruleJson = null,
                ruleHash = null,
                mergeMode = "manual",
                reason = reason,
                fromReviewId = fromReviewId,
                author = author,
                createdAt = now,
            ),
        )
        db.strategies().update(
            s.copy(
                status = "active",
                currentVersion = nextVersion,
                lockedAt = null,
                lockReviewId = null,
                updatedAt = now,
            ),
        )
        nextVersion
    }

    suspend fun get(id: Long): StrategyEntity? = db.strategies().get(id)

    suspend fun getAny(id: Long): StrategyEntity? = db.strategies().getAny(id)

    suspend fun rowAny(id: Long): StrategyRow? = db.strategies().rowAny(id)

    suspend fun versionRow(id: Long, version: Int): StrategyRow? = db.strategies().versionRow(id, version)

    suspend fun version(id: Long, version: Int): StrategyVersionEntity? = db.strategyVersions().get(id, version)

    suspend fun versions(id: Long): List<StrategyVersionEntity> = db.strategyVersions().formalVersions(id)

    suspend fun allVersions(id: Long): List<StrategyVersionEntity> = db.strategyVersions().versions(id)

    /** 只改文字：返回 false 表示没有这条策略。 */
    suspend fun updateText(id: Long, name: String, lottery: String, summary: String, method: String): Boolean = db.withTransaction {
        val s = db.strategies().get(id) ?: return@withTransaction false
        val v = db.strategyVersions().get(id, s.currentVersion) ?: return@withTransaction false
        val now = System.currentTimeMillis()
        db.strategies().update(s.copy(name = name, lottery = lottery, updatedAt = now))
        db.strategyVersions().update(v.copy(summary = summary, method = method))
        true
    }

    suspend fun delete(id: Long) = db.withTransaction {
        db.strategyVersions().deleteForStrategy(id)
        db.strategies().delete(id)
    }
}

/** 预测存取。append-only：同一策略同一期重出单时旧单标 superseded，新单 attempt + 1；已结算的不能覆盖。 */
class PredictionStore(private val db: AppDatabase) {

    fun observeAll(): Flow<List<PredictionEntity>> = db.predictions().observeAll()

    fun observeStrategyStats(): Flow<List<StrategyStat>> = db.predictions().observeStrategyStats()

    suspend fun get(id: Long): PredictionEntity? = db.predictions().get(id)

    fun observe(id: Long): Flow<PredictionEntity?> = db.predictions().observe(id)

    suspend fun all(): List<PredictionEntity> = db.predictions().all()

    suspend fun save(p: PredictionEntity): Long = saveNew(p)

    suspend fun saveNew(p: PredictionEntity): Long = db.withTransaction {
        check(db.predictions().countByIssue(p.lottery, p.expect) == 0) { "该期已有预测单" }
        db.predictions().insert(p)
    }

    suspend fun delete(id: Long) = db.predictions().delete(id)

    suspend fun deleteAll() = db.predictions().deleteAll()
}

/** 复盘存取：一张预测单一条，再写就覆盖（保留编号和创建时间）。 */
class ReviewStore(private val db: AppDatabase) {
    suspend fun save(r: ReviewEntity): Long = db.withTransaction {
        val old = db.reviews().byPrediction(r.predictionId)
        val merged = if (old != null) r.copy(id = old.id, createdAt = old.createdAt) else r
        val id = db.reviews().upsert(merged)
        if (merged.id != 0L) merged.id else id
    }

    suspend fun list(lottery: String?, strategyId: Long?, limit: Int): List<ReviewEntity> = db.reviews().list(lottery, strategyId, limit)

    suspend fun reviewedIds(): Set<Long> = db.reviews().reviewedIds().toSet()

    suspend fun byPrediction(predictionId: Long): ReviewEntity? = db.reviews().byPrediction(predictionId)

    suspend fun get(id: Long): ReviewEntity? = db.reviews().get(id)

    fun observeForStrategy(strategyId: Long): Flow<List<ReviewRow>> = db.reviews().observeForStrategy(strategyId)

    fun observeIdFor(predictionId: Long): Flow<Long?> = db.reviews().observeIdFor(predictionId)
}
