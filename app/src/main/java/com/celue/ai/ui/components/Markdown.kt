package com.celue.ai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.ui.theme.Tokens
import com.celue.ai.ui.theme.tk

/** 轻量 Markdown：标题、段落、列表、引用、代码块、表格、分隔线 + 行内粗体 / 斜体 / 代码 / 删除线。 */
@Immutable
sealed class Md {
    @Immutable data class Heading(val level: Int, val text: String) : Md()
    @Immutable data class Para(val text: String) : Md()
    @Immutable data class Item(val ordered: Boolean, val marker: String, val text: String, val depth: Int) : Md()
    @Immutable data class Quote(val text: String) : Md()
    @Immutable data class Code(val lang: String, val code: String) : Md()
    @Immutable data class Table(val header: List<String>, val rows: List<List<String>>) : Md()
    @Immutable data object Rule : Md()
}

object MarkdownParser {
    private val ordered = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val heading = Regex("^(#{1,6})\\s+(.*)$")

    private fun cells(line: String): List<String> =
        line.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

    private fun isSep(line: String) = line.contains("-") && line.trim().trim('|').split("|").all { it.trim().matches(Regex(":?-{2,}:?")) }

    fun parse(src: String): List<Md> {
        val lines = src.replace("\r", "").split("\n")
        val out = ArrayList<Md>()
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out += Md.Para(para.toString().trim())
            para.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            when {
                t.startsWith("```") -> {
                    flush()
                    val lang = t.removePrefix("```").trim()
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) { code.append(lines[i]).append('\n'); i++ }
                    out += Md.Code(lang, code.toString().trimEnd())
                }
                t.isEmpty() -> flush()
                heading.matches(t) -> { flush(); val m = heading.find(t)!!; out += Md.Heading(m.groupValues[1].length, m.groupValues[2]) }
                t.matches(Regex("^(-{3,}|\\*{3,}|_{3,})$")) -> { flush(); out += Md.Rule }
                t.startsWith("|") && i + 1 < lines.size && isSep(lines[i + 1]) -> {
                    flush()
                    val header = cells(t)
                    i += 2
                    val rows = ArrayList<List<String>>()
                    while (i < lines.size && lines[i].trim().startsWith("|")) { rows += cells(lines[i]); i++ }
                    out += Md.Table(header, rows)
                    continue
                }
                t.startsWith(">") -> { flush(); out += Md.Quote(t.removePrefix(">").trim()) }
                ordered.matches(line) -> {
                    flush(); val m = ordered.find(line)!!
                    out += Md.Item(true, m.groupValues[2] + ".", m.groupValues[3], m.groupValues[1].length / 2)
                }
                bullet.matches(line) -> {
                    flush(); val m = bullet.find(line)!!
                    out += Md.Item(false, "•", m.groupValues[2], m.groupValues[1].length / 2)
                }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(t) }
            }
            i++
        }
        flush()
        return out
    }

    /** 行内样式。 */
    fun inline(text: String, p: Tokens): AnnotatedString = buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            fun tryWrap(token: String, style: SpanStyle): Boolean {
                if (!text.startsWith(token, i)) return false
                val end = text.indexOf(token, i + token.length)
                if (end <= i + token.length - 1 || end < 0) return false
                withStyle(style) { append(inline(text.substring(i + token.length, end), p)) }
                i = end + token.length
                return true
            }
            when {
                text[i] == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i) {
                        withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = p.raise, color = p.gold, fontSize = 13.5.sp)) {
                            append(" "); append(text.substring(i + 1, end)); append(" ")
                        }
                        i = end + 1
                    } else { append(text[i]); i++ }
                }
                tryWrap("**", SpanStyle(fontWeight = FontWeight.SemiBold, color = p.text)) -> Unit
                tryWrap("~~", SpanStyle(textDecoration = TextDecoration.LineThrough)) -> Unit
                text[i] == '*' && i + 1 < text.length && text[i + 1] != ' ' && tryWrap("*", SpanStyle(fontStyle = FontStyle.Italic)) -> Unit
                else -> { append(text[i]); i++ }
            }
        }
    }
}

