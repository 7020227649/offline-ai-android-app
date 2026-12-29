package com.web4cause.offlineai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

sealed class RouteAction {
    data class InstantReply(val text: String) : RouteAction()
    data class OpenMindMap(val topic: String) : RouteAction()
    data class OpenPpt(val topic: String) : RouteAction()
    data class OpenPicoClaw(val command: String) : RouteAction()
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
        """^(?:what\s+is|calculate|compute|solve|eval(?:uate)?)\s+((?:sqrt\(|[0-9+\-*/%^().\s×÷])+)\??$""",
        RegexOption.IGNORE_CASE
    )
    private val PURE_MATH_REGEX = Regex(
        """^(?:sqrt\(|[0-9+\-*/%^().\s×÷])+$""",
        RegexOption.IGNORE_CASE
    )
    private val REALTIME_REGEX = Regex(
        """\b(?:latest|news|weather|price|score|today|currently|who is|right now|live score|live news|live match|live update|release date|stock price|exchange rate|2025|2026|2027)\b|^(?:search|look up|find online|google)\s+""",
        RegexOption.IGNORE_CASE
    )
    private val CASUAL_CHAT_REGEX = Regex(
        """^(?:hi+|hello+|hey+|helo+|hii+|yo+|sup|hola|namaste|salam|assalam\w*|gm|gn|good\s+(?:morning|afternoon|evening|night)|how\s+are\s+you(?:\s+doing)?|what'?s\s+up|who\s+are\s+you|how'?s\s+it\s+going|nice\s+to\s+meet\s+you|thanks?(?:\s+you|\s+a\s+lot)?|thank\s+you|ok(?:ay)?|k|cool|nice|great|awesome|got\s+it|sure|yes|yeah|yep|no|nope|bye+|goodbye|see\s+ya|lol|haha+|hehe+|test|ping|help|menu|let'?s\s+chat)[!.?,\s]*$""",
        RegexOption.IGNORE_CASE
    )
    private val CREATIVE_CHAT_REGEX = Regex(
        """^(?:please\s+)?(?:tell\s+me\s+(?:a\s+)?(?:joke|story|riddle|fun\s+fact)|write\s+(?:a\s+|an\s+|me\s+)?(?:poem|story|essay|email|letter|message|caption|script|song|joke|note|summary|reply|bio)|draft\s+(?:a\s+|an\s+)?|translate\s+|rewrite\s+|paraphrase\s+|summarize\s+|roleplay\b|pretend\b|act\s+as\b)""",
        RegexOption.IGNORE_CASE
    )
    private val PHONE_CMD_REGEX = Regex(
        """^(?:turn\s+(?:on|off)\s+(?:the\s+)?(?:flashlight|torch)|(?:toggle\s+)?(?:flashlight|torch)|set\s+(?:an\s+)?alarm\b.*|set\s+(?:a\s+)?timer\b.*|open\s+(?:camera|wifi|wi-fi|bluetooth|battery|youtube|whatsapp(?:\s+business)?|chrome|maps|gmail|spotify|calculator|clock|settings|gallery|contacts)\s*$|navigate\s+to\s+.+|directions\s+to\s+.+|call\s+[+0-9\s\-]{3,})$""",
        RegexOption.IGNORE_CASE
    )
    private val DATE_TIME_REGEX = Regex(
        """^(?:what(?:'s|\s+is)\s+(?:the\s+)?(?:current\s+)?(?:time|date|day)|today'?s\s+date|date\s+today|time\s+now)\??$""",
        RegexOption.IGNORE_CASE
    )

    /** Returns true for greetings, small talk, and creative writing that must never trigger web search. */
    fun shouldSkipWebSearch(rawInput: String): Boolean {
        val text = rawInput.trim()
        if (text.isEmpty()) return true
        if (CASUAL_CHAT_REGEX.matches(text)) return true
        if (CREATIVE_CHAT_REGEX.containsMatchIn(text)) return true
        // Very short single-word inputs without real-time intent (e.g. "hi", "ok", "bro") should chat naturally.
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size == 1 && !REALTIME_REGEX.containsMatchIn(text)) return true
        return false
    }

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

        // 3b. Direct PicoClaw phone automation command
        if (PHONE_CMD_REGEX.matches(text)) {
            return RouteAction.OpenPicoClaw(text)
        }

        // 4. Exact math evaluation (require an actual operator or sqrt so years like "what is 2026?" go to LLM)
        val hasOperator = { s: String -> s.any { it in "+-*/^%×÷" } || s.contains("sqrt(", true) }
        val mathExpr = MATH_PREFIX_REGEX.find(text)?.groupValues?.get(1)?.takeIf(hasOperator)
            ?: text.takeIf { PURE_MATH_REGEX.matches(it) && hasOperator(it) }
        if (mathExpr != null && mathExpr.any { it.isDigit() }) {
            val value = evaluateMath(mathExpr)
            if (value != null && !value.isNaN() && !value.isInfinite()) {
                val formatted = if (value == value.toLong().toDouble() && abs(value) < 1e15) {
                    value.toLong().toString()
                } else {
                    String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
                }
                return RouteAction.InstantReply("Exact answer: $formatted")
            }
        }

        // 5. Web search ONLY when appropriate — never hijack greetings, small talk, or creative chat
        val autoWeb = if (shouldSkipWebSearch(text)) {
            false
        } else {
            userWebToggle || REALTIME_REGEX.containsMatchIn(text)
        }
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

        val parser = MathParser(expr)
        val result = parser.parse()
        if (result.isNaN() || result.isInfinite()) null else result
    }.getOrNull()

    private class MathParser(private val expr: String) {
        private var pos = 0

        private fun peek(): Char = if (pos < expr.length) expr[pos] else '\u0000'

        private fun eat(ch: Char): Boolean {
            if (peek() == ch) {
                pos++
                return true
            }
            return false
        }

        fun parse(): Double {
            val value = parseExpr()
            require(pos == expr.length)
            return value
        }

        private fun parseExpr(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+') -> x + parseTerm()
                    eat('-') -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parsePower()
            while (true) {
                x = when {
                    eat('*') -> x * parsePower()
                    eat('/') -> {
                        val d = parsePower()
                        if (d == 0.0) return Double.NaN
                        x / d
                    }
                    eat('%') -> {
                        val d = parsePower()
                        if (d == 0.0) return Double.NaN
                        x % d
                    }
                    else -> return x
                }
            }
        }

        private fun parsePower(): Double {
            var x = parseFactor()
            if (eat('^')) {
                x = x.pow(parsePower())
            }
            return x
        }

        private fun parseFactor(): Double = when {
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
}
