package com.celue.ai.ai

import androidx.room.withTransaction
import com.celue.ai.data.AppDatabase
import com.celue.ai.data.PredictionEntity
import com.celue.ai.data.SessionEntity
import com.celue.ai.data.SettingsStore
import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import com.celue.ai.lottery.Lottery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** 开奖后自动复盘的规则：挑哪些单、由谁来写。 */
object AutoReviewPolicy {
    const val MAX_PER_RUN = 3

    /** 已判奖惩、还没复盘、没自动试过、开关打开以后才建的单（只认 scheme=2）；先复盘最新的，一次最多 [limit] 张。 */
    fun pick(all: List<PredictionEntity>, reviewed: Set<Long>, attempted: Set<Long>, since: Long, limit: Int = MAX_PER_RUN): List<PredictionEntity> =
        all.filter { it.scheme == 2 && it.verdict != null && it.id !in reviewed && it.id !in attempted && it.createdAt >= since && it.vendorId != "mock" }
            .sortedByDescending { it.createdAt }
            .take(limit)

    /** 仅认已有真实复盘记录的自动处理标记，避免中断/限流留下的孤儿标记导致后续预测出单永久死锁。 */
    fun validAttempted(attempted: Set<Long>, reviewed: Set<Long>): Set<Long> = attempted.intersect(reviewed)

    /** 由做这单的厂商和模型来写（担责）；那家没 Key 就用当前选中的；都没有返回 null（等有 Key 再补）。 */
    fun reviewer(p: PredictionEntity, hasKey: (String) -> Boolean, currentVendor: String, currentModel: String): Pair<String, String>? = when {
        p.vendorId.isNotBlank() && p.model.isNotBlank() && hasKey(p.vendorId) -> p.vendorId to p.model
        hasKey(currentVendor) -> currentVendor to currentModel
        else -> null
    }
}

/**
 * 开奖后自动复盘：对奖后调 [kick]，挑出该复盘的单，每张新开一个会话，让模型只写复盘。
 * 在后台作用域里一张一张跑，不受对话页「停止」影响；正在跑时又来一次，跑完再看一遍。
 */
class AutoReviewer(
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val engine: ChatEngine,
    private val scope: CoroutineScope,
) {
    private val running = AtomicBoolean(false)
    @Volatile private var again = false

    fun kick() {
        if (!settings.autoReview.value) return
        if (!running.compareAndSet(false, true)) { again = true; return }
        scope.launch(Dispatchers.IO) {
            try {
                do { again = false; runOnce() } while (again)
            } finally {
                running.set(false)
            }
        }
    }

    private suspend fun runOnce() {
        val reviewed = db.reviews().reviewedIds().toSet()
        val validAttempted = AutoReviewPolicy.validAttempted(settings.autoReviewed(), reviewed)
        val picked = AutoReviewPolicy.pick(db.predictions().all(), reviewed, validAttempted, settings.autoReviewSince)
        for (p in picked) {
            if (!settings.autoReview.value) return
            val prefs = settings.chat.value
            val (vid, model) = AutoReviewPolicy.reviewer(p, { !settings.apiKey(it).isNullOrBlank() }, prefs.vendorId, prefs.model) ?: continue
            val key = settings.apiKey(vid) ?: continue
            val lang = Lang.ui()
            val lottery = Msg.t(lang, "ui.lottery.${p.lottery}")
            val issue = if (Lottery.of(p.lottery)?.isDaily == false) p.expect.takeLast(3) else p.expect
            val text = Msg.t(lang, "ui.auto_review_prompt", lottery, issue, p.id)
            val title = Msg.t(lang, "ui.auto_review_title", lottery, issue)
            // 清理因进程中断/强杀留下的同标题孤儿半截自动复盘会话（且该预测尚未生成任何 review），避免会话列表堆积
            if (db.reviews().byPrediction(p.id) == null) {
                val orphans = db.sessions().byTitle(title).filter { it.id != p.sessionId }
                if (orphans.isNotEmpty()) {
                    db.withTransaction {
                        orphans.forEach { orphan ->
                            db.messages().deleteForSession(orphan.id)
                            db.sessions().delete(orphan.id)
                        }
                    }
                }
            }
            val now = System.currentTimeMillis()
            val sid = db.sessions().insert(SessionEntity(title = title, createdAt = now, updatedAt = now))
            val turn = UiTurn(now, text, now).apply { this.model = model }
            val cfg = RunConfig(settings.vendor(vid), key, model, prefs.level, settings.fallback.value)
            runCatching { engine.runTurn(sid, turn, text, cfg, background = true) }
            // 仅当复盘记录已真实落库后才标记，确保中途报错/限流/被杀时可自动重试
            if (db.reviews().byPrediction(p.id) != null) {
                settings.markAutoReviewed(p.id)
            }
        }
    }
}
