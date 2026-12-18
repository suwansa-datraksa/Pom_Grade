package com.school.omrscanner.util

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Centralized Diagnostic & Crash Logger for Pom Grade.
 * Writes logs simultaneously to Android Logcat ("PomGrade/<tag>") and
 * a rolling local file (filesDir/logs/pom_grade_omr.log).
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
object AppLogger {

    private const val PREFS_NAME = "pom_grade_prefs"
    private const val KEY_DEBUG_SNAPSHOT = "debug_snapshot_enabled"
    private const val LOG_DIR_NAME = "logs"
    private const val LOG_FILE_NAME = "pom_grade_omr.log"
    private const val PREV_LOG_FILE_NAME = "pom_grade_omr.prev.log"
    private const val MAX_LOG_BYTES = 512 * 1024L

    private val lock = Any()
    private val dateFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat {
            return SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        }
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var handlerInstalled = false

    fun init(context: Context) {
        val app = context.applicationContext ?: context
        appContext = app
        ensureLogDir(app)

        if (!handlerInstalled) {
            synchronized(lock) {
                if (!handlerInstalled) {
                    val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
                    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                        try {
                            e("CRASH", "Uncaught exception on thread '${thread.name}'", throwable)
                        } catch (_: Throwable) {
                            // Best effort logging before process exits
                        }
                        prevHandler?.uncaughtException(thread, throwable)
                    }
                    handlerInstalled = true
                }
            }
        }
    }

    fun d(tag: String, message: String) {
        Log.d("PomGrade/$tag", message)
        appendLine("D", tag, message, null)
    }

    fun i(tag: String, message: String) {
        Log.i("PomGrade/$tag", message)
        appendLine("I", tag, message, null)
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.w("PomGrade/$tag", message, throwable)
        } else {
            Log.w("PomGrade/$tag", message)
        }
        appendLine("W", tag, message, throwable)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.e("PomGrade/$tag", message, throwable)
        } else {
            Log.e("PomGrade/$tag", message)
        }
        appendLine("E", tag, message, throwable)
    }

    fun getLogFile(context: Context): File {
        val dir = ensureLogDir(context)
        return File(dir, LOG_FILE_NAME)
    }

    fun readRecentLogs(context: Context, maxChars: Int = 24000): String {
        synchronized(lock) {
            val file = getLogFile(context)
            if (!file.exists() || file.length() == 0L) {
                return "(ยังไม่มีบันทึก Log ในระบบ)"
            }
            return try {
                val text = file.readText(Charsets.UTF_8)
                if (text.length > maxChars) {
                    "… (แสดงเฉพาะ $maxChars ตัวอักษรล่าสุดจากทั้งหมด ${text.length} ตัวอักษร)\n\n" +
                        text.substring(text.length - maxChars)
                } else {
                    text
                }
            } catch (e: Exception) {
                "ไม่สามารถอ่านไฟล์ Log ได้: ${e.message}"
            }
        }
    }

    fun getLogSizeKb(context: Context): Long {
        synchronized(lock) {
            val file = getLogFile(context)
            val prev = File(file.parentFile, PREV_LOG_FILE_NAME)
            val totalBytes = (if (file.exists()) file.length() else 0L) +
                (if (prev.exists()) prev.length() else 0L)
            return if (totalBytes == 0L) 0L else ((totalBytes + 1023L) / 1024L)
        }
    }

    fun clearLogsAndSnapshots(context: Context) {
        synchronized(lock) {
            val logDir = File(context.filesDir, LOG_DIR_NAME)
            if (logDir.exists()) {
                logDir.listFiles()?.forEach { f -> f.delete() }
            }
            val snapDir = File(context.filesDir, DebugSnapshotSaver.SNAPSHOT_DIR_NAME)
            if (snapDir.exists()) {
                snapDir.listFiles()?.forEach { f -> f.delete() }
            }
        }
        i("AppLogger", "Cleared logs and debug snapshots by user")
    }

    fun isDebugSnapshotEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_DEBUG_SNAPSHOT, false)
    }

    fun setDebugSnapshotEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_DEBUG_SNAPSHOT, enabled).apply()
        i("Settings", "Debug Snapshot ${if (enabled) "ENABLED" else "DISABLED"}")
    }

    private fun ensureLogDir(context: Context): File {
        val dir = File(context.filesDir, LOG_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    private fun appendLine(level: String, tag: String, message: String, throwable: Throwable?) {
        val ctx = appContext ?: return
        val timestamp = dateFmt.get()?.format(Date()) ?: ""
        val sb = StringBuilder()
        sb.append(timestamp).append(" [").append(level).append("/").append(tag).append("] ").append(message).append('\n')
        if (throwable != null) {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            sb.append(sw.toString())
            if (!sb.endsWith("\n")) sb.append('\n')
        }
        val entry = sb.toString()

        synchronized(lock) {
            try {
                val file = getLogFile(ctx)
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val prev = File(file.parentFile, PREV_LOG_FILE_NAME)
                    if (prev.exists()) prev.delete()
                    file.renameTo(prev)
                }
                file.appendText(entry, Charsets.UTF_8)
            } catch (_: Throwable) {
                // Avoid recursive error loops during logging
            }
        }
    }
}
