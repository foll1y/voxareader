package com.voxareader.app.util

import android.content.Context
import android.os.Build
import com.voxareader.app.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashLogManager {
    private const val FILE_NAME = "last_crash.txt"

    private val GOOGLE_KEY_REGEX = Regex("AIza[0-9A-Za-z_-]{20,}")
    private val API_KEY_HEADER_REGEX = Regex("(?im)(X-Goog-Api-Key\\s*:\\s*)([^\\r\\n]+)")
    private val QUERY_KEY_REGEX = Regex("(?i)([?&]key=)([^&\\s]+)")
    private val AUTH_HEADER_REGEX = Regex("(?im)(Authorization\\s*:\\s*)([^\\r\\n]+)")
    private val COOKIE_HEADER_REGEX = Regex("(?im)(Cookie\\s*:\\s*)([^\\r\\n]+)")

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val sw = StringWriter()
                PrintWriter(sw).use { pw -> throwable.printStackTrace(pw) }
                val report = buildString {
                    appendLine("Время: $timestamp")
                    appendLine("VoxaReader: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Устройство: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
                    appendLine("Поток: ${thread.name}")
                    appendLine()
                    append(sw.toString())
                }
                File(appContext.filesDir, FILE_NAME).writeText(sanitizeReport(report), Charsets.UTF_8)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    internal fun sanitizeReport(raw: String): String {
        var sanitized = raw
        sanitized = GOOGLE_KEY_REGEX.replace(sanitized, "[REDACTED_API_KEY]")
        sanitized = API_KEY_HEADER_REGEX.replace(sanitized, "$1[REDACTED]")
        sanitized = QUERY_KEY_REGEX.replace(sanitized, "$1[REDACTED]")
        sanitized = AUTH_HEADER_REGEX.replace(sanitized, "$1[REDACTED]")
        sanitized = COOKIE_HEADER_REGEX.replace(sanitized, "$1[REDACTED]")
        return sanitized
    }

    fun readLastCrash(context: Context): String? {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) return null
        return runCatching { file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() } }.getOrNull()
    }

    fun clearLastCrash(context: Context) {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (file.exists()) {
            file.delete()
        }
    }
}
