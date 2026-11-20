package com.celue.ai

import android.content.Intent
import com.celue.ai.data.VendorOverride
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * 只在 debug / benchmark 包生效的测试入口（真机自动化测试用，不模拟点击）：
 *   am start -n com.celue.ai.debug/com.celue.ai.MainActivity --es vendor custom --es key xxx --es base http://127.0.0.1:8787 --es model mock-model
 *   am start -n com.celue.ai.debug/com.celue.ai.MainActivity --es open draws|strategies|predictions|vendors|settings|chat|drawer
 *   am start -n com.celue.ai.debug/com.celue.ai.MainActivity --ez new true --es prompt "问题"
 */
object DebugHooks {
    data class Command(val open: String?, val prompt: String?, val newSession: Boolean, val stamp: Long = System.nanoTime())

    val commands = MutableStateFlow<Command?>(null)

    /** `--es fakelive <彩种 code>`：开奖页这一彩种假装开到第 6 颗（样稿 09 验收用），`--es fakelive off` 关掉。 */
    val fakeLive = MutableStateFlow<String?>(null)

    /** `--ez testconn true`：下一次打开厂商设置页时自动点一次「测试连接」。 */
    val autoTestConnection = MutableStateFlow(false)

    /** `--ez revealfirst true`：抽屉里第一条会话露出删除按钮（左滑效果没法模拟手势，用它截图）。 */
    val revealFirstSession = MutableStateFlow(false)

    fun handle(intent: Intent?) {
        if (!BuildConfig.TEST_HOOKS || intent == null) return
        val s = App.c.settings
        intent.getStringExtra("reset")?.let { vid -> s.saveVendor(vid, VendorOverride(), ""); s.resetVendor(vid) }
        intent.getStringExtra("theme")?.let { s.setTheme(it) }
        intent.getStringExtra("vendor")?.let { vid ->
            val cur = s.vendor(vid)
            val base = intent.getStringExtra("base") ?: cur.baseUrl
            val model = intent.getStringExtra("model")
            val models = if (model != null && model !in cur.models) listOf(model) + cur.models else cur.models
            val protocol = intent.getStringExtra("protocol")?.uppercase() ?: cur.protocol.name
            val thinking = intent.getStringExtra("thinking")?.uppercase() ?: cur.thinking.name
            s.saveVendor(vid, VendorOverride(baseUrl = base, auth = cur.auth.name, thinking = thinking, models = models, maxOutput = cur.maxOutput, protocol = protocol), intent.getStringExtra("key"))
            if (model != null) s.setModel(vid, model)
        }
        intent.getStringExtra("level")?.let { runCatching { s.setLevel(com.celue.ai.data.ThinkingLevel.valueOf(it)) } }
        if (intent.getBooleanExtra("testconn", false)) autoTestConnection.value = true
        if (intent.getBooleanExtra("seed", false)) App.c.scope.launch { DebugSeed.run() }
        if (intent.getBooleanExtra("cleardebug", false)) {
            android.util.Log.w("DebugHooks", "cleardebug hook is disabled pending independent approval.")
        }
        if (intent.hasExtra("revealfirst")) revealFirstSession.value = intent.getBooleanExtra("revealfirst", false)
        intent.getStringExtra("fakelive")?.let { fakeLive.value = it.takeIf { v -> v != "off" } }
        val open = intent.getStringExtra("open")
        val prompt = intent.getStringExtra("prompt")
        val newSession = intent.getBooleanExtra("new", false)
        if (open != null || prompt != null || newSession) commands.value = Command(open, prompt, newSession)
    }
}
