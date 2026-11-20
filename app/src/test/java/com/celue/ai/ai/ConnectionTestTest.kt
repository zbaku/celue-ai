package com.celue.ai.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTestTest {
    private class Unsupported : RuntimeException("404")

    /** 每次调用前进 7ms 的假时钟（纳秒）。 */
    private fun clock(): () -> Long { var t = 0L; return { t += 7_000_000L; t } }

    @Test
    fun listsModelsFirstAndDoesNotPing() {
        var pinged = false
        val r = testConnection({ 4 }, { pinged = true }, { it is Unsupported }, clock())
        assertEquals(ConnResult.Ok(7, 4), r)
        assertFalse(pinged)
    }

    @Test
    fun fallsBackToOneTokenMessageWhenModelsUnsupported() {
        var pinged = false
        val r = testConnection({ throw Unsupported() }, { pinged = true }, { it is Unsupported }, clock())
        assertTrue(pinged)
        assertEquals(ConnResult.Ok(7, null), r)
    }

    @Test
    fun otherErrorsFailWithoutPinging() {
        var pinged = false
        val boom = IllegalStateException("401")
        val r = testConnection({ throw boom }, { pinged = true }, { it is Unsupported }, clock())
        assertFalse(pinged)
        assertSame(boom, (r as ConnResult.Fail).error)
    }

    @Test
    fun pingFailureIsReported() {
        val boom = IllegalStateException("400")
        val r = testConnection({ throw Unsupported() }, { throw boom }, { it is Unsupported }, clock())
        assertSame(boom, (r as ConnResult.Fail).error)
    }
}
