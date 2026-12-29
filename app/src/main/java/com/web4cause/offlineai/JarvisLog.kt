package com.web4cause.offlineai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** In-memory ring buffer storing the most recent Jarvis WhatsApp auto-replies. */
object JarvisLog {
    private const val MAX_ITEMS = 12
    private val entries = ArrayDeque<String>()

    @Synchronized
    fun add(sender: String, incoming: String, reply: String) {
        val time = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
        val line = "[$time] $sender: \"${incoming.take(40)}\"\n  → ${reply.take(90)}"
        entries.addFirst(line)
        while (entries.size > MAX_ITEMS) entries.removeLast()
    }

    @Synchronized
    fun formatAll(): String {
        if (entries.isEmpty()) return "No auto-replies yet."
        return entries.joinToString("\n\n")
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