/** 流式平滑：把一次到来的大段文字按帧逐步吐出，积压越多吐得越快。 */
@Composable
fun rememberSmoothText(target: String, streaming: Boolean): String {
    var shown by remember { mutableIntStateOf(if (streaming) 0 else target.length) }
    val latest by rememberUpdatedState(target)
    val live by rememberUpdatedState(streaming)
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            val len = latest.length
            if (shown < len) {
                val backlog = len - shown
                val step = if (live) maxOf(1, backlog / 7) else maxOf(4, backlog / 3)
                shown = minOf(len, shown + step)
            } else if (shown > len) shown = len
            else if (!live) break
        }
    }
    return if (shown >= target.length) target else target.substring(0, shown)
}

@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier, baseStyle: TextStyle = TextStyle(fontSize = 15.5.sp, lineHeight = 25.sp), color: Color = tk.text) {
    val p = tk
    val blocks = remember(text) { MarkdownParser.parse(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { b -> MdBlock(b, p, baseStyle.copy(color = color)) }
    }
}

@Composable
private fun MdBlock(b: Md, p: Tokens, style: TextStyle) {
    when (b) {
        is Md.Heading -> Text(
            MarkdownParser.inline(b.text, p),
            style = style.copy(
                fontSize = when (b.level) { 1 -> 20.sp; 2 -> 18.sp; else -> 16.5.sp },
                lineHeight = 26.sp, fontWeight = FontWeight.SemiBold,
            ),
            modifier = Modifier.padding(top = 4.dp),
        )
        is Md.Para -> Text(MarkdownParser.inline(b.text, p), style = style)
        is Md.Item -> Row(Modifier.padding(start = (b.depth * 14).dp)) {
            Text(
                b.marker, style = style.copy(color = if (b.ordered) p.gold else p.dim, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.widthIn(min = 18.dp),
            )
            Text(MarkdownParser.inline(b.text, p), style = style, modifier = Modifier.weight(1f))
        }
        is Md.Quote -> Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(3.dp).height(22.dp).clip(RoundedCornerShape(2.dp)).background(p.gold))
            Spacer(Modifier.width(10.dp))
            Text(MarkdownParser.inline(b.text, p), style = style.copy(color = p.dim))
        }
        is Md.Code -> Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.raise).border(1.dp, p.line, RoundedCornerShape(12.dp))
                .horizontalScroll(rememberScrollState()).padding(12.dp)
        ) { Text(b.code, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 18.sp, color = p.text)) }
        is Md.Table -> MdTable(b, p, style)
        Md.Rule -> Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(p.line))
    }
}

private fun visualLen(s: String): Int = s.sumOf { if (it.code > 0x2E80) 2 else 1 }

@Composable
private fun MdTable(t: Md.Table, p: Tokens, style: TextStyle) {
    val cols = maxOf(t.header.size, t.rows.maxOfOrNull { it.size } ?: 0)
    val widths = (0 until cols).map { c ->
        val maxLen = (listOf(t.header) + t.rows).maxOf { visualLen(it.getOrNull(c).orEmpty()) }
        (maxLen * 7.6f + 22f).coerceIn(44f, 220f).dp
    }
    val cell = style.copy(fontSize = 13.5.sp, lineHeight = 19.sp)
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, p.line, RoundedCornerShape(12.dp))
            .horizontalScroll(rememberScrollState())
    ) {
        Column {
            Row(Modifier.background(p.raise)) {
                (0 until cols).forEach { c ->
                    Text(
                        MarkdownParser.inline(t.header.getOrNull(c).orEmpty(), p),
                        style = cell.copy(fontWeight = FontWeight.SemiBold, color = p.dim),
                        modifier = Modifier.width(widths[c]).padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
            }
            t.rows.forEachIndexed { ri, r ->
                Row(Modifier.background(if (ri % 2 == 1) p.raise.copy(alpha = 0.45f) else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                    (0 until cols).forEach { c ->
                        Text(
                            MarkdownParser.inline(r.getOrNull(c).orEmpty(), p), style = cell,
                            modifier = Modifier.width(widths[c]).padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}
