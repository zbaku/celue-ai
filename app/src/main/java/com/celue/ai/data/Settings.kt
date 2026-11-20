package com.celue.ai.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.celue.ai.lottery.Lottery
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 思考深度（用户定：标准 / 高 / 最高）。 */
enum class ThinkingLevel(val label: String) { STANDARD("标准"), HIGH("高"), MAX("最高") }

data class ChatPrefs(
    val vendorId: String,
    val model: String,
    val level: ThinkingLevel,
)

/** API Key 用 Android Keystore 里的 AES-GCM 密钥加密后再存 SharedPreferences。 */
private object KeyCipher {
    private const val ALIAS = "celue_api_keys"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.doFinal(plain.toByteArray())
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun decrypt(stored: String): String? = runCatching {
        val (iv, data) = stored.split(":", limit = 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)))
    }.getOrNull()
}

class SettingsStore(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val vendorSp = context.getSharedPreferences("vendors", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _chat = MutableStateFlow(loadChat())
    val chat: StateFlow<ChatPrefs> = _chat.asStateFlow()

    private val _vendors = MutableStateFlow(loadVendors())
    val vendors: StateFlow<List<VendorConfig>> = _vendors.asStateFlow()

    private val _fallback = MutableStateFlow(sp.getBoolean("fallback", true))
    val fallback: StateFlow<Boolean> = _fallback.asStateFlow()

    /** 外观：system / light / dark */
    private val _theme = MutableStateFlow(sp.getString("theme", "system") ?: "system")
    val theme: StateFlow<String> = _theme.asStateFlow()

    fun setTheme(mode: String) {
        val m = mode.takeIf { it in listOf("system", "light", "dark") } ?: "system"
        sp.edit().putString("theme", m).apply()
        _theme.value = m
    }

    private val _defaultLottery = MutableStateFlow(Lottery.of(sp.getString("lottery", null)) ?: Lottery.XINAO)
    val defaultLottery: StateFlow<Lottery> = _defaultLottery.asStateFlow()

    private fun loadChat(): ChatPrefs {
        val vid = sp.getString("vendor", "anthropic") ?: "anthropic"
        val preset = VendorPresets.byId(vid) ?: VendorPresets.all.first()
        val model = sp.getString("model_$vid", null) ?: (override(vid)?.models ?: preset.models).first()
        val level = runCatching { ThinkingLevel.valueOf(sp.getString("level", "STANDARD")!!) }.getOrDefault(ThinkingLevel.STANDARD)
        return ChatPrefs(preset.id, model, level)
    }

    private fun override(id: String): VendorOverride? =
        vendorSp.getString("ov_$id", null)?.let { runCatching { json.decodeFromString(VendorOverride.serializer(), it) }.getOrNull() }

    private fun loadVendors(): List<VendorConfig> = VendorPresets.all.map { p ->
        val o = override(p.id)
        VendorConfig(
            preset = p,
            baseUrl = o?.baseUrl ?: p.baseUrl,
            auth = o?.auth?.let { runCatching { AuthStyle.valueOf(it) }.getOrNull() } ?: p.auth,
            thinking = o?.thinking?.let { runCatching { ThinkingStyle.valueOf(it) }.getOrNull() } ?: p.thinking,
            models = o?.models?.takeIf { it.isNotEmpty() } ?: p.models,
            maxOutput = o?.maxOutput ?: p.maxOutput,
            hasKey = vendorSp.contains("key_${p.id}"),
            protocol = o?.protocol?.let { runCatching { Protocol.valueOf(it) }.getOrNull() } ?: p.protocol,
        )
    }

    fun vendor(id: String): VendorConfig = _vendors.value.firstOrNull { it.id == id } ?: _vendors.value.first()

    fun apiKey(id: String): String? = vendorSp.getString("key_$id", null)?.let { KeyCipher.decrypt(it) }

    fun saveVendor(id: String, ov: VendorOverride, apiKey: String?) {
        vendorSp.edit().apply {
            putString("ov_$id", json.encodeToString(VendorOverride.serializer(), ov))
            when {
                apiKey == null -> Unit
                apiKey.isBlank() -> remove("key_$id")
                else -> putString("key_$id", KeyCipher.encrypt(apiKey.trim()))
            }
        }.apply()
        _vendors.value = loadVendors()
        // 当前模型不在新列表里时换成第一个
        val c = _chat.value
        if (c.vendorId == id) {
            val models = vendor(id).models
            if (c.model !in models) setModel(id, models.first())
        }
    }

    fun resetVendor(id: String) {
        vendorSp.edit().remove("ov_$id").apply()
        _vendors.value = loadVendors()
    }

    fun setModel(vendorId: String, model: String) {
        sp.edit().putString("vendor", vendorId).putString("model_$vendorId", model).apply()
        _chat.value = _chat.value.copy(vendorId = vendorId, model = model)
    }

    fun setLevel(level: ThinkingLevel) {
        sp.edit().putString("level", level.name).apply()
        _chat.value = _chat.value.copy(level = level)
    }

    fun setFallback(on: Boolean) {
        sp.edit().putBoolean("fallback", on).apply()
        _fallback.value = on
    }

    fun setDefaultLottery(l: Lottery) {
        sp.edit().putString("lottery", l.code).apply()
        _defaultLottery.value = l
    }

    var lastSessionId: Long
        get() = sp.getLong("last_session", 0)
        set(v) = sp.edit().putLong("last_session", v).apply()

    // ── 开奖后自动复盘（重做计划第七节） ──
    private val _autoReview = MutableStateFlow(sp.getBoolean("auto_review", true))
    val autoReview: StateFlow<Boolean> = _autoReview.asStateFlow()

    fun setAutoReview(on: Boolean) {
        sp.edit().putBoolean("auto_review", on).apply()
        _autoReview.value = on
        if (on) sp.edit().putLong("auto_review_since", System.currentTimeMillis()).apply() // 重新打开时，之前开奖的旧单不补
    }

    /** 自动复盘从这个时间以后建的预测单开始（第一次用到时记下，开关重新打开时更新）。 */
    val autoReviewSince: Long
        get() = sp.getLong("auto_review_since", 0).takeIf { it > 0 }
            ?: System.currentTimeMillis().also { sp.edit().putLong("auto_review_since", it).apply() }

    /** 已经自动试过的预测单（每张只试一次）。 */
    fun autoReviewed(): Set<Long> = sp.getStringSet("auto_reviewed", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun markAutoReviewed(id: Long) {
        val next = sp.getStringSet("auto_reviewed", emptySet()).orEmpty().toMutableSet().apply { add(id.toString()) }
        sp.edit().putStringSet("auto_reviewed", next).apply()
    }
}
