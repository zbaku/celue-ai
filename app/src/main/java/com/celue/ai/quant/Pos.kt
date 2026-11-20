package com.celue.ai.quant

/** 位置：特码、平1–平6、平码（前 6 个）、7 码（全部 7 个）。idx 是号码在一期 7 个号里的下标。 */
enum class Pos(val label: String, val idx: IntArray) {
    SPECIAL("特码", intArrayOf(6)),
    N1("平1", intArrayOf(0)),
    N2("平2", intArrayOf(1)),
    N3("平3", intArrayOf(2)),
    N4("平4", intArrayOf(3)),
    N5("平5", intArrayOf(4)),
    N6("平6", intArrayOf(5)),
    NORMAL("平码", intArrayOf(0, 1, 2, 3, 4, 5)),
    ALL("7码", intArrayOf(0, 1, 2, 3, 4, 5, 6));

    /** 只看一个球的位置（特码、平1–平6）。 */
    val single: Boolean get() = idx.size == 1

    companion object {
        fun of(label: String?): Pos? {
            val t = label?.trim() ?: return null
            return entries.firstOrNull { it.label == t } ?: when (t) {
                "特" -> SPECIAL
                "平", "平1-6", "平1–6", "平1~6", "正码" -> NORMAL
                "七码", "全7码" -> ALL
                else -> null
            }
        }
    }
}
