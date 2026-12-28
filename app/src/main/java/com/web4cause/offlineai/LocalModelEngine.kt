package com.web4cause.offlineai

import java.io.File

/**
 * Thread-safe offline inference wrapper for tiny GGUF models
 * (e.g. SmolLM2-135M-Instruct-Q4_K_M.gguf) with token streaming,
 * cancellation, and multi-turn conversation support.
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

    /**
     * Streams tokens for the provided conversation turns (oldest -> newest).
     * Call [stopGeneration] from any thread to cancel mid-reply without blocking.
     */
    fun generateStream(
        history: List<ChatMessage>,
        maxTokens: Int = 256,
        onToken: (String) -> Unit
    ): Result<Unit> = synchronized(lock) {
        if (loadedModelName == null) {
            return Result.failure(IllegalStateException("Please tap Get SmolLM2 or Load GGUF first."))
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

        val errBytes = nativeGenerateStream(roles, contents, maxTokens, TokenBridge(onToken))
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
        roles: Array<String>,
        contents: Array<String>,
        maxTokens: Int,
        callback: TokenBridge
    ): ByteArray?
    private external fun nativeStop()
    private external fun nativeRelease()
}
