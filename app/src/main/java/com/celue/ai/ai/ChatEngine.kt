package com.celue.ai.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.core.http.StreamResponse
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.messages.CacheControlEphemeral
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.RawMessageStreamEvent
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.ThinkingConfigAdaptive
import com.anthropic.models.messages.ThinkingConfigEnabled
import com.celue.ai.context.ContextManager
import com.celue.ai.context.TokenEstimator
import com.celue.ai.core.AppLog
import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import com.celue.ai.data.AppDatabase
import com.celue.ai.data.AuthStyle
import com.celue.ai.data.MessageEntity
import com.celue.ai.data.Protocol
import com.celue.ai.data.ThinkingLevel
import com.celue.ai.data.ThinkingStyle
import com.celue.ai.data.UsageEntity
import com.celue.ai.data.VendorConfig
import com.fasterxml.jackson.databind.JsonNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

data class RunConfig(
    val vendor: VendorConfig,
    val apiKey: String,
    val model: String,
    val level: ThinkingLevel,
    val fallback: Boolean,
)

/** 请求参数的纯函数部分，单独拿出来方便单测。 */
object RequestShaper {
    const val FALLBACK_BETA = "server-side-fallback-2026-07-01"

    fun budget(level: ThinkingLevel) = when (level) {
        ThinkingLevel.STANDARD -> 4_000L
        ThinkingLevel.HIGH -> 12_000L
        ThinkingLevel.MAX -> 24_000L
    }

    fun effort(level: ThinkingLevel): OutputConfig.Effort = when (level) {
        ThinkingLevel.STANDARD -> OutputConfig.Effort.MEDIUM
        ThinkingLevel.HIGH -> OutputConfig.Effort.HIGH
        ThinkingLevel.MAX -> OutputConfig.Effort.MAX
    }

    /** 服务端拒答回退：只对官方 Claude 5.x（非 Haiku）开。 */
    fun fallbackApplies(cfg: RunConfig): Boolean =
        cfg.fallback && cfg.vendor.official && cfg.model.startsWith("claude-") &&
            !cfg.model.contains("haiku") && Regex("-5(-|$)").containsMatchIn(cfg.model)

    fun apply(b: MessageCreateParams.Builder, cfg: RunConfig): MessageCreateParams.Builder {
        b.model(cfg.model)
        when (cfg.vendor.thinking) {
            ThinkingStyle.ADAPTIVE -> {
                b.thinking(ThinkingConfigAdaptive.builder().display(ThinkingConfigAdaptive.Display.SUMMARIZED).build())
                b.outputConfig(OutputConfig.builder().effort(effort(cfg.level)).build())
                b.maxTokens(cfg.vendor.maxOutput.toLong())
            }
            ThinkingStyle.BUDGET -> {
                val budget = budget(cfg.level)
                b.thinking(ThinkingConfigEnabled.builder().budgetTokens(budget).build())
                b.maxTokens(budget + cfg.vendor.maxOutput)
            }
            ThinkingStyle.NONE, ThinkingStyle.EFFORT -> b.maxTokens(cfg.vendor.maxOutput.toLong())
        }
        if (cfg.vendor.official) b.cacheControl(CacheControlEphemeral.builder().build())
        if (fallbackApplies(cfg)) {
            b.putAdditionalHeader("anthropic-beta", FALLBACK_BETA)
            b.putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
        }
        return b
    }
}

