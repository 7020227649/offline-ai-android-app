package com.web4cause.offlineai

import java.util.Locale

data class ModelCapabilities(
    val hasNativeThinking: Boolean = false,
    val isCodingSpecialist: Boolean = false,
    val isVisionCapable: Boolean = false,
    val supportsTools: Boolean = false,
    val isRagStrong: Boolean = false,
    val isFastTier: Boolean = false,
    val recommendedTemp: Float = 0.7f,
    val metadata: GgufMetadata? = null
) {
    /** Crisp emoji capability badges for model cards and loaded-model status. */
    fun formatBadges(): String {
        val badges = mutableListOf<String>()
        if (hasNativeThinking) badges.add("🧠 Native Think")
        if (isVisionCapable) badges.add("👁 Vision* (OCR)")
        if (isCodingSpecialist) badges.add("💻 Code")
        if (supportsTools) badges.add("🔧 Tools")
        if (isRagStrong) badges.add("📚 RAG")
        if (isFastTier) badges.add("⚡ Fast")
        if (badges.isEmpty()) badges.add("💬 Chat")
        return badges.joinToString(" • ")
    }

    /** Recommends the best task summary in plain language. */
    fun bestForHint(): String = when {
        hasNativeThinking -> "Step-by-step reasoning & math"
        isCodingSpecialist -> "Writing & debugging code"
        isVisionCapable -> "Vision-family model (uses offline OCR on Android for now)"
        isRagStrong -> "Documents, summaries & business QA"
        isFastTier -> "Quick everyday chat on any phone"
        else -> "General conversation"
    }
}

/**
 * Smart capability detector combining:
 * 1. Curated flags for all built-in models
 * 2. Name/architecture heuristics for ANY future Hugging Face GGUF model
 * 3. Live binary GGUF header metadata (arch, size, context length, chat_template)
 */
object ModelCapabilitiesDetector {

    private val THINK_REGEX = Regex(
        """\b(?:r1|qwq|qwen3|reasoning|think|thinking|cot|o1|o3|openthinker|deepscaler)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CODE_REGEX = Regex(
        """\b(?:coder|codegemma|codellama|starcoder|devstral|qwen2\.5-coder|deepseek-coder|sqlcoder)\b""",
        RegexOption.IGNORE_CASE
    )
    private val VISION_REGEX = Regex(
        """\b(?:vl|vision|llava|smolvlm|minicpm-v|moondream|gemma-3-4b|gemma-3-12b|gemma-3-27b|pixtral|internvl|multimodal|omni|bakllava|qwen2\.5-vl|qwen2-vl|phi-4-multimodal)\b""",
        RegexOption.IGNORE_CASE
    )
    private val TOOLS_REGEX = Regex(
        """\b(?:qwen2\.5|qwen3|llama-3\.[123]|granite-3|mistral|hermes|functionary|tool|xlam)\b""",
        RegexOption.IGNORE_CASE
    )
    private val RAG_REGEX = Regex(
        """\b(?:granite|qwen2\.5-1\.5b|qwen2\.5-3b|qwen3|llama-3\.2-3b|gemma-2-2b|gemma-3-1b|gemma-3-4b|phi-3\.5|phi-4)\b""",
        RegexOption.IGNORE_CASE
    )

    fun detect(
        nameOrFile: String,
        sizeBytes: Long = 0L,
        metadata: GgufMetadata? = null,
        repoHasMmproj: Boolean = false
    ): ModelCapabilities {
        val combined = buildString {
            append(nameOrFile.replace('_', ' ').replace('-', ' '))
            if (metadata != null) {
                append(' ').append(metadata.modelName)
                append(' ').append(metadata.architecture)
            }
        }
        val rawLower = nameOrFile.lowercase(Locale.US)
        val archLower = metadata?.architecture?.lowercase(Locale.US).orEmpty()

        val nativeThinking = (metadata?.supportsThinkTag == true) ||
            THINK_REGEX.containsMatchIn(combined) ||
            rawLower.contains("deepseek-r1") ||
            rawLower.contains("qwen3")

        val coding = CODE_REGEX.containsMatchIn(combined) || rawLower.contains("coder")

        val vision = repoHasMmproj ||
            VISION_REGEX.containsMatchIn(combined) ||
            rawLower.contains("gemma-3-4b") ||
            rawLower.contains("smolvlm") ||
            rawLower.contains("llava") ||
            archLower.contains("clip") ||
            archLower.contains("llava") ||
            archLower.contains("qwen2vl")

        val tools = (metadata?.supportsToolsTemplate == true) ||
            TOOLS_REGEX.containsMatchIn(combined) ||
            rawLower.contains("qwen2.5") ||
            rawLower.contains("llama-3.2") ||
            rawLower.contains("granite-3")

        val rag = RAG_REGEX.containsMatchIn(combined) ||
            rawLower.contains("granite") ||
            rawLower.contains("gemma-3-4b") ||
            rawLower.contains("gemma-2-2b") ||
            rawLower.contains("qwen2.5-1.5b") ||
            rawLower.contains("qwen2.5-3b") ||
            rawLower.contains("phi-3.5")

        val fast = sizeBytes in 1L..550_000_000L ||
            rawLower.contains("135m") ||
            rawLower.contains("270m") ||
            rawLower.contains("360m") ||
            rawLower.contains("0.5b")

        val recTemp = when {
            nativeThinking -> 0.6f
            coding -> 0.25f
            fast -> 0.55f
            else -> 0.7f
        }

        return ModelCapabilities(
            hasNativeThinking = nativeThinking,
            isCodingSpecialist = coding,
            isVisionCapable = vision,
            supportsTools = tools,
            isRagStrong = rag,
            isFastTier = fast,
            recommendedTemp = recTemp,
            metadata = metadata
        )
    }

    /**
     * Builds the right thinking instruction based on whether the active model
     * already thinks natively (e.g. DeepSeek-R1, Qwen3, QwQ) vs needs prompting.
     */
    fun thinkingInstructionFor(caps: ModelCapabilities, userWantsThinking: Boolean): String {
        if (!userWantsThinking) return ""
        return if (caps.hasNativeThinking) {
            // Native reasoning models already emit <think>...</think> — don't confuse them!
            ""
        } else {
            "First write your brief step-by-step reasoning inside <think>...</think> tags, then write your friendly, natural reply after </think>. Reply directly to the user like a helpful chat assistant."
        }
    }

    /** Picks a smart token floor so thinking models never cut off mid-answer. */
    fun recommendedMaxTokens(baseMaxTokens: Int, caps: ModelCapabilities, userWantsThinking: Boolean): Int {
        return when {
            caps.hasNativeThinking && userWantsThinking -> baseMaxTokens.coerceAtLeast(512)
            userWantsThinking -> baseMaxTokens.coerceAtLeast(448)
            else -> baseMaxTokens
        }
    }
}
