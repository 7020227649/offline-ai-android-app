package com.web4cause.offlineai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WebSearchResult(
    val title: String,
    val snippet: String,
    val url: String
)

/**
 * Zero-API-key web search client for grounding local LLM answers with live info.
 * Uses DuckDuckGo HTML Lite first, with Wikipedia Search API as fallback.
 */
object WebSearchClient {
    private const val MAX_RESULTS = 4
    private const val TIMEOUT_MS = 10_000

    private val RESULT_LINK_REGEX = Regex(
        """<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val RESULT_SNIPPET_REGEX = Regex(
        """class="result__snippet"[^>]*>(.*?)</(?:a|div)>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val HTML_TAG_REGEX = Regex("<[^>]+>")

    fun search(query: String): List<WebSearchResult> {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return emptyList()

        val ddg = runCatching { searchDuckDuckGo(cleaned) }.getOrDefault(emptyList())
        if (ddg.isNotEmpty()) return ddg

        return runCatching { searchWikipedia(cleaned) }.getOrDefault(emptyList())
    }

    private fun searchDuckDuckGo(query: String): List<WebSearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val html = fetchText("https://html.duckduckgo.com/html/?q=$encoded")
        if (html.isBlank()) return emptyList()

        val links = RESULT_LINK_REGEX.findAll(html).toList()
        val snippets = RESULT_SNIPPET_REGEX.findAll(html).toList()
        val count = minOf(links.size, MAX_RESULTS)

        return buildList(count) {
            for (i in 0 until count) {
                val rawHref = links[i].groupValues[1]
                val url = cleanDdgUrl(rawHref)
                val title = stripHtml(links[i].groupValues[2])
                val snippet = snippets.getOrNull(i)?.let { stripHtml(it.groupValues[1]) }.orEmpty()
                if (title.isNotBlank() && (snippet.isNotBlank() || url.isNotBlank())) {
                    add(
                        WebSearchResult(
                            title = title.take(100),
                            snippet = snippet.take(240),
                            url = url
                        )
                    )
                }
            }
        }
    }

    private fun searchWikipedia(query: String): List<WebSearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val jsonText = fetchText(
            "https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&utf8=1&srlimit=$MAX_RESULTS&srsearch=$encoded"
        )
        if (jsonText.isBlank()) return emptyList()

        val arr = JSONObject(jsonText).optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title", "").trim()
                val snippet = stripHtml(item.optString("snippet", ""))
                if (title.isNotBlank()) {
                    val slug = URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
                    add(
                        WebSearchResult(
                            title = title,
                            snippet = snippet.take(240),
                            url = "https://en.wikipedia.org/wiki/$slug"
                        )
                    )
                }
            }
        }
    }

    private fun fetchText(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "OfflineAi/1.2 (web4cause.com)")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        }
        return try {
            conn.connect()
            if (conn.responseCode !in 200..299) "" else conn.inputStream.bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun cleanDdgUrl(rawHref: String): String {
        val unescaped = rawHref.replace("&amp;", "&")
        val uddgIdx = unescaped.indexOf("uddg=")
        if (uddgIdx >= 0) {
            val encoded = unescaped.substring(uddgIdx + 5).substringBefore('&')
            return runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(unescaped)
        }
        return if (unescaped.startsWith("//")) "https:$unescaped" else unescaped
    }

    private val NUMERIC_ENTITY_REGEX = Regex("""&#(x?[0-9a-fA-F]+);""")

    private fun stripHtml(input: String): String {
        val decoded = input
            .replace(HTML_TAG_REGEX, " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        return NUMERIC_ENTITY_REGEX.replace(decoded) { match ->
            val raw = match.groupValues[1]
            val code = if (raw.startsWith("x", ignoreCase = true)) {
                raw.substring(1).toIntOrNull(16)
            } else {
                raw.toIntOrNull(10)
            }
            if (code != null && code in 32..0x10FFFF) {
                String(Character.toChars(code))
            } else {
                " "
            }
        }
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun formatContext(results: List<WebSearchResult>): String {
        if (results.isEmpty()) return ""
        return buildString {
            append("Web search results (use these facts to answer concisely):\n")
            results.forEachIndexed { index, r ->
                append("${index + 1}. ${r.title}: ${r.snippet}\n")
            }
        }.trim()
    }

    fun formatSourcesFooter(results: List<WebSearchResult>): String {
        if (results.isEmpty()) return ""
        return buildString {
            append("\n\nSources:")
            results.take(3).forEach { r ->
                if (r.url.isNotBlank()) {
                    append("\n• ${r.title}: ${r.url}")
                }
            }
        }
    }
}
