package com.celue.ai

import com.celue.ai.data.NewLesson
import com.celue.ai.data.PredictionEntity
import com.celue.ai.data.ReviewEntity
import com.celue.ai.workflow.Picks
import com.celue.ai.workflow.PicksParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 测试包专用（BuildConfig.TEST_HOOKS）：塞工作流数据（策略、预测、复盘、提醒、拒收），用来截图核对界面。
 * release 里不会走到这里；只在空库时塞一次，不碰用户 release 的数据。
 */
object DebugSeed {

    suspend fun run() = withContext(Dispatchers.IO) {
        if (!BuildConfig.TEST_HOOKS) return@withContext
        val c = App.c
        if (c.db.strategies().rows().isNotEmpty()) return@withContext

        val strat1Id = c.strategyStore.createText(
            name = "热号跟随 v2", lottery = "xinao", source = "mock",
            summary = "热态追踪", method = "1. 去0头\n2. 优先跟踪近30期高频热码", author = "ai:model",
            reason = "测试数据",
        )

        val strat2Id = c.strategyStore.createText(
            name = "长遗漏回补 v1", lottery = "xinao", source = "mock",
            summary = "遗漏回补", method = "1. 重点观察遗漏达到均值的温冷号回补", author = "ai:model",
            reason = "测试数据",
        )

        fun resultJson(verdict: String, plays: List<JSONObject>): String = JSONObject()
            .put("net", 0)
            .put("verdict", verdict)
            .put("plays", JSONArray(plays))
            .put("lines", JSONArray())
            .toString()

        fun play(play: String, level: Int, lines: Int, hits: Int, pass: Boolean) = JSONObject()
            .put("play", play).put("level", level).put("lines", lines).put("hits", hits).put("pass", pass)

        val now = System.currentTimeMillis()

        // 3 张纯工作流预测单（命中、未命中、待开奖）
        val picks1 = Picks(
            special = listOf(1, 13, 25, 37, 49),
            lianMa = listOf(listOf(1, 7, 15), listOf(3, 19, 28), listOf(12, 24, 36)),
            lianXiao = listOf(listOf("牛", "虎", "兔"), listOf("龙", "蛇", "马")),
        )
        val p1 = PredictionEntity(
            id = 0, lottery = "xinao", expect = "2026315", strategyId = strat1Id, strategyVersion = 1,
            scheme = 2,
            zodiacPool = "", numberPool = "", specialPool = "1,13,25,37,49",
            basisStrategy = "",
            basisSpecial = "",
            basisJudgement = "特码 01/13/25/37/49 追热；连码与连肖组合覆盖高频热态区间。",
            picksJson = PicksParser.toJson(picks1),
            verdict = "hit", specialPass = true, lianMaPass = false, lianXiaoPass = true,
            result = "win", status = "hit", actual = 1,
            resultsJson = resultJson(
                "hit",
                listOf(
                    play("special", 0, 1, 1, true),
                    play("lianMa", 3, 3, 2, false),
                    play("lianXiao", 3, 2, 2, true),
                ),
            ),
            vendorId = "mock", model = "mock-model", createdAt = now - 86_400_000, settledAt = now - 80_000_000,
        )

        val picks2 = Picks(
            special = listOf(3, 15, 27, 39, 41),
            lianMa = listOf(listOf(2, 8, 14), listOf(4, 20, 29)),
            lianXiao = listOf(listOf("鼠", "猴"), listOf("狗", "猪")),
        )
        val p2 = PredictionEntity(
            id = 0, lottery = "xinao", expect = "2026316", strategyId = strat1Id, strategyVersion = 1,
            scheme = 2,
            zodiacPool = "", numberPool = "", specialPool = "3,15,27,39,41",
            basisStrategy = "",
            basisSpecial = "",
            basisJudgement = "延续热号跟随组合，重点关注 03 回补并分散连肖覆盖。",
            picksJson = PicksParser.toJson(picks2),
            verdict = "miss", specialPass = false, lianMaPass = false, lianXiaoPass = false,
            result = "loss", status = "miss", actual = 34,
            resultsJson = resultJson(
                "miss",
                listOf(
                    play("special", 0, 1, 0, false),
                    play("lianMa", 3, 2, 0, false),
                    play("lianXiao", 2, 2, 0, false),
                ),
            ),
            vendorId = "mock", model = "mock-model", createdAt = now - 43_200_000, settledAt = now - 40_000_000,
        )

        val picks3 = Picks(
            special = listOf(8, 20, 32),
            lianMa = listOf(listOf(5, 17, 29), listOf(11, 23, 35)),
            lianXiao = listOf(listOf("猴", "鸡"), listOf("狗", "猪")),
        )
        val p3 = PredictionEntity(
            id = 0, lottery = "xinao", expect = "2026320", strategyId = strat2Id, strategyVersion = 1,
            scheme = 2,
            zodiacPool = "", numberPool = "", specialPool = "8,20,32",
            basisStrategy = "",
            basisSpecial = "",
            basisJudgement = "切换至遗漏回补方案，关注 08/20/32 长遗漏窗口回补表现。",
            picksJson = PicksParser.toJson(picks3),
            verdict = null, specialPass = null, lianMaPass = null, lianXiaoPass = null,
            result = "pending", status = "pending", actual = null, resultsJson = null,
            vendorId = "mock", model = "mock-model", createdAt = now,
        )

        var firstId = 0L
        for (p in listOf(p1, p2, p3)) {
            val pid = c.db.predictions().insert(p)
            if (firstId == 0L) firstId = pid
        }

        // 1 条纯文字复盘
        val reviewId = c.reviewStore.save(
            ReviewEntity(
                predictionId = firstId, kind = "win", decision = "keep",
                rootCause = "特码 01 命中，连肖两组全命中，追热逻辑整体有效。",
                detail = "1. 特码 01 顺利开出\n2. 连肖全命中\n3. 连码 2/3 未全中",
                measuresJson = "[]",
                conclusion = "单期特码与连肖命中，继续保持当前追热策略。",
                createdAt = now - 79_000_000, updatedAt = now - 79_000_000,
            ),
        )

        // 4 条纯文字经验提醒
        c.workflowStore.addLessons(
            reviewId = reviewId,
            lottery = "xinao",
            lessons = listOf(
                NewLesson("reminder", "特码同一生肖尽量不超过 2 个号"),
                NewLesson("reminder", "连肖各组避免包含相同重合生肖"),
                NewLesson("reminder", "连续连肖失误后优先缩减组数至 2 组以内"),
                NewLesson("reminder", "近期红波大号热出，注意防守"),
            ),
            now = now - 78_000_000,
        )

        // 2 条拒收记录
        c.workflowStore.recordRejection(
            lottery = "xinao",
            expect = "2026316",
            strategyId = strat1Id,
            reasons = listOf("连肖组数超过上限", "特码选号数量超限"),
            now = now - 600_000,
        )
        c.workflowStore.recordRejection(
            lottery = "xinao",
            expect = "2026315",
            strategyId = strat1Id,
            reasons = listOf("本期已有预测单"),
            now = now - 3_600_000,
        )
    }

    /**
     * 测试包清空入口；安全红线改造：严禁全表 deleteAll()。
     * 定向清理需经独立审批，此处不再执行破坏性清库操作。
     */
    suspend fun clear() = withContext(Dispatchers.IO) {
        if (!BuildConfig.TEST_HOOKS) return@withContext
        android.util.Log.w("DebugSeed", "DebugSeed.clear() 已被安全封锁，禁止全表清库。定向数据清理须等待独立审批执行。")
    }
}
