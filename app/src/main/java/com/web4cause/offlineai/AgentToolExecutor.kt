package com.web4cause.offlineai

import org.json.JSONObject

data class AgentToolCall(
    val name: String,
    val arg: String
)

/**
 * Lightweight, safe local tool-calling protocol for tool-capable GGUF models
 * (Qwen2.5, Qwen3, Llama-3.2, Granite-3, etc.).
 *
 * When a model decides it needs live data or a phone action, it emits:
 *   <tool>{"name":"web_search","arg":"weather in Pune"}</tool>
 * The app executes the tool locally (single hop, zero infinite loops) and feeds
 * the result back for a concise, grounded final reply.
 */
object AgentToolExecutor {
    private val TOOL_TAG_REGEX = Regex("""<tool>\s*(\{.*?\})\s*</tool>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    val ALLOWED_TOOLS = setOf(
        "web_search",
        "calc",
        "device_status",
        "docs_search",
        "flashlight",
        "open_app",
        "set_alarm",
        "set_timer",
        "mind_map",
        "create_ppt"
    )

    fun toolSystemPrompt(): String =
        "If you need live info, exact math, local documents, or a phone action, reply ONLY with: " +
            "<tool>{\"name\":\"TOOL\",\"arg\":\"VALUE\"}</tool>. " +
            "Available tools: web_search, calc, device_status, docs_search, flashlight (on/off), open_app, set_alarm, set_timer, mind_map, create_ppt. " +
            "Otherwise reply normally."

    /** Extracts the first valid tool call emitted by the model, or null for normal replies. */
    fun parseToolCall(rawOutput: String): AgentToolCall? {
        val match = TOOL_TAG_REGEX.find(rawOutput) ?: return null
        val jsonStr = match.groupValues[1].trim()
        return runCatching {
            val obj = JSONObject(jsonStr)
            val name = obj.optString("name", "").trim().lowercase()
            val arg = obj.optString("arg", "").trim()
            if (name in ALLOWED_TOOLS) AgentToolCall(name, arg) else null
        }.getOrNull()
    }

    /** Strips any `<tool>...</tool>` tags so raw protocol markup never leaks into UI. */
    fun stripToolTags(rawOutput: String): String =
        rawOutput.replace(TOOL_TAG_REGEX, "").trim()
}
