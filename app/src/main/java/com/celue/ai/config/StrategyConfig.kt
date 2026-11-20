package com.celue.ai.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

@Serializable
data class ContextConfig(
    val maxRoundsBeforeSummary: Int = 5,
    val toolOutputMaxChars: Int = 32_000,
    val summaryMaxChars: Int = 200,
    val memoryTopK: Int = 5,
    val maxInputTokens: Int = 32_000,
    val maxRecentMessages: Int = 10,
)

/** 上下文配置；只读，AI 没有写接口。改配置走文件 + Git。 */
@Serializable
data class StrategyConfig(
    val schemaVersion: Int = 1,
    val context: ContextConfig = ContextConfig(),
)

object StrategyConfigs {
    const val SCHEMA_VERSION = 1

    /** 规范化序列化：按声明顺序输出、包含默认值；忽略历史遗留字段（如旧 ev / gameplays）保持兼容。 */
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        isLenient = false
    }

    /** 解析并校验；非法配置抛 IllegalArgumentException（fail closed）。 */
    fun parse(text: String): StrategyConfig {
        val config = json.decodeFromString<StrategyConfig>(text)
        config.validate()
        return config
    }

    fun canonicalJson(config: StrategyConfig): String = json.encodeToString(config)

    fun hash(config: StrategyConfig): String =
        MessageDigest.getInstance("SHA-256").digest(canonicalJson(config).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun StrategyConfig.validate() {
        require(schemaVersion == SCHEMA_VERSION) { "不支持的配置版本：$schemaVersion" }
        require(context.maxRoundsBeforeSummary > 0) { "maxRoundsBeforeSummary 必须为正" }
        require(context.toolOutputMaxChars > 0) { "toolOutputMaxChars 必须为正" }
        require(context.summaryMaxChars > 0) { "summaryMaxChars 必须为正" }
        require(context.memoryTopK > 0) { "memoryTopK 必须为正" }
        require(context.maxInputTokens > 0) { "maxInputTokens 必须为正" }
        require(context.maxRecentMessages > 0) { "maxRecentMessages 必须为正" }
    }
}
