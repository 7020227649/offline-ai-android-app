package com.web4cause.offlineai

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.Inflater
import kotlin.math.ln

data class RagDocMeta(
    val id: String,
    val name: String,
    val chunkCount: Int,
    val charCount: Int
)

private data class RagChunk(
    val docName: String,
    val text: String,
    val tokens: List<String>
)

/**
 * Lightweight 100% offline BM25-style RAG engine for chatting with local documents
 * (.txt, .md, .csv, .json, .log, and basic uncompressed text PDFs).
 */
object LocalRagEngine {
    private const val STORE_FILE = "rag_index.json"
    private const val CHUNK_SIZE = 380
    private const val CHUNK_OVERLAP = 60
    private const val MAX_DOC_CHARS = 120_000

    private val STOP_WORDS = setOf(
        "the", "and", "for", "are", "but", "not", "you", "all", "can", "had",
        "her", "was", "one", "our", "out", "day", "get", "has", "him", "his",
        "how", "man", "new", "now", "old", "see", "two", "way", "who", "did",
        "its", "let", "put", "say", "she", "too", "use", "with", "that", "this",
        "from", "have", "what", "when", "where", "which", "about", "into", "your",
        "hi", "hey", "hello", "ok", "okay", "yes", "no", "bye", "thanks", "thank"
    )

    private val SYNONYMS: Map<String, List<String>> = mapOf(
        "ngo" to listOf("nonprofit", "charity", "trust", "foundation"),
        "nonprofit" to listOf("ngo", "charity", "trust"),
        "salary" to listOf("compensation", "pay", "stipend", "wage", "ctc"),
        "compensation" to listOf("salary", "pay", "stipend"),
        "job" to listOf("vacancy", "role", "hiring", "career", "opening"),
        "vacancy" to listOf("job", "opening", "role"),
        "cost" to listOf("price", "pricing", "fee", "charge"),
        "price" to listOf("cost", "pricing", "fee"),
        "resume" to listOf("cv", "biodata"),
        "cv" to listOf("resume"),
        "remote" to listOf("wfh", "virtual", "home"),
        "80g" to listOf("tax", "exemption", "receipt"),
        "grant" to listOf("funding", "proposal", "csr")
    )

