package com.celue.ai.config

import android.content.Context
import com.celue.ai.BuildConfig
import java.io.File

/**
 * 配置加载：debug 包允许用 filesDir/config/strategy.json 覆盖 assets（方便真机调参），
 * 其他包只读 assets。解析/校验失败直接抛异常，调用方必须 fail closed（拒绝使用非法配置）。
 * 没有写接口；AI 只能读。
 */
class StrategyConfigStore(private val context: Context) {

    fun load(): StrategyConfig = StrategyConfigs.parse(readJson())

    private fun readJson(): String {
        val override = File(context.filesDir, "config/strategy.json")
        return if (BuildConfig.DEBUG && override.isFile) {
            override.readText()
        } else {
            context.assets.open("config/strategy.json").bufferedReader().use { it.readText() }
        }
    }
}
