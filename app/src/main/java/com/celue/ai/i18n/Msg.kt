package com.celue.ai.i18n

/** 消息目录：Msg.t(lang, key, 参数…)，占位符写 {0}、{1}…；这一语种没有的键先退回英文，再退回中文。 */
object Msg {
    val tables: Map<Lang, Map<String, String>> = mapOf(Lang.ZH to MsgZh.table, Lang.EN to MsgEn.table)

    fun t(lang: Lang, key: String, vararg args: Any?): String {
        val tpl = tables[lang]?.get(key) ?: MsgEn.table[key] ?: MsgZh.table[key] ?: error("消息目录里没有：$key")
        var s = tpl
        args.forEachIndexed { i, a -> s = s.replace("{$i}", a.toString()) }
        return s
    }
}

/** 引擎内部的中文标签（存库、和 Python 参照比对都用原文）只在排版时翻译。 */
object Labels {
    private val COND = Regex("^条件第 (\\d+) 组 \\[(.*)]$")

    fun step(label: String, lang: Lang): String {
        if (lang == Lang.ZH) return label
        COND.matchEntire(label)?.let { m ->
            return Msg.t(lang, "step.cond", m.groupValues[1], m.groupValues[2].split(" 或 ").joinToString(Msg.t(lang, "step.or")))
        }
        if (label == "杀号 指定号码") return Msg.t(lang, "step.killNumbers")
        if (label.startsWith("杀号 ")) return Msg.t(lang, "step.kill", label.removePrefix("杀号 "))
        return label
    }

    fun trendHeader(name: String, lang: Lang): String = Msg.t(lang, "trend.$name")

    fun problemKind(kind: String, lang: Lang): String = Msg.t(lang, "problem.$kind")
}
