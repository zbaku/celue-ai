package com.celue.ai.core

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * 全局运行日志：同时写入 Logcat（CelueAI）和手机本地日志文件，方便排查同步、接口、工具与闪退问题。
 *
 * 日志目录：`getExternalFilesDir("logs")`（或回退到 `filesDir/logs`），
 * 每天一个 `celue-YYYY-MM-DD.log`（保留 7 天，超过 5MB 自动轮转 `-old.log`），闪退另写 `crash-YYYYMMDD-HHmmss.log`。
 */
object AppLog {
    private const val TAG = "CelueAI"
    private const val KEEP_DAYS = 7L
    private const val MAX_FILE_BYTES = 5L * 1024 * 1024
    private val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")

    private val LINE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val FILE_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val CRASH_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private val LINE_START = Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} ([DIWE])/""")

    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "AppLog").apply { isDaemon = true } }

    @Volatile
    private var dir: File? = null

    data class Entry(val level: Char, val text: String)

    data class Crash(val name: String, val content: String)

    private val deviceInfo: String
        get() = "设备=${Build.MANUFACTURER} ${Build.MODEL} 安卓=${Build.VERSION.RELEASE}(API ${Build.VERSION.SDK_INT})"

    fun nowBeijing(): ZonedDateTime = ZonedDateTime.now(BEIJING)

    fun init(context: Context) {
        val logDir = (context.getExternalFilesDir("logs") ?: File(context.filesDir, "logs"))
        initDir(logDir, installCrash = true)
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        i("App", "启动 版本=$version $deviceInfo 日志目录=${logDir.absolutePath}")
    }

    internal fun initDir(logDir: File, installCrash: Boolean = false) {
        logDir.mkdirs()
        dir = logDir
        if (installCrash) installCrashHandler()
        writer.execute { deleteOldFiles(logDir) }
    }

    fun d(tag: String, msg: String) = log('D', tag, msg, null)
    fun i(tag: String, msg: String) = log('I', tag, msg, null)
    fun w(tag: String, msg: String, error: Throwable? = null) = log('W', tag, msg, error)
    fun e(tag: String, msg: String, error: Throwable? = null) = log('E', tag, msg, error)

    private fun dailyFile(logDir: File, time: ZonedDateTime) = File(logDir, "celue-${time.format(FILE_DATE)}.log")

    private fun log(level: Char, tag: String, msg: String, error: Throwable?) {
        val text = "$tag: $msg"
        runCatching {
            when (level) {
                'D' -> Log.d(TAG, text, error)
                'I' -> Log.i(TAG, text, error)
                'W' -> Log.w(TAG, text, error)
                else -> Log.e(TAG, text, error)
            }
        }
        val logDir = dir ?: return
        val now = nowBeijing()
        val line = buildString {
            append(now.format(LINE_TIME)).append(' ').append(level).append('/').append(text).append('\n')
            if (error != null) append(stackTrace(error))
        }
        writer.execute {
            runCatching {
                val file = dailyFile(logDir, now)
                if (file.length() > MAX_FILE_BYTES) {
                    val old = File(logDir, file.name.removeSuffix(".log") + "-old.log")
                    old.delete()
                    file.renameTo(old)
                }
                file.appendText(line)
            }
        }
    }

    fun flush() {
        runCatching { writer.submit {}.get() }
    }

    /** 读今天的日志，按时间先后排列（刷新前会等待异步写入完成）。 */
    fun readToday(limit: Int = 1500): List<Entry> {
        flush()
        val file = dir?.let { dailyFile(it, nowBeijing()) } ?: return emptyList()
        if (!file.exists()) return emptyList()
        val entries = ArrayList<Entry>()
        file.forEachLine { line ->
            val match = LINE_START.find(line)
            when {
                match != null -> entries += Entry(match.groupValues[1][0], line)
                entries.isNotEmpty() -> entries[entries.lastIndex] = entries.last().let { it.copy(text = it.text + "\n" + line) }
            }
        }
        return entries.takeLast(limit)
    }

    fun crashFiles(): List<File> {
        flush()
        return dir?.listFiles { f -> f.name.startsWith("crash-") && f.name.endsWith(".log") }
            ?.sortedByDescending { it.name }
            .orEmpty()
    }

    fun latestCrash(): Crash? = crashFiles().firstOrNull()?.let { f ->
        runCatching { Crash(f.name, f.readText()) }.getOrNull()
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val logDir = dir ?: return@runCatching
                val now = nowBeijing()
                val report = "闪退时间=${now.format(LINE_TIME)} 线程=${thread.name}\n$deviceInfo\n\n${stackTrace(error)}"
                File(logDir, "crash-${now.format(CRASH_TIME)}.log").writeText(report)
                dailyFile(logDir, now).appendText("${now.format(LINE_TIME)} E/Crash: 闪退 线程=${thread.name}\n${stackTrace(error)}")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun deleteOldFiles(logDir: File) {
        val expire = System.currentTimeMillis() - KEEP_DAYS * 24 * 3600 * 1000
        logDir.listFiles()?.filter { it.lastModified() < expire }?.forEach {
            if (it.delete()) i("App", "删除过期日志 ${it.name}")
        }
    }

    private fun stackTrace(error: Throwable): String =
        StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
}
