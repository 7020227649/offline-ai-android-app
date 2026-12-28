package com.web4cause.offlineai

import java.io.File

/**
 * Offline inference wrapper for tiny GGUF models (e.g. SmolLM2-135M-Instruct-Q4_K_M.gguf).
 *
 * When you add the compiled llama.cpp Android JNI library (libofflineai_llama.so),
 * this class automatically delegates loading and generation to native code.
 */
class LocalModelEngine {

    private var nativeAvailable = false
    private var loadedModelName: String? = null

    init {
        nativeAvailable = try {
            System.loadLibrary("offlineai_llama")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun isModelLoaded(): Boolean = loadedModelName != null

    fun currentModelName(): String? = loadedModelName

    fun loadModel(modelFile: File): Result<String> {
        if (!modelFile.exists() || !modelFile.canRead()) {
            return Result.failure(IllegalArgumentException("Model file not readable: ${modelFile.name}"))
        }
        return if (nativeAvailable) {
            val ok = nativeLoadModel(modelFile.absolutePath, nThreads = 2, nCtx = 2048)
            if (ok) {
                loadedModelName = modelFile.name
                Result.success(modelFile.name)
            } else {
                Result.failure(IllegalStateException("Failed to load GGUF model in llama.cpp"))
            }
        } else {
            loadedModelName = modelFile.name
            Result.success(modelFile.name)
        }
    }

    fun generate(prompt: String): String {
        if (loadedModelName == null) {
            return "Please tap Load GGUF and select your SmolLM2-135M .gguf file first."
        }
        return if (nativeAvailable) {
            nativeGenerate(prompt, maxTokens = 256)
        } else {
            "Model file \"$loadedModelName\" is linked, but the native llama.cpp library " +
                "(libofflineai_llama.so) is not bundled in this build yet. " +
                "See README.md for the 2-step NDK build to enable offline generation."
        }
    }

    fun release() {
        if (nativeAvailable) {
            nativeRelease()
        }
        loadedModelName = null
    }

    private external fun nativeLoadModel(path: String, nThreads: Int, nCtx: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeRelease()
}
