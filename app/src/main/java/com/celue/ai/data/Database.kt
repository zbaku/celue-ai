package com.celue.ai.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.DeleteTable
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.Flow

// ───────────── 实体 ─────────────

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** 一条 API 消息（user 或 assistant），blocksJson 是 [com.celue.ai.ai.SBlock] 列表。 */
@Entity(tableName = "messages", indices = [Index("sessionId")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    /** 一个回合（一次用户发言及其后全部工具循环）共用一个 turnId。 */
    val turnId: Long,
    val role: String,
    val blocksJson: String,
    val vendorId: String,
    val model: String,
    val createdAt: Long,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val stopReason: String? = null,
)

/** 策略。状态只有 active / locked / disabled；disabled 只由「新建策略替代」产生。 */
@Entity(tableName = "strategies")
data class StrategyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** 彩种 code。策略只属于一个彩种；过渡期仍有旧的 "all"。 */
    val lottery: String,
    /** "ai" 或 "user"。 */
    val source: String,
    /** active / locked / disabled */
    val status: String = "active",
    val currentVersion: Int,
    val lockedAt: Long? = null,
    val lockReviewId: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val categoryId: Long? = null,
)

/** 策略的一个版本：只有规则变了才升版本。ruleJson 为 null 表示只有做法文字、还没翻成规则。 */
@Entity(tableName = "strategy_versions", indices = [Index(value = ["strategyId", "version"], unique = true), Index(value = ["searchId"])])
data class StrategyVersionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val strategyId: Long,
    val version: Int,
    /** active / retired / locked */
    val status: String = "active",
    val summary: String,
    val method: String,
    val ruleJson: String? = null,
    val ruleHash: String? = null,
    val searchId: Long? = null,
    val backtestId: Long? = null,
    val reason: String = "",
    val fromReviewId: Long? = null,
    /** "user" 或 "ai:<厂商>/<模型>"。 */
    val author: String,
    val lockedAt: Long? = null,
    val lockReviewId: Long? = null,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "manual") val mergeMode: String = "manual",
)

/**
 * 一张预测单。append-only：同一策略同一期重出单时旧单标 isLatest=0 / result=superseded，不物理覆盖。
 * 过渡期保留旧的 status / zodiacPool / basis* 列，阶段 4–6 再删；result 与 status 双写。
 */
@Entity(
    tableName = "predictions",
    indices = [
        Index(value = ["lottery", "expect"]),
        Index(value = ["lottery", "scheme", "expect"]),
        Index(value = ["strategyId", "result"]),
    ],
)
data class PredictionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val lottery: String,
    val expect: String,
    val strategyId: Long? = null,
    val strategyVersion: Int? = null,
    /** 同一策略同一期的第几次预测。 */
    val attempt: Int = 1,
    val isLatest: Boolean = true,
    val supersededBy: Long? = null,
    val supersededAt: Long? = null,
    val zodiacPool: String = "",
    val numberPool: String = "",
    val specialPool: String,
    val basisStrategy: String = "",
    val basisSpecial: String = "",
    val basisJudgement: String = "",
    val combinationId: Long? = null,
    /** 各玩法组合和参数（JSON）。 */
    val playsJson: String = "",
    /** 各玩法实际选号/选肖/组合（JSON）。 */
    val picksJson: String = "",
    /** 逐注命中 + 观察字段（JSON）。 */
    val resultsJson: String? = null,
    /** 本期净分 ×1000。 */
    val netScoreMilli: Long = 0,
    val cumulativeScoreMilli: Long? = null,
    val drawdownMilli: Long? = null,
    val maxDrawdownMilli: Long? = null,
    /** pending / win / loss / superseded */
    val result: String = "pending",
    /** 过渡期旧状态：pending / hit / miss / superseded。 */
    val status: String = "pending",
    val actual: Int? = null,
    val rank: Int? = null,
    val diagnosisJson: String? = null,
    val searchId: Long? = null,
    val backtestId: Long? = null,
    val vendorId: String = "",
    val model: String = "",
    val sessionId: Long? = null,
    val createdAt: Long,
    val settledAt: Long? = null,
    val categoryId: Long? = null,
    @ColumnInfo(defaultValue = "1") val scheme: Int = 1,
    val verdict: String? = null,
    val specialPass: Boolean? = null,
    val lianMaPass: Boolean? = null,
    val lianXiaoPass: Boolean? = null,
    @ColumnInfo(defaultValue = "0") val switched: Boolean = false,
)

