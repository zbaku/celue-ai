package com.celue.ai.quant

import com.celue.ai.lottery.NumberRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手机 CPU 上的粗测（Gradle 单测跑在手机 JVM，不是 ART；阈值放宽，只防数量级回退）。
 */
class QuantPerfTest {
    @Test
    fun indexBuildAndCategoryTable() {
        val catalog = Catalog(TestData.rules)
        val stats = Stats(catalog)
        val subjects: List<Subject> =
            catalog.fixedCategoryNames.map { Subject.Cat(it) } +
                NumberRules.ZODIACS.map { Subject.Zod(it) } +
                Catalog.WUXING.map { Subject.Cat(it) }
        val series = TestData.xinao()
        val cut = Cut(series, series.draws.size)

        repeat(2) { QuantIndex.build(series, catalog) }
        stats.tableNatural(cut, subjects, Pos.SPECIAL, listOf(10, 30)) // 预热 Stats 内部索引和 JIT

        val t0 = System.nanoTime()
        val index = QuantIndex.build(series, catalog)
        val buildMs = (System.nanoTime() - t0) / 1_000_000.0
        assertEquals(series.draws.size, index.size)

        val t1 = System.nanoTime()
        val rows = stats.tableNatural(cut, subjects, Pos.SPECIAL, listOf(10, 30))
        val tableMs = (System.nanoTime() - t1) / 1_000_000.0

        println("QuantPerf: build=${"%.1f".format(buildMs)}ms, categories=${rows.size} rows ${"%.1f".format(tableMs)}ms")
        assertTrue("建索引 ${buildMs}ms", buildMs < 2_000)
        assertTrue("分类表 ${tableMs}ms", tableMs < 500)
    }
}
