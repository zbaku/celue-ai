package com.celue.ai.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 在 [scope] 里跑 [work]，最多等 [timeoutMs]。等到了（成功或失败都算）返回 true；超时返回 false，work 在后台继续跑完。
 * 用在阻塞的网络请求上：直接套 withTimeout 要等阻塞调用自己结束才能返回。
 */
suspend fun awaitAtMost(scope: CoroutineScope, timeoutMs: Long, work: suspend () -> Unit): Boolean {
    val job = scope.async { runCatching { work() } }
    return withTimeoutOrNull(timeoutMs) { job.await(); true } ?: false
}
