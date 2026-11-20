package com.celue.ai.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI

/** 厂商账户余额（抽屉里显示）。只有提供余额接口的厂商才有；查询不花钱。 */
data class Balance(val currency: String, val amount: String) {
    val text: String get() = when (currency.uppercase()) {
        "CNY" -> "¥$amount"
        "USD" -> "$$amount"
        else -> "$amount $currency"
    }
}

/** 余额接口地址：DeepSeek 是 主机/user/balance，月之暗面是 主机/v1/users/me/balance；其他厂商没有公开接口，返回 null。 */
fun balanceUrl(vendorId: String, baseUrl: String): String? {
    val origin = runCatching {
        val u = URI(baseUrl.trim())
        if (u.scheme !in setOf("http", "https") || u.host.isNullOrBlank()) return null
        u.scheme + "://" + u.host + (if (u.port > 0) ":${u.port}" else "")
    }.getOrNull() ?: return null
    return when (vendorId) {
        "deepseek" -> "$origin/user/balance"
        "kimi" -> "$origin/v1/users/me/balance"
        else -> null
    }
}

fun parseBalance(vendorId: String, body: String): Balance? = runCatching {
    val o = JSONObject(body)
    when (vendorId) {
        "deepseek" -> o.optJSONArray("balance_infos")?.optJSONObject(0)?.let { Balance(it.getString("currency"), it.getString("total_balance")) }
        "kimi" -> if (o.optInt("code", -1) != 0) null else o.optJSONObject("data")?.let { Balance("CNY", String.format(java.util.Locale.US, "%.2f", it.getDouble("available_balance"))) }
        else -> null
    }
}.getOrNull()

/** 余额 30 秒内不重复查（抽屉随用量变化会频繁重组）。 */
object BalanceCache {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Balance?>>()

    suspend fun get(http: OkHttpClient, vendor: VendorConfig, apiKey: String?): Balance? {
        val k = vendor.id + "|" + vendor.baseUrl + "|" + (apiKey.orEmpty().hashCode())
        val now = System.currentTimeMillis()
        cache[k]?.let { (at, b) -> if (now - at < 30_000) return b }
        return fetchBalance(http, vendor, apiKey).also { cache[k] = now to it }
    }
}

/** 查余额：没有接口、没 Key、请求失败都返回 null（界面显示「—」）。 */
suspend fun fetchBalance(http: OkHttpClient, vendor: VendorConfig, apiKey: String?): Balance? = withContext(Dispatchers.IO) {
    val url = balanceUrl(vendor.id, vendor.baseUrl) ?: return@withContext null
    if (apiKey.isNullOrBlank()) return@withContext null
    runCatching {
        http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $apiKey").header("Accept", "application/json").build()).execute().use { r ->
            if (!r.isSuccessful) null else parseBalance(vendor.id, r.body?.string().orEmpty())
        }
    }.getOrNull()
}