@Entity(tableName = "lottery_state")
data class LotteryStateEntity(
    @PrimaryKey val lottery: String,
    val losingStreak: Int = 0,
    val mustSwitch: Boolean = false,
    val originalStrategyId: Long? = null,
    val updatedAt: Long,
)

@Entity(tableName = "lessons", indices = [Index("lottery", "kind", "active")])
data class LessonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val lottery: String,
    val kind: String,
    val text: String,
    val specJson: String? = null,
    val active: Boolean = true,
    val triggerCount: Int = 0,
    val createdReviewId: Long? = null,
    val createdAt: Long,
    val deletedAt: Long? = null,
    val deletedReviewId: Long? = null,
    val deleteReason: String? = null,
)

@Entity(tableName = "prediction_rejections", indices = [Index("lottery", "createdAt")])
data class RejectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val lottery: String,
    val expect: String,
    val strategyId: Long? = null,
    val categoryId: Long? = null,
    val reasonsJson: String,
    val createdAt: Long,
)

/** 复盘：一张预测单最多一条。kind = win/loss；decision = keep/revise/new。 */
@Entity(tableName = "reviews", indices = [Index(value = ["predictionId"], unique = true), Index(value = ["kind", "decision"])])
data class ReviewEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val predictionId: Long,
    /** win / loss */
    val kind: String = "loss",
    /** keep / revise / new */
    val decision: String = "keep",
    val newReason: String? = null,
    val searchId: Long? = null,
    val resolvedVersionId: Long? = null,
    val resolvedStrategyId: Long? = null,
    val rootCause: String,
    val detail: String,
    val measuresJson: String = "[]",
    val conclusion: String = "",
    val createdAt: Long,
    val updatedAt: Long,
)

/** 一条预测 × 一种玩法 × 一个层级一行；聚合不依赖 JSON1。 */
@Entity(
    tableName = "prediction_plays",
    primaryKeys = ["predictionId", "play", "level"],
    indices = [Index(value = ["play", "level"])],
    foreignKeys = [
        ForeignKey(
            entity = PredictionEntity::class,
            parentColumns = ["id"],
            childColumns = ["predictionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PredictionPlayEntity(
    val predictionId: Long,
    /** special / lianXiao / lianMa */
    val play: String,
    /** 连肖/连码层级；特码为 0。 */
    val level: Int = 0,
    val picksJson: String,
    /** 这一玩法几注。 */
    val lineCount: Int,
    val hitCount: Int = 0,
    val netScoreMilli: Long = 0,
)

/** 经验总结。tags 存逗号分隔的标签；FTS5 索引在迁移/建库回调里建。 */
@Entity(tableName = "memory")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val summary: String,
    val tags: String,
    val sourceSessionId: Long? = null,
    val sourcePredictionId: Long? = null,
    val createdAt: Long,
)

/** 一次组合推演的结果（组合编号 = id）。json 是 QuantCodec 编码的 Combination，ruleJson 是当时的规则。 */
@Entity(tableName = "combination", indices = [Index(value = ["ruleHash", "dataVersion", "engineVersion"], unique = true)])
data class CombinationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val lottery: String,
    val ruleHash: String,
    val ruleJson: String,
    val dataVersion: String,
    val engineVersion: String,
    val cutoffIssue: String,
    val targetIssue: String,
    val json: String,
    val createdAt: Long,
)

@Entity(tableName = "draws", primaryKeys = ["lottery", "expect"])
data class DrawEntity(
    val lottery: String,
    val expect: String,
    val openTime: String,
    val codes: String,
    val zodiacs: String,
    val waves: String,
)

@Entity(tableName = "usage", indices = [Index("day")])
data class UsageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val day: String,
    val vendorId: String,
    val model: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val cacheRead: Long,
    val cacheWrite: Long,
    val at: Long,
)

data class DayUsage(val day: String, val input: Long, val output: Long)
data class TotalUsage(val input: Long?, val output: Long?, val cacheRead: Long?, val calls: Long?)

/** 厂商页每张卡片的用量（按厂商汇总）。 */
data class VendorUsage(val vendorId: String, val input: Long, val output: Long, val cacheRead: Long, val calls: Long)

/** 单测（VendorUsageTest）直接跑这两条 SQL，保证分组口径和 DAO 一致。 */
const val USAGE_BY_VENDOR =
    "SELECT vendorId, SUM(inputTokens) AS input, SUM(outputTokens) AS output, SUM(cacheRead) AS cacheRead, COUNT(*) AS calls FROM usage GROUP BY vendorId"
