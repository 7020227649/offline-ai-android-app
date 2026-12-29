package com.web4cause.offlineai

import org.json.JSONArray
import java.io.File

/**
 * Persistent long-term user memory stored locally in filesDir/user_memory.json.
 * Automatically extracts facts from "remember that ..." / "my name is ..." prompts
 * and injects concise facts into the system prompt on every chat.
 */
object UserMemoryStore {
    private const val FILE_NAME = "user_memory.json"
    private const val MAX_MEMORIES = 20

    private val REMEMBER_REGEX = Regex(
        """^(?:please\s+)?remember\s+(?:that\s+)?(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val MY_NAME_REGEX = Regex(
        """\bmy\s+name\s+is\s+([A-Za-z]+(?:\s+[A-Za-z]+){0,2}?)(?=\s+(?:and|from|in|who|i|but|so)\b|[,.!?;:]|$)""",
        RegexOption.IGNORE_CASE
    )

    fun loadAll(filesDir: File): MutableList<String> = runCatching {
        val file = File(filesDir, FILE_NAME)
        if (!file.exists()) return mutableListOf()
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty()) add(item)
            }
        }.toMutableList()
    }.getOrDefault(mutableListOf())

    fun add(filesDir: File, fact: String): Boolean {
        val cleaned = fact.trim().take(120)
        if (cleaned.length < 3) return false
        val list = loadAll(filesDir)
        if (list.any { it.equals(cleaned, ignoreCase = true) }) return false
        list.add(cleaned)
        while (list.size > MAX_MEMORIES) list.removeAt(0)
        saveAll(filesDir, list)
        return true
    }

    fun removeAt(filesDir: File, index: Int) {
        val list = loadAll(filesDir)
        if (index in list.indices) {
            list.removeAt(index)
            saveAll(filesDir, list)
        }
    }

    fun clearAll(filesDir: File) {
        runCatching { File(filesDir, FILE_NAME).delete() }
    }

    /** Detects natural memory triggers in a user message and persists them. */
    fun captureFromUserMessage(filesDir: File, message: String): String? {
        val trimmed = message.trim()
        REMEMBER_REGEX.find(trimmed)?.let { match ->
            val fact = match.groupValues[1].trim().trimEnd('.')
            if (add(filesDir, fact)) return fact
        }
        MY_NAME_REGEX.find(trimmed)?.let { match ->
            val name = match.groupValues[1].trim().trimEnd('.', ',', '!')
            val fact = "User's name is $name"
            if (add(filesDir, fact)) return fact
        }
        return null
    }

    fun formatForSystemPrompt(filesDir: File): String {
        val list = loadAll(filesDir)
        if (list.isEmpty()) return ""
        return buildString {
            append("\nKnown facts about the user:\n")
            for (fact in list) {
                append("- $fact\n")
            }
        }.trimEnd()
    }

    private fun saveAll(filesDir: File, list: List<String>) {
        runCatching {
            val file = File(filesDir, FILE_NAME)
            val temp = File(filesDir, "$FILE_NAME.tmp")
            val arr = JSONArray()
            for (item in list) arr.put(item)
            temp.writeText(arr.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                if (file.exists()) file.delete()
                temp.renameTo(file)
            }
        }
    }
}
