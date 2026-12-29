package com.web4cause.offlineai

import java.io.File

/**
 * Thread-safe offline inference wrapper for tiny GGUF models
 * with token streaming, cancellation, multi-turn memory, and tuning parameters.
 */
class LocalModelEngine {

    /** Callback invoked by native code as UTF-8 bytes are generated. */
    private class TokenBridge(private val onChunk: (String) -> Unit) {
        @Suppress("unused")
        fun onTokenBytes(bytes: ByteArray) {
            onChunk(String(bytes, Charsets.UTF_8))
        }
    }

    private var nativeAvailable = false
    private var loadedModelName: String? = null
    private val lock = Any()

    init {
        nativeAvailable = try {
            System.loadLibrary("offlineai_llama")
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isModelLoaded(): Boolean = synchronized(lock) { loadedModelName != null }

    fun currentModelName(): String? = synchronized(lock) { loadedModelName }

    fun isNativeReady(): Boolean = nativeAvailable

    fun loadModel(modelFile: File, maxCtx: Int = 1536, threadOverride: Int = 0): Result<String> = synchronized(lock) {
        if (!modelFile.exists() || !modelFile.canRead() || modelFile.length() < ModelCatalog.MIN_MODEL_BYTES) {
            return Result.failure(
                IllegalArgumentException("Model file is missing or incomplete: ${modelFile.name}")
            )
        }
        if (!nativeAvailable) {
            return Result.failure(
                IllegalStateException("Native inference library (libofflineai_llama.so) is not bundled.")
            )
        }

        val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val threads = if (threadOverride > 0) {
            threadOverride.coerceIn(1, maxCores.coerceAtMost(8))
        } else {
            maxCores.coerceIn(1, 6)
        }
        val safeCtx = maxCtx.coerceIn(512, 2048)
        val ok = nativeLoadModel(modelFile.absolutePath, nThreads = threads, nCtx = safeCtx)
        if (ok) {
            loadedModelName = modelFile.name
            Result.success(modelFile.name)
        } else {
            loadedModelName = null
            Result.failure(IllegalStateException("Failed to load GGUF model in llama.cpp"))
        }
    }

    fun generateStream(
        history: List<ChatMessage>,
        config: GenerationConfig,
        onToken: (String) -> Unit
    ): Result<Unit> = synchronized(lock) {
        if (loadedModelName == null) {
            return Result.failure(IllegalStateException("Please tap Models to download or load a model first."))
        }
        if (!nativeAvailable) {
            return Result.failure(
                IllegalStateException("Native inference library (libofflineai_llama.so) is not available.")
            )
        }
        if (history.isEmpty()) {
            return Result.failure(IllegalArgumentException("Conversation history is empty."))
        }

        val roles = Array(history.size) { i -> if (history[i].isUser) "user" else "assistant" }
        val contents = Array(history.size) { i -> history[i].text }

        val errBytes = nativeGenerateStream(
            systemPrompt = config.systemPrompt,
            roles = roles,
            contents = contents,
            temperature = config.temperature,
            maxTokens = config.maxTokens,
            callback = TokenBridge(onToken)
        )
        return if (errBytes == null) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(String(errBytes, Charsets.UTF_8)))
        }
    }

    /**
     * Requests cancellation of an in-flight generation.
     * Intentionally does NOT acquire [lock] so it never deadlocks.
     */
    fun stopGeneration() {
        if (nativeAvailable) {
            nativeStop()
        }
    }

    fun release() {
        stopGeneration()
        synchronized(lock) {
            if (nativeAvailable) {
                nativeRelease()
            }
            loadedModelName = null
        }
    }

    private external fun nativeLoadModel(path: String, nThreads: Int, nCtx: Int): Boolean
    private external fun nativeGenerateStream(
        systemPrompt: String,
        roles: Array<String>,
        contents: Array<String>,
        temperature: Float,
        maxTokens: Int,
        callback: TokenBridge
    ): ByteArray?
    private external fun nativeStop()
    private external fun nativeRelease()
}