    private val TOKEN_REGEX = Regex("[a-z0-9]+")
    private val PDF_TEXT_PAREN_REGEX = Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)\s*(?:Tj|'|")""")
    private val PDF_TEXT_ARRAY_REGEX = Regex("""\[(.*?)\]\s*TJ""", RegexOption.DOT_MATCHES_ALL)
    private val PDF_INNER_PAREN_REGEX = Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)""")
    private val PDF_STREAM_REGEX = Regex("""stream\r?\n(.*?)\r?\nendstream""", RegexOption.DOT_MATCHES_ALL)
    private const val MAX_PDF_STREAM_BYTES = 2 * 1024 * 1024

    fun addDocument(filesDir: File, name: String, bytes: ByteArray): Result<RagDocMeta> = runCatching {
        val rawText = when {
            name.endsWith(".docx", ignoreCase = true) -> OfficeFileUtils.readDocxText(bytes)
            name.endsWith(".xlsx", ignoreCase = true) -> OfficeFileUtils.readXlsxAsCsv(bytes)
            name.endsWith(".pdf", ignoreCase = true) -> extractBasicPdfText(bytes)
            else -> String(bytes, Charsets.UTF_8)
        }.replace(Regex("\\s+"), " ").trim().take(MAX_DOC_CHARS)

        if (rawText.length < 10) {
            error(
                if (name.endsWith(".pdf", ignoreCase = true)) {
                    "Could not extract plain text from this PDF (it may be scanned or compressed). Try .txt/.md or attach a screenshot for OCR."
                } else {
                    "Document appears empty."
                }
            )
        }

        val chunks = chunkText(rawText)
        val existing = loadRawArray(filesDir)
        val docId = "${System.currentTimeMillis()}"
        val chunkArr = JSONArray()
        for (c in chunks) chunkArr.put(c)

        existing.put(
            JSONObject()
                .put("id", docId)
                .put("name", name)
                .put("charCount", rawText.length)
                .put("chunks", chunkArr)
        )
        saveRawArray(filesDir, existing)

        RagDocMeta(
            id = docId,
            name = name,
            chunkCount = chunks.size,
            charCount = rawText.length
        )
    }

    fun listDocuments(filesDir: File): List<RagDocMeta> {
        val arr = loadRawArray(filesDir)
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(
                    RagDocMeta(
                        id = obj.optString("id"),
                        name = obj.optString("name", "document"),
                        chunkCount = obj.optJSONArray("chunks")?.length() ?: 0,
                        charCount = obj.optInt("charCount", 0)
                    )
                )
            }
        }
    }

    fun removeDocument(filesDir: File, docId: String) {
        val arr = loadRawArray(filesDir)
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") != docId) next.put(obj)
        }
        saveRawArray(filesDir, next)
    }

    fun clearAll(filesDir: File) {
        runCatching { File(filesDir, STORE_FILE).delete() }
    }

    /**
     * Retrieves top [topK] chunks matching [query] using BM25 scoring.
     */
    fun retrieveContext(filesDir: File, query: String, topK: Int = 3): String {
        val queryTokens = tokenize(query)
        if (queryTokens.isEmpty()) return ""

        val allChunks = loadAllChunks(filesDir)
        if (allChunks.isEmpty()) return ""

        val nDocs = allChunks.size.toDouble()
        val avgLen = allChunks.map { it.tokens.size }.average().coerceAtLeast(1.0)

        // Build weighted query map: exact stemmed tokens (1.0) + synonyms (0.55)
        val weightedQuery = HashMap<String, Double>()
        for (qt in queryTokens) {
            weightedQuery[qt] = 1.0
            SYNONYMS[qt]?.forEach { syn ->
                val stemmed = stem(syn)
                weightedQuery.putIfAbsent(stemmed, 0.55)
            }
        }

        // Document frequency per query term (use Sets for fast membership checks)
        val chunkTokenSets = allChunks.map { it.tokens.toSet() }
        val dfMap = HashMap<String, Int>()
        for (qt in weightedQuery.keys) {
            dfMap[qt] = chunkTokenSets.count { qt in it }
        }

        val k1 = 1.5
        val b = 0.75
        val scored = allChunks.mapNotNull { chunk ->
            val len = chunk.tokens.size.toDouble()
            val tfMap = HashMap<String, Int>()
            for (t in chunk.tokens) tfMap[t] = (tfMap[t] ?: 0) + 1

            var score = 0.0
            for ((qt, weight) in weightedQuery) {
                val tf = tfMap[qt]?.toDouble() ?: continue
                val df = dfMap[qt]?.toDouble() ?: 0.0
                val idf = ln(1.0 + (nDocs - df + 0.5) / (df + 0.5))
                val denom = tf + k1 * (1.0 - b + b * (len / avgLen))
                score += weight * idf * ((tf * (k1 + 1.0)) / denom)
            }
            if (score > 0.0) chunk to score else null
        }.sortedByDescending { it.second }.take(topK)

        if (scored.isEmpty()) return ""

        return buildString {
            append("Relevant excerpts from your local documents:\n")
            scored.forEachIndexed { idx, (chunk, _) ->
                append("${idx + 1}. [${chunk.docName}] ${chunk.text}\n")
            }
        }.trim()
    }

    internal fun chunkText(text: String): List<String> {
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val end = (start + CHUNK_SIZE).coerceAtMost(text.length)
            chunks.add(text.substring(start, end).trim())
            if (end >= text.length) break
            start += (CHUNK_SIZE - CHUNK_OVERLAP).coerceAtLeast(1)
        }
        return chunks.filter { it.isNotEmpty() }
    }

    internal fun stem(word: String): String = when {
        word.length > 5 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 5 && word.endsWith("ing") -> word.dropLast(3)
        word.length > 4 && word.endsWith("ed") -> word.dropLast(2)
        word.length > 4 && (word.endsWith("sses") || word.endsWith("shes") || word.endsWith("ches") || word.endsWith("xes") || word.endsWith("zes")) -> word.dropLast(2)
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    internal fun tokenize(text: String): List<String> {
        return TOKEN_REGEX.findAll(text.lowercase(Locale.US))
            .map { it.value }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .map { stem(it) }
            .toList()
    }

    /**
     * Extracts plain text from both uncompressed PDFs and FlateDecode-compressed
     * PDF streams using pure-Kotlin java.util.zip.Inflater (zero extra dependencies).
     */
    internal fun extractBasicPdfText(bytes: ByteArray): String {
        val rawLatin = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()

        // 1. Direct uncompressed text operators
        appendPdfTextOperators(rawLatin, out)

        // 2. Compressed FlateDecode streams
        var streamStart = 0
        while (out.length < MAX_DOC_CHARS) {
            val match = PDF_STREAM_REGEX.find(rawLatin, streamStart) ?: break
            streamStart = match.range.last + 1
            val headerStart = (match.range.first - 240).coerceAtLeast(0)
            val dictHeader = rawLatin.substring(headerStart, match.range.first)
            if (!dictHeader.contains("FlateDecode", ignoreCase = true)) continue

            val compressed = match.groupValues[1].toByteArray(Charsets.ISO_8859_1)
            val inflated = inflateFlateStream(compressed) ?: continue
            val decodedText = String(inflated, Charsets.ISO_8859_1)
            appendPdfTextOperators(decodedText, out)
        }

        return out.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun appendPdfTextOperators(content: String, out: StringBuilder) {
        if (out.length >= MAX_DOC_CHARS) return
        for (m in PDF_TEXT_PAREN_REGEX.findAll(content)) {
            if (out.length >= MAX_DOC_CHARS) break
            out.append(unescapePdfString(m.groupValues[1])).append(' ')
        }
        for (arrMatch in PDF_TEXT_ARRAY_REGEX.findAll(content)) {
            if (out.length >= MAX_DOC_CHARS) break
            for (pm in PDF_INNER_PAREN_REGEX.findAll(arrMatch.groupValues[1])) {
                out.append(unescapePdfString(pm.groupValues[1]))
            }
            out.append(' ')
        }
    }

    private fun unescapePdfString(raw: String): String =
        raw.replace("\\n", " ")
            .replace("\\r", " ")
            .replace("\\t", " ")
            .replace("\\(", "(")
            .replace("\\)", ")")
            .replace("\\\\", "\\")

    private fun inflateFlateStream(data: ByteArray): ByteArray? {
        fun tryInflate(nowrap: Boolean): ByteArray? = runCatching {
            val inflater = Inflater(nowrap)
            try {
                inflater.setInput(data)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (!inflater.finished() && out.size() < MAX_PDF_STREAM_BYTES) {
                    val count = inflater.inflate(buf)
                    if (count == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buf, 0, count)
                    }
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            } finally {
                inflater.end()
            }
        }.getOrNull()

        return tryInflate(nowrap = false) ?: tryInflate(nowrap = true)
    }

    private fun loadAllChunks(filesDir: File): List<RagChunk> {
        val arr = loadRawArray(filesDir)
        val out = mutableListOf<RagChunk>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val docName = obj.optString("name", "document")
            val chunks = obj.optJSONArray("chunks") ?: continue
            for (j in 0 until chunks.length()) {
                val text = chunks.optString(j, "").trim()
                if (text.isNotEmpty()) {
                    out.add(RagChunk(docName = docName, text = text, tokens = tokenize(text)))
                }
            }
        }
        return out
    }

    private fun loadRawArray(filesDir: File): JSONArray = runCatching {
        val file = File(filesDir, STORE_FILE)
        if (!file.exists()) JSONArray() else JSONArray(file.readText(Charsets.UTF_8))
    }.getOrDefault(JSONArray())

    private fun saveRawArray(filesDir: File, arr: JSONArray) {
        runCatching {
            val file = File(filesDir, STORE_FILE)
            val temp = File(filesDir, "$STORE_FILE.tmp")
            temp.writeText(arr.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                if (file.exists()) file.delete()
                temp.renameTo(file)
            }
        }
    }
}
