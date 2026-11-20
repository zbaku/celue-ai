package com.celue.ai.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.celue.ai.workflow.StateEvent
import com.celue.ai.workflow.Verdict
import com.celue.ai.workflow.WorkflowStateMath

object Migration6To7 : Migration(6, 7) {
    private val BASE_LOTTERIES = listOf("xinao", "aomen", "sanfen")

    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("DROP TABLE IF EXISTS `categories`")
        connection.execSQL("DROP TABLE IF EXISTS `lottery_state`")
        connection.execSQL("""
            CREATE TABLE IF NOT EXISTS `lottery_state` (
                `lottery` TEXT NOT NULL,
                `losingStreak` INTEGER NOT NULL,
                `mustSwitch` INTEGER NOT NULL,
                `originalStrategyId` INTEGER,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`lottery`)
            )
        """.trimIndent())

        val eventsByLottery = LinkedHashMap<String, MutableList<StateEvent>>()
        val selectStmt = connection.prepare(
            "SELECT lottery, verdict, strategyId, switched FROM predictions " +
                "WHERE scheme = 2 AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY expect, id",
        )
        try {
            while (selectStmt.step()) {
                val lottery = selectStmt.getText(0)
                val verdict = if (selectStmt.isNull(1)) null else selectStmt.getText(1)
                val strategyId = if (selectStmt.isNull(2)) null else selectStmt.getLong(2)
                val switched = selectStmt.getLong(3) != 0L

                val events = eventsByLottery.getOrPut(lottery) { mutableListOf() }
                if (switched) {
                    events += StateEvent.Switched
                }
                if (verdict != null && strategyId != null) {
                    val v = when (verdict) {
                        "reward" -> Verdict.REWARD
                        "punishment" -> Verdict.PUNISHMENT
                        else -> null
                    }
                    if (v != null) {
                        events += StateEvent.Judged(v, strategyId)
                    }
                }
            }
        } finally {
            selectStmt.close()
        }

        val now = System.currentTimeMillis()
        val lotteries = (BASE_LOTTERIES + eventsByLottery.keys).distinct()
        val insertStmt = connection.prepare(
            "INSERT INTO lottery_state(lottery, losingStreak, mustSwitch, originalStrategyId, updatedAt) " +
                "VALUES (?, ?, ?, ?, ?)",
        )
        try {
            for (lottery in lotteries) {
                val state = WorkflowStateMath.fold(eventsByLottery[lottery].orEmpty())
                insertStmt.reset()
                insertStmt.clearBindings()
                insertStmt.bindText(1, lottery)
                insertStmt.bindLong(2, state.losingStreak.toLong())
                insertStmt.bindLong(3, if (state.mustSwitch) 1L else 0L)
                val origId = state.originalStrategyId
                if (origId != null) {
                    insertStmt.bindLong(4, origId)
                } else {
                    insertStmt.bindNull(4)
                }
                insertStmt.bindLong(5, now)
                insertStmt.step()
            }
        } finally {
            insertStmt.close()
        }
    }
}