const val USAGE_BY_VENDOR_DAY =
    "SELECT vendorId, SUM(inputTokens) AS input, SUM(outputTokens) AS output, SUM(cacheRead) AS cacheRead, COUNT(*) AS calls FROM usage WHERE day = :day GROUP BY vendorId"
/** 策略列表的一行：策略 + 当前版本的摘要和做法。 */
data class StrategyRow(
    val id: Long,
    val name: String,
    val lottery: String,
    val source: String,
    val currentVersion: Int,
    val disabled: Boolean,
    val updatedAt: Long,
    val summary: String,
    val method: String,
    val status: String = "active",
    val ruleJson: String? = null,
    val mergeMode: String? = null,
)

/** 一条策略的特码池成绩：已开 settled 期、中 hits 期、待开 pending 期。 */
data class StrategyStat(val strategyId: Long, val hits: Int, val settled: Int, val pending: Int)

/** 往期复盘列表的一行：复盘 + 它对应的预测单。 */
data class ReviewRow(
    val id: Long,
    val predictionId: Long,
    val lottery: String,
    val expect: String,
    val status: String,
    val kind: String = "loss",
    val decision: String = "keep",
    val rootCause: String,
    val updatedAt: Long,
    /** 那一期的开奖时间（本机没有这期开奖记录时为 null）。 */
    val drawTime: String?,
    val verdict: String? = null,
)

// ───────────── DAO ─────────────

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun get(id: Long): SessionEntity?

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC LIMIT 1")
    suspend fun latest(): SessionEntity?

    @Query("SELECT * FROM sessions WHERE title = :title ORDER BY updatedAt DESC")
    suspend fun byTitle(title: String): List<SessionEntity>

    @Insert
    suspend fun insert(s: SessionEntity): Long

    @Query("UPDATE sessions SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    @Query("UPDATE sessions SET updatedAt = :at WHERE id = :id")
    suspend fun touch(id: Long, at: Long)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM sessions")
    suspend fun deleteAll()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY id")
    suspend fun forSession(sessionId: Long): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages WHERE sessionId = :sessionId")
    suspend fun count(sessionId: Long): Int

    @Insert
    suspend fun insert(m: MessageEntity): Long

    @Query("DELETE FROM messages WHERE sessionId = :sessionId")
    suspend fun deleteForSession(sessionId: Long)

    @Query("DELETE FROM messages")
    suspend fun deleteAll()
}

@Dao
interface StrategyDao {
    @Query(ROW_SQL + " ORDER BY s.updatedAt DESC")
    fun observeRows(): Flow<List<StrategyRow>>

    @Query(ROW_SQL + " ORDER BY s.updatedAt DESC")
    suspend fun rows(): List<StrategyRow>

    @Query(ROW_SQL + " AND s.id = :id")
    fun observeRow(id: Long): Flow<StrategyRow?>

    @Query(ROW_SQL + " AND s.id = :id")
    suspend fun row(id: Long): StrategyRow?

    @Query("SELECT * FROM strategies WHERE id = :id AND (source IS NULL OR source != 'mock') AND (status IS NULL OR status != 'candidate')")
    suspend fun get(id: Long): StrategyEntity?

    /** 显式候选查看、回测与激活专用的内部读取（仍隔离 mock）。 */
    @Query("SELECT * FROM strategies WHERE id = :id AND (source IS NULL OR source != 'mock')")
    suspend fun getAny(id: Long): StrategyEntity?

    @Query(BASE_ROW_SQL + " WHERE (s.source IS NULL OR s.source != 'mock') AND s.id = :id")
    suspend fun rowAny(id: Long): StrategyRow?

    @Query(
        "SELECT s.id, s.name, s.lottery, s.source, v.version AS currentVersion, v.status AS status, " +
            "CASE WHEN s.status = 'disabled' THEN 1 ELSE 0 END AS disabled, s.updatedAt, v.summary, v.method, v.ruleJson, " +
            "v.mergeMode AS mergeMode " +
            "FROM strategies s " +
            "JOIN strategy_versions v ON v.strategyId = s.id AND v.version = :version " +
            "WHERE s.id = :id AND (s.source IS NULL OR s.source != 'mock')",
    )
    suspend fun versionRow(id: Long, version: Int): StrategyRow?

    @Query("SELECT id FROM strategies WHERE source = 'mock'")
    suspend fun debugMockStrategyIds(): List<Long>

    @Query(BASE_ROW_SQL + " ORDER BY s.updatedAt DESC")
    suspend fun debugAllRows(): List<StrategyRow>

    @Query("SELECT * FROM strategies WHERE id = :id")
    suspend fun debugGet(id: Long): StrategyEntity?

