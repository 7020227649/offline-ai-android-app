package com.web4cause.offlineai

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GgufMetadata(
    val version: Int = 0,
    val architecture: String = "",
    val modelName: String = "",
    val sizeLabel: String = "",
    val contextLength: Int = 0,
    val chatTemplate: String = "",
    val supportsThinkTag: Boolean = false,
    val supportsToolsTemplate: Boolean = false
) {
    fun formatSummary(): String {
        val parts = mutableListOf<String>()
        if (architecture.isNotBlank()) parts.add(architecture)
        if (sizeLabel.isNotBlank()) parts.add(sizeLabel)
        if (contextLength > 0) {
            val ctxLabel = if (contextLength >= 1024) "${contextLength / 1024}K ctx" else "$contextLength ctx"
            parts.add(ctxLabel)
        }
        return parts.joinToString(" • ")
    }
}

/**
 * Zero-dependency binary GGUF v2/v3 metadata header reader.
 * Reads only the leading metadata KV entries (stopping early once key fields
 * are found or after a safe byte cap), so inspecting a 2.5 GB model takes < 5 ms.
 */
object GgufMetadataReader {
    private const val MAX_SCAN_BYTES = 1_500_000L
    private const val MAX_STRING_BYTES = 65_536

    // GGUF value type IDs (per ggml/gguf spec)
    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    fun read(file: File): GgufMetadata? {
        if (!file.exists() || !file.canRead() || file.length() < 24L) return null
        return runCatching {
            FileInputStream(file).use { fis ->
                read(BufferedInputStream(fis, 16 * 1024))
            }
        }.getOrNull()
    }

    internal fun read(stream: InputStream): GgufMetadata? = runCatching {
        val counted = CountingInputStream(stream)
        val magic = readBytesExact(counted, 4)
        if (String(magic, Charsets.US_ASCII) != "GGUF") return null

        val version = readU32LE(counted).toInt()
        if (version !in 2..3) return null

        /* tensorCount = */ readU64LE(counted)
        val kvCount = readU64LE(counted).coerceAtMost(512L).toInt()

        var arch = ""
        var name = ""
        var sizeLabel = ""
        var ctxLen = 0
        var chatTemplate = ""

        for (i in 0 until kvCount) {
            if (counted.bytesRead > MAX_SCAN_BYTES) break
            val key = readStringLE(counted, maxLen = 512) ?: break
            val type = readU32LE(counted).toInt()

            when {
                key == "general.architecture" && type == TYPE_STRING -> {
                    arch = readStringLE(counted).orEmpty().trim()
                }
                key == "general.name" && type == TYPE_STRING -> {
                    name = readStringLE(counted).orEmpty().trim()
                }
                key == "general.size_label" && type == TYPE_STRING -> {
                    sizeLabel = readStringLE(counted).orEmpty().trim()
                }
                key == "tokenizer.chat_template" && type == TYPE_STRING -> {
                    chatTemplate = readStringLE(counted, maxLen = MAX_STRING_BYTES).orEmpty()
                }
                (key.endsWith(".context_length")) && (type == TYPE_UINT32 || type == TYPE_INT32) -> {
                    val v = readU32LE(counted).toInt()
                    if (v > 0) ctxLen = v
                }
                (key.endsWith(".context_length")) && (type == TYPE_UINT64 || type == TYPE_INT64) -> {
                    val v = readU64LE(counted)
                    if (v in 1L..Int.MAX_VALUE.toLong()) ctxLen = v.toInt()
                }
                else -> {
                    if (!skipValue(counted, type)) break
                }
            }

            // Stop early as soon as we have all desired fields (before huge vocab arrays!)
            if (arch.isNotEmpty() && name.isNotEmpty() && ctxLen > 0 && chatTemplate.isNotEmpty()) {
                break
            }
        }

        val lowerTmpl = chatTemplate.lowercase()
        val supportsThink = lowerTmpl.contains("<think>") || lowerTmpl.contains("reasoning")
        val supportsTools = lowerTmpl.contains("tool_call") || lowerTmpl.contains("<tool") || lowerTmpl.contains("tools")

        GgufMetadata(
            version = version,
            architecture = arch,
            modelName = name,
            sizeLabel = sizeLabel,
            contextLength = ctxLen,
            chatTemplate = chatTemplate,
            supportsThinkTag = supportsThink,
            supportsToolsTemplate = supportsTools
        )
    }.getOrNull()

    private fun skipValue(input: CountingInputStream, type: Int): Boolean {
        return when (type) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> skipBytes(input, 1L)
            TYPE_UINT16, TYPE_INT16 -> skipBytes(input, 2L)
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> skipBytes(input, 4L)
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> skipBytes(input, 8L)
            TYPE_STRING -> {
                val len = readU64LE(input)
                if (len < 0 || len > MAX_SCAN_BYTES) false else skipBytes(input, len)
            }
            TYPE_ARRAY -> {
                val elemType = readU32LE(input).toInt()
                val count = readU64LE(input)
                if (count < 0 || count > 2_000_000L) return false
                val fixedSize = fixedTypeSize(elemType)
                if (fixedSize > 0L) {
                    val total = fixedSize * count
                    if (total > MAX_SCAN_BYTES) return false
                    skipBytes(input, total)
                } else {
                    // For string/nested arrays, stop safely if huge (e.g. tokenizer vocab)
                    if (count > 2048L) return false
                    for (j in 0 until count.toInt()) {
                        if (input.bytesRead > MAX_SCAN_BYTES) return false
                        if (!skipValue(input, elemType)) return false
                    }
                    true
                }
            }
            else -> false
        }
    }

    private fun fixedTypeSize(type: Int): Long = when (type) {
        TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1L
        TYPE_UINT16, TYPE_INT16 -> 2L
        TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4L
        TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8L
        else -> -1L
    }

    private fun readStringLE(input: CountingInputStream, maxLen: Int = MAX_STRING_BYTES): String? {
        val len = readU64LE(input)
        if (len < 0L || len > maxLen.toLong()) return null
        val bytes = readBytesExact(input, len.toInt())
        return String(bytes, Charsets.UTF_8)
    }

    private fun readU32LE(input: CountingInputStream): Long {
        val b = readBytesExact(input, 4)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL
    }

    private fun readU64LE(input: CountingInputStream): Long {
        val b = readBytesExact(input, 8)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).long
    }

    private fun readBytesExact(input: CountingInputStream, len: Int): ByteArray {
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val r = input.read(buf, off, len - off)
            if (r <= 0) throw EOFException("Unexpected EOF in GGUF header")
            off += r
        }
        return buf
    }

    private fun skipBytes(input: CountingInputStream, len: Long): Boolean {
        var rem = len
        val scratch = ByteArray(4096)
        while (rem > 0L) {
            val toRead = minOf(rem, scratch.size.toLong()).toInt()
            val r = input.read(scratch, 0, toRead)
            if (r <= 0) return false
            rem -= r
        }
        return true
    }

    private class CountingInputStream(private val delegate: InputStream) : InputStream() {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }

        override fun close() {
            // Closed by caller
        }
    }
}