class ChatEngine(
    private val db: AppDatabase,
    private val tools: AiTools,
    private val http: OkHttpClient,
    private val context: ContextManager,
    maxToolRounds: Int? = null,
) {
    private val roundLimit = maxToolRounds?.coerceAtLeast(1)
    private val clients = ConcurrentHashMap<String, AnthropicClient>()
    private val legacyOutputCache = ConcurrentHashMap<Triple<Long, Long, String>, Long>()
    /** 共享 http 的读超时是 20 秒；OpenAI 思考阶段可能几十秒没有新块，流式请求要单独放长。 */
    private val openAiHttp = http.newBuilder().readTimeout(Duration.ofMinutes(10)).build()

    /** 一个回合的运行状态：每个回合各一份，后台自动复盘和前台对话可以同时跑、互不干扰。 */
    private class Run {
        @Volatile var stream: AutoCloseable? = null
        @Volatile var stopRequested = false
    }

    /** 前台回合（用户在对话页发的）；「停止」只停它。 */
    @Volatile private var foreground: Run? = null

    fun client(vendor: VendorConfig, apiKey: String): AnthropicClient {
        val k = "${vendor.baseUrl}|${vendor.auth}|${apiKey.hashCode()}"
        return clients.getOrPut(k) {
            AnthropicOkHttpClient.builder()
                .baseUrl(vendor.baseUrl.trimEnd('/'))
                .apply { if (vendor.auth == AuthStyle.X_API_KEY) apiKey(apiKey) else authToken(apiKey) }
                .timeout(Duration.ofMinutes(10))
                .maxRetries(2)
                .build()
        }
    }

    /** 停止：关掉正在读的流（阻塞读会立刻抛异常），再由调用方取消协程。 */
    fun stop() {
        val r = foreground ?: return
        r.stopRequested = true
        runCatching { r.stream?.close() }
    }

    private class Acc(val ui: UiBlock) {
        val sb = StringBuilder()
        var signature = ""
        var id = ""
        var name = ""
        var data = ""
        var from = ""
        var to = ""
        var kind = ""
        var started = System.currentTimeMillis()
        var finishedMs = 0L
    }

    /**
     * 跑一个回合。userText 为 null 表示在已有历史上重试（不再追加用户消息）。
     */
    /** 跑一个回合。[background] 为 true 时（自动复盘）不受「停止」影响。 */
    suspend fun runTurn(sessionId: Long, turn: UiTurn, userText: String?, cfg: RunConfig, background: Boolean = false) = withContext(Dispatchers.IO) {
        val run = Run()
        if (!background) foreground = run
        turn.status = TurnStatus.STREAMING
        val started = System.currentTimeMillis()
        val lang = Lang.detect(userText ?: db.messages().forSession(sessionId).lastOrNull { it.role == "user" }
            ?.let { m -> Blocks.decode(m.blocksJson).filterIsInstance<SBlock.Text>().lastOrNull { !it.hidden }?.text })
        val ctx = tools.beginTurn(sessionId, cfg.vendor.id, cfg.model, lang)
        if (userText != null) {
            val clamped = userText.take(MAX_USER_TEXT_LEN)
            val hidden = listOfNotNull(context.latestSummaryText(sessionId), SystemPrompt.contextLine(cutoffs = ctx.cutoffs))
                .joinToString("\n")
            db.messages().insert(
                MessageEntity(
                    sessionId = sessionId, turnId = turn.id, role = "user",
                    blocksJson = Blocks.encode(listOf(SBlock.Text(hidden, hidden = true), SBlock.Text(clamped))),
                    vendorId = cfg.vendor.id, model = cfg.model, createdAt = System.currentTimeMillis(),
                )
            )
        }
        var round = 0
        try {
            while (true) {
                coroutineContext.ensureActive()
                round++
                val history = db.messages().forSession(sessionId).filter { it.role == "user" || it.role == "assistant" }
                val again = streamRound(sessionId, turn, cfg, history, round, ctx, run)
                if (!again) break
                if (roundLimit != null && round >= roundLimit) {
                    turn.status = TurnStatus.ERROR
                    withContext(NonCancellable) {
                        notice(sessionId, turn, cfg, maxToolRoundsMessage(ctx.lang, roundLimit), NoticeKind.ERROR, "error")
                    }
                    break
                }
            }
            turn.status = if (turn.status == TurnStatus.ERROR) TurnStatus.ERROR else TurnStatus.DONE
        } catch (e: Throwable) {
            if (run.stopRequested || e is CancellationException) {
                turn.status = TurnStatus.STOPPED
            } else {
                turn.status = TurnStatus.ERROR
                AppLog.e("AI", "对话请求失败: ${describeError(e)}", e)
                withContext(NonCancellable) { notice(sessionId, turn, cfg, describeError(e), NoticeKind.ERROR, "error") }
            }
        } finally {
            run.stream = null
            if (foreground === run) foreground = null
            turn.durationMs = System.currentTimeMillis() - started
            withContext(NonCancellable) {
                db.sessions().touch(sessionId, System.currentTimeMillis())
                // 每回合结束检查一次摘要（满 5 个用户回合或估算输入达预算上限 70%）；只写记忆表，不动历史消息。
                runCatching {
                    context.summarizeIfNeeded(
                        sessionId = sessionId,
                        estimatedInputTokens = estimateSessionInputTokens(sessionId),
                    )
                }
            }
        }
    }

    /** 估算当前会话已压缩历史的输入 token 规模（兼顾厂商回报用量与本地字符启发式）。 */
    private suspend fun estimateSessionInputTokens(sessionId: Long): Int {
        val history = db.messages().forSession(sessionId).filter { it.role == "user" || it.role == "assistant" }
        val compacted = HistoryCompactor.compact(history)
        val texts = buildList {
            add(SystemPromptV2.TEXT)
            compacted.forEach { m ->
                Blocks.decode(m.blocksJson).forEach { b ->
                    when (b) {
                        is SBlock.Text -> add(b.text)
                        is SBlock.Thinking -> add(b.thinking)
                        is SBlock.ToolUse -> {
                            add(b.name)
                            add(b.inputJson)
                        }
                        is SBlock.ToolResult -> add(b.content)
                        is SBlock.Redacted, is SBlock.Fallback -> Unit
                    }
                }
            }
        }
        val heuristic = TokenEstimator.estimate(texts)
        val reported = history.lastOrNull { it.role == "assistant" && it.inputTokens > 0L }
            ?.let { (it.inputTokens + it.outputTokens).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
            ?: 0
        return maxOf(heuristic, reported)
    }

    /** 一次流式请求。按厂商协议走 Anthropic Messages 或 OpenAI Chat Completions。返回 true 表示执行了工具、需要继续下一轮。 */
    private suspend fun streamRound(sessionId: Long, turn: UiTurn, cfg: RunConfig, history: List<MessageEntity>, round: Int, ctx: TurnContext, run: Run): Boolean =
        if (cfg.vendor.protocol == Protocol.OPENAI) streamRoundOpenAi(sessionId, turn, cfg, history, round, ctx, run)
        else streamRoundAnthropic(sessionId, turn, cfg, history, round, ctx, run)

    /** 统一历史压缩前准备：当前回合保持原文，已完成历史回合中缺少 outputId 的大结果按需持久化。 */
    private suspend fun prepareHistoryForRequest(sessionId: Long, history: List<MessageEntity>): List<MessageEntity> =
        HistoryCompactor.compactWithResolver(history) { msg, tr, toolName ->
            if (msg.id > 0L && tr.toolUseId.isNotBlank()) {
                val key = Triple(sessionId, msg.id, tr.toolUseId)
                legacyOutputCache[key]?.let { return@compactWithResolver it }
                val savedId = context.persistOutput(sessionId, toolName.ifBlank { "tool_history" }, tr.content)
                if (savedId != null) legacyOutputCache[key] = savedId
                savedId
            } else {
                context.persistOutput(sessionId, toolName.ifBlank { "tool_history" }, tr.content)
            }
        }

    private suspend fun streamRoundAnthropic(sessionId: Long, turn: UiTurn, cfg: RunConfig, history: List<MessageEntity>, round: Int, ctx: TurnContext, run: Run): Boolean {
        val preparedHistory = prepareHistoryForRequest(sessionId, history)
        val params = RequestShaper.apply(MessageCreateParams.builder(), cfg)
            .systemOfTextBlockParams(listOf(TextBlockParam.builder().text(SystemPromptV2.TEXT).build()))
            .apply { tools.definitions(eager = cfg.vendor.official).forEach { addTool(it) } }
            .messages(Blocks.toParams(preparedHistory, cfg.vendor.id))
            .build()

        val accs = sortedMapOf<Long, Acc>()
        var model = cfg.model
        var inTok = 0L; var outTok = 0L; var cacheRead = 0L; var cacheWrite = 0L
        var stopReason: String? = null
        var refusalInfo = ""
        val keyBase = "${turn.id}-r$round"

        var completed = false
        try {
            val resp = client(cfg.vendor, cfg.apiKey).messages().createStreaming(params)
            run.stream = resp
            if (run.stopRequested) resp.close()
            resp.use { r ->
                for (ev in r) {
                    ev.messageStart().ifPresent { ms ->
                        val m = ms.message()
                        model = m.model().asString()
                        turn.model = model
                        inTok = m.usage().inputTokens()
                        cacheRead = m.usage().cacheReadInputTokens().orElse(0L)
                        cacheWrite = m.usage().cacheCreationInputTokens().orElse(0L)
                    }
                    ev.contentBlockStart().ifPresent { s ->
                        val idx = s.index()
                        val cb = s.contentBlock()
                        val key = "$keyBase-$idx"
                        // 新块开始时，之前还在“思考中”的块一律收尾
                        accs.values.forEach { finishThinking(it) }
                        val acc: Acc? = when {
                            cb.isThinking() -> Acc(UiThinking(key)).apply {
                                kind = "thinking"; sb.append(cb.asThinking().thinking()); signature = cb.asThinking().signature()
                                (ui as UiThinking).text = sb.toString()
                            }
                            cb.isRedactedThinking() -> Acc(UiThinking(key, redacted = true)).apply { kind = "redacted"; data = cb.asRedactedThinking().data() }
                            cb.isText() -> Acc(UiText(key)).apply { kind = "text"; sb.append(cb.asText().text()); (ui as UiText).text = sb.toString() }
                            cb.isToolUse() -> {
                                val tu = cb.asToolUse()
                                Acc(UiTool(key, tu.id(), tu.name(), tools.title(tu.name()))).apply { kind = "tool"; id = tu.id(); name = tu.name() }
                            }
                            else -> {
                                val node = cb._json().map { it.convert(JsonNode::class.java) }.orElse(null)
                                if (node?.get("type")?.asText() == "fallback") {
                                    val from = node.path("from").path("model").asText()
                                    val to = node.path("to").path("model").asText()
                                    Acc(UiNotice(key, Msg.t(Lang.ui(), "ui.fallback", to), NoticeKind.INFO)).apply { kind = "fallback"; this.from = from; this.to = to }
                                } else null
                            }
                        }
                        if (acc != null) {
                            accs[idx] = acc
                            turn.blocks += acc.ui
                        }
                    }
                    ev.contentBlockDelta().ifPresent { d ->
                        val a = accs[d.index()] ?: return@ifPresent
                        val delta = d.delta()
                        delta.text().ifPresent { a.sb.append(it.text()); (a.ui as? UiText)?.text = a.sb.toString() }
                        delta.thinking().ifPresent { a.sb.append(it.thinking()); (a.ui as? UiThinking)?.text = a.sb.toString() }
                        delta.signature().ifPresent { a.signature += it.signature() }
                        delta.inputJson().ifPresent {
                            a.sb.append(it.partialJson())
                            (a.ui as? UiTool)?.inputJson = a.sb.toString()
                        }
                    }
                    ev.contentBlockStop().ifPresent { s ->
                        val a = accs[s.index()] ?: return@ifPresent
                        when (val ui = a.ui) {
                            is UiThinking -> finishThinking(a)
                            is UiText -> ui.done = true
                            is UiTool -> ui.args = toolArgsLine(Blocks.parseInput(a.sb.toString()))
                            else -> Unit
                        }
                    }
                    ev.messageDelta().ifPresent { md ->
                        md.delta().stopReason().ifPresent { stopReason = it.asString() }
                        md.delta().stopDetails().ifPresent { det ->
                            refusalInfo = listOfNotNull(det.category().map { it.asString() }.orElse(null), det.explanation().orElse(null)).joinToString("：")
                        }
                        outTok = md.usage().outputTokens()
                        md.usage().inputTokens().ifPresent { if (it > 0) inTok = it }
                        md.usage().cacheReadInputTokens().ifPresent { cacheRead = it }
                        md.usage().cacheCreationInputTokens().ifPresent { cacheWrite = it }
                    }
                }
            }
            if (accs.isEmpty() && stopReason == null) {
                throw IOException(Msg.t(Lang.ui(), "ui.err.stream_empty"))
            }
            completed = true
        } finally {
            run.stream = null
            accs.values.forEach { finishThinking(it) }
            withContext(NonCancellable) {
                recordUsage(cfg, turn, model, inTok, outTok, cacheRead, cacheWrite)
                if (!completed) savePartial(sessionId, turn, cfg, model, accs)
            }
        }

        return commitRound(sessionId, turn, cfg, ctx, accs, model, inTok, outTok, cacheRead, cacheWrite, stopReason, refusalInfo)
    }

    /** OpenAI Chat Completions 流：SSE 解析、工具调用拼接、用量，然后走和 Anthropic 一样的落库/执行工具。 */
    private suspend fun streamRoundOpenAi(sessionId: Long, turn: UiTurn, cfg: RunConfig, history: List<MessageEntity>, round: Int, ctx: TurnContext, run: Run): Boolean {
        val preparedHistory = prepareHistoryForRequest(sessionId, history)
        val body = OpenAiWire.requestBody(cfg, SystemPromptV2.TEXT, OpenAiWire.messages(preparedHistory), OpenAiWire.toolDefs(tools.specs))
        val req = Request.Builder().url(OpenAiWire.chatUrl(cfg.vendor.baseUrl))
            .header("Authorization", "Bearer ${cfg.apiKey}")
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody(JSON_MEDIA)).build()
        val call = openAiHttp.newCall(req)

        val accs = sortedMapOf<Long, Acc>()
        var keySeq = 0L
        fun nextKey() = keySeq++
        var textAcc: Acc? = null
        var thinkAcc: Acc? = null
        val toolAccs = OpenAiWire.ToolAccumulator()
        var model = cfg.model
        var inTok = 0L; var outTok = 0L; var cacheRead = 0L; var cacheWrite = 0L
        var stopReason: String? = null
        var refusalInfo = ""
        var completed = false
        val keyBase = "${turn.id}-r$round"
        var sawDone = false
        var sawFinish = false
        var sawData = false

        fun handle(data: String): Boolean {
            if (data == "[DONE]") { sawDone = true; return false }
            val chunk = runCatching { JSONObject(data) }.getOrNull() ?: return true
            if (chunk.has("error")) throw OpenAiStreamException(OpenAiWire.errorDetail(data))
            sawData = true
            for (ev in OpenAiWire.events(chunk)) {
                when (ev) {
                    is OpenAiWire.Event.Model -> { model = ev.id; turn.model = model }
                    is OpenAiWire.Event.Text -> {
                        thinkAcc?.let { finishThinking(it) }
                        val a = textAcc ?: Acc(UiText("$keyBase-t${nextKey()}")).apply {
                            kind = "text"; textAcc = this; accs[keySeq - 1] = this; turn.blocks += ui
                        }
                        a.sb.append(ev.text)
                        (a.ui as UiText).text = a.sb.toString()
                    }
                    is OpenAiWire.Event.Reasoning -> {
                        val a = thinkAcc ?: Acc(UiThinking("$keyBase-th${nextKey()}")).apply {
                            kind = "thinking"; thinkAcc = this; accs[keySeq - 1] = this; turn.blocks += ui
                        }
                        a.sb.append(ev.text)
                        (a.ui as UiThinking).text = a.sb.toString()
                    }
                    is OpenAiWire.Event.Tool -> {
                        thinkAcc?.let { finishThinking(it) }
                        toolAccs.feed(ev.index, ev.id, ev.name, ev.args)
                    }
                    is OpenAiWire.Event.Usage -> {
                        cacheRead = ev.cached
                        inTok = (ev.prompt - ev.cached).coerceAtLeast(0)
                        outTok = ev.completion
                    }
                    is OpenAiWire.Event.Finish -> {
                        stopReason = OpenAiWire.stopReason(ev.reason)
                        if (ev.reason == "content_filter") refusalInfo = ev.reason
                        sawFinish = true
                    }
                }
            }
            return true
        }

        try {
            val resp = call.execute()
            run.stream = resp
            if (run.stopRequested) resp.close()
            if (!resp.isSuccessful) {
                val err = resp.body?.string().orEmpty()
                resp.close()
                throw OpenAiHttpException(resp.code, err)
            }
            val cType = resp.header("content-type")?.lowercase().orEmpty()
            if (!cType.contains("text/event-stream")) {
                val bodyStr = resp.body?.string().orEmpty()
                resp.close()
                val detail = OpenAiWire.errorDetail(bodyStr).ifBlank { Msg.t(Lang.ui(), "ui.err.stream_empty") }
                throw OpenAiStreamException(detail)
            }
            resp.use { r ->
                val source = r.body?.source() ?: throw IOException("empty OpenAI stream")
                val sse = OpenAiWire.SseLines()
                while (true) {
                    coroutineContext.ensureActive()
                    val line = source.readUtf8Line() ?: break
                    val data = sse.feed(line) ?: continue
                    if (!handle(data)) break
                }
                if (!sawDone) sse.flush()?.let { handle(it) }
            }
            if (!sawDone && !sawFinish && !sawData) throw OpenAiStreamException(Msg.t(Lang.ui(), "ui.err.stream_empty"))
            if (!sawDone && !sawFinish) throw OpenAiStreamException(Msg.t(Lang.ui(), "ui.err.stream_cut"))
            if (stopReason != "max_tokens" && !toolAccs.isEmpty() && toolAccs.result() == null) {
                throw OpenAiStreamException(Msg.t(Lang.ui(), "ui.err.tool_incomplete"))
            }
            completed = true
        } finally {
            run.stream = null
            accs.values.forEach {
                finishThinking(it)
                (it.ui as? UiText)?.done = true
            }
            withContext(NonCancellable) {
                recordUsage(cfg, turn, model, inTok, outTok, cacheRead, cacheWrite)
                if (!completed) savePartial(sessionId, turn, cfg, model, accs)
            }
        }

        // 工具调用在流结束后补齐（参数是一段段到的）；截断的输出不要执行半截工具
        if (stopReason != "max_tokens" && !toolAccs.isEmpty()) {
            toolAccs.result().orEmpty().forEachIndexed { i, c ->
                val a = Acc(UiTool("$keyBase-tool$i", c.id, c.name, tools.title(c.name))).apply {
                    kind = "tool"; id = c.id; name = c.name; sb.append(c.args.toString().ifBlank { "{}" })
                    (ui as UiTool).args = toolArgsLine(Blocks.parseInput(sb.toString()))
                }
                accs[nextKey()] = a
                turn.blocks += a.ui
            }
            if (stopReason == null || stopReason == "end_turn") stopReason = "tool_use"
        }

        return commitRound(sessionId, turn, cfg, ctx, accs, model, inTok, outTok, cacheRead, cacheWrite, stopReason, refusalInfo)
    }

    /** 流结束后的公共部分：拒答、落 assistant 消息、截断提示、执行工具并回传结果。 */
    private suspend fun commitRound(
        sessionId: Long, turn: UiTurn, cfg: RunConfig, ctx: TurnContext, accs: Map<Long, Acc>,
        model: String, inTok: Long, outTok: Long, cacheRead: Long, cacheWrite: Long,
        stopReason: String?, refusalInfo: String,
    ): Boolean {
        // ── 正常结束 ──
        if (stopReason == "refusal") {
            // 拒答：丢弃这一轮的部分输出，不进历史
            accs.values.forEach { turn.blocks.remove(it.ui) }
            notice(sessionId, turn, cfg, Msg.t(Lang.ui(), "ui.refused", if (refusalInfo.isNotEmpty()) Msg.t(Lang.ui(), "ui.refused_info", refusalInfo) else ""), NoticeKind.WARN, "refusal")
            return false
        }

        val blocks = accs.values.mapNotNull { it.toSBlock() }
        val lastBoundary = blocks.indexOfLast { it is SBlock.Fallback }
        val toolUses = blocks.withIndex().filter { it.index > lastBoundary && it.value is SBlock.ToolUse }.map { it.value as SBlock.ToolUse }
        if (blocks.isNotEmpty()) {
            db.messages().insert(
                MessageEntity(
                    sessionId = sessionId, turnId = turn.id, role = "assistant", blocksJson = Blocks.encode(blocks),
                    vendorId = cfg.vendor.id, model = model, createdAt = System.currentTimeMillis(),
                    inputTokens = inTok + cacheRead + cacheWrite, outputTokens = outTok, stopReason = stopReason,
                )
            )
        }

        if (stopReason == "max_tokens") {
            accs.values.mapNotNull { it.ui as? UiTool }.forEach { it.status = ToolStatus.ERROR; it.summary = Msg.t(Lang.ui(), "ui.truncated") }
            notice(sessionId, turn, cfg, Msg.t(Lang.ui(), "ui.max_tokens"), NoticeKind.WARN, "max_tokens")
            return false
        }
        if (stopReason != "tool_use" || toolUses.isEmpty()) return false

        // ── 执行工具（并行），结果放进同一条 user 消息 ──
        val uiTools = toolUses.associateWith { turn.tool(it.id) }
        uiTools.values.forEach { it?.status = ToolStatus.RUNNING }
        val results = try {
            coroutineScope {
                toolUses.map { tu -> async { tu to tools.execute(tu.name, Blocks.parseInput(tu.inputJson), ctx) } }.awaitAll()
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                db.messages().insert(
                    MessageEntity(
                        sessionId = sessionId, turnId = turn.id, role = "user",
                        blocksJson = Blocks.encode(toolUses.map { SBlock.ToolResult(it.id, Msg.t(ctx.lang, "t.stopped_by_user"), true) }),
                        vendorId = cfg.vendor.id, model = model, createdAt = System.currentTimeMillis(), stopReason = "stopped",
                    )
                )
                uiTools.values.forEach { it?.status = ToolStatus.ERROR; it?.summary = Msg.t(Lang.ui(), "ui.stopped") }
            }
            throw e
        }
        // 大型工具结果先持久化获取稳定 outputId，当前回合按策略全量交付，后续历史回合压缩后可用 read_tool_output 取回。
        val prepared = results.map { (tu, out) ->
            val p = context.prepareToolOutput(sessionId, tu.name, out.content, out.isError)
            Triple(tu, out.copy(content = p.text), p.outputId)
        }
        prepared.forEach { (tu, out, _) ->
            if (out.isError) AppLog.w("Tool", "${tu.name} 报错: ${out.content.take(200)}")
            uiTools[tu]?.apply {
                result = out.content
                summary = out.summary
                status = if (out.isError) ToolStatus.ERROR else ToolStatus.DONE
            }
        }
        db.messages().insert(
            MessageEntity(
                sessionId = sessionId, turnId = turn.id, role = "user",
                blocksJson = Blocks.encode(prepared.map { (tu, out, outputId) -> SBlock.ToolResult(tu.id, out.content, out.isError, outputId) }),
                vendorId = cfg.vendor.id, model = model, createdAt = System.currentTimeMillis(),
            )
        )
        return true
    }

    private fun finishThinking(a: Acc) {
        val t = a.ui as? UiThinking ?: return
        if (!t.done) {
            a.finishedMs = System.currentTimeMillis() - a.started
            t.durationMs = a.finishedMs
            t.done = true
        }
    }

    /** 记用量（停止 / 出错时也记已产生的）。 */
    private suspend fun recordUsage(cfg: RunConfig, turn: UiTurn, model: String, inTok: Long, outTok: Long, cacheRead: Long, cacheWrite: Long) {
        if (inTok + outTok + cacheRead + cacheWrite <= 0) return
        db.usage().insert(
            UsageEntity(
                day = LocalDate.now().toString(), vendorId = cfg.vendor.id, model = model,
                inputTokens = inTok + cacheRead + cacheWrite, outputTokens = outTok,
                cacheRead = cacheRead, cacheWrite = cacheWrite, at = System.currentTimeMillis(),
            )
        )
        turn.inputTokens += inTok + cacheRead + cacheWrite
        turn.outputTokens += outTok
    }

    private fun Acc.toSBlock(): SBlock? = when (kind) {
        "thinking" -> SBlock.Thinking(sb.toString(), signature, finishedMs)
        "redacted" -> SBlock.Redacted(data)
        "text" -> sb.toString().takeIf { it.isNotBlank() }?.let { SBlock.Text(it) }
        "tool" -> SBlock.ToolUse(id, name, sb.toString().ifBlank { "{}" })
        "fallback" -> SBlock.Fallback(from, to)
        else -> null
    }

    /** 被停止 / 出错时：只留下已出的正文，未完成的思考和工具调用丢掉。 */
    private suspend fun savePartial(sessionId: Long, turn: UiTurn, cfg: RunConfig, model: String, accs: Map<Long, Acc>) {
        accs.values.forEach { a ->
            when (val ui = a.ui) {
                is UiTool -> { ui.status = ToolStatus.ERROR; ui.summary = Msg.t(Lang.ui(), "ui.stopped") }
                is UiText -> ui.done = true
                else -> Unit
            }
        }
        val texts = accs.values.filter { it.kind == "text" && it.sb.isNotBlank() }.map { SBlock.Text(it.sb.toString()) }
        if (texts.isEmpty()) return
        db.messages().insert(
            MessageEntity(
                sessionId = sessionId, turnId = turn.id, role = "assistant", blocksJson = Blocks.encode(texts),
                vendorId = cfg.vendor.id, model = model, createdAt = System.currentTimeMillis(), stopReason = "stopped",
            )
        )
    }

    private suspend fun notice(sessionId: Long, turn: UiTurn, cfg: RunConfig, text: String, kind: NoticeKind, reason: String) {
        turn.blocks += UiNotice("${turn.id}-n${System.nanoTime()}", text, kind)
        db.messages().insert(
            MessageEntity(
                sessionId = sessionId, turnId = turn.id, role = "notice", blocksJson = Blocks.encode(listOf(SBlock.Text(text))),
                vendorId = cfg.vendor.id, model = cfg.model, createdAt = System.currentTimeMillis(), stopReason = reason,
            )
        )
    }

    companion object {
        const val MAX_USER_TEXT_LEN = 4000
        private val JSON_MEDIA = "application/json".toMediaType()

        fun maxToolRoundsMessage(lang: Lang, limit: Int): String = when (lang) {
            Lang.ZH -> "工具调用轮次已达上限（$limit 轮），已保留所有已执行的工具结果并停止继续调用。"
            Lang.EN -> "Tool call loop reached maximum limit ($limit rounds); executed tool results were preserved and execution stopped."
        }

        /** 把请求错误写成一句给人看的话，按界面语言。 */
        fun describeError(e: Throwable, lang: Lang = Lang.ui()): String = when (e) {
            is AnthropicServiceException -> {
                val code = e.statusCode()
                val hint = Msg.t(
                    lang,
                    when (code) {
                        400, 401, 403, 404, 413, 429, 529 -> "ui.err.$code"
                        500, 502, 503, 504 -> "ui.err.5xx"
                        else -> "ui.err.other"
                    },
                )
                val detail = runCatching {
                    e.body().convert(JsonNode::class.java)?.path("error")?.path("message")?.asText()
                }.getOrNull().orEmpty().ifBlank { e.message.orEmpty() }
                Msg.t(lang, "ui.err.http", hint, code) + if (detail.isNotBlank()) "\n$detail" else ""
            }
            is OpenAiStreamException -> Msg.t(lang, "ui.err.generic", e.detail)
            is OpenAiHttpException -> {
                val hint = Msg.t(
                    lang,
                    when (e.status) {
                        400, 401, 403, 404, 413, 429, 529 -> "ui.err.${e.status}"
                        500, 502, 503, 504 -> "ui.err.5xx"
                        else -> "ui.err.other"
                    },
                )
                val detail = OpenAiWire.errorDetail(e.body)
                Msg.t(lang, "ui.err.http", hint, e.status) + if (detail.isNotBlank()) "\n$detail" else ""
            }
            is AnthropicIoException, is IOException -> Msg.t(lang, "ui.err.network", e.message ?: Msg.t(lang, "ui.err.network_default"))
            else -> Msg.t(lang, "ui.err.generic", e.message ?: e.javaClass.simpleName)
        }
    }
}
