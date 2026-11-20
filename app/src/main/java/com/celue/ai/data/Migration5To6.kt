package com.celue.ai.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

object Migration5To6 : Migration(5, 6) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE strategies ADD COLUMN categoryId INTEGER")
        connection.execSQL("ALTER TABLE strategy_versions ADD COLUMN mergeMode TEXT NOT NULL DEFAULT 'manual'")
        connection.execSQL("ALTER TABLE predictions ADD COLUMN categoryId INTEGER")
        connection.execSQL("ALTER TABLE predictions ADD COLUMN scheme INTEGER NOT NULL DEFAULT 1")
        connection.execSQL("ALTER TABLE predictions ADD COLUMN verdict TEXT")
        connection.execSQL("ALTER TABLE predictions ADD COLUMN specialPass INTEGER")
        connection.execSQL("ALTER TABLE predictions ADD COLUMN lianMaPass INTEGER")
        connection.execSQL("ALTER TABLE predictions ADD COLUMN lianXiaoPass INTEGER")
        connection.execSQL("ALTER TABLE predictions ADD COLUMN switched INTEGER NOT NULL DEFAULT 0")

        connection.execSQL("CREATE TABLE IF NOT EXISTS `categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `lottery` TEXT NOT NULL, `name` TEXT NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_lottery_name` ON `categories` (`lottery`, `name`)")

        connection.execSQL("CREATE TABLE IF NOT EXISTS `lottery_state` (`lottery` TEXT NOT NULL, `losingStreak` INTEGER NOT NULL, `mustSwitch` INTEGER NOT NULL, `originalCategoryId` INTEGER, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`lottery`))")

        connection.execSQL("CREATE TABLE IF NOT EXISTS `lessons` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `lottery` TEXT NOT NULL, `kind` TEXT NOT NULL, `text` TEXT NOT NULL, `specJson` TEXT, `active` INTEGER NOT NULL, `triggerCount` INTEGER NOT NULL, `createdReviewId` INTEGER, `createdAt` INTEGER NOT NULL, `deletedAt` INTEGER, `deletedReviewId` INTEGER, `deleteReason` TEXT)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_lessons_lottery_kind_active` ON `lessons` (`lottery`, `kind`, `active`)")

        connection.execSQL("CREATE TABLE IF NOT EXISTS `prediction_rejections` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `lottery` TEXT NOT NULL, `expect` TEXT NOT NULL, `strategyId` INTEGER, `categoryId` INTEGER, `reasonsJson` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_prediction_rejections_lottery_createdAt` ON `prediction_rejections` (`lottery`, `createdAt`)")

        connection.execSQL("DROP INDEX IF EXISTS `index_predictions_lottery_expect_strategyId_attempt`")
        connection.execSQL("DROP INDEX IF EXISTS `index_predictions_lottery_expect_strategyId_isLatest`")
        connection.execSQL("DROP INDEX IF EXISTS `index_predictions_strategyId_result`")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_predictions_lottery_expect` ON `predictions` (`lottery`, `expect`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_predictions_lottery_scheme_expect` ON `predictions` (`lottery`, `scheme`, `expect`)")
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_predictions_strategyId_result` ON `predictions` (`strategyId`, `result`)")

        connection.execSQL("INSERT INTO categories(lottery, name, note, createdAt) SELECT DISTINCT lottery, '未分类', '升级前的旧策略', (strftime('%s','now') * 1000) FROM strategies")
        connection.execSQL("UPDATE strategies SET categoryId = (SELECT c.id FROM categories c WHERE c.lottery = strategies.lottery AND c.name = '未分类')")
        connection.execSQL("INSERT INTO lottery_state(lottery, losingStreak, mustSwitch, originalCategoryId, updatedAt) VALUES ('xinao', 0, 0, NULL, (strftime('%s','now') * 1000)), ('aomen', 0, 0, NULL, (strftime('%s','now') * 1000)), ('sanfen', 0, 0, NULL, (strftime('%s','now') * 1000))")
        connection.execSQL("DROP TABLE IF EXISTS backtest_results")
    }
}
