package com.celue.ai.data

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 鉴权方式：官方用 x-api-key，第三方兼容端点多用 Authorization: Bearer。 */
enum class AuthStyle(val label: String) { X_API_KEY("x-api-key"), BEARER("Bearer Token") }

/** 接口协议：Anthropic Messages 或 OpenAI Chat Completions。 */
enum class Protocol(val label: String) { ANTHROPIC("Anthropic"), OPENAI("OpenAI") }

/** 思考参数怎么发。 */
enum class ThinkingStyle(val label: String) {
    /** 官方 Claude 4.6+：thinking adaptive + output_config.effort */
    ADAPTIVE("自适应 + effort"),
    /** 第三方兼容端点：thinking enabled + budget_tokens */
    BUDGET("budget_tokens"),
    /** OpenAI 协议：reasoning_effort low / medium / high */
    EFFORT("reasoning_effort"),
    /** 不发思考参数 */
    NONE("不发送"),
}

/** 厂商预设（出厂参数）。 */
data class VendorPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val auth: AuthStyle,
    val thinking: ThinkingStyle,
    val models: List<String>,
    val maxOutput: Int,
    val keyUrl: String,
    /** 3D 图标配色（亮、暗）与字标。 */
    val colorLight: Long,
    val colorDark: Long,
    val glyph: String,
    val official: Boolean = false,
    val protocol: Protocol = Protocol.ANTHROPIC,
)

/** 用户对某厂商的覆盖配置（存本地，Key 另行加密存放）。 */
@Serializable
data class VendorOverride(
    val baseUrl: String? = null,
    val auth: String? = null,
    val thinking: String? = null,
    val models: List<String>? = null,
    val maxOutput: Int? = null,
    val protocol: String? = null,
)

/** 合并后的生效配置。 */
data class VendorConfig(
    val preset: VendorPreset,
    val baseUrl: String,
    val auth: AuthStyle,
    val thinking: ThinkingStyle,
    val models: List<String>,
    val maxOutput: Int,
    val hasKey: Boolean,
    val protocol: Protocol = preset.protocol,
) {
    val id get() = preset.id
    val name get() = preset.name
    val official get() = preset.official
}

private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1", "10.0.2.2")

/** Base URL：http 仅允许本地 loopback（127.0.0.1、localhost、::1、10.0.2.2），其余外部地址必须为 https://。 */
fun isValidBaseUrl(url: String): Boolean {
    val httpUrl = url.trim().toHttpUrlOrNull() ?: return false
    val host = httpUrl.host.removeSurrounding("[", "]")
    return when (httpUrl.scheme) {
        "https" -> true
        "http" -> host in LOOPBACK_HOSTS
        else -> false
    }
}

object VendorPresets {
    val all: List<VendorPreset> = listOf(
        VendorPreset(
            "anthropic", "Anthropic", "https://api.anthropic.com", AuthStyle.X_API_KEY, ThinkingStyle.ADAPTIVE,
            listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5", "claude-fable-5-2"),
            64000, "https://platform.claude.com/settings/keys", 0xFFF0A27A, 0xFFB8572F, "A", official = true,
        ),
        VendorPreset(
            "deepseek", "DeepSeek", "https://api.deepseek.com/anthropic", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("deepseek-v4-pro", "deepseek-v4-flash"),
            32000, "https://platform.deepseek.com/api_keys", 0xFF7AA2FF, 0xFF3355D6, "D",
        ),
        VendorPreset(
            "kimi", "月之暗面 Kimi", "https://api.moonshot.cn/anthropic", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("kimi-k3", "kimi-k2.6"),
            32000, "https://platform.moonshot.cn/console/api-keys", 0xFF9AA5B8, 0xFF2D3546, "K",
        ),
        VendorPreset(
            "zhipu", "智谱 GLM", "https://open.bigmodel.cn/api/anthropic", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("glm-5.1", "glm-5"),
            32000, "https://open.bigmodel.cn/usercenter/apikeys", 0xFF8B9DFF, 0xFF4338CA, "Z",
        ),
        VendorPreset(
            "minimax", "MiniMax", "https://api.minimaxi.com/anthropic", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("MiniMax-M2.7"),
            32000, "https://platform.minimaxi.com/user-center/basic-information/interface-key", 0xFFFF8FA3, 0xFFD6336C, "M",
        ),
        VendorPreset(
            "bailian", "阿里百炼 Qwen", "https://dashscope.aliyuncs.com/apps/anthropic", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("qwen3.6-plus", "qwen3-max"),
            32000, "https://bailian.console.aliyun.com/?apiKey=1", 0xFFB197FC, 0xFF6741D9, "Q",
        ),
        VendorPreset(
            "volc", "火山方舟", "https://ark.cn-beijing.volces.com/api/coding", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("ark-code-latest"),
            32000, "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey", 0xFF74C0FC, 0xFF1971C2, "V",
        ),
        VendorPreset(
            "mimo", "小米 MiMo", "https://api.xiaomimimo.com/anthropic", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("mimo-v2-pro"),
            32000, "https://platform.xiaomimimo.com", 0xFFFFA94D, 0xFFE8590C, "Mi",
        ),
        VendorPreset(
            "openrouter", "OpenRouter", "https://openrouter.ai/api", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("anthropic/claude-opus-4.7", "anthropic/claude-sonnet-4.6"),
            32000, "https://openrouter.ai/settings/keys", 0xFF96F2D7, 0xFF0CA678, "OR",
        ),
        VendorPreset(
            "openai", "OpenAI", "https://api.openai.com/v1", AuthStyle.BEARER, ThinkingStyle.EFFORT,
            listOf("gpt-5.1", "gpt-5.1-mini", "gpt-5"),
            32000, "https://platform.openai.com/api-keys", 0xFF9AE6B4, 0xFF0E8A5F, "O",
            protocol = Protocol.OPENAI,
        ),
        VendorPreset(
            "gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", AuthStyle.BEARER, ThinkingStyle.NONE,
            listOf("gemini-3-pro", "gemini-3-flash"),
            32000, "https://aistudio.google.com/apikey", 0xFF8AB4F8, 0xFF1A73E8, "G",
            protocol = Protocol.OPENAI,
        ),
        VendorPreset(
            "grok", "xAI Grok", "https://api.x.ai/v1", AuthStyle.BEARER, ThinkingStyle.NONE,
            listOf("grok-4.1", "grok-4-fast"),
            32000, "https://console.x.ai", 0xFFB0B0B0, 0xFF1A1A1A, "X",
            protocol = Protocol.OPENAI,
        ),
        VendorPreset(
            "openai-compat", "OpenAI 兼容", "", AuthStyle.BEARER, ThinkingStyle.NONE,
            listOf("gpt-5.1"),
            16000, "", 0xFFCED4DA, 0xFF495057, "+",
            protocol = Protocol.OPENAI,
        ),
        VendorPreset(
            "custom", "自定义", "", AuthStyle.BEARER, ThinkingStyle.BUDGET,
            listOf("claude-sonnet-5-5"),
            16000, "", 0xFFCED4DA, 0xFF495057, "+",
        ),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id }
}
