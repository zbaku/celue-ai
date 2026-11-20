package com.celue.ai.ai

import com.anthropic.core.JsonValue
import com.fasterxml.jackson.databind.ObjectMapper
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.MessageParam
import com.anthropic.models.messages.RedactedThinkingBlockParam
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.ThinkingBlockParam
import com.anthropic.models.messages.ToolResultBlockParam
import com.anthropic.models.messages.ToolUseBlockParam
import com.celue.ai.data.MessageEntity
import com.fasterxml.jackson.databind.JsonNode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** 落库用的内容块。和 API 的块一一对应，回传时原样还原（历史只追加、不改写）。 */
@Serializable
sealed class SBlock {
    @Serializable @SerialName("text")
    data class Text(val text: String, val hidden: Boolean = false) : SBlock()

    @Serializable @SerialName("thinking")
    data class Thinking(val thinking: String, val signature: String, val durationMs: Long = 0) : SBlock()

    @Serializable @SerialName("redacted")
    data class Redacted(val data: String) : SBlock()

    @Serializable @SerialName("tool_use")
    data class ToolUse(val id: String, val name: String, val inputJson: String) : SBlock()

    @Serializable @SerialName("tool_result")
    data class ToolResult(
        val toolUseId: String,
        val content: String,
        val isError: Boolean = false,
        val outputId: Long? = null,
    ) : SBlock()

    /** 服务端拒答回退的分界点（只记录，不回传）。 */
    @Serializable @SerialName("fallback")
    data class Fallback(val from: String, val to: String) : SBlock()
}

object Blocks {
    private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "type" }
    private val listSer = ListSerializer(SBlock.serializer())
    private val mapper = ObjectMapper()

    fun encode(list: List<SBlock>): String = json.encodeToString(listSer, list)
    fun decode(s: String): List<SBlock> = runCatching { json.decodeFromString(listSer, s) }.getOrDefault(emptyList())

    fun parseInput(inputJson: String): JsonNode? = runCatching {
        val node = mapper.readTree(inputJson.ifBlank { "{}" })
        if (node != null && node.isObject) node else null
    }.getOrNull()

    private fun toolInput(inputJson: String): ToolUseBlockParam.Input {
        val b = ToolUseBlockParam.Input.builder()
        parseInput(inputJson)?.properties()?.forEach { (k, v) -> b.putAdditionalProperty(k, JsonValue.fromJsonNode(v)) }
        return b.build()
    }

    /**
     * 把库里的消息还原成 SDK 参数。
     * - 只回传当前厂商自己产生的思考块（别家的签名对方不认）。
     * - 回退分界点之前的思考 / 工具调用不回传，分界块本身也不回传。
     * - 相邻同角色的消息合并成一条（第三方端点不一定接受连续同角色）。
     */
    fun toParams(messages: List<MessageEntity>, vendorId: String): List<MessageParam> {
        data class Pending(val role: String, val blocks: MutableList<ContentBlockParam>)
        val out = ArrayList<Pending>()
        val decoded = messages.map { it to decode(it.blocksJson) }
        val lastUserIdx = decoded.indexOfLast { (m, blocks) ->
            m.role == "user" && blocks.any { it is SBlock.Text }
        }
        for ((msgIdx, pair) in decoded.withIndex()) {
            val (m, blocks) = pair
            val isLastUser = (msgIdx == lastUserIdx)
            val lastFallback = blocks.indexOfLast { it is SBlock.Fallback }
            val sameVendor = m.vendorId == vendorId
            val params = ArrayList<ContentBlockParam>()
            blocks.forEachIndexed { i, b ->
                val beforeBoundary = i < lastFallback
                when (b) {
                    is SBlock.Text -> if (b.text.isNotBlank() && (!b.hidden || isLastUser))
                        params += ContentBlockParam.ofText(TextBlockParam.builder().text(b.text).build())
                    is SBlock.Thinking -> if (sameVendor && !beforeBoundary && b.signature.isNotEmpty())
                        params += ContentBlockParam.ofThinking(ThinkingBlockParam.builder().thinking(b.thinking).signature(b.signature).build())
                    is SBlock.Redacted -> if (sameVendor && !beforeBoundary)
                        params += ContentBlockParam.ofRedactedThinking(RedactedThinkingBlockParam.builder().data(b.data).build())
                    is SBlock.ToolUse -> if (!beforeBoundary)
                        params += ContentBlockParam.ofToolUse(ToolUseBlockParam.builder().id(b.id).name(b.name).input(toolInput(b.inputJson)).build())
                    is SBlock.ToolResult -> params += ContentBlockParam.ofToolResult(
                        ToolResultBlockParam.builder().toolUseId(b.toolUseId).content(b.content).isError(b.isError).build()
                    )
                    is SBlock.Fallback -> Unit
                }
            }
            if (params.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.role == m.role) last.blocks += params else out += Pending(m.role, params)
        }
        // tool_use 和 tool_result 必须成对：去掉落单的一方（回退分界前的调用、进程被杀时没跑完的工具），避免 400
        val toolUseIds = HashSet<String>()
        val toolResultIds = HashSet<String>()
        out.forEach { p ->
            p.blocks.forEach { b ->
                b.toolUse().ifPresent { toolUseIds += it.id() }
                b.toolResult().ifPresent { toolResultIds += it.toolUseId() }
            }
        }
        val merged = ArrayList<Pending>()
        for (p in out) {
            val blocks = p.blocks.filter { b ->
                when {
                    b.isToolResult() -> b.asToolResult().toolUseId() in toolUseIds
                    b.isToolUse() -> b.asToolUse().id() in toolResultIds
                    else -> true
                }
            }
            if (blocks.isEmpty()) continue
            val last = merged.lastOrNull()
            if (last != null && last.role == p.role) last.blocks += blocks else merged += Pending(p.role, blocks.toMutableList())
        }
        return merged.map { p ->
            if (p.role == "user") MessageParam.ofUserOfContentBlockParams(p.blocks)
            else MessageParam.ofAssistantOfContentBlockParams(p.blocks)
        }
    }
}
