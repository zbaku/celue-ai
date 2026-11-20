package com.celue.ai.ai

import com.anthropic.errors.AnthropicServiceException

sealed interface ConnResult {
    /** models 为 null：厂商不支持列模型，是用 1 个 token 的消息测通的。 */
    data class Ok(val latencyMs: Long, val models: Int?) : ConnResult
    data class Fail(val error: Throwable) : ConnResult
}

/**
 * 测试连接（重做计划第十二节）：先列模型，这一步不花钱；厂商不支持列模型时（[unsupported]），
 * 再发一条只要 1 个 token 的消息。延迟只算成功的那一次请求。阻塞调用，放在 IO 线程里跑。
 */
fun testConnection(
    listModels: () -> Int,
    ping: () -> Unit,
    unsupported: (Throwable) -> Boolean,
    nanoTime: () -> Long = System::nanoTime,
): ConnResult {
    val t0 = nanoTime()
    val listed = runCatching { listModels() }
    listed.onSuccess { return ConnResult.Ok((nanoTime() - t0) / 1_000_000, it) }
    val e = listed.exceptionOrNull()!!
    if (!unsupported(e)) return ConnResult.Fail(e)
    val t1 = nanoTime()
    return runCatching { ping() }.fold({ ConnResult.Ok((nanoTime() - t1) / 1_000_000, null) }, { ConnResult.Fail(it) })
}

/** 列模型接口不存在：404 / 405 / 501。 */
fun modelsUnsupported(e: Throwable): Boolean = (e as? AnthropicServiceException)?.statusCode() in setOf(404, 405, 501)
