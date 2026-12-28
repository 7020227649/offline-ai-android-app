package com.web4cause.offlineai

/**
 * Shared singleton engine so MainActivity and MindMapActivity reuse the same
 * loaded native llama.cpp model without reloading or doubling RAM usage.
 */
object EngineHolder {
    val engine: LocalModelEngine by lazy { LocalModelEngine() }
}
