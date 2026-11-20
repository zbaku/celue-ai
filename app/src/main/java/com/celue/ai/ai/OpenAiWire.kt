package com.celue.ai.ai

import com.celue.ai.data.MessageEntity
import com.celue.ai.data.Protocol
import com.celue.ai.data.ThinkingLevel
import com.celue.ai.data.ThinkingStyle
import com.celue.ai.data.VendorConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** OpenAI 协议请求失败：状态码 + 原响应体，describeError 里再排版。 */
class OpenAiHttpException(val status: Int, val body: String) : IOException("HTTP $status: ${body.take(300)}")

/** 流内错误 / 提前结束 / 工具调用不完整：HTTP 可能是 200，但这一轮不能当成功。 */
class OpenAiStreamException(val detail: String) : IOException("OpenAI stream: $detail")

/**
 * OpenAI Chat Completions 协议的纯函数部分（2026-11-13 阶段 7）：
 * 工具定义、历史消息互转、请求体、SSE 事件解析、模型列表、错误正文。
 * 网络请求本身在 ChatEngine；这里全是可以直接单测的拼装和解析。
 */
object OpenAiWire {
    private val JSON = "application/json".toMediaType()

    fun chatUrl(baseUrl: String) = baseUrl.trim().trimEnd('/') + "/chat/completions"
    fun modelsUrl(baseUrl: String) = baseUrl.trim().trimEnd('/') + "/models"

    /** GPT-5 / o 系列用 max_completion_tokens，其余兼容端点多接受 max_tokens。 */
    fun maxTokensField(model: String): String =
        if (model.startsWith("gpt-5") || Regex("^o[0-9]").containsMatchIn(model)) "max_completion_tokens" else "max_tokens"

    fun effort(level: ThinkingLevel): String = when (level) {
        ThinkingLevel.STANDARD -> "low"
        ThinkingLevel.HIGH -> "medium"
        ThinkingLevel.MAX -> "high"
    }

    /**
     * Android 的 JSONObject.optString 对 JSON null 返回字符串 "null"（不是空串），
     * 和 JVM 的 org.json 行为不同；先判断 isNull，两套实现才一致。
     */
    internal fun strOrNull(o: JSONObject, key: String): String? =
        if (!o.has(key) || o.isNull(key)) null else o.opt(key)?.toString()?.takeIf { it.isNotEmpty() }

    /** 把 Map/List 递归换成 org.json 对象，工具 schema 的嵌套结构直接用。 */
    fun toJson(v: Any?): Any? = when (v) {
        is Map<*, *> -> JSONObject().apply { v.forEach { (k, x) -> put(k.toString(), toJson(x)) } }
        is List<*> -> JSONArray().apply { v.forEach { put(toJson(it)) } }
        else -> v
    }

    /** 8 个工具转成 OpenAI 的 function 定义。 */
    fun toolDefs(specs: List<AiTools.Spec>): JSONArray = JSONArray().apply {
        specs.forEach { s ->
            put(
                JSONObject().put("type", "function").put(
                    "function",
                    JSONObject().put("name", s.name).put("description", s.description).put(
                        "parameters",
                        JSONObject().put("type", "object").put("properties", toJson(s.properties)).put("required", JSONArray(s.required)),
                    ),
                ),
            )
        }
    }

    /**
     * 库里的历史 → OpenAI messages。
     * 思考块不回传；工具调用和结果必须成对（落单的去掉）；回退分界前的工具调用不回传。
     * 工具结果消息紧跟 assistant 的 tool_calls；错误结果加 "Error: " 前缀（OpenAI 没有 is_error）。
     */
    fun messages(history: List<MessageEntity>): JSONArray {
        val decoded = history.map { it to Blocks.decode(it.blocksJson) }
        val lastUserIdx = decoded.indexOfLast { (m, blocks) ->
            m.role == "user" && blocks.any { it is SBlock.Text }
        }
        val keptUses = HashSet<String>()
        decoded.forEach { (_, blocks) ->
            val lastFallback = blocks.indexOfLast { it is SBlock.Fallback }
            blocks.forEachIndexed { i, b -> if (b is SBlock.ToolUse && i > lastFallback) keptUses += b.id }
        }
        val allResults = HashSet<String>()
        decoded.forEach { (_, blocks) -> blocks.forEach { b -> if (b is SBlock.ToolResult) allResults += b.toolUseId } }
        keptUses.retainAll(allResults)

        val out = JSONArray()
        decoded.forEachIndexed { msgIdx, (m, blocks) ->
            if (m.role != "user" && m.role != "assistant") return@forEachIndexed
            val isLastUser = (msgIdx == lastUserIdx)
            val lastFallback = blocks.indexOfLast { it is SBlock.Fallback }
            val texts = ArrayList<String>()
            val calls = JSONArray()
            val results = ArrayList<SBlock.ToolResult>()
            blocks.forEachIndexed { i, b ->
                val before = i < lastFallback
                when (b) {
                    is SBlock.Text -> if (b.text.isNotBlank() && (!b.hidden || isLastUser)) texts += b.text
                    is SBlock.ToolUse -> if (!before && b.id in keptUses) calls.put(
                        JSONObject().put("id", b.id).put("type", "function")
                            .put("function", JSONObject().put("name", b.name).put("arguments", b.inputJson.ifBlank { "{}" })),
                    )
                    is SBlock.ToolResult -> if (b.toolUseId in keptUses) results += b
                    is SBlock.Thinking, is SBlock.Redacted, is SBlock.Fallback -> Unit
                }
            }
            val text = texts.joinToString("\n")
            if (m.role == "assistant") {
                if (text.isEmpty() && calls.length() == 0) return@forEachIndexed
                out.put(
                    JSONObject().put("role", "assistant").put("content", text).apply { if (calls.length() > 0) put("tool_calls", calls) },
                )
            } else {
                // 工具结果必须紧跟 assistant 的 tool_calls；同一消息里若有正文，放在工具结果之后
                // 历史压缩统一由 HistoryCompactor 执行，此处不再无 ID 原地截断，保持与 Anthropic 路径一致
                results.forEach { r ->
                    val textContent = if (r.isError) "Error: ${r.content}" else r.content
                    out.put(
                        JSONObject().put("role", "tool").put("tool_call_id", r.toolUseId).put("content", textContent),
                    )
                }
                if (text.isNotEmpty()) out.put(JSONObject().put("role", "user").put("content", text))
            }
        }
        return mergeSameRole(out)
    }

