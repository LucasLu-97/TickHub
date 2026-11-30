package com.lucas.tickhub.util

import android.content.Context
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight on-device debug logger. Writes a rolling text file so users can
 * export logs for diagnosis. NEVER log tokens, device codes, repo full names,
 * or credentials — 调用方只传脱敏后的消息。
 */
object AppLogger {

    private const val TAG = "TickHub"
    private const val LOG_DIR = "logs"
    private const val LOG_FILE = "tickhub-debug.log"
    private const val MAX_LINES = 800
    private const val FLUSH_INTERVAL_MS = 2_000L

    private var logFile: File? = null
    // 缓冲写入：逐行 appendText 会频繁 open/close 文件，这里复用一个 BufferedWriter。
    private var writer: BufferedWriter? = null
    private var lastFlushAt = 0L
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault())
    private val lock = Any()
    // Opt-in: 默认 false。唯一写入方是 SettingsState 的 debugLogEnabled collect。
    @Volatile var enabled: Boolean = false

    private var writesSinceTrim = 0
    private const val TRIM_EVERY = 50 // readLines() rewrites the whole file — don't do it per line

    fun init(context: Context) {
        if (logFile != null) return
        val dir = File(context.applicationContext.filesDir, LOG_DIR)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, LOG_FILE)
        logFile = file
        writer = runCatching { FileOutputStream(file, true).bufferedWriter(Charsets.UTF_8) }
            .getOrElse {
                Log.e(TAG, "open log writer failed: ${it.javaClass.simpleName}")
                null
            }
    }

    /** 关闭旧 writer 再按追加模式重开（裁剪/清空文件后必须调用）。 */
    private fun reopenWriter() {
        writer = runCatching { logFile?.let { FileOutputStream(it, true).bufferedWriter(Charsets.UTF_8) } }
            .getOrElse {
                Log.e(TAG, "reopen log writer failed: ${it.javaClass.simpleName}")
                null
            }
        lastFlushAt = 0L
    }

    fun d(tag: String, message: String) = write("D", tag, message)
    fun i(tag: String, message: String) = write("I", tag, message)
    fun w(tag: String, message: String) = write("W", tag, message)
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        write("E", tag, message)
        // 只记录异常类型，不记录 message（可能夹带 token / 仓库名 / 原始 JSON）。
        throwable?.let { write("E", tag, "  ${it.javaClass.simpleName}") }
    }

    private fun write(level: String, tag: String, message: String) {
        // Opt-in: when off, no date formatting, no logcat, no disk IO.
        // Errors always reach logcat so a crash is never completely silent.
        val on = enabled
        if (!on && level != "E") return
        synchronized(lock) {
            val line = "${fmt.format(Date())} $level/$tag: $message"
            when (level) {
                "D" -> Log.d(TAG, line)
                "I" -> Log.i(TAG, line)
                "W" -> Log.w(TAG, line)
                "E" -> Log.e(TAG, line)
            }
            if (!on) return // error logged to logcat only, not to disk
            val w = writer ?: return
            try {
                w.write(line)
                w.newLine()
                val now = System.currentTimeMillis()
                if (now - lastFlushAt >= FLUSH_INTERVAL_MS) {
                    w.flush()
                    lastFlushAt = now
                }
                if (++writesSinceTrim >= TRIM_EVERY) {
                    writesSinceTrim = 0
                    trim(logFile ?: return)
                }
            } catch (e: Exception) {
                Log.e(TAG, "write log failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun trim(file: File) {
        // 裁剪要整文件重写：先落盘并释放 writer，避免缓冲内容丢失或错位。
        runCatching { writer?.flush(); writer?.close() }
        val lines = file.readLines()
        if (lines.size > MAX_LINES) {
            file.writeText(lines.takeLast(MAX_LINES).joinToString("\n") + "\n")
        }
        reopenWriter()
    }

    fun readAll(): String = synchronized(lock) {
        val file = logFile ?: return L10n.tNow("日志未初始化")
        // 读之前先 flush，保证导出的是最新内容。
        runCatching { writer?.flush() }
        try {
            if (file.exists()) file.readText() else L10n.tNow("（暂无日志）")
        } catch (e: Exception) {
            L10n.tFormat("读取日志失败：{0}", listOf(e.javaClass.simpleName))
        }
    }

    fun clear() = synchronized(lock) {
        runCatching { writer?.flush(); writer?.close() }
        runCatching { logFile?.writeText("") }
            .onFailure { Log.e(TAG, "clear log failed: ${it.javaClass.simpleName}") }
        reopenWriter()
    }

    fun getFile(): File? = logFile
}
