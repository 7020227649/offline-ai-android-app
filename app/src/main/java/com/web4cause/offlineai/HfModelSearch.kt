package com.web4cause.offlineai

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class HfRepoSummary(
    val id: String,
    val downloads: Long,
    val likes: Int
)

data class HfGgufFile(
    val repoId: String,
    val filePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val isRecommended: Boolean,
    val hasVisionProjector: Boolean = false
)

/**
 * Live Hugging Face Hub GGUF model search & file browser.
 * Lets users discover and download any newly released GGUF model
 * without ever updating the app. Zero API keys required.
 */
object HfModelSearch {
    private const val TIMEOUT_MS = 12_000

    fun searchRepos(query: String, limit: Int = 15): Result<List<HfRepoSummary>> = runCatching {
        val cleaned = query.trim()
        require(cleaned.isNotEmpty()) { "Enter a model name to search" }
        val encoded = URLEncoder.encode(cleaned, "UTF-8")
        val url = "https://huggingface.co/api/models?search=$encoded&filter=gguf&sort=downloads&direction=-1&limit=$limit"
        val body = httpGet(url)
        val arr = JSONArray(body)
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("private", false)) continue
                val id = obj.optString("id", "").trim()
                if (id.isNotEmpty()) {
                    add(
                        HfRepoSummary(
                            id = id,
                            downloads = obj.optLong("downloads", 0L),
                            likes = obj.optInt("likes", 0)
                        )
                    )
                }
            }
        }
    }

    fun listGgufFiles(repoId: String): Result<List<HfGgufFile>> = runCatching {
        val cleanRepoId = repoId.trim().trim('/')
        require(cleanRepoId.contains('/') && !cleanRepoId.contains("..")) { "Invalid repository ID" }
        val encodedRepo = cleanRepoId.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val url = "https://huggingface.co/api/models/$encodedRepo/tree/main"
        val body = httpGet(url)
        val arr = JSONArray(body)
        // Detect if this Hugging Face repo includes a vision projector (mmproj*.gguf)
        var repoHasMmproj = false
        for (i in 0 until arr.length()) {
            val path = arr.optJSONObject(i)?.optString("path", "")?.lowercase(java.util.Locale.US).orEmpty()
            if (path.endsWith(".gguf") && path.contains("mmproj")) {
                repoHasMmproj = true
                break
            }
        }
        val files = mutableListOf<HfGgufFile>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("type") != "file") continue
            val path = obj.optString("path", "").trim()
            if (!path.endsWith(".gguf", ignoreCase = true) || path.contains("..")) continue
            // Skip auxiliary vision projector / sideload files that cannot run standalone
            val lower = path.lowercase(java.util.Locale.US)
            if (lower.contains("mmproj") || lower.contains("sideload")) continue

            val lfsSize = obj.optJSONObject("lfs")?.optLong("size", 0L) ?: 0L
            val size = lfsSize.takeIf { it > 0L } ?: obj.optLong("size", 0L)
            val fileName = path.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (fileName.isBlank()) continue
            val encodedPath = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val dlUrl = "https://huggingface.co/$encodedRepo/resolve/main/$encodedPath"
            val recommended = lower.contains("q4_k_m") || lower.contains("q4_k_s") || lower.contains("q4_0")

            files.add(
                HfGgufFile(
                    repoId = cleanRepoId,
                    filePath = path,
                    fileName = fileName,
                    sizeBytes = size,
                    downloadUrl = dlUrl,
                    isRecommended = recommended,
                    hasVisionProjector = repoHasMmproj
                )
            )
        }
        // Sort recommended Q4 quants first, then smallest -> largest
        files.sortedWith(compareByDescending<HfGgufFile> { it.isRecommended }.thenBy { it.sizeBytes })
    }

    private fun httpGet(urlString: String, maxBytes: Int = 4 * 1024 * 1024): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "OfflineAi/2.6 (web4cause.com)")
        }
        return try {
            conn.connect()
            if (conn.responseCode !in 200..299) {
                error("Hugging Face returned HTTP ${conn.responseCode}")
            }
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (out.size() < maxBytes) {
                    val r = input.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
                    if (r <= 0) break
                    out.write(buf, 0, r)
                }
                out.toString("UTF-8")
            }
        } finally {
            conn.disconnect()
        }
    }

    fun formatDownloads(count: Long): String = when {
        count >= 1_000_000L -> String.format(java.util.Locale.US, "%.1fM dl", count / 1_000_000.0)
        count >= 1_000L -> String.format(java.util.Locale.US, "%.1fK dl", count / 1_000.0)
        else -> "$count dl"
    }
}
