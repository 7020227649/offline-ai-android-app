package com.web4cause.offlineai

import java.io.File
import java.util.Locale

data class ModelSpec(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val fileName: String,
    val downloadUrl: String?,
    val approxSizeBytes: Long
)

object ModelCatalog {
    const val MIN_MODEL_BYTES = 1_000_000L

    val builtInModels: List<ModelSpec> = listOf(
        ModelSpec(
            id = "smollm2-135m",
            displayName = "SmolLM2-135M-Instruct",
            subtitle = "Fastest • Best for older phones (1–2 GB RAM)",
            fileName = "SmolLM2-135M-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-Q4_K_M.gguf",
            approxSizeBytes = 105_454_432L
        ),
        ModelSpec(
            id = "qwen2.5-0.5b",
            displayName = "Qwen2.5-0.5B-Instruct",
            subtitle = "Smarter replies • Still fast (2–3 GB RAM)",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            approxSizeBytes = 491_400_032L
        ),
        ModelSpec(
            id = "qwen2.5-1.5b",
            displayName = "Qwen2.5-1.5B-Instruct",
            subtitle = "Best quality • Recommended for 4+ GB RAM",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            approxSizeBytes = 1_117_320_736L
        )
    )

    fun allAvailable(filesDir: File): List<ModelSpec> {
        val knownFiles = builtInModels.map { it.fileName }.toSet()
        val imported = filesDir.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.name !in knownFiles && it.length() >= MIN_MODEL_BYTES }
            .sortedBy { it.name.lowercase(Locale.US) }
            .map { file ->
                ModelSpec(
                    id = "custom-${file.name}",
                    displayName = file.name.removeSuffix(".gguf"),
                    subtitle = "Imported GGUF model",
                    fileName = file.name,
                    downloadUrl = null,
                    approxSizeBytes = file.length()
                )
            }
        return builtInModels + imported
    }

    fun downloadedFiles(filesDir: File): List<File> {
        return filesDir.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.length() >= MIN_MODEL_BYTES }
            .sortedBy { it.name.lowercase(Locale.US) }
    }

    fun totalStorageBytes(filesDir: File): Long {
        return downloadedFiles(filesDir).sumOf { it.length() }
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
            bytes >= 1_000_000L -> String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0)
            bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
            else -> "$bytes B"
        }
    }
}