    @Query("SELECT COUNT(*) FROM predictions WHERE strategyId = :strategyId AND (vendorId IS NULL OR vendorId != 'mock')")
    suspend fun countFormalPredictionsForStrategy(strategyId: Long): Int

    @Query("DELETE FROM strategies WHERE id IN (:approvedIds) AND source = 'mock'")
    suspend fun deleteMockStrategies(approvedIds: List<Long>): Int

    @Insert
    suspend fun insert(s: StrategyEntity): Long

    @Update
    suspend fun update(s: StrategyEntity)

    @Query("DELETE FROM strategies WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM strategies")
    suspend fun deleteAll()

    companion object {
        const val BASE_ROW_SQL = "SELECT s.id, s.name, s.lottery, s.source, s.currentVersion, s.status, " +
            "CASE WHEN s.status = 'disabled' THEN 1 ELSE 0 END AS disabled, s.updatedAt, v.summary, v.method, v.ruleJson, " +
            "v.mergeMode AS mergeMode " +
            "FROM strategies s " +
            "JOIN strategy_versions v ON v.strategyId = s.id AND v.version = s.currentVersion"

        const val ROW_SQL = BASE_ROW_SQL + " WHERE (s.source IS NULL OR s.source != 'mock') AND (s.status IS NULL OR s.status != 'candidate')"
    }
}

@Dao
interface StrategyVersionDao {
    @Query("SELECT * FROM strategy_versions WHERE strategyId = :strategyId AND version = :version")
    suspend fun get(strategyId: Long, version: Int): StrategyVersionEntity?

    @Query("SELECT * FROM strategy_versions WHERE strategyId = :strategyId ORDER BY version")
    suspend fun versions(strategyId: Long): List<StrategyVersionEntity>

    @Query("SELECT * FROM strategy_versions WHERE strategyId = :strategyId AND (status IS NULL OR status NOT IN ('candidate', 'expired')) ORDER BY version")
    suspend fun formalVersions(strategyId: Long): List<StrategyVersionEntity>

    @Query("UPDATE strategy_versions SET status = 'expired' WHERE strategyId = :strategyId AND version != :activatedVersion AND status = 'candidate'")
    suspend fun expireOtherCandidates(strategyId: Long, activatedVersion: Int): Int

    @Query("SELECT COALESCE(MAX(version), 0) FROM strategy_versions WHERE strategyId = :strategyId")
    suspend fun maxVersion(strategyId: Long): Int

    @Insert
    suspend fun insert(v: StrategyVersionEntity): Long

    @Update
    suspend fun update(v: StrategyVersionEntity)

    @Query("DELETE FROM strategy_versions WHERE strategyId = :strategyId")
    suspend fun deleteForStrategy(strategyId: Long)

    @Query("DELETE FROM strategy_versions WHERE strategyId IN (SELECT id FROM strategies WHERE id IN (:approvedStrategyIds) AND source = 'mock')")
    suspend fun deleteMockVersions(approvedStrategyIds: List<Long>): Int

    @Query("DELETE FROM strategy_versions")
    suspend fun deleteAll()
}

