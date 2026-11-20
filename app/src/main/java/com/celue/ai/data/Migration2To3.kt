package com.celue.ai.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** 第 3 版默认建的 FTS5 索引；Room 不管理虚拟表，建库回调和迁移里各建一次。 */
const val CREATE_MEMORY_FTS = "CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts USING fts5(summary, tags)"

/**
 * 第 2 → 3 版：清空旧策略/预测/复盘/组合/回测（用户定），按 v3 契约重建。
 * 会话、消息、开奖、用量原样保留。建表 SQL 与 Room 导出的 3.json 一致。
 */
object Migration2To3 : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        // 旧格式的数据直接清空；表和列在阶段 4–6 换完前不再使用。
        connection.execSQL("DROP TABLE IF EXISTS `strategy`")
        connection.execSQL("DROP TABLE IF EXISTS `strategy_version`")
        connection.execSQL("DROP TABLE IF EXISTS `prediction`")
        connection.execSQL("DROP TABLE IF EXISTS `review`")
        connection.execSQL("DELETE FROM `combination`")
        connection.execSQL("DELETE FROM `backtest`")

        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `strategies` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, `lottery` TEXT NOT NULL, `source` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`currentVersion` INTEGER NOT NULL, `lockedAt` INTEGER, `lockReviewId` INTEGER, " +
                "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `strategy_versions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`strategyId` INTEGER NOT NULL, `version` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                "`summary` TEXT NOT NULL, `method` TEXT NOT NULL, `ruleJson` TEXT, `ruleHash` TEXT, `searchId` INTEGER, " +
                "`backtestId` INTEGER, `reason` TEXT NOT NULL, `fromReviewId` INTEGER, `author` TEXT NOT NULL, " +
                "`lockedAt` INTEGER, `lockReviewId` INTEGER, `createdAt` INTEGER NOT NULL)",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `predictions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`lottery` TEXT NOT NULL, `expect` TEXT NOT NULL, `strategyId` INTEGER, `strategyVersion` INTEGER, " +
                "`attempt` INTEGER NOT NULL, `isLatest` INTEGER NOT NULL, `supersededBy` INTEGER, `supersededAt` INTEGER, " +
                "`zodiacPool` TEXT NOT NULL, `numberPool` TEXT NOT NULL, `specialPool` TEXT NOT NULL, " +
                "`basisStrategy` TEXT NOT NULL, `basisSpecial` TEXT NOT NULL, `basisJudgement` TEXT NOT NULL, " +
                "`combinationId` INTEGER, `playsJson` TEXT NOT NULL, `picksJson` TEXT NOT NULL, `resultsJson` TEXT, " +
                "`netScoreMilli` INTEGER NOT NULL, `cumulativeScoreMilli` INTEGER, `drawdownMilli` INTEGER, " +
                "`maxDrawdownMilli` INTEGER, `result` TEXT NOT NULL, `status` TEXT NOT NULL, `actual` INTEGER, " +
                "`rank` INTEGER, `diagnosisJson` TEXT, `searchId` INTEGER, `backtestId` INTEGER, " +
                "`vendorId` TEXT NOT NULL, `model` TEXT NOT NULL, `sessionId` INTEGER, `createdAt` INTEGER NOT NULL, " +
                "`settledAt` INTEGER)",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `reviews` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`predictionId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `decision` TEXT NOT NULL, `newReason` TEXT, " +
                "`searchId` INTEGER, `resolvedVersionId` INTEGER, `resolvedStrategyId` INTEGER, `rootCause` TEXT NOT NULL, " +
                "`detail` TEXT NOT NULL, `measuresJson` TEXT NOT NULL, `conclusion` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `prediction_plays` (`predictionId` INTEGER NOT NULL, `play` TEXT NOT NULL, " +
                "`level` INTEGER NOT NULL, `picksJson` TEXT NOT NULL, `lineCount` INTEGER NOT NULL, " +
                "`hitCount` INTEGER NOT NULL, `netScoreMilli` INTEGER NOT NULL, " +
                "PRIMARY KEY(`predictionId`, `play`, `level`), " +
                "FOREIGN KEY(`predictionId`) REFERENCES `predictions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `backtest_results` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`searchId` INTEGER NOT NULL, `lottery` TEXT NOT NULL, `ruleHash` TEXT NOT NULL, " +
                "`configHash` TEXT NOT NULL, `dataVersion` TEXT NOT NULL, `engineVersion` INTEGER NOT NULL, " +
                "`splitMode` TEXT NOT NULL, `splitPolicyJson` TEXT NOT NULL, `trainNetMilli` INTEGER NOT NULL, " +
                "`validationNetMilli` INTEGER NOT NULL, `testNetMilli` INTEGER NOT NULL, " +
                "`trainPeakMilli` INTEGER NOT NULL, `validationPeakMilli` INTEGER NOT NULL, `testPeakMilli` INTEGER NOT NULL, " +
                "`trainMaxDrawdownMilli` INTEGER NOT NULL, `validationMaxDrawdownMilli` INTEGER NOT NULL, " +
                "`testMaxDrawdownMilli` INTEGER NOT NULL, `trainValid` INTEGER NOT NULL, " +
                "`validationValid` INTEGER NOT NULL, `testValid` INTEGER NOT NULL, `neighborhoodJson` TEXT, " +
                "`segmentsJson` TEXT NOT NULL, `gameplayJson` TEXT NOT NULL, `reportJson` TEXT NOT NULL, " +
                "`passed` INTEGER NOT NULL, `rejectReason` TEXT, `createdAt` INTEGER NOT NULL)",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `memory` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`summary` TEXT NOT NULL, `tags` TEXT NOT NULL, `sourceSessionId` INTEGER, " +
                "`sourcePredictionId` INTEGER, `createdAt` INTEGER NOT NULL)",
        )

        connection.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_strategy_versions_strategyId_version` " +
                "ON `strategy_versions` (`strategyId`, `version`)",
        )
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_strategy_versions_searchId` ON `strategy_versions` (`searchId`)")
        connection.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_predictions_lottery_expect_strategyId_attempt` " +
                "ON `predictions` (`lottery`, `expect`, `strategyId`, `attempt`)",
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_predictions_lottery_expect_strategyId_isLatest` " +
                "ON `predictions` (`lottery`, `expect`, `strategyId`, `isLatest`)",
        )
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_predictions_strategyId_result` ON `predictions` (`strategyId`, `result`)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_reviews_predictionId` ON `reviews` (`predictionId`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_reviews_kind_decision` ON `reviews` (`kind`, `decision`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_prediction_plays_play_level` ON `prediction_plays` (`play`, `level`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_backtest_results_searchId` ON `backtest_results` (`searchId`)")
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_backtest_results_lottery_ruleHash_engineVersion` " +
                "ON `backtest_results` (`lottery`, `ruleHash`, `engineVersion`)",
        )
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_backtest_results_createdAt` ON `backtest_results` (`createdAt`)")

        // 个别 Android SQLite 构建可能没编 FTS5；失败不影响主库，MemoryStore 会退回 LIKE。
        runCatching { connection.execSQL(CREATE_MEMORY_FTS) }
    }
}
