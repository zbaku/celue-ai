package com.celue.ai.lottery

/** 支持的彩种。接口地址来自 07-下载/各大接口.txt。 */
enum class Lottery(
    val code: String,
    val title: String,
    val shortName: String,
    val latestUrl: String,
    val liveUrl: String,
    /** 历史接口路径段：日开奖按年 GET，三分彩按日 POST（见 data/SyncPlan.kt）。 */
    val historyKey: String?,
    /** 开奖间隔（分钟）。 */
    val intervalMinutes: Int,
) {
    XINAO(
        "xinao", "新澳六合彩", "新澳",
        "https://macaumarksix.com/api/macaujc2.com",
        "https://macaumarksix.com/api/live2",
        "macaujc2", 24 * 60,
    ),
    AOMEN(
        "aomen", "澳门六合彩", "澳门",
        "https://macaumarksix.com/api/macaujc.com",
        "https://macaumarksix.com/api/live",
        "macaujc", 24 * 60,
    ),
    SANFEN(
        "sanfen", "三分六合彩", "三分彩",
        "https://macaumarksix.com/api/macaujc3.com",
        "https://macaumarksix.com/api/live3",
        "macaujc3", 3,
    );

    val isDaily get() = intervalMinutes >= 24 * 60

    /** 日开奖按年的历史接口；三分彩不按年，返回 null。 */
    fun historyUrl(year: Int): String? =
        if (isDaily) historyKey?.let { "https://history.macaumarksix.com/history/$it/y/$year" } else null

    companion object {
        fun of(code: String?): Lottery? = entries.firstOrNull { it.code == code || it.shortName == code || it.title == code }
    }
}

/** 一期开奖。numbers 共 7 个，最后一个是特码。 */
data class Draw(
    val lottery: Lottery,
    val expect: String,
    val openTime: String,
    val numbers: List<Int>,
    val zodiacs: List<String>,
    val waves: List<String>,
) {
    val complete get() = numbers.size == 7
    val special get() = numbers.getOrNull(6)
    val specialZodiac get() = zodiacs.getOrNull(6)
    val normals get() = numbers.take(6)
}
