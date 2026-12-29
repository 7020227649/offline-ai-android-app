package com.web4cause.offlineai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persists chat history (including optional local image attachment paths)
 * as JSON inside app-private filesDir. Zero external dependencies.
 */
object ChatStorage {
    private const val FILE_NAME = "chat_history.json"
    private const val MAX_SAVED_MESSAGES = 200

    fun load(filesDir: File): List<ChatMessage> = runCatching {
        val file = File(filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("text", "")
                val imagePath = obj.optString("imagePath", "").takeIf { it.isNotBlank() && File(it).exists() }
                if (text.isNotEmpty() || imagePath != null) {
                    add(
                        ChatMessage(
                            text = text,
                            isUser = obj.optBoolean("isUser", false),
                            imagePath = imagePath
                        )
                    )
                }
            }
        }
    }.getOrDefault(emptyList())

    fun save(filesDir: File, messages: List<ChatMessage>) {
        runCatching {
            val file = File(filesDir, FILE_NAME)
            val temp = File(filesDir, "$FILE_NAME.tmp")
            val trimmed = messages.takeLast(MAX_SAVED_MESSAGES)
            val arr = JSONArray()
            for (msg in trimmed) {
                val obj = JSONObject()
                    .put("text", msg.text)
                    .put("isUser", msg.isUser)
                if (!msg.imagePath.isNullOrBlank()) {
                    obj.put("imagePath", msg.imagePath)
                }
                arr.put(obj)
            }
            temp.writeText(arr.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                if (file.exists()) file.delete()
                temp.renameTo(file)
            }
        }
    }

    fun clear(filesDir: File) {
        runCatching {
            File(filesDir, FILE_NAME).delete()
            File(filesDir, "$FILE_NAME.tmp").delete()
            File(filesDir, "attachments").deleteRecursively()
        }
    }
}
