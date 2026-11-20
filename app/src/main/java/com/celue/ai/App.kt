package com.celue.ai

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import com.celue.ai.ai.AiTools
import com.celue.ai.ai.ChatEngine
import com.celue.ai.config.StrategyConfigStore
import com.celue.ai.config.contextBudget
import com.celue.ai.config.memoryTopK
import com.celue.ai.config.toolOutputMaxChars
import com.celue.ai.context.ContextManager
import com.celue.ai.core.AppLog
import com.celue.ai.data.ApiMonitor
import com.celue.ai.data.AppDatabase
import com.celue.ai.data.DrawRepository
import com.celue.ai.data.PredictionStore
import com.celue.ai.data.ReviewStore
import com.celue.ai.data.RoomToolOutputStore
import com.celue.ai.data.RoomConversationSource
import com.celue.ai.data.SettingsStore
import com.celue.ai.data.SqliteFtsMemoryStore
import com.celue.ai.data.StrategyStore
import com.celue.ai.lottery.Lottery
import com.celue.ai.lottery.NumberRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** 手写的依赖容器（不用 DI 框架）。 */
class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.build(app)
    val settings = SettingsStore(app)
    val rules = NumberRules(
        app.assets.open("number_rules.json").bufferedReader().use { it.readText() },
        app.assets.open("wuxing.json").bufferedReader().use { it.readText() },
    )
    val http: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(ApiMonitor.interceptor())
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val loadedConfig = runCatching { StrategyConfigStore(app).load() }
    val strategyConfig = loadedConfig.getOrNull()
    val configError: String? = loadedConfig.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
    val strategyStore = StrategyStore(db)
    val predictionStore = PredictionStore(db)
    val workflowStore = com.celue.ai.data.WorkflowStore(db)
    val draws = DrawRepository(
        db, http, rules,
        com.celue.ai.data.PrefsSyncMarks(app.getSharedPreferences("sync", android.content.Context.MODE_PRIVATE)),
        workflowStore,
    ) { lottery, year ->
        runCatching {
            app.assets.open("draws/${lottery.code}_$year.json").bufferedReader().use { it.readText() }
        }.getOrNull()?.let { com.celue.ai.lottery.DrawParsing.parseList(lottery, it, rules) } ?: emptyList()
    }
    val reviewStore = ReviewStore(db)
    val memoryStore = SqliteFtsMemoryStore(db)
    val contextManager = ContextManager(
        memoryStore, RoomToolOutputStore(db.toolOutputs()), RoomConversationSource(db),
        strategyConfig?.contextBudget() ?: com.celue.ai.context.TokenBudget(),
        strategyConfig?.toolOutputMaxChars() ?: 32_000,
        strategyConfig?.memoryTopK() ?: 5,
    )
    val tools = AiTools(draws, rules, db, strategyStore, predictionStore, reviewStore, contextManager, strategyConfig, workflowStore)
    val engine = ChatEngine(db, tools, http, contextManager)
    val autoReview = com.celue.ai.ai.AutoReviewer(db, settings, engine, scope).also { r -> draws.onSettled = { r.kick() } }
}

class App : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppLog.init(this)
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(LifecycleLogger)
        watchNetwork()
        // 启动时后台同步三个彩种的开奖（新澳、澳门最近两年，三分彩最近 3 天），AI 用工具时数据已在本机
        // 同步完再看一遍有没有该自动复盘的单（之前没 Key、App 被关掉时漏下的）
        container.scope.launch {
            Lottery.entries.forEach { runCatching { container.draws.syncHistory(it) } }
            container.autoReview.kick()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) AppLog.w("App", "系统内存紧张 level=$level")
        else AppLog.d("App", "系统通知释放内存 level=$level")
    }

    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                private var lastType: String? = null

                override fun onAvailable(network: Network) {
                    AppLog.i("Net", "网络已连接")
                }

                override fun onLost(network: Network) {
                    lastType = null
                    AppLog.w("Net", "网络断开")
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val type = when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动数据"
                        else -> "其他"
                    }
                    if (type != lastType) {
                        lastType = type
                        AppLog.i("Net", "网络类型=$type")
                    }
                }
            })
        }.onFailure { AppLog.w("Net", "无法监听网络变化", it) }
    }

    companion object {
        lateinit var instance: App
            private set
        val c: AppContainer get() = instance.container
    }
}

private object LifecycleLogger : Application.ActivityLifecycleCallbacks {
    private fun name(activity: Activity) = activity.javaClass.simpleName
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
        AppLog.i("Lifecycle", "${name(activity)} 创建" + if (savedInstanceState != null) "（恢复）" else "")
    override fun onActivityStarted(activity: Activity) = AppLog.i("Lifecycle", "${name(activity)} 回到前台")
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = AppLog.i("Lifecycle", "${name(activity)} 切到后台")
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = AppLog.i("Lifecycle", "${name(activity)} 销毁")
}
