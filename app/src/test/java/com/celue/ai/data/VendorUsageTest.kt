package com.celue.ai.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.sql.DriverManager

/** 厂商页每张卡片的用量：同一条 SQL 在 JVM 的 sqlite 上跑，核对分组和求和。 */
class VendorUsageTest {
    private fun db() = DriverManager.getConnection("jdbc:sqlite::memory:").apply {
        createStatement().execute(
            "CREATE TABLE usage (id INTEGER PRIMARY KEY, day TEXT, vendorId TEXT, model TEXT, " +
                "inputTokens INTEGER, outputTokens INTEGER, cacheRead INTEGER, cacheWrite INTEGER, at INTEGER)",
        )
        createStatement().execute(
            "INSERT INTO usage (day, vendorId, model, inputTokens, outputTokens, cacheRead, cacheWrite, at) VALUES " +
                "('2026-11-12', 'deepseek', 'm', 100, 10, 60, 0, 0), " +
                "('2026-11-13', 'deepseek', 'm', 200, 20, 120, 0, 0), " +
                "('2026-11-13', 'kimi', 'm', 7, 3, 5, 0, 0)",
        )
    }

    @Test fun totalsGroupByVendor() {
        val rows = db().use { c ->
            c.createStatement().executeQuery(USAGE_BY_VENDOR).use { r ->
                buildList {
                    while (r.next()) add(VendorUsage(r.getString("vendorId"), r.getLong("input"), r.getLong("output"), r.getLong("cacheRead"), r.getLong("calls")))
                }
            }
        }.associateBy { it.vendorId }
        assertEquals(300L, rows.getValue("deepseek").input)
        assertEquals(30L, rows.getValue("deepseek").output)
        assertEquals(180L, rows.getValue("deepseek").cacheRead)
        assertEquals(2L, rows.getValue("deepseek").calls)
        assertEquals(7L, rows.getValue("kimi").input)
        assertEquals(3L, rows.getValue("kimi").output)
    }

    @Test fun todayOnlyCountsThatDay() {
        val rows = db().use { c ->
            c.createStatement().executeQuery(USAGE_BY_VENDOR_DAY.replace(":day", "'2026-11-13'")).use { r ->
                buildList {
                    while (r.next()) add(VendorUsage(r.getString("vendorId"), r.getLong("input"), r.getLong("output"), r.getLong("cacheRead"), r.getLong("calls")))
                }
            }
        }.associateBy { it.vendorId }
        assertEquals(200L, rows.getValue("deepseek").input)
        assertEquals(20L, rows.getValue("deepseek").output)
        assertEquals(1L, rows.getValue("deepseek").calls)
        assertEquals(7L, rows.getValue("kimi").input)
    }
}
