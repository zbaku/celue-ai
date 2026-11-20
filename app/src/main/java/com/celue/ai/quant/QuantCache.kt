package com.celue.ai.quant

/**
 * 查询缓存键的唯一入口：彩种 + dataVersion(end) + 目标期农历年（需要时）+ ENGINE_VERSION + 查询种类/参数。
 * 追加不影响旧截止期的键；修正/改日期让 end ≥ d 的版本变化，旧键自然不可达。
 */
data class QuantKey(
    val lottery: String,
    val dataVersion: String,
    val targetLunarYear: Int?,
    val engineVersion: String,
    val kind: String,
    val params: String,
) {
    override fun toString(): String =
        "$lottery|$dataVersion|${targetLunarYear ?: "-"}|$engineVersion|$kind|$params"
}

object QuantKeys {
    fun of(
        series: DrawSeries,
        end: Int,
        kind: String,
        params: String,
        targetLunarYear: Int? = null,
        engineVersion: String = ENGINE_VERSION,
    ): QuantKey = QuantKey(
        lottery = series.lottery.code,
        dataVersion = series.dataVersion(end),
        targetLunarYear = targetLunarYear,
        engineVersion = engineVersion,
        kind = kind,
        params = params,
    )
}

/** 访问顺序 LRU：按权重（行数/字节数）淘汰最久未用的条目。线程安全。 */
class LruCache<K, V>(
    private val maxWeight: Long,
    private val weigher: (V) -> Long = { 1L },
) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {}
    private var weight = 0L

    @Synchronized
    fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V): V? {
        val old = map.put(key, value)
        weight += weigher(value) - (old?.let(weigher) ?: 0L)
        val it = map.entries.iterator()
        while (weight > maxWeight && it.hasNext()) {
            val e = it.next()
            weight -= weigher(e.value)
            it.remove()
        }
        return old
    }

    @Synchronized
    fun remove(key: K): V? {
        val old = map.remove(key) ?: return null
        weight -= weigher(old)
        return old
    }

    @Synchronized
    fun clear() {
        map.clear()
        weight = 0
    }

    val size: Int
        @Synchronized get() = map.size

    val currentWeight: Long
        @Synchronized get() = weight

    fun getOrPut(key: K, compute: () -> V): V {
        get(key)?.let { return it }
        val value = compute()
        put(key, value)
        return value
    }
}
