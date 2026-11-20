package com.celue.ai.data

import com.celue.ai.workflow.StateEvent
import com.celue.ai.workflow.WorkflowStateMath
import java.sql.PreparedStatement

/**
 * 仅在测试套件中使用的定向清理协调器（严格禁止接入生产或真实 Debug 业务入口）。
 */
object MockDataCleaner {

    fun purgeMockAndHealStates(
        c: JdbcConnection,
        approvedPredIds: List<Long>,
        approvedReviewIds: List<Long>,
        approvedLessonIds: List<Long>,
        approvedStratIds: List<Long>,
        approvedRejection23: Boolean = false,
        simulateFailureAtStep: Int = 0,
    ) {
        c.jdbc.autoCommit = false
        try {
            // 1. 删除前业务归属预核查：若正式预测引用了待删除的 mock 策略，必须立即中止删除并报告
            for (sid in approvedStratIds) {
                val checkSql = "SELECT COUNT(*) AS cnt FROM predictions WHERE strategyId = ? AND (vendorId IS NULL OR vendorId != 'mock')"
                val formalCount = c.jdbc.prepareStatement(checkSql).use { ps ->
                    ps.setLong(1, sid)
                    ps.executeQuery().use { rs ->
                        if (rs.next()) rs.getInt("cnt") else 0
                    }
                }
                if (formalCount > 0) {
                    throw IllegalStateException("Strategy #$sid has $formalCount formal predictions referencing it! Aborting strategy deletion.")
                }
            }

            // 2. 核验历史拒绝记录 ID 23 的特征
            if (approvedRejection23) {
                val checkRejSql = "SELECT * FROM prediction_rejections WHERE id = 23"
                val matched = c.jdbc.createStatement().use { st ->
                    st.executeQuery(checkRejSql).use { rs ->
                        if (rs.next()) {
                            val lot = rs.getString("lottery")
                            val exp = rs.getString("expect")
                            val sid = rs.getLong("strategyId")
                            val reasons = rs.getString("reasonsJson") ?: ""
                            lot == "xinao" && exp == "2026320" && sid == 15L && reasons.contains("处于强制换策略大类状态")
                        } else false
                    }
                }
                if (!matched) {
                    throw IllegalStateException("Rejection #23 signature mismatch, aborting transaction!")
                }
            }

            // 3. 动态提取受影响的彩种集合
            val affectedLotteries = mutableSetOf<String>()
            if (approvedPredIds.isNotEmpty()) {
                val inClause = approvedPredIds.joinToString(",") { "?" }
                val lotSql = "SELECT DISTINCT lottery FROM predictions WHERE id IN ($inClause) AND vendorId = 'mock'"
                c.jdbc.prepareStatement(lotSql).use { ps ->
                    approvedPredIds.forEachIndexed { i, id -> ps.setLong(i + 1, id) }
                    ps.executeQuery().use { rs ->
                        while (rs.next()) affectedLotteries.add(rs.getString("lottery"))
                    }
                }
            }

            if (simulateFailureAtStep == 1) throw RuntimeException("Simulated failure at step 1")

            // 4.1 先删 mock lessons（必须且仅删关联到 mock review 的记录）
            if (approvedLessonIds.isNotEmpty()) {
                val inClause = approvedLessonIds.joinToString(",") { "?" }
                val delSql = """
                    DELETE FROM lessons 
                    WHERE id IN ($inClause) 
                      AND createdReviewId IS NOT NULL 
                      AND createdReviewId IN (
                        SELECT r.id FROM reviews r 
                        JOIN predictions p ON r.predictionId = p.id 
                        WHERE p.vendorId = 'mock'
                      )
                """.trimIndent()
                c.jdbc.prepareStatement(delSql).use { ps ->
                    approvedLessonIds.forEachIndexed { i, id -> ps.setLong(i + 1, id) }
                    ps.executeUpdate()
                }
            }

            // 4.2 次删 mock reviews（必须且仅删关联到 mock prediction 的记录）
            if (approvedReviewIds.isNotEmpty()) {
                val inClause = approvedReviewIds.joinToString(",") { "?" }
                val delSql = """
                    DELETE FROM reviews 
                    WHERE id IN ($inClause) 
                      AND predictionId IN (SELECT id FROM predictions WHERE vendorId = 'mock')
                """.trimIndent()
                c.jdbc.prepareStatement(delSql).use { ps ->
                    approvedReviewIds.forEachIndexed { i, id -> ps.setLong(i + 1, id) }
                    ps.executeUpdate()
                }
            }

            // 4.3 显式先删 mock prediction_plays
            if (approvedPredIds.isNotEmpty()) {
                val inClause = approvedPredIds.joinToString(",") { "?" }
                val delSql = """
                    DELETE FROM prediction_plays 
                    WHERE predictionId IN (SELECT id FROM predictions WHERE id IN ($inClause) AND vendorId = 'mock')
                """.trimIndent()
                c.jdbc.prepareStatement(delSql).use { ps ->
                    approvedPredIds.forEachIndexed { i, id -> ps.setLong(i + 1, id) }
                    ps.executeUpdate()
                }
            }

            // 4.4 删除 mock predictions（限定 vendorId = 'mock'）
            if (approvedPredIds.isNotEmpty()) {
                val inClause = approvedPredIds.joinToString(",") { "?" }
                val delSql = "DELETE FROM predictions WHERE id IN ($inClause) AND vendorId = 'mock'"
                c.jdbc.prepareStatement(delSql).use { ps ->
                    approvedPredIds.forEachIndexed { i, id -> ps.setLong(i + 1, id) }
                    ps.executeUpdate()
                }
            }

            if (simulateFailureAtStep == 2) throw RuntimeException("Simulated failure at step 2")

            // 4.5 删除审批的拒绝记录
            if (approvedRejection23) {
                val delRej23 = """
                    DELETE FROM prediction_rejections 
                    WHERE id = 23 
                      AND lottery = 'xinao' 
                      AND expect = '2026320' 
                      AND strategyId = 15 
                      AND reasonsJson LIKE '%处于强制换策略大类状态%'
                """.trimIndent()
                c.jdbc.createStatement().use { it.executeUpdate(delRej23) }
            }
            if (approvedStratIds.isNotEmpty()) {
                val inClause = approvedStratIds.joinToString(",") { "?" }
                val delRejSql = """
                    DELETE FROM prediction_rejections 
                    WHERE id IN (
                        SELECT r.id FROM prediction_rejections r 
                        JOIN strategies s ON r.strategyId = s.id 
                        WHERE s.id IN ($inClause) AND s.source = 'mock' AND r.lottery = s.lottery
                    )
                """.trimIndent()
                c.jdbc.prepareStatement(delRejSql).use { ps ->
                    approvedStratIds.forEachIndexed { i, id -> ps.setLong(i + 1, id) }
                    ps.executeUpdate()
                }
            }

            // 4.6 删除 mock strategy_versions（限定关联策略 source = 'mock'）
            if (approvedStratIds.isNotEmpty()) {
                val inClause = approvedStratIds.joinToString(",") { "?" }
                val delVerSql = "DELETE FROM strategy_versions WHERE strategyId IN (SELECT id FROM strategies WHERE id IN ($inClause) AND source = 'mock')"
                c.jdbc.prepareStatement(delVerSql).use { ps ->
                    approvedStratIds.forEachIndexed { i, id -> ps.setLong(i + 1, id) }
                    ps.executeUpdate()
                }
            }

            // 4.7 最后删除 mock strategies（限定 source = 'mock'）
            if (approvedStratIds.isNotEmpty()) {
                val inClause = approvedStratIds.joinToString(",") { "?" }
                val delStratSql = "DELETE FROM strategies WHERE id IN ($inClause) AND source = 'mock'"
                c.jdbc.prepareStatement(delStratSql).use { ps ->
                    approvedStratIds.forEachIndexed { i, id -> ps.setLong(i + 1, id) }
                    ps.executeUpdate()
                }
            }

            if (simulateFailureAtStep == 3) throw RuntimeException("Simulated failure at step 3")

            // 5. 多彩种状态原子重算：完全复用 WorkflowStateMath.fold() 核心业务逻辑
            for (lottery in affectedLotteries) {
                val selectSql = "SELECT * FROM predictions WHERE lottery = ? AND scheme = 2 AND (vendorId IS NULL OR vendorId != 'mock') ORDER BY expect, id"
                val events = mutableListOf<StateEvent>()
                c.jdbc.prepareStatement(selectSql).use { ps ->
                    ps.setString(1, lottery)
                    ps.executeQuery().use { rs ->
                        while (rs.next()) {
                            val switched = rs.getInt("switched") == 1
                            if (switched) events += StateEvent.Switched
                            val verdict = rs.getString("verdict")
                            val sid = rs.getLong("strategyId")
                            if (verdict != null && sid != 0L) {
                                val outcome = WorkflowStateMath.outcomeFromVerdictText(verdict)
                                if (outcome != null && outcome != com.celue.ai.workflow.DrawOutcome.NOT_PLAYED) {
                                    events += StateEvent.Observed(outcome, sid)
                                }
                            }
                        }
                    }
                }
                val newState = WorkflowStateMath.fold(events)
                val upsertStateSql = """
                    INSERT INTO lottery_state (lottery, losingStreak, mustSwitch, originalStrategyId, updatedAt)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT(lottery) DO UPDATE SET 
                        losingStreak = excluded.losingStreak,
                        mustSwitch = excluded.mustSwitch,
                        originalStrategyId = excluded.originalStrategyId,
                        updatedAt = excluded.updatedAt
                """.trimIndent()
                c.jdbc.prepareStatement(upsertStateSql).use { ps ->
                    ps.setString(1, lottery)
                    ps.setInt(2, newState.losingStreak)
                    ps.setInt(3, if (newState.mustSwitch) 1 else 0)
                    if (newState.originalStrategyId != null) ps.setLong(4, newState.originalStrategyId!!) else ps.setNull(4, java.sql.Types.INTEGER)
                    ps.setLong(5, System.currentTimeMillis())
                    ps.executeUpdate()
                }
            }

            c.jdbc.commit()
        } catch (e: Exception) {
            c.jdbc.rollback()
            throw e
        } finally {
            c.jdbc.autoCommit = true
        }
    }
}
