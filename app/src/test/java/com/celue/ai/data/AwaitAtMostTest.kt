package com.celue.ai.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwaitAtMostTest {
    private val bg = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test fun fastWorkIsAwaited() = runBlocking {
        var done = false
        assertTrue(awaitAtMost(bg, 2_000) { delay(50); done = true })
        assertTrue(done)
    }

    @Test fun slowWorkStopsTheWaitButKeepsRunning() = runBlocking {
        val finished = CompletableDeferred<Unit>()
        val t0 = System.currentTimeMillis()
        val ok = awaitAtMost(bg, 100) { Thread.sleep(800); finished.complete(Unit) } // 阻塞调用也不拖住等待方
        val waited = System.currentTimeMillis() - t0
        assertFalse(ok)
        assertTrue("waited $waited ms", waited < 600)
        withTimeout(3_000) { finished.await() }
    }

    @Test fun failureCountsAsDone() = runBlocking {
        assertTrue(awaitAtMost(bg, 1_000) { error("network") })
    }
}
