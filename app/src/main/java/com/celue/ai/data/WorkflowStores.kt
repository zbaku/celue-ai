package com.celue.ai.data

import com.celue.ai.workflow.DrawOutcome
import com.celue.ai.workflow.LotteryState
import com.celue.ai.workflow.StateEvent
import com.celue.ai.workflow.WorkflowStateMath
import org.json.JSONArray

data class NewLesson(val kind: String, val text: String)

class WorkflowStore(private val db: AppDatabase) {
    suspend fun state(lottery: String): LotteryState {
        val entity = db.lotteryStates().get(lottery)
        return if (entity != null) {
            LotteryState(
                losingStreak = entity.losingStreak,
                mustSwitch = false,
                originalStrategyId = entity.originalStrategyId,
            )
        } else {
            LotteryState()
        }
    }

    suspend fun states(): Map<String, LotteryState> {
        val rows = db.lotteryStates().all()
        return rows.associate {
            it.lottery to LotteryState(
                losingStreak = it.losingStreak,
                mustSwitch = false,
                originalStrategyId = it.originalStrategyId,
            )
        }
    }

    suspend fun recomputeInternal(lottery: String) {
        val rows = db.predictions().workflowRows(lottery)
        val events = mutableListOf<StateEvent>()
        for (r in rows) {
            if (r.switched) {
                events += StateEvent.Switched
            }
            if (r.verdict != null && r.strategyId != null) {
                val outcome = WorkflowStateMath.outcomeFromVerdictText(r.verdict)
                if (outcome != null && outcome != DrawOutcome.NOT_PLAYED) {
                    events += StateEvent.Observed(outcome, r.strategyId)
                }
            }
        }
        val newState = WorkflowStateMath.fold(events)
        db.lotteryStates().upsert(
            LotteryStateEntity(
                lottery = lottery,
                losingStreak = newState.losingStreak,
                mustSwitch = false,
                originalStrategyId = newState.originalStrategyId,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun recompute(lottery: String) = recomputeInternal(lottery)

    suspend fun activeLessons(lottery: String): List<LessonEntity> = db.lessons().activeFormalLessons(lottery)

    suspend fun allLessons(lottery: String): List<LessonEntity> = db.lessons().all(lottery)

    suspend fun addLessons(reviewId: Long, lottery: String, lessons: List<NewLesson>, now: Long = System.currentTimeMillis()) {
        if (lessons.isEmpty()) return
        val entities = lessons.map { l ->
            LessonEntity(
                lottery = lottery,
                kind = l.kind,
                text = l.text,
                specJson = null,
                active = true,
                triggerCount = 0,
                createdReviewId = reviewId,
                createdAt = now,
            )
        }
        db.lessons().insertAll(entities)
    }

    suspend fun deleteLessons(ids: List<Long>, reviewId: Long, reason: String, now: Long = System.currentTimeMillis()) {
        if (ids.isEmpty()) return
        db.lessons().deleteLessons(ids, reviewId, reason, now)
    }

    suspend fun recordRejection(
        lottery: String, expect: String, strategyId: Long?, categoryId: Long? = null,
        reasons: List<String>, now: Long = System.currentTimeMillis(),
    ) {
        val reasonsJson = JSONArray(reasons).toString()
        db.rejections().insert(
            RejectionEntity(
                lottery = lottery,
                expect = expect,
                strategyId = strategyId,
                categoryId = categoryId,
                reasonsJson = reasonsJson,
                createdAt = now,
            ),
        )
    }

    suspend fun recentRejections(lottery: String, limit: Int): List<RejectionEntity> =
        db.rejections().recent(lottery, limit)
}