@Dao
interface PredictionDao {
    @Query("SELECT * FROM predictions WHERE isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PredictionEntity>>

    @Query("SELECT * FROM predictions WHERE isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY createdAt DESC")
    suspend fun all(): List<PredictionEntity>

    @Query(
        "SELECT strategyId, SUM(CASE WHEN status IN ('hit', 'reward') THEN 1 ELSE 0 END) AS hits, " +
            "SUM(CASE WHEN status IN ('hit', 'miss', 'reward', 'punish') THEN 1 ELSE 0 END) AS settled, " +
            "SUM(CASE WHEN status = 'pending' THEN 1 ELSE 0 END) AS pending " +
            "FROM predictions WHERE strategyId IS NOT NULL AND isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock') GROUP BY strategyId",
    )
    fun observeStrategyStats(): Flow<List<StrategyStat>>

    @Query("SELECT * FROM predictions WHERE status = 'pending' AND isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock')")
    suspend fun pending(): List<PredictionEntity>

    @Query("SELECT * FROM predictions WHERE id = :id")
    suspend fun get(id: Long): PredictionEntity?

    @Query("SELECT * FROM predictions WHERE strategyId = :strategyId AND strategyVersion = :version AND isLatest = 1")
    suspend fun forVersion(strategyId: Long, version: Int): List<PredictionEntity>

    /** 这个会话最近一条预测，用来在状态块里带策略版本。 */
    @Query("SELECT * FROM predictions WHERE sessionId = :sessionId ORDER BY id DESC LIMIT 1")
    suspend fun latestForSession(sessionId: Long): PredictionEntity?

    @Query("SELECT id FROM predictions WHERE sessionId = :sessionId AND result = 'pending' AND isLatest = 1 ORDER BY id")
    suspend fun pendingIdsForSession(sessionId: Long): List<Long>

    @Query("SELECT * FROM predictions WHERE id = :id")
    fun observe(id: Long): Flow<PredictionEntity?>

    /** 同一彩种同一期当前有效的那张（过渡期旧调用不区分策略）。 */
    @Query("SELECT * FROM predictions WHERE lottery = :lottery AND expect = :expect AND isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock')")
    suspend fun byIssue(lottery: String, expect: String): PredictionEntity?

    /** 同一策略同一期当前有效的那张，用来决定 append 还是 supersede。 */
    @Query("SELECT * FROM predictions WHERE lottery = :lottery AND expect = :expect AND strategyId = :strategyId AND isLatest = 1 AND (vendorId IS NULL OR vendorId != 'mock')")
    suspend fun latest(lottery: String, expect: String, strategyId: Long): PredictionEntity?

    @Insert
    suspend fun insert(p: PredictionEntity): Long

    @Update
    suspend fun update(p: PredictionEntity)

    @Query(
        "UPDATE predictions SET isLatest = 0, status = 'superseded', result = 'superseded', " +
            "supersededBy = :newId, supersededAt = :now WHERE id = :id",
    )
    suspend fun markSuperseded(id: Long, newId: Long, now: Long)

    @Query("DELETE FROM predictions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM predictions")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM predictions WHERE lottery = :lottery AND expect = :expect AND (vendorId IS NULL OR vendorId != 'mock')")
    suspend fun countByIssue(lottery: String, expect: String): Int

    @Query("SELECT * FROM predictions WHERE lottery = :lottery AND scheme = 2 AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY expect, id")
    suspend fun workflowRows(lottery: String): List<PredictionEntity>

    @Query("SELECT * FROM predictions WHERE lottery = :lottery AND verdict IS NOT NULL AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY expect DESC, id DESC LIMIT 1")
    suspend fun previousJudged(lottery: String): PredictionEntity?

    @Query("SELECT strategyId FROM predictions WHERE lottery = :lottery AND verdict = 'punishment' AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY expect DESC, id DESC LIMIT 1")
    suspend fun latestPunishedStrategyId(lottery: String): Long?

    @Query("SELECT id FROM predictions WHERE vendorId = 'mock'")
    suspend fun debugMockPredictionIds(): List<Long>

    @Query("SELECT DISTINCT lottery FROM predictions WHERE id IN (:ids) AND vendorId = 'mock'")
    suspend fun lotteriesForMockIds(ids: List<Long>): List<String>

    @Query("DELETE FROM predictions WHERE id IN (:approvedIds) AND vendorId = 'mock'")
    suspend fun deleteMockPredictions(approvedIds: List<Long>): Int
}

@Dao
interface PredictionPlayDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<PredictionPlayEntity>)

    @Query("DELETE FROM prediction_plays WHERE predictionId = :predictionId")
    suspend fun deleteForPrediction(predictionId: Long)

    @Query("DELETE FROM prediction_plays WHERE predictionId IN (SELECT id FROM predictions WHERE id IN (:approvedPredIds) AND vendorId = 'mock')")
    suspend fun deleteMockPlays(approvedPredIds: List<Long>): Int

    @Query("SELECT * FROM prediction_plays WHERE predictionId = :predictionId ORDER BY play, level")
    suspend fun forPrediction(predictionId: Long): List<PredictionPlayEntity>

    @Query(PREDICTION_PLAY_TOTALS)
    suspend fun totals(): List<PlayTotal>
}

/** 按玩法/层级汇总；不依赖 JSON1，JSON1 不可用时照样能跑。 */
const val PREDICTION_PLAY_TOTALS =
    "SELECT play, level, SUM(hitCount) AS hits, SUM(lineCount) AS lines, SUM(netScoreMilli) AS net " +
        "FROM prediction_plays GROUP BY play, level ORDER BY play, level"

data class PlayTotal(val play: String, val level: Int, val hits: Long, val lines: Long, val net: Long)

@Dao
interface LotteryStateDao {
    @Query("SELECT * FROM lottery_state WHERE lottery = :lottery")
    suspend fun get(lottery: String): LotteryStateEntity?

