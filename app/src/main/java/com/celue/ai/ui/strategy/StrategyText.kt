package com.celue.ai.ui.strategy

import com.celue.ai.data.LessonEntity
import com.celue.ai.data.StrategyRow
import com.celue.ai.data.StrategyVersionEntity
import org.json.JSONArray

/** 做法文字的一段：普通段落，或列表项（n 为 null 是无序项）。 */
sealed interface MethodPart {
    data class Para(val text: String) : MethodPart
    data class Item(val n: Int?, val text: String) : MethodPart
}

private val NUMBERED = Regex("""^\s*(\d{1,2})\s*(?:\.(?!\d)|[、)）])\s*(.*)$""")
private val BULLET = Regex("""^\s*[-*•]\s+(.*)$""")
private val HEADING = Regex("""^\s*#{1,6}\s*""")
private val METHOD_LEADING_HEADING = Regex("""^\s*#{1,6}\s*(?:做法|简介与挑法打法|挑法打法)\s*\r?\n""")

/** 去掉策略正文开头自带的标题行，避免详情页小节标题重复。 */
fun cleanMethodText(method: String): String = method.replaceFirst(METHOD_LEADING_HEADING, "")

/** 纯文字打法与历史旧策略一律可用，不再受 ruleJson 是否为空限制。 */
fun canUseStrategy(@Suppress("UNUSED_PARAMETER") strategy: StrategyRow): Boolean = true

/** 过滤当前生效的经验提醒（历史硬规则与文字提醒统一按纯文本提醒展示）。 */
fun activeReminders(lessons: List<LessonEntity>): List<LessonEntity> = lessons.filter { it.active }

/** 过滤由某次复盘写入且当前生效的经验提醒。 */
fun reviewRemindersFor(lessons: List<LessonEntity>, reviewId: Long): List<LessonEntity> =
    lessons.filter { it.createdReviewId == reviewId && it.active }

/** 提取历史复盘 measuresJson 的纯文字改善条目（忽略旧版写入状态标签）。 */
fun parseReviewMeasures(json: String): List<String> = runCatching {
    val a = JSONArray(json)
    (0 until a.length())
        .mapNotNull { a.optJSONObject(it)?.optString("content")?.trim() }
        .filter { it.isNotEmpty() }
}.getOrDefault(emptyList())

/** 把做法文字拆成段落和列表项（样稿 12 的带圈序号列表）。空行结束当前项；紧跟在项后面的普通行算这一项的续行。 */
fun parseMethod(text: String): List<MethodPart> {
    val out = mutableListOf<MethodPart>()
    var open = false // 上一行是不是项（续行可以接上）
    for (raw in text.lines()) {
        val line = raw.replace("**", "").replace(HEADING, "").trimEnd()
        if (line.isBlank()) { open = false; continue }
        val num = NUMBERED.find(line)
        val bul = if (num == null) BULLET.find(line) else null
        when {
            num != null -> { out += MethodPart.Item(num.groupValues[1].toInt(), num.groupValues[2].trim()); open = true }
            bul != null -> { out += MethodPart.Item(null, bul.groupValues[1].trim()); open = true }
            open -> { val last = out.last() as MethodPart.Item; out[out.lastIndex] = last.copy(text = last.text + " " + line.trim()) }
            out.lastOrNull() is MethodPart.Para -> { val last = out.last() as MethodPart.Para; out[out.lastIndex] = MethodPart.Para(last.text + "\n" + line.trim()) }
            else -> out += MethodPart.Para(line.trim())
        }
    }
    return out
}

/** 修改记录里这一版是谁、为什么改的。 */
sealed interface ChangeSource {
    data object AiNew : ChangeSource
    data class AiReview(val expect: String) : ChangeSource
    data object AiEdit : ChangeSource
    data object UserNew : ChangeSource
    data object UserEdit : ChangeSource
}

/** reviewExpect：这一版来源复盘对应的期号（查不到为 null）。 */
fun changeSource(v: StrategyVersionEntity, reviewExpect: String?): ChangeSource = when {
    v.author == "user" -> if (v.version == 1) ChangeSource.UserNew else ChangeSource.UserEdit
    v.version == 1 -> ChangeSource.AiNew
    reviewExpect != null -> ChangeSource.AiReview(reviewExpect)
    else -> ChangeSource.AiEdit
}