    /** 相邻同角色合并（工具调用消息除外）；有些兼容端点要求 user/model 严格交替。 */
    private fun mergeSameRole(messages: JSONArray): JSONArray {
        val merged = JSONArray()
        for (i in 0 until messages.length()) {
            val m = messages.getJSONObject(i)
            val last = if (merged.length() > 0) merged.getJSONObject(merged.length() - 1) else null
            val role = m.optString("role")
            if (last != null && last.optString("role") == role && (role == "user" || role == "assistant") &&
                !last.has("tool_calls") && !m.has("tool_calls")) {
                val a = last.optString("content")
                val b = m.optString("content")
                last.put("content", listOf(a, b).filter { it.isNotEmpty() }.joinToString("\n"))
            } else {
                merged.put(m)
            }
        }
        return merged
    }

    /** 请求体：system 消息 + 历史 + 工具 + 流式 / 用量 / 思考深度。 */
    fun requestBody(cfg: RunConfig, system: String, messages: JSONArray, tools: JSONArray): JSONObject {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        for (i in 0 until messages.length()) msgs.put(messages.get(i))
        return JSONObject()
            .put("model", cfg.model)
            .put("messages", msgs)
            .apply { if (tools.length() > 0) put("tools", tools) }
            .put("stream", true)
            .put("stream_options", JSONObject().put("include_usage", true))
            .put(maxTokensField(cfg.model), cfg.vendor.maxOutput)
            .apply { if (cfg.vendor.thinking == ThinkingStyle.EFFORT) put("reasoning_effort", effort(cfg.level)) }
    }

    /**
     * 流式工具调用片段拼装。优先按 id 归并；id 晚到时先记在上一段，id 到了再把参数并回去。
     * 没有 id/name 的调用返回 null，让调用方报错，不再静默丢掉。
     */
    class ToolAccumulator {
        class Call(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())

        private val calls = LinkedHashMap<String, Call>()
        private var lastKey: String? = null

        fun isEmpty() = calls.isEmpty()

        fun feed(index: Int, id: String?, name: String?, args: String?) {
            val key: String
            if (id != null) {
                val prev = lastKey
                if (prev != null && calls[prev]?.id.isNullOrBlank()) {
                    val c = calls.remove(prev)!!
                    c.id = id
                    key = id
                    calls[key] = c
                } else {
                    key = id
                    calls.getOrPut(key) { Call() }.id = id
                }
            } else {
                key = lastKey ?: "idx-$index"
                calls.getOrPut(key) { Call() }
            }
            calls[key]!!.apply {
                if (name != null) this.name = name
                if (args != null) this.args.append(args)
            }
            lastKey = key
        }

        fun result(): List<Call>? =
            if (calls.values.any { it.id.isBlank() || it.name.isBlank() }) null else calls.values.toList()
    }

    /** 把 OpenAI 的 finish_reason 换成引擎里用的 stop_reason。 */
    fun stopReason(finish: String?): String? = when (finish) {
        null -> null
        "tool_calls", "function_call" -> "tool_use"
        "length" -> "max_tokens"
        "content_filter" -> "refusal"
        else -> "end_turn"
    }

    /** SSE 里一个 chunk 能带出的东西。 */
    sealed interface Event {
        data class Model(val id: String) : Event
        data class Text(val text: String) : Event
        data class Reasoning(val text: String) : Event
        data class Tool(val index: Int, val id: String?, val name: String?, val args: String?) : Event
        data class Usage(val prompt: Long, val completion: Long, val cached: Long) : Event
        data class Finish(val reason: String) : Event
    }

