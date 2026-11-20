package com.celue.ai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorPresetTest {
    @Test fun baseUrlMustBeHttp() {
        // HTTPS 允许任意合法域名与主机
        assertTrue(isValidBaseUrl("https://api.anthropic.com"))
        assertTrue(isValidBaseUrl("  https://x.example/anthropic/  "))
        assertTrue(isValidBaseUrl("https://192.168.1.100:8000"))

        // HTTP 明文仅放行本地 loopback
        assertTrue(isValidBaseUrl("http://127.0.0.1:8787"))
        assertTrue(isValidBaseUrl("http://localhost:8000"))
        assertTrue(isValidBaseUrl("http://[::1]:8000"))
        assertTrue(isValidBaseUrl("http://10.0.2.2:8000"))

        // 外部 HTTP 一律拒绝，防止 API Key 明文外泄
        assertFalse(isValidBaseUrl("http://api.deepseek.com/anthropic"))
        assertFalse(isValidBaseUrl("http://192.168.1.100:8000"))
        assertFalse(isValidBaseUrl("http://example.com/v1"))

        // 格式非法
        assertFalse(isValidBaseUrl(""))
        assertFalse(isValidBaseUrl("api.deepseek.com/anthropic"))
        assertFalse(isValidBaseUrl("https://"))
        assertFalse(isValidBaseUrl("http://"))
    }

    @Test fun customPresetHasNoTestServerLeftOver() {
        val custom = VendorPresets.byId("custom")!!
        assertEquals("", custom.baseUrl)
        assertTrue(custom.models.isNotEmpty())
        assertFalse(custom.models.any { it.startsWith("mock") })
    }

    @Test fun everyPresetHasModelsAndValidUrlExceptCustom() {
        VendorPresets.all.filter { it.id !in setOf("custom", "openai-compat") }.forEach {
            assertTrue(it.id, isValidBaseUrl(it.baseUrl))
            assertTrue(it.id, it.models.isNotEmpty())
        }
        // 自定义地址的两个预设允许空地址，但必须有模型起点
        listOf("custom", "openai-compat").forEach { id ->
            val p = VendorPresets.byId(id)!!
            assertEquals("", p.baseUrl)
            assertTrue(id, p.models.isNotEmpty())
        }
    }

    @Test fun newPresetsUseOpenAiProtocol() {
        listOf("openai", "gemini", "grok", "openai-compat").forEach { id ->
            assertEquals(id, Protocol.OPENAI, VendorPresets.byId(id)!!.protocol)
        }
        // 原有厂商仍然走 Anthropic
        listOf("anthropic", "deepseek", "kimi", "zhipu", "minimax", "bailian", "volc", "mimo", "openrouter", "custom").forEach { id ->
            assertEquals(id, Protocol.ANTHROPIC, VendorPresets.byId(id)!!.protocol)
        }
    }

    @Test fun openAiCompatEndpoints() {
        val p = VendorPresets.byId("openai")!!
        assertEquals("https://api.openai.com/v1/chat/completions", com.celue.ai.ai.OpenAiWire.chatUrl(p.baseUrl))
        assertEquals("https://api.openai.com/v1/models", com.celue.ai.ai.OpenAiWire.modelsUrl(p.baseUrl))
        assertEquals("https://api.openai.com/v1/chat/completions", com.celue.ai.ai.OpenAiWire.chatUrl("https://api.openai.com/v1/"))
    }
}
