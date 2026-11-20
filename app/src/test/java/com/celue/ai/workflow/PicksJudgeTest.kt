package com.celue.ai.workflow

import com.celue.ai.ai.tools.ToolText
import com.celue.ai.lottery.Draw
import com.celue.ai.lottery.Lottery
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PicksJudgeTest {

    @Test
    fun unparticipatedPlayIsNotPlayedAndNeverFailed() {
        val draw = Draw(
            lottery = Lottery.XINAO,
            expect = "2026001",
            openTime = "2026-03-01 21:30:00",
            numbers = listOf(1, 2, 3, 4, 5, 6, 7),
            zodiacs = listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马"),
            waves = emptyList(),
        )

        // 只参与特码且命中，未参与连码与连肖
        val onlySpecial = Picks(special = listOf(7))
        val j1 = Judge.judge(onlySpecial, draw)
        assertEquals(PlayStatus.HIT, j1.special.status)
        assertEquals(PlayStatus.NOT_PLAYED, j1.lianMa.status)
        assertEquals(PlayStatus.NOT_PLAYED, j1.lianXiao.status)
        assertEquals(1, j1.participatedPlayCount)
        assertEquals(1, j1.hitPlayCount)
        assertEquals(DrawOutcome.ANY_HIT, j1.outcome)

        // 只参与连码（1/5 命中），不再有 80% 及格门槛；未参与玩法仍为 NOT_PLAYED
        val partialLianMa = Picks(
            lianMa = listOf(listOf(1, 2), listOf(8, 9), listOf(10, 11), listOf(12, 13), listOf(14, 15)),
        )
        val j2 = Judge.judge(partialLianMa, draw)
        assertEquals(PlayStatus.NOT_PLAYED, j2.special.status)
        assertEquals(PlayStatus.HIT, j2.lianMa.status)
        assertEquals(1, j2.lianMa.hits)
        assertEquals(5, j2.lianMa.lines)
        assertEquals(PlayStatus.NOT_PLAYED, j2.lianXiao.status)
        assertEquals(DrawOutcome.ANY_HIT, j2.outcome)
    }

    @Test
    fun judgePlaysCheckNormalAndZodiacBoundaries() {
        val draw = Draw(
            lottery = Lottery.XINAO,
            expect = "2026001",
            openTime = "2026-03-01 21:30:00",
            numbers = listOf(1, 2, 3, 4, 5, 6, 7),
            zodiacs = listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马"),
            waves = emptyList(),
        )

        // 全未中时 outcome 为 NO_HIT（客观记录，非自动淘汰）
        val allMissed = Picks(
            special = listOf(20),
            lianMa = listOf(listOf(1, 7)), // 7 是特码，不算连码平码命中
            lianXiao = listOf(listOf("鸡", "狗")),
        )
        val jMiss = Judge.judge(allMissed, draw)
        assertEquals(PlayStatus.MISS, jMiss.special.status)
        assertEquals(PlayStatus.MISS, jMiss.lianMa.status)
        assertEquals(0, jMiss.lianMa.hits)
        assertEquals(PlayStatus.MISS, jMiss.lianXiao.status)
        assertEquals(DrawOutcome.NO_HIT, jMiss.outcome)

        // 连肖认 7 个生肖（包含第7个特肖“马”）
        val lianXiaoWithSpecialZodiac = Picks(
            lianXiao = listOf(listOf("蛇", "马")),
        )
        val j4 = Judge.judge(lianXiaoWithSpecialZodiac, draw)
        assertEquals(PlayStatus.HIT, j4.lianXiao.status)
        assertEquals(1, j4.lianXiao.hits)
        assertEquals(1, j4.lianXiao.lines)
    }

    @Test
    fun parserValidatesAndNormalizes() {
        // 重复特码拒绝
        val r1 = PicksParser.parse(special = listOf(1, 1), lianMa = emptyList(), lianXiao = emptyList())
        assertTrue("重复特码应报错", r1 is PicksParse.Bad)

        // 1 个号的连码组拒绝
        val r2 = PicksParser.parse(special = listOf(1), lianMa = listOf(listOf(2)), lianXiao = emptyList())
        assertTrue("1个号的连码组应报错", r2 is PicksParse.Bad)

        // 未知生肖拒绝
        val r3 = PicksParser.parse(special = listOf(1), lianMa = emptyList(), lianXiao = listOf(listOf("猫", "狗")))
        assertTrue("未知生肖应报错", r3 is PicksParse.Bad)

        // 全空拒绝
        val r4 = PicksParser.parse(special = emptyList(), lianMa = emptyList(), lianXiao = emptyList())
        assertTrue("全空应报错", r4 is PicksParse.Bad)

        // 繁体生肖转简体
        val r5 = PicksParser.parse(special = listOf(1), lianMa = emptyList(), lianXiao = listOf(listOf("馬", "龍")))
        assertTrue("合法输入应成功", r5 is PicksParse.Ok)
        val picks = (r5 as PicksParse.Ok).picks
        assertEquals(listOf(listOf("马", "龙")), picks.lianXiao)

        // 空内层数组 [[]] 自动忽略视为未参与该玩法
        val r6 = PicksParser.parse(special = listOf(1), lianMa = listOf(emptyList()), lianXiao = listOf(emptyList()))
        assertTrue("空内层组应容错放行", r6 is PicksParse.Ok)
        val picks6 = (r6 as PicksParse.Ok).picks
        assertEquals(emptyList<List<Int>>(), picks6.lianMa)
        assertEquals(emptyList<List<String>>(), picks6.lianXiao)

        // JSON 序列化与反序列化
        val json = PicksParser.toJson(picks)
        val restored = PicksParser.fromJson(json)
        assertEquals(picks.special, restored.special)
        assertEquals(picks.lianXiao, restored.lianXiao)
        assertEquals(picks.canonical(), restored.canonical())
    }

    @Test
    fun toolTextGroupsNormalizesEmptyAndFlatArraysAndRejectsMalformed() {
        // [[]] 与 [[], []] 归一为空列表
        val emptyNested = ToolText.groups(JSONObject("""{"lian_xiao":[[]]}"""), "lian_xiao", """[["狗","马"]]""") { raw, _, _ ->
            raw.toString().trim().ifEmpty { null }
        }
        assertEquals(emptyList<List<String>>(), emptyNested)

        // 含空占位组时保留非空组
        val withTrailingEmpty = ToolText.groups(JSONObject("""{"lian_xiao":[["狗","马"],[],["  "]]}"""), "lian_xiao", """[["狗","马"]]""") { raw, _, _ ->
            raw.toString().trim().ifEmpty { null }
        }
        assertEquals(listOf(listOf("狗", "马")), withTrailingEmpty)

        // 一维单组简写自动升维为二维单组
        val flatStrings = ToolText.groups(JSONObject("""{"lian_xiao":["狗","马"]}"""), "lian_xiao", """[["狗","马"]]""") { raw, _, _ ->
            raw.toString().trim().ifEmpty { null }
        }
        assertEquals(listOf(listOf("狗", "马")), flatStrings)

        val flatInts = ToolText.groups(JSONObject("""{"lian_ma":[35,"17"]}"""), "lian_ma", """[[35,17]]""") { raw, g, i ->
            ToolText.parseInt(raw) ?: throw IllegalArgumentException("bad $g.$i")
        }
        assertEquals(listOf(listOf(35, 17)), flatInts)

        // 小数拒绝，不截断
        try {
            ToolText.groups(JSONObject("""{"lian_ma":[[35,17.5]]}"""), "lian_ma", """[[35,17]]""") { raw, _, _ ->
                ToolText.parseInt(raw) ?: throw IllegalArgumentException("必须为整数：$raw")
            }
            fail("小数必须被拒绝")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("必须为整数"))
        }

        // 混合嵌套拒绝
        try {
            ToolText.groups(JSONObject("""{"lian_xiao":["狗",["马","鸡"]]}"""), "lian_xiao", """[["狗","马"]]""") { raw, _, _ ->
                raw.toString().trim().ifEmpty { null }
            }
            fail("混合嵌套必须报错")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("嵌套格式错误"))
        }
    }
}