    @Query("SELECT * FROM lottery_state")
    suspend fun all(): List<LotteryStateEntity>

    @Upsert
    suspend fun upsert(state: LotteryStateEntity)

    @Query("DELETE FROM lottery_state")
    suspend fun deleteAll()
}

data class LessonStats(val judged: Int, val rewards: Int, val punishments: Int)

@Dao
interface LessonDao {
    @Query("SELECT * FROM lessons WHERE lottery = :lottery AND active = 1 ORDER BY id")
    suspend fun active(lottery: String): List<LessonEntity>

    @Query("""
        SELECT l.* FROM lessons l
        LEFT JOIN reviews r ON r.id = l.createdReviewId
        LEFT JOIN predictions p ON p.id = r.predictionId
        WHERE l.lottery = :lottery 
          AND l.active = 1
          AND (
            l.createdReviewId IS NULL
            OR
            (r.id IS NOT NULL AND p.id IS NOT NULL AND (p.vendorId IS NULL OR p.vendorId != 'mock'))
          )
        ORDER BY l.id
    """)
    suspend fun activeFormalLessons(lottery: String): List<LessonEntity>

    @Query("SELECT * FROM lessons WHERE lottery = :lottery ORDER BY id")
    suspend fun all(lottery: String): List<LessonEntity>

    @Insert
    suspend fun insert(lesson: LessonEntity): Long

    @Insert
    suspend fun insertAll(lessons: List<LessonEntity>): List<Long>

    @Query("UPDATE lessons SET active = 0, deletedAt = :now, deletedReviewId = :reviewId, deleteReason = :reason WHERE id IN (:ids)")
    suspend fun deleteLessons(ids: List<Long>, reviewId: Long, reason: String, now: Long)

    @Query("UPDATE lessons SET triggerCount = triggerCount + 1 WHERE id IN (:ids)")
    suspend fun bumpTriggers(ids: List<Long>)

    @Query("""
        SELECT 
            COALESCE(SUM(CASE WHEN verdict IN ('hit', 'miss', 'reward', 'punishment') THEN 1 ELSE 0 END), 0) AS judged,
            COALESCE(SUM(CASE WHEN verdict IN ('hit', 'reward') THEN 1 ELSE 0 END), 0) AS rewards,
            COALESCE(SUM(CASE WHEN verdict IN ('miss', 'punishment') THEN 1 ELSE 0 END), 0) AS punishments
        FROM predictions
        WHERE lottery = :lottery
          AND createdAt >= :createdAt
          AND (:deletedAt IS NULL OR createdAt <= :deletedAt)
          AND (vendorId IS NULL OR vendorId != 'mock')
    """)
    suspend fun stats(lottery: String, createdAt: Long, deletedAt: Long?): LessonStats

    @Query("""
        DELETE FROM lessons 
        WHERE id IN (:approvedIds) 
          AND createdReviewId IS NOT NULL 
          AND createdReviewId IN (
            SELECT r.id FROM reviews r 
            JOIN predictions p ON r.predictionId = p.id 
            WHERE p.vendorId = 'mock'
          )
    """)
    suspend fun deleteMockLessons(approvedIds: List<Long>): Int

    @Query("DELETE FROM lessons")
    suspend fun deleteAll()
}

@Dao
interface RejectionDao {
    @Insert
    suspend fun insert(r: RejectionEntity): Long

    @Query("SELECT * FROM prediction_rejections WHERE id = :id")
    suspend fun get(id: Long): RejectionEntity?

    @Query("SELECT * FROM prediction_rejections WHERE lottery = :lottery ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun recent(lottery: String, limit: Int): List<RejectionEntity>

    @Query("""
        DELETE FROM prediction_rejections 
        WHERE id IN (
            SELECT r.id FROM prediction_rejections r 
            JOIN strategies s ON r.strategyId = s.id 
            WHERE s.id IN (:approvedStrategyIds) AND s.source = 'mock' AND r.lottery = s.lottery
        )
    """)
    suspend fun deleteMockRejections(approvedStrategyIds: List<Long>): Int

    @Query("DELETE FROM prediction_rejections")
    suspend fun deleteAll()
}

@Dao
interface MemoryDao {
    @Insert
    suspend fun insert(m: MemoryEntity): Long

    @Query("DELETE FROM memory WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM memory WHERE id = :id")
    suspend fun get(id: Long): MemoryEntity?

    /** FTS5 不可用时的关键词回退；FTS5 可用时走 memory_fts。 */
    @Query(
        "SELECT * FROM memory WHERE summary LIKE '%' || :query || '%' OR tags LIKE '%' || :query || '%' " +
            "ORDER BY createdAt DESC LIMIT :limit",
    )
    suspend fun searchLike(query: String, limit: Int): List<MemoryEntity>

