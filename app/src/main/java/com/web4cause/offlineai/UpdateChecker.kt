package com.web4cause.offlineai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val latestTag: String,
    val releaseUrl: String,
    val isNewer: Boolean,
    val notes: String
)

/**
 * Lightweight manual in-app update checker hitting the public GitHub Releases API.
 * Zero background polling and zero external dependencies.
 */
object UpdateChecker {
    private const val RELEASES_API =
        "https://api.github.com/repos/7020227649/offline-ai-android-app/releases/latest"
    private const val ACTIONS_URL =
        "https://github.com/7020227649/offline-ai-android-app/actions"

    fun check(currentVersion: String): Result<UpdateInfo> = runCatching {
        val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "OfflineAi/$currentVersion (web4cause.com)")
        }
        try {
            conn.connect()
            if (conn.responseCode == 404) {
                return@runCatching UpdateInfo(
                    latestTag = "v$currentVersion",
                    releaseUrl = ACTIONS_URL,
                    isNewer = false,
                    notes = "No formal GitHub Release published yet. Check GitHub Actions for latest builds."
                )
            }
            if (conn.responseCode !in 200..299) {
                error("GitHub returned HTTP ${conn.responseCode}")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            val htmlUrl = json.optString("html_url", ACTIONS_URL).ifBlank { ACTIONS_URL }
            val notes = json.optString("body", "").trim().take(300)
            UpdateInfo(
                latestTag = tag.ifEmpty { "v$currentVersion" },
                releaseUrl = htmlUrl,
                isNewer = compareVersions(tag, currentVersion) > 0,
                notes = notes
            )
        } finally {
            conn.disconnect()
        }
    }

    internal fun compareVersions(remoteRaw: String, localRaw: String): Int {
        val r = parseVersionParts(remoteRaw)
        val l = parseVersionParts(localRaw)
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv.compareTo(lv)
        }
        return 0
    }

    private fun parseVersionParts(raw: String): List<Int> =
        raw.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '_')
            .takeWhile { it.all(Char::isDigit) && it.isNotEmpty() }
            .map { it.toInt() }
}
