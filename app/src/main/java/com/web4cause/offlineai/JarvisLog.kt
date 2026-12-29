package com.web4cause.offlineai

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persistent ring buffer storing the most recent Jarvis WhatsApp auto-replies. */
object JarvisLog {
    private const val MAX_ITEMS = 30
    private val entries = ArrayDeque<String>()
    private var backingDir: File? = null

    @Synchronized
    fun init(filesDir: File) {
        if (backingDir != null) return
        backingDir = filesDir
        entries.clear()
        JarvisStore.loadLog(filesDir).take(MAX_ITEMS).forEach { entries.addLast(it) }
    }

    @Synchronized
    fun add(sender: String, incoming: String, reply: String) {
        val time = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
        val line = "[$time] $sender: \"${incoming.take(50)}\"\n  → ${reply.take(120)}"
        entries.addFirst(line)
        while (entries.size > MAX_ITEMS) entries.removeLast()
        backingDir?.let { JarvisStore.saveLog(it, entries.toList()) }
    }

    @Synchronized
    fun formatAll(): String {
        if (entries.isEmpty()) return "No auto-replies yet."
        return entries.joinToString("\n\n")
    }

    @Synchronized
    fun clear() {
        entries.clear()
        backingDir?.let { JarvisStore.saveLog(it, emptyList()) }
    }
}
