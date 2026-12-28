package com.web4cause.offlineai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt

sealed class RouteAction {
    data class InstantReply(val text: String) : RouteAction()
    data class OpenMindMap(val topic: String) : RouteAction()
    data class OpenPpt(val topic: String) : RouteAction()
    data class RunLlm(val autoWebSearch: Boolean, val memorySavedNote: String? = null) : RouteAction()
}

/**
 * Smart pre-LLM tool router so tiny local models give exact math, date/time,
 * auto web lookup on fresh queries, and one-line commands for Mind Map / PPT.
 */
object SmartRouter {

    private val MIND_MAP_CMD_REGEX = Regex(
        """^(?:please\s+)?(?:make|create|build|generate|draw)\s+(?:a\s+)?mind\s*map\s+(?:of|for|about|on)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val PPT_CMD_REGEX = Regex(
        """^(?:please\s+)?(?:make|create|build|generate)\s+(?:a\s+)?(?:ppt|pptx|powerpoint|presentation|slides?)\s+(?:of|for|about|on)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val MATH_PREFIX_REGEX = Regex(
        """^(?:what\s+is|calculate|compute|solve|eval(?:uate)?)\s+([0-9+\-*/%^().\s×÷sqrt]+)\??$""",
        RegexOption.IGNORE_CASE
    )
    private val PURE_MATH_REGEX = Regex("""^[0-9+\-*/%^().\s×÷sqrt]+$""")
    private val REALTIME_KEYWORDS = listOf(
        "latest", "news", "weather", "price", "score", "today", "current",
        "currently", "who is", "right now", "live", "2025", "2026", "2027",
        "release date", "stock", "exchange rate"
    )
    private val DATE_TIME_REGEX = Regex(
        """^(?:what(?:'s|\s+is)\s+(?:the\s+)?(?:current\s+)?(?:time|date|day)|today'?s\s+date|date\s+today|time\s+now)\??$""",
        RegexOption.IGNORE_CASE
    )

    fun route(rawInput: String, userWebToggle: Boolean): RouteAction {
        val text = rawInput.trim()
        if (text.isEmpty()) return RouteAction.RunLlm(userWebToggle)

        // 1. Direct Mind Map command
        MIND_MAP_CMD_REGEX.find(text)?.let { match ->
            val topic = match.groupValues[1].trim().trimEnd('.', '?', '!')
            if (topic.isNotEmpty()) return RouteAction.OpenMindMap(topic)
        }

        // 2. Direct PPT command
        PPT_CMD_REGEX.find(text)?.let { match ->
            val topic = match.groupValues[1].trim().trimEnd('.', '?', '!')
            if (topic.isNotEmpty()) return RouteAction.OpenPpt(topic)
        }

        // 3. Exact local date/time
        if (DATE_TIME_REGEX.matches(text)) {
            val formatted = SimpleDateFormat("EEEE, d MMMM yyyy • hh:mm a", Locale.getDefault()).format(Date())
            return RouteAction.InstantReply("Local date & time: $formatted")
        }

        // 4. Exact math evaluation (never lets a 135M model miscalculate!)
        val mathExpr = MATH_PREFIX_REGEX.find(text)?.groupValues?.get(1)
            ?: if (PURE_MATH_REGEX.matches(text) && text.any { it in "+-*/^%×÷" || text.contains("sqrt", true) }) text else null
        if (mathExpr != null && mathExpr.any { it.isDigit() }) {
            val value = evaluateMath(mathExpr)
            if (value != null && !value.isNaN() && !value.isInfinite()) {
                val formatted = if (value == value.toLong().toDouble() && kotlin.math.abs(value) < 1e15) {
                    value.toLong().toString()
                } else {
                    String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
                }
                return RouteAction.InstantReply("Exact answer: $formatted")
            }
        }

        // 5. Auto web-search detection for real-time queries
        val lower = text.lowercase(Locale.US)
        val autoWeb = userWebToggle || REALTIME_KEYWORDS.any { lower.contains(it) }
        return RouteAction.RunLlm(autoWebSearch = autoWeb)
    }

    /** Clean recursive-descent math parser supporting + - * / ^ % () and sqrt(). */
    fun evaluateMath(raw: String): Double? = runCatching {
        val expr = raw
            .replace("×", "*")
            .replace("÷", "/")
            .replace(" ", "")
            .lowercase(Locale.US)
        if (expr.isEmpty()) return null

        var pos = 0
        fun peek(): Char = if (pos < expr.length) expr[pos] else '\u0000'
        fun eat(ch: Char): Boolean {
            if (peek() == ch) {
                pos++
                return true
            }
            return false
        }

        lateinit var parseExpr: () -> Double
        lateinit var parseTerm: () -> Double
        lateinit var parsePower: () -> Double
        lateinit var parseFactor: () -> Double

        parseExpr = {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+') -> x + parseTerm()
                    eat('-') -> x - parseTerm()
                    else -> return@parseExpr x
                }
            }
            x
        }

        parseTerm = {
            var x = parsePower()
            while (true) {
                x = when {
                    eat('*') -> x * parsePower()
                    eat('/') -> {
                        val d = parsePower()
                        if (d == 0.0) return@parseTerm Double.NaN
                        x / d
                    }
                    eat('%') -> x % parsePower()
                    else -> return@parseTerm x
                }
            }
            x
        }

        parsePower = {
            var x = parseFactor()
            if (eat('^')) {
                x = x.pow(parsePower())
            }
            x
        }

        parseFactor = {
            when {
                eat('+') -> parseFactor()
                eat('-') -> -parseFactor()
                eat('(') -> {
                    val v = parseExpr()
                    require(eat(')'))
                    v
                }
                expr.startsWith("sqrt(", pos) -> {
                    pos += 5
                    val v = parseExpr()
                    require(eat(')'))
                    sqrt(v)
                }
                else -> {
                    val start = pos
                    while (peek().isDigit() || peek() == '.') pos++
                    require(pos > start)
                    expr.substring(start, pos).toDouble()
                }
            }
        }

        val result = parseExpr()
        if (pos == expr.length) result else null
    }.getOrNull()
}
