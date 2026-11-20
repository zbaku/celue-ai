package com.celue.ai.ui.vendor

import com.celue.ai.data.Protocol
import org.junit.Assert.assertEquals
import org.junit.Test

/** 切协议时的 URL 自动替换：/anthropic ↔ /v1，规则不匹配保持原样。 */
class ProtocolUrlTest {
    @Test fun anthropicToOpenAi() {
        assertEquals("https://api.deepseek.com/v1", swapProtocolUrl("https://api.deepseek.com/anthropic", Protocol.OPENAI))
        assertEquals("https://api.deepseek.com/v1", swapProtocolUrl("  https://api.deepseek.com/anthropic  ", Protocol.OPENAI))
    }

    @Test fun openAiToAnthropic() {
        assertEquals("https://api.deepseek.com/anthropic", swapProtocolUrl("https://api.deepseek.com/v1", Protocol.ANTHROPIC))
    }

    @Test fun irregularUrlStays() {
        assertEquals("https://openrouter.ai/api", swapProtocolUrl("https://openrouter.ai/api", Protocol.OPENAI))
        assertEquals("https://example.com/api", swapProtocolUrl("https://example.com/api", Protocol.ANTHROPIC))
    }

    @Test fun noDoubleSuffix() {
        assertEquals("https://x.com/anthropic", swapProtocolUrl("https://x.com/anthropic", Protocol.ANTHROPIC))
        assertEquals("https://x.com/v1", swapProtocolUrl("https://x.com/v1", Protocol.OPENAI))
    }
}
