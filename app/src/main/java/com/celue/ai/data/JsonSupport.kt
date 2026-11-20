package com.celue.ai.data

import androidx.sqlite.SQLiteConnection

/** JSON1 探测：不可用时业务走结构化列/Kotlin 解析，不阻塞功能。 */
object JsonSupport {
    const val PROBE = "SELECT json_extract('{\"a\":1}', '$.a')"

    fun hasJson1(connection: SQLiteConnection): Boolean = runCatching {
        val st = connection.prepare(PROBE)
        try {
            st.step() && st.getLong(0) == 1L
        } finally {
            st.close()
        }
    }.getOrDefault(false)
}
