package com.celue.ai.ai

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.celue.ai.data.MessageEntity

enum class ToolStatus { INPUT, RUNNING, DONE, ERROR }
enum class TurnStatus { STREAMING, DONE, STOPPED, ERROR }
enum class NoticeKind { INFO, WARN, ERROR }

/** 界面上的块。字段用 Compose state，引擎在后台线程直接写，界面按块局部重组。 */
@Stable
sealed class UiBlock(val key: String)

@Stable
class UiThinking(key: String, text: String = "", done: Boolean = false, durationMs: Long = 0, val redacted: Boolean = false) : UiBlock(key) {
    var text by mutableStateOf(text)
    var done by mutableStateOf(done)
    var durationMs by mutableLongStateOf(durationMs)
    val startedAt = System.currentTimeMillis()
}

@Stable
class UiText(key: String, text: String = "", done: Boolean = false) : UiBlock(key) {
    var text by mutableStateOf(text)
    var done by mutableStateOf(done)
}

@Stable
class UiTool(key: String, val toolUseId: String, val name: String, val title: String) : UiBlock(key) {
    var inputJson by mutableStateOf("")
    var args by mutableStateOf("")
    var status by mutableStateOf(ToolStatus.INPUT)
    var result by mutableStateOf<String?>(null)
    var summary by mutableStateOf("")
}

@Stable
class UiNotice(key: String, val text: String, val kind: NoticeKind) : UiBlock(key)

@Stable
class UiTurn(val id: Long, val userText: String, val createdAt: Long) {
    val blocks = mutableStateListOf<UiBlock>()
    var status by mutableStateOf(TurnStatus.DONE)
    var model by mutableStateOf("")
    var inputTokens by mutableLongStateOf(0)
    var outputTokens by mutableLongStateOf(0)
    var durationMs by mutableLongStateOf(0)

    fun tool(toolUseId: String): UiTool? = blocks.firstOrNull { it is UiTool && it.toolUseId == toolUseId } as UiTool?
}

/** 从库里的消息拼出界面回合。 */
object TurnAssembler {
    fun assemble(messages: List<MessageEntity>, tools: AiTools): List<UiTurn> {
        val turns = ArrayList<UiTurn>()
        messages.groupBy { it.turnId }.toSortedMap().forEach { (turnId, msgs) ->
            val first = msgs.first()
            val userText = if (first.role == "user") Blocks.decode(first.blocksJson)
                .filterIsInstance<SBlock.Text>().filter { !it.hidden }.joinToString("\n") { it.text } else ""
            val turn = UiTurn(turnId, userText, first.createdAt)
            var stopped = false
            msgs.forEachIndexed { mi, m ->
                val blocks = Blocks.decode(m.blocksJson)
                when (m.role) {
                    "assistant" -> {
                        turn.model = m.model
                        turn.inputTokens += m.inputTokens
                        turn.outputTokens += m.outputTokens
                        if (m.stopReason == "stopped") stopped = true
                        blocks.forEachIndexed { bi, b ->
                            val key = "${m.id}-$bi"
                            when (b) {
                                is SBlock.Thinking -> if (b.thinking.isNotBlank()) turn.blocks += UiThinking(key, b.thinking, true, b.durationMs)
                                is SBlock.Redacted -> turn.blocks += UiThinking(key, "", true, 0, redacted = true)
                                is SBlock.Text -> if (b.text.isNotBlank()) turn.blocks += UiText(key, b.text, true)
                                is SBlock.ToolUse -> turn.blocks += UiTool(key, b.id, b.name, tools.title(b.name)).apply {
                                    inputJson = b.inputJson
                                    args = toolArgsLine(Blocks.parseInput(b.inputJson))
                                    status = ToolStatus.DONE
                                }
                                is SBlock.Fallback -> turn.blocks += UiNotice(key, com.celue.ai.i18n.Msg.t(com.celue.ai.i18n.Lang.ui(), "ui.fallback", b.to), NoticeKind.INFO)
                                is SBlock.ToolResult -> Unit
                            }
                        }
                    }
                    "user" -> if (mi > 0) blocks.filterIsInstance<SBlock.ToolResult>().forEach { r ->
                        turn.tool(r.toolUseId)?.apply {
                            result = r.content
                            status = if (r.isError) ToolStatus.ERROR else ToolStatus.DONE
                            summary = r.content.lineSequence().firstOrNull()?.take(40) ?: ""
                        }
                    }
                    "notice" -> blocks.filterIsInstance<SBlock.Text>().forEachIndexed { bi, t ->
                        turn.blocks += UiNotice("${m.id}-$bi", t.text, if (m.stopReason == "error") NoticeKind.ERROR else NoticeKind.WARN)
                        if (m.stopReason == "error") turn.status = TurnStatus.ERROR
                    }
                }
            }
            // 工具卡片里没收到结果的（被停止）标成失败
            turn.blocks.filterIsInstance<UiTool>().filter { it.result == null }.forEach { it.status = ToolStatus.ERROR; it.summary = com.celue.ai.i18n.Msg.t(com.celue.ai.i18n.Lang.ui(), "ui.not_run") }
            if (stopped && turn.status != TurnStatus.ERROR) turn.status = TurnStatus.STOPPED
            turns += turn
        }
        return turns
    }
}
