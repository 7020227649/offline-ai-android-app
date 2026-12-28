package com.web4cause.offlineai

import java.io.File

/**
 * Thread-safe offline inference wrapper for tiny GGUF models
 * (e.g. SmolLM2-135M-Instruct-Q4_K_M.gguf).
 */
class LocalModelEngine {

    private var nativeAvailable = false
    private var loadedModelName: String? = null
    private val lock = Any()

    init {
        nativeAvailable = try {
            System.loadLibrary("offlineai_llama")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun isModelLoaded(): Boolean = synchronized(lock) { loadedModelName != null }

    fun currentModelName(): String? = synchronized(lock) { loadedModelName }

    fun isNativeReady(): Boolean = nativeAvailable

    fun loadModel(modelFile: File): Result<String> = synchronized(lock) {
        if (!modelFile.exists() || !modelFile.canRead() || modelFile.length() < 1_000_000L) {
            return Result.failure(
                IllegalArgumentException("Model file is missing or incomplete: ${modelFile.name}")
            )
        }
        if (!nativeAvailable) {
            return Result.failure(
                IllegalStateException("Native inference library (libofflineai_llama.so) is not bundled.")
            )
        }

        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val ok = nativeLoadModel(modelFile.absolutePath, nThreads = threads, nCtx = 2048)
        if (ok) {
            loadedModelName = modelFile.name
            Result.success(modelFile.name)
        } else {
            loadedModelName = null
            Result.failure(IllegalStateException("Failed to load GGUF model in llama.cpp"))
        }
    }

    fun generate(prompt: String): String = synchronized(lock) {
        if (loadedModelName == null) {
            return "Please tap Get SmolLM2 or Load GGUF first."
        }
        if (!nativeAvailable) {
            return "Native inference library (libofflineai_llama.so) is not available."
        }
        val bytes = nativeGenerateBytes(prompt, maxTokens = 256)
            ?: return "Generation returned empty result."
        return String(bytes, Charsets.UTF_8)
    }

    fun release() = synchronized(lock) {
        if (nativeAvailable) {
            nativeRelease()
        }
        loadedModelName = null
    }

    private external fun nativeLoadModel(path: String, nThreads: Int, nCtx: Int): Boolean
    private external fun nativeGenerateBytes(prompt: String, maxTokens: Int): ByteArray?
    private external fun nativeRelease()
}
