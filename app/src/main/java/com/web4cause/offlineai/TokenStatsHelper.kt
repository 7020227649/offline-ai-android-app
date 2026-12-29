package com.web4cause.offlineai

import java.util.Locale

/**
 * Pure-Kotlin token count, speed, and cost summary formatter for AI replies
 * (similar to AntiGem's live reply stats bar). Offline models always cost $0.00!
 */
object TokenStatsHelper {

    /** Approximate token count (~4 chars per token for English/code). */
    fun estimateTokens(text: String): Int {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return 0
        return ((cleaned.length + 3) / 4).coerceAtLeast(1)
    }

    fun formatOfflineStats(
        promptTokens: Int,
        outputTokens: Int,
        elapsedSeconds: Double,
        chunksCount: Int = outputTokens
    ): String {
        val safeSecs = elapsedSeconds.coerceAtLeast(0.1)
        val speed = (chunksCount.coerceAtLeast(1) / safeSecs)
        val total = promptTokens + outputTokens
        return String.format(
            Locale.US,
            "%d tok (%d in / %d out) • %.1f tok/s • %.1fs • \$0.00 offline",
            total,
            promptTokens,
            outputTokens,
            speed,
            safeSecs
        )
    }
}
