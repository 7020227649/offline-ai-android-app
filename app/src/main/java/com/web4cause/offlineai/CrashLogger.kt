package com.web4cause.offlineai

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight local crash recorder so any unexpected exception on an Android phone
 * is saved to filesDir/last_crash.txt and can be viewed/copied on the next launch.
 */
object CrashLogger {
    private const val FILE_NAME = "last_crash.txt"
    private var installed = false

    fun install(filesDir: File) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = "Time: $ts\nThread: ${thread.name}\n\n$sw"
                File(filesDir, FILE_NAME).writeText(report.take(6000), Charsets.UTF_8)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun consumeLastCrash(filesDir: File): String? = runCatching {
        val file = File(filesDir, FILE_NAME)
        if (!file.exists()) return null
        val text = file.readText(Charsets.UTF_8).trim()
        file.delete()
        text.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
