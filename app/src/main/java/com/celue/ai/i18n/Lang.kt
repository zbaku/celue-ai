package com.celue.ai.i18n

/**
 * 回复和工具结果的语种。用户打算做多语言：有消息表的语种列在这里，加一种语言 = 加一个枚举值和一张表。
 * 按用户这条消息的书写系统判断；没有表的语种（如日文、韩文）先退回英文。
 */
enum class Lang(val code: String) {
    ZH("zh"), EN("en");

    companion object {
        fun of(code: String?): Lang = entries.firstOrNull { it.code == code } ?: EN

        /** 书写系统：有假名→ja，有谚文→ko，汉字 × 3 不少于拉丁字母→zh，有拉丁字母→en；什么都没有返回 null。 */
        fun scriptOf(text: String?): String? {
            if (text.isNullOrBlank()) return null
            var han = 0; var kana = 0; var hangul = 0; var latin = 0
            for (c in text) when (c) {
                in '぀'..'ヿ' -> kana++
                in '가'..'힯', in 'ᄀ'..'ᇿ' -> hangul++
                in '一'..'鿿' -> han++
                in 'a'..'z', in 'A'..'Z' -> latin++
            }
            return when {
                kana > 0 -> "ja"
                hangul > 0 -> "ko"
                han > 0 && han * 3 >= latin -> "zh"
                latin > 0 -> "en"
                else -> null
            }
        }

        /** 判断不了（空串、只有数字）按中文。 */
        fun detect(text: String?): Lang = scriptOf(text)?.let { of(it) } ?: ZH

        /** 界面语言（对话引擎、会话列表这些不在 Compose 里的界面文字用）：跟系统语言，中文以外都用英文，和 res/values 一致。 */
        fun ui(locale: java.util.Locale = java.util.Locale.getDefault()): Lang = if (locale.language == "zh") ZH else EN
    }
}