    @Query("SELECT * FROM memory WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<MemoryEntity>

    @Query("SELECT * FROM memory ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<MemoryEntity>

    @Query("SELECT * FROM memory ORDER BY id")
    suspend fun all(): List<MemoryEntity>

    @Query(
        "SELECT * FROM memory WHERE tags LIKE '%summary%' AND tags LIKE '%session:' || :sessionId || '%' " +
            "ORDER BY createdAt DESC, id DESC LIMIT 1",
    )
    suspend fun latestSummary(sessionId: Long): MemoryEntity?

    @Query("SELECT COUNT(*) FROM memory")
    suspend fun count(): Int

    @Query("DELETE FROM memory")
    suspend fun deleteAll()
}

@Dao
interface ReviewDao {
    @Query(
        "SELECT r.* FROM reviews r JOIN predictions p ON p.id = r.predictionId " +
            "WHERE (:lottery IS NULL OR p.lottery = :lottery) AND (:strategyId IS NULL OR p.strategyId = :strategyId) " +
            "AND (p.vendorId IS NULL OR p.vendorId != 'mock') " +
            "ORDER BY r.updatedAt DESC LIMIT :limit",
    )
    suspend fun list(lottery: String?, strategyId: Long?, limit: Int): List<ReviewEntity>

    @Query(
        "SELECT r.id, r.predictionId, p.lottery, p.expect, p.status, r.kind, r.decision, r.rootCause, r.updatedAt, d.openTime AS drawTime, p.verdict AS verdict " +
            "FROM reviews r JOIN predictions p ON p.id = r.predictionId LEFT JOIN draws d ON d.lottery = p.lottery AND d.expect = p.expect " +
            "WHERE p.strategyId = :strategyId AND (p.vendorId IS NULL OR p.vendorId != 'mock') ORDER BY p.createdAt DESC",
    )
    fun observeForStrategy(strategyId: Long): Flow<List<ReviewRow>>

    @Query("SELECT id FROM reviews WHERE predictionId = :predictionId")
    fun observeIdFor(predictionId: Long): Flow<Long?>

    @Query("SELECT predictionId FROM reviews")
    suspend fun reviewedIds(): List<Long>

    @Query("SELECT r.* FROM reviews r JOIN predictions p ON p.id = r.predictionId WHERE r.id = :id AND (p.vendorId IS NULL OR p.vendorId != 'mock')")
    suspend fun get(id: Long): ReviewEntity?

    @Query("SELECT * FROM reviews WHERE id = :id")
    suspend fun debugGet(id: Long): ReviewEntity?

    @Query("SELECT * FROM reviews WHERE predictionId = :predictionId")
    suspend fun byPrediction(predictionId: Long): ReviewEntity?

    @Query("DELETE FROM reviews WHERE id IN (:approvedIds) AND predictionId IN (SELECT id FROM predictions WHERE vendorId = 'mock')")
    suspend fun deleteMockReviews(approvedIds: List<Long>): Int

    @Upsert
    suspend fun upsert(r: ReviewEntity): Long

    @Query("DELETE FROM reviews")
    suspend fun deleteAll()
}

@Dao
interface CombinationDao {
    @Query("SELECT * FROM combination WHERE ruleHash = :ruleHash AND dataVersion = :dataVersion AND engineVersion = :engineVersion")
    suspend fun byKey(ruleHash: String, dataVersion: String, engineVersion: String): CombinationEntity?

    @Query("SELECT * FROM combination WHERE id = :id")
    suspend fun get(id: Long): CombinationEntity?

    @Query("DELETE FROM combination")
    suspend fun deleteAll()

    @Insert
    suspend fun insert(c: CombinationEntity): Long
}

@Dao
interface DrawDao {
    @Query("SELECT * FROM draws WHERE lottery = :lottery ORDER BY expect DESC LIMIT :limit")
    suspend fun recent(lottery: String, limit: Int): List<DrawEntity>

    @Query("SELECT * FROM draws WHERE lottery = :lottery ORDER BY expect DESC LIMIT :limit")
    fun observeRecent(lottery: String, limit: Int): Flow<List<DrawEntity>>

    @Query("SELECT * FROM draws WHERE lottery = :lottery AND expect = :expect")
    suspend fun get(lottery: String, expect: String): DrawEntity?

    @Query("SELECT COUNT(*) FROM draws WHERE lottery = :lottery")
    suspend fun count(lottery: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<DrawEntity>)

    /** 全部缓存，期号升序（同一彩种期号定长，字符串顺序就是期号顺序）。 */
    @Query("SELECT * FROM draws WHERE lottery = :lottery ORDER BY expect")
    suspend fun all(lottery: String): List<DrawEntity>

    /** 期号不晚于 expect 的最后 limit 期（新的在前）。 */
    @Query("SELECT * FROM draws WHERE lottery = :lottery AND expect <= :expect ORDER BY expect DESC LIMIT :limit")
    suspend fun upTo(lottery: String, expect: String, limit: Int): List<DrawEntity>

    @Query("SELECT MIN(openTime) FROM draws WHERE lottery = :lottery")
    suspend fun earliestTime(lottery: String): String?

    @Query("SELECT MAX(openTime) FROM draws WHERE lottery = :lottery")
    suspend fun latestTime(lottery: String): String?

    @Query("DELETE FROM draws WHERE lottery = :lottery AND openTime < :time")
    suspend fun deleteBefore(lottery: String, time: String): Int
}

@Dao
interface UsageDao {
    @Insert
    suspend fun insert(u: UsageEntity)

    @Query("SELECT day, SUM(inputTokens) AS input, SUM(outputTokens) AS output FROM usage WHERE day >= :fromDay GROUP BY day ORDER BY day")
    fun observeDaily(fromDay: String): Flow<List<DayUsage>>

    @Query("SELECT SUM(inputTokens) AS input, SUM(outputTokens) AS output, SUM(cacheRead) AS cacheRead, COUNT(*) AS calls FROM usage")
    fun observeTotal(): Flow<TotalUsage>

    @Query("SELECT SUM(inputTokens) AS input, SUM(outputTokens) AS output, SUM(cacheRead) AS cacheRead, COUNT(*) AS calls FROM usage WHERE day = :day")
    fun observeDay(day: String): Flow<TotalUsage>

    @Query(USAGE_BY_VENDOR)
    fun observeByVendor(): Flow<List<VendorUsage>>

    @Query(USAGE_BY_VENDOR_DAY)
    fun observeDayByVendor(day: String): Flow<List<VendorUsage>>

    @Query("DELETE FROM usage")
    suspend fun deleteAll()
}

/** 第 1 → 2 版：删掉格式对不上的旧策略、旧预测（重做计划第九节），新表由 Room 自动建。 */
@DeleteTable.Entries(DeleteTable(tableName = "strategies"), DeleteTable(tableName = "predictions"))
class Migration1To2 : AutoMigrationSpec

/** 第 4 → 5 版：删掉已经没有任何代码引用的旧 backtest 表；其他表原样保留。 */
@DeleteTable.Entries(DeleteTable(tableName = "backtest"))
class Migration4To5 : AutoMigrationSpec

@Database(
    entities = [
        SessionEntity::class, MessageEntity::class, DrawEntity::class, UsageEntity::class,
        StrategyEntity::class, StrategyVersionEntity::class, PredictionEntity::class, ReviewEntity::class,
        PredictionPlayEntity::class, MemoryEntity::class,
        ToolOutputEntity::class,
        CombinationEntity::class,
        LotteryStateEntity::class, LessonEntity::class, RejectionEntity::class,
    ],
    version = 7,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2, spec = Migration1To2::class),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5, spec = Migration4To5::class),
    ],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun messages(): MessageDao
    abstract fun strategies(): StrategyDao
    abstract fun strategyVersions(): StrategyVersionDao
    abstract fun predictions(): PredictionDao
    abstract fun predictionPlays(): PredictionPlayDao
    abstract fun reviews(): ReviewDao
    abstract fun memory(): MemoryDao
    abstract fun toolOutputs(): ToolOutputDao
    abstract fun combinations(): CombinationDao
    abstract fun draws(): DrawDao
    abstract fun usage(): UsageDao
    abstract fun lotteryStates(): LotteryStateDao
    abstract fun lessons(): LessonDao
    abstract fun rejections(): RejectionDao

    companion object {
        val MIGRATIONS: Array<androidx.room.migration.Migration> = arrayOf(Migration2To3, Migration5To6, Migration6To7)

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "celue.db")
                .addMigrations(*MIGRATIONS)
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(connection: androidx.sqlite.SQLiteConnection) {
                        // 没有 FTS5 的 SQLite 构建不影响主库；MemoryStore 会用 LIKE 回退。
                        runCatching { connection.execSQL(CREATE_MEMORY_FTS) }
                    }
                })
                .build()
    }
}
