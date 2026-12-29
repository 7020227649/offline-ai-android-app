package com.web4cause.offlineai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class ChatThread(
    val id: String = UUID.randomUUID().toString(),
    var title: String = "New Chat",
    var updatedAt: Long = System.currentTimeMillis(),
    val messages: MutableList<ChatMessage> = mutableListOf()
)

/**
 * Multi-thread persistent chat history stored in filesDir/chat_threads.json.
 * Automatically migrates legacy single-thread chat_history.json on first load.
 */
object ChatThreadStore {
    private const val STORE_FILE = "chat_threads.json"
    private const val ACTIVE_FILE = "active_thread.txt"
    private const val MAX_THREADS = 50
    private const val MAX_MESSAGES_PER_THREAD = 200
    private val lock = Any()

    fun loadAll(filesDir: File): MutableList<ChatThread> = synchronized(lock) {
        val file = File(filesDir, STORE_FILE)
        if (!file.exists()) {
            // One-time migration from legacy single chat_history.json
            val legacy = ChatStorage.load(filesDir)
            if (legacy.isNotEmpty()) {
                val firstUser = legacy.firstOrNull { it.isUser }?.text?.take(36)?.ifBlank { "Saved Chat" } ?: "Saved Chat"
                val migrated = ChatThread(title = firstUser, messages = legacy.toMutableList())
                saveAll(filesDir, listOf(migrated))
                setActiveThreadId(filesDir, migrated.id)
                return mutableListOf(migrated)
            }
            return mutableListOf()
        }

        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val out = mutableListOf<ChatThread>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val msgsArr = obj.optJSONArray("messages") ?: JSONArray()
                val msgs = mutableListOf<ChatMessage>()
                for (j in 0 until msgsArr.length()) {
                    val m = msgsArr.optJSONObject(j) ?: continue
                    val text = m.optString("text", "")
                    val imagePath = m.optString("imagePath", "").takeIf { it.isNotBlank() && File(it).exists() }
                    if (text.isNotEmpty() || imagePath != null) {
                        msgs.add(
                            ChatMessage(
                                text = text,
                                isUser = m.optBoolean("isUser", false),
                                imagePath = imagePath,
                                id = m.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                                pinned = m.optBoolean("pinned", false),
                                statsLine = m.optString("statsLine", ""),
                                toolName = m.optString("toolName", ""),
                                toolDetail = m.optString("toolDetail", "")
                            )
                        )
                    }
                }
                out.add(
                    ChatThread(
                        id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                        title = obj.optString("title", "New Chat").ifBlank { "New Chat" },
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                        messages = msgs
                    )
                )
            }
            out.sortedByDescending { it.updatedAt }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    fun saveOrUpdate(filesDir: File, thread: ChatThread) = synchronized(lock) {
        thread.updatedAt = System.currentTimeMillis()
        val list = loadAll(filesDir)
        val idx = list.indexOfFirst { it.id == thread.id }
        if (idx >= 0) {
            list[idx] = thread
        } else {
            list.add(0, thread)
        }
        val trimmed = list.sortedByDescending { it.updatedAt }.take(MAX_THREADS)
        saveAll(filesDir, trimmed)
        setActiveThreadId(filesDir, thread.id)
    }

    fun rename(filesDir: File, threadId: String, newTitle: String) = synchronized(lock) {
        val cleaned = newTitle.trim().take(60)
        if (cleaned.isEmpty()) return
        val list = loadAll(filesDir)
        val target = list.firstOrNull { it.id == threadId } ?: return
        target.title = cleaned
        target.updatedAt = System.currentTimeMillis()
        saveAll(filesDir, list)
    }

    fun delete(filesDir: File, threadId: String) = synchronized(lock) {
        val list = loadAll(filesDir)
        list.removeAll { it.id == threadId }
        saveAll(filesDir, list)
        if (getActiveThreadId(filesDir) == threadId) {
            setActiveThreadId(filesDir, list.firstOrNull()?.id.orEmpty())
        }
    }

    fun search(filesDir: File, query: String): List<ChatThread> {
        val q = query.trim().lowercase()
        val all = loadAll(filesDir)
        if (q.isEmpty()) return all
        return all.filter { t ->
            t.title.lowercase().contains(q) ||
                t.messages.any { it.text.lowercase().contains(q) }
        }
    }

    fun getActiveThreadId(filesDir: File): String? = runCatching {
        val file = File(filesDir, ACTIVE_FILE)
        if (!file.exists()) null else file.readText(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun setActiveThreadId(filesDir: File, id: String) {
        runCatching {
            val file = File(filesDir, ACTIVE_FILE)
            file.writeText(id, Charsets.UTF_8)
        }
    }

    fun suggestTitle(firstMessage: String): String {
        val cleaned = firstMessage.replace(Regex("\\s+"), " ").trim()
        return if (cleaned.length <= 36) cleaned.ifEmpty { "New Chat" } else cleaned.take(35).trimEnd() + "…"
    }

    /** Formats a full chat thread into portable Markdown for sharing or archiving. */
    fun exportAsMarkdown(thread: ChatThread): String = buildString {
        append("# ${thread.title}\n\n")
        append("_Exported from Offline Ai • web4cause.com_\n\n---\n\n")
        for (m in thread.messages) {
            val role = if (m.isUser) "**You:**" else "**Offline Ai:**"
            val pinTag = if (m.pinned) " ⭐" else ""
            append("$role$pinTag\n\n")
            append(m.text.trim())
            append("\n\n---\n\n")
        }
    }.trim()

    private fun saveAll(filesDir: File, list: List<ChatThread>) {
        runCatching {
            val file = File(filesDir, STORE_FILE)
            val temp = File(filesDir, "$STORE_FILE.tmp")
            val arr = JSONArray()
            for (t in list) {
                val msgsArr = JSONArray()
                for (m in t.messages.takeLast(MAX_MESSAGES_PER_THREAD)) {
                    val mo = JSONObject()
                        .put("id", m.id)
                        .put("text", m.text)
                        .put("isUser", m.isUser)
                        .put("pinned", m.pinned)
                    if (m.statsLine.isNotEmpty()) mo.put("statsLine", m.statsLine)
                    if (m.toolName.isNotEmpty()) mo.put("toolName", m.toolName)
                    if (m.toolDetail.isNotEmpty()) mo.put("toolDetail", m.toolDetail)
                    if (!m.imagePath.isNullOrBlank()) {
                        mo.put("imagePath", m.imagePath)
                    }
                    msgsArr.put(mo)
                }
                arr.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("title", t.title)
                        .put("updatedAt", t.updatedAt)
                        .put("messages", msgsArr)
                )
            }
            temp.writeText(arr.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                if (file.exists()) file.delete()
                temp.renameTo(file)
            }
        }
    }
}