    fun events(chunk: JSONObject): List<Event> {
        val out = ArrayList<Event>()
        strOrNull(chunk, "model")?.let { out += Event.Model(it) }
        chunk.optJSONObject("usage")?.let { u ->
            // OpenAI 标准是 prompt_tokens_details.cached_tokens；DeepSeek 兼容接口在顶层给 prompt_cache_hit_tokens
            val cached = maxOf(
                u.optJSONObject("prompt_tokens_details")?.optLong("cached_tokens") ?: 0L,
                u.optLong("prompt_cache_hit_tokens"),
            )
            out += Event.Usage(u.optLong("prompt_tokens"), u.optLong("completion_tokens"), cached)
        }
        val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: return out
        val d = choice.optJSONObject("delta") ?: JSONObject()
        strOrNull(d, "content")?.let { out += Event.Text(it) }
        (strOrNull(d, "reasoning_content") ?: strOrNull(d, "reasoning"))?.let { out += Event.Reasoning(it) }
        d.optJSONArray("tool_calls")?.let { tc ->
            for (i in 0 until tc.length()) {
                val t = tc.optJSONObject(i) ?: continue
                val fn = t.optJSONObject("function")
                out += Event.Tool(
                    t.optInt("index", i),
                    strOrNull(t, "id"),
                    fn?.let { strOrNull(it, "name") },
                    fn?.let { strOrNull(it, "arguments") },
                )
            }
        }
        strOrNull(choice, "finish_reason")?.let { out += Event.Finish(it) }
        return out
    }

    fun parseModels(body: String): List<String> = runCatching {
        val a = JSONObject(body).optJSONArray("data") ?: return emptyList()
        buildList { for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> strOrNull(o, "id")?.let { add(it) } } }
    }.getOrDefault(emptyList())

    /** 错误响应里给人看的一句：解析各类嵌套/展平的 error 结构，提取真实原因。 */
    fun errorDetail(body: String): String = runCatching {
        val trimmed = body.trim()
        if (!trimmed.startsWith("{")) return@runCatching trimmed
        val obj = JSONObject(trimmed)

        // 1. 嵌套对象: {"error": {"message": ...}} 或 {"type":"error", "error": {"message": ...}}
        val errObj = obj.optJSONObject("error")
        if (errObj != null) {
            val msg = strOrNull(errObj, "message") ?: strOrNull(errObj, "msg") ?: strOrNull(errObj, "code")
            if (!msg.isNullOrBlank()) return@runCatching msg
        }

        // 2. 展平字符串: {"error": "..."}
        val errVal = obj.opt("error")
        if (errVal is String && errVal.isNotBlank()) return@runCatching errVal

        // 3. 顶层消息: {"message": "..."} 或 {"msg": "..."}
        val msgVal = obj.opt("message") ?: obj.opt("msg")
        if (msgVal is String && msgVal.isNotBlank()) return@runCatching msgVal

        // 4. detail 字段: {"detail": "..."}
        val detailVal = obj.opt("detail")
        if (detailVal is String && detailVal.isNotBlank()) return@runCatching detailVal

        trimmed
    }.getOrDefault(body.trim()).take(500)

    /** SSE 行累加：data 允许跨多行，空行才算一个事件。 */
    class SseLines {
        private val data = StringBuilder()
        private var has = false

        fun feed(line: String): String? {
            if (line.isEmpty()) {
                if (!has) return null
                val s = data.toString()
                data.setLength(0)
                has = false
                return s
            }
            if (line.startsWith(":")) return null
            if (line.startsWith("data:")) {
                val v = line.removePrefix("data:").removePrefix(" ")
                if (has) data.append('\n')
                data.append(v)
                has = true
            }
            return null
        }

        fun flush(): String? {
            if (!has) return null
            val s = data.toString()
            data.setLength(0)
            has = false
            return s
        }
    }

    /** 测试连接 / 拉模型列表（阻塞，放在 IO 线程）。 */
    fun fetchModels(http: OkHttpClient, cfg: VendorConfig, key: String): List<String> {
        val req = Request.Builder().url(modelsUrl(cfg.baseUrl))
            .header("Authorization", "Bearer $key").header("Accept", "application/json").get().build()
        http.newCall(req).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw OpenAiHttpException(r.code, body)
            return parseModels(body)
        }
    }

    /** 不支持列模型的兼容端点：发一条只要 1 个 token 的对话。 */
    fun ping(http: OkHttpClient, cfg: VendorConfig, key: String) {
        val model = cfg.models.firstOrNull { it.isNotBlank() }
            ?: throw IllegalArgumentException("未配置可用模型 ID，无法测试连接")
        val body = JSONObject().put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
            .put(maxTokensField(model), 1)
        val req = Request.Builder().url(chatUrl(cfg.baseUrl))
            .header("Authorization", "Bearer $key").header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw OpenAiHttpException(r.code, r.body?.string().orEmpty())
        }
    }

    /** 协议字段可能被旧配置写成未知值，回落到预设协议。 */
    fun protocolOf(name: String?): Protocol? = name?.let { runCatching { Protocol.valueOf(it) }.getOrNull() }
}
