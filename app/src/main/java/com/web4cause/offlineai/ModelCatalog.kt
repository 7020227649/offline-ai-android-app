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

    /**
     * Verified Hugging Face GGUF models (all Q4_K_M and <= 2.5 GB).
     * Ordered from smallest/fastest to largest/smartest.
     */
    val builtInModels: List<ModelSpec> = listOf(
        ModelSpec(
            id = "smollm2-135m",
            displayName = "SmolLM2-135M-Instruct",
            subtitle = "Fastest • Oldest phones (1–2 GB RAM)",
            fileName = "SmolLM2-135M-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-Q4_K_M.gguf",
            approxSizeBytes = 105_454_432L
        ),
        ModelSpec(
            id = "gemma-3-270m",
            displayName = "Gemma-3-270M-Instruct",
            subtitle = "Google ultra-tiny Gemma 3 (1–2 GB RAM)",
            fileName = "google_gemma-3-270m-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/google_gemma-3-270m-it-GGUF/resolve/main/google_gemma-3-270m-it-Q4_K_M.gguf",
            approxSizeBytes = 253_115_168L
        ),
        ModelSpec(
            id = "smollm2-360m",
            displayName = "SmolLM2-360M-Instruct",
            subtitle = "Tiny & smarter step up (2 GB RAM)",
            fileName = "SmolLM2-360M-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF/resolve/main/SmolLM2-360M-Instruct-Q4_K_M.gguf",
            approxSizeBytes = 270_590_880L
        ),
        ModelSpec(
            id = "qwen2.5-0.5b",
            displayName = "Qwen2.5-0.5B-Instruct",
            subtitle = "Best tiny all-rounder (2–3 GB RAM)",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            approxSizeBytes = 491_400_032L
        ),
        ModelSpec(
            id = "qwen2.5-coder-0.5b",
            displayName = "Qwen2.5-Coder-0.5B",
            subtitle = "Tiny coding helper (2–3 GB RAM)",
            fileName = "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-0.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-0.5b-instruct-q4_k_m.gguf",
            approxSizeBytes = 491_400_064L
        ),
        ModelSpec(
            id = "tinyllama-1.1b",
            displayName = "TinyLlama-1.1B-Chat",
            subtitle = "Classic light chat model (3 GB RAM)",
            fileName = "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF/resolve/main/tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            approxSizeBytes = 668_788_096L
        ),
        ModelSpec(
            id = "gemma-3-1b",
            displayName = "Gemma-3-1B-Instruct",
            subtitle = "Google fast Gemma 3 1B (3+ GB RAM)",
            fileName = "google_gemma-3-1b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/google_gemma-3-1b-it-GGUF/resolve/main/google_gemma-3-1b-it-Q4_K_M.gguf",
            approxSizeBytes = 806_058_496L
        ),
        ModelSpec(
            id = "llama-3.2-1b",
            displayName = "Llama-3.2-1B-Instruct",
            subtitle = "Meta's sharp 1B assistant (3+ GB RAM)",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            approxSizeBytes = 807_694_464L
        ),
        ModelSpec(
            id = "smollm2-1.7b",
            displayName = "SmolLM2-1.7B-Instruct",
            subtitle = "Strongest SmolLM2 chat (4+ GB RAM)",
            fileName = "SmolLM2-1.7B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-1.7B-Instruct-GGUF/resolve/main/SmolLM2-1.7B-Instruct-Q4_K_M.gguf",
            approxSizeBytes = 1_055_609_824L
        ),
        ModelSpec(
            id = "qwen2.5-1.5b",
            displayName = "Qwen2.5-1.5B-Instruct",
            subtitle = "Best overall under 1.5 GB (4+ GB RAM)",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            approxSizeBytes = 1_117_320_736L
        ),
        ModelSpec(
            id = "qwen2.5-coder-1.5b",
            displayName = "Qwen2.5-Coder-1.5B",
            subtitle = "Best coding under 1.5 GB (4+ GB RAM)",
            fileName = "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            approxSizeBytes = 1_117_320_768L
        ),
        ModelSpec(
            id = "deepseek-r1-1.5b",
            displayName = "DeepSeek-R1-Distill-Qwen-1.5B",
            subtitle = "Reasoning & step-by-step (4+ GB RAM)",
            fileName = "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            approxSizeBytes = 1_117_320_800L
        ),
        ModelSpec(
            id = "granite-3.1-2b",
            displayName = "Granite-3.1-2B-Instruct",
            subtitle = "IBM RAG & summaries (6+ GB RAM)",
            fileName = "granite-3.1-2b-instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/granite-3.1-2b-instruct-GGUF/resolve/main/granite-3.1-2b-instruct-Q4_K_M.gguf",
            approxSizeBytes = 1_545_295_424L
        ),
        ModelSpec(
            id = "gemma-2-2b",
            displayName = "Gemma-2-2B-Instruct",
            subtitle = "Google's sharp 2B assistant (6+ GB RAM)",
            fileName = "gemma-2-2b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf",
            approxSizeBytes = 1_708_582_752L
        ),
        ModelSpec(
            id = "llama-3.2-3b",
            displayName = "Llama-3.2-3B-Instruct",
            subtitle = "Meta's compact 3B flagship (6+ GB RAM)",
            fileName = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            approxSizeBytes = 2_019_377_696L
        ),
        ModelSpec(
            id = "qwen2.5-3b",
            displayName = "Qwen2.5-3B-Instruct",
            subtitle = "Best overall under 2.5 GB (6+ GB RAM)",
            fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            approxSizeBytes = 2_104_932_768L
        ),
        ModelSpec(
            id = "qwen2.5-coder-3b",
            displayName = "Qwen2.5-Coder-3B",
            subtitle = "Best coding under 2.5 GB (6+ GB RAM)",
            fileName = "qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            approxSizeBytes = 2_104_932_800L
        ),
        ModelSpec(
            id = "phi-3.5-mini",
            displayName = "Phi-3.5-mini-Instruct",
            subtitle = "Microsoft 3.8B reasoning (8+ GB RAM)",
            fileName = "Phi-3.5-mini-instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Phi-3.5-mini-instruct-GGUF/resolve/main/Phi-3.5-mini-instruct-Q4_K_M.gguf",
            approxSizeBytes = 2_393_232_672L
        ),
        ModelSpec(
            id = "gemma-3-4b",
            displayName = "Gemma-3-4B-Instruct",
            subtitle = "Google flagship Gemma 3 4B (8+ GB RAM)",
            fileName = "google_gemma-3-4b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/google_gemma-3-4b-it-GGUF/resolve/main/google_gemma-3-4b-it-Q4_K_M.gguf",
            approxSizeBytes = 2_489_758_112L
        )
    )

    fun recommendedModelIdForRamGb(totalRamGb: Double): String = when {
        totalRamGb >= 7.0 -> "gemma-3-4b"
        totalRamGb >= 5.5 -> "qwen2.5-3b"
        totalRamGb >= 3.5 -> "qwen2.5-1.5b"
        totalRamGb >= 2.5 -> "gemma-3-1b"
        else -> "smollm2-135m"
    }

    fun allAvailable(filesDir: File): List<ModelSpec> {
        val knownFiles = builtInModels.map { it.fileName }.toSet()
        val imported = filesDir.listFiles()
            .orEmpty()
            .filter {
                it.isFile &&
                    it.name.endsWith(".gguf", ignoreCase = true) &&
                    it.name !in knownFiles &&
                    it.length() >= MIN_MODEL_BYTES
            }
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
            .filter {
                it.isFile &&
                    it.name.endsWith(".gguf", ignoreCase = true) &&
                    it.length() >= MIN_MODEL_BYTES
            }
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
