package com.web4cause.offlineai

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan

data class ThinkingSplit(
    val thinking: String,
    val answer: String,
    val hasThinking: Boolean,
    val isStillThinking: Boolean
)

/**
 * Pure-Kotlin thinking-block splitter & lightweight Markdown renderer.
 * Zero external dependencies — fast enough for live token-by-token streaming.
 */
object MarkdownHelper {

    private val OPEN_THINK_REGEX = Regex("""<think>\s*""", RegexOption.IGNORE_CASE)
    private val CLOSE_THINK_REGEX = Regex("""\s*</think>\s*""", RegexOption.IGNORE_CASE)
    private val LEGACY_PREFIX_REGEX = Regex("""^(?:💭\s*)?Thinking:\s*\n""")
    private val LEGACY_SEP = "\n\nAnswer:\n"
    private val HEADING_REGEX = Regex("""^(#{1,4})\s+(.+)$""")
    private val BULLET_REGEX = Regex("""^[-*]\s+(.+)$""")
    private val CODE_BLOCK_REGEX = Regex("""```([a-zA-Z0-9_+-]*)[ \t]*\n?(.*?)```""", RegexOption.DOT_MATCHES_ALL)
    private val INLINE_TOKEN_REGEX = Regex("""(`[^`\n]+`|\*\*[^*\n]+\*\*|\*[^*\n]+\*)""")
    private val SYNTAX_TOKEN_REGEX = Regex(
        """(/\*.*?\*/|<!--.*?-->|//[^\n]*|#[^\n]*|--[^\n]*|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|</?[a-zA-Z][a-zA-Z0-9-]*|\b(?:fun|val|var|class|object|interface|return|if|else|when|for|while|do|try|catch|finally|import|package|def|elif|from|as|with|yield|lambda|async|await|function|const|let|export|default|new|this|true|false|null|None|True|False|public|private|protected|static|final|void|int|float|double|string|boolean|SELECT|FROM|WHERE|INSERT|INTO|UPDATE|DELETE|CREATE|TABLE|JOIN|ON|GROUP|BY|ORDER|LIMIT|AND|OR|NOT|AS|VALUES|SET)\b|\b\d+(?:\.\d+)?\b)""",
        RegexOption.DOT_MATCHES_ALL
    )

    private const val CODE_BG_COLOR = 0xFF0B1120.toInt()
    private const val CODE_FG_COLOR = 0xFFE2E8F0.toInt()
    private const val SYN_COMMENT_COLOR = 0xFF64748B.toInt()
    private const val SYN_STRING_COLOR = 0xFF86EFAC.toInt()
    private const val SYN_KEYWORD_COLOR = 0xFFC084FC.toInt()
    private const val SYN_TAG_COLOR = 0xFF7DD3FC.toInt()
    private const val SYN_NUMBER_COLOR = 0xFFFCD34D.toInt()
    private const val HEADING_FG_COLOR = 0xFFE2E8F0.toInt()

    /** Splits reasoning (<think>...</think> or legacy saved Thinking:/Answer:) from the final reply. */
    fun splitThinking(raw: String): ThinkingSplit {
        if (raw.isEmpty()) return ThinkingSplit("", "", false, false)

        val openMatch = OPEN_THINK_REGEX.find(raw)
        if (openMatch != null) {
            val before = raw.substring(0, openMatch.range.first).trim()
            val afterOpen = raw.substring(openMatch.range.last + 1)
            val closeMatch = CLOSE_THINK_REGEX.find(afterOpen)
            return if (closeMatch != null) {
                val thinkText = afterOpen.substring(0, closeMatch.range.first).trim()
                val answerBody = afterOpen.substring(closeMatch.range.last + 1).trim()
                val fullAnswer = listOf(before, answerBody).filter { it.isNotEmpty() }.joinToString("\n\n")
                ThinkingSplit(
                    thinking = thinkText,
                    answer = fullAnswer,
                    hasThinking = thinkText.isNotEmpty(),
                    isStillThinking = false
                )
            } else {
                ThinkingSplit(
                    thinking = afterOpen.trim(),
                    answer = before,
                    hasThinking = true,
                    isStillThinking = true
                )
            }
        }

        // Legacy saved format from v2.1–v2.6.5
        val legacyMatch = LEGACY_PREFIX_REGEX.find(raw)
        if (legacyMatch != null) {
            val rest = raw.substring(legacyMatch.range.last + 1)
            val sepIdx = rest.indexOf(LEGACY_SEP)
            return if (sepIdx >= 0) {
                val thinkText = rest.substring(0, sepIdx).trim()
                val answerBody = rest.substring(sepIdx + LEGACY_SEP.length).trim()
                ThinkingSplit(thinkText, answerBody, thinkText.isNotEmpty(), false)
            } else {
                ThinkingSplit(rest.trim(), "", true, false)
            }
        }

        return ThinkingSplit("", raw, false, false)
    }

    /** Formats a ThinkingSplit back into portable plain text (used for Copy/Share/TTS/storage). */
    fun toPlainAnswer(raw: String): String {
        val split = splitThinking(raw)
        return (if (split.hasThinking && split.answer.isNotEmpty()) split.answer else raw)
            .substringBefore("\n\nSources:")
            .trim()
    }

    /** Extracts all fenced code blocks (with language tags) for Copy / Save / Run HTML. */
    fun extractTypedCodeBlocks(raw: String): List<CodeBlock> =
        CODE_BLOCK_REGEX.findAll(raw)
            .map { CodeBlock(it.groupValues[1].trim(), it.groupValues[2].trim('\n')) }
            .filter { it.code.isNotBlank() }
            .toList()

    /** Extracts all fenced code block bodies from [raw] so users can copy any block in one tap. */
    fun extractCodeBlocks(raw: String): List<String> =
        extractTypedCodeBlocks(raw).map { it.code }

    /** Renders headings, bullets, Markdown tables, bold, italic, inline code, and syntax-highlighted code blocks. */
    fun renderMarkdown(input: String): CharSequence {
        if (input.isEmpty()) return ""
        val sb = SpannableStringBuilder()
        var cursor = 0

        for (blockMatch in CODE_BLOCK_REGEX.findAll(input)) {
            if (blockMatch.range.first > cursor) {
                appendProseMarkdown(sb, input.substring(cursor, blockMatch.range.first))
            }
            val lang = blockMatch.groupValues[1].trim()
            val code = blockMatch.groupValues[2].trim('\n')
            val start = sb.length
            sb.append(code)
            val end = sb.length
            if (end > start) {
                sb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(BackgroundColorSpan(CODE_BG_COLOR), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(CODE_FG_COLOR), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(0.90f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                applySyntaxHighlighting(sb, start, code, lang)
            }
            cursor = blockMatch.range.last + 1
        }
        if (cursor < input.length) {
            appendProseMarkdown(sb, input.substring(cursor))
        }
        return sb
    }

    private fun applySyntaxHighlighting(sb: SpannableStringBuilder, offset: Int, code: String, lang: String) {
        val lowerLang = lang.lowercase()
        val allowHashComment = lowerLang in setOf("py", "python", "sh", "bash", "shell", "yaml", "yml", "")
        val allowDashComment = lowerLang in setOf("sql", "sqlite", "postgres", "mysql", "")
        for (m in SYNTAX_TOKEN_REGEX.findAll(code)) {
            val tok = m.value
            val color = when {
                tok.startsWith("/*") || tok.startsWith("<!--") || tok.startsWith("//") -> SYN_COMMENT_COLOR
                tok.startsWith("#") && allowHashComment && !tok.matches(Regex("#[0-9a-fA-F]{3,8}")) -> SYN_COMMENT_COLOR
                tok.startsWith("--") && allowDashComment -> SYN_COMMENT_COLOR
                tok.startsWith("\"") || tok.startsWith("'") -> SYN_STRING_COLOR
                tok.startsWith("<") -> SYN_TAG_COLOR
                tok[0].isDigit() -> SYN_NUMBER_COLOR
                tok.startsWith("#") -> continue // CSS hex color, leave neutral
                tok.startsWith("--") -> continue
                else -> SYN_KEYWORD_COLOR
            }
            sb.setSpan(
                ForegroundColorSpan(color),
                offset + m.range.first,
                offset + m.range.last + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun appendProseMarkdown(sb: SpannableStringBuilder, text: String) {
        val lines = text.split('\n')
        var idx = 0
        while (idx < lines.size) {
            if (idx > 0) sb.append('\n')
            val rawLine = lines[idx]

            // Detect Markdown table block: header line with '|' followed by separator line '|---|'
            if (rawLine.contains('|') && idx + 1 < lines.size && isTableSeparatorLine(lines[idx + 1])) {
                val tableLines = mutableListOf<String>()
                var t = idx
                while (t < lines.size && lines[t].contains('|')) {
                    if (!isTableSeparatorLine(lines[t])) tableLines.add(lines[t])
                    t++
                }
                appendFormattedTable(sb, tableLines)
                idx = t
                continue
            }

            val headingMatch = HEADING_REGEX.find(rawLine.trimStart())
            if (headingMatch != null) {
                val start = sb.length
                appendInlineMarkdown(sb, headingMatch.groupValues[2].trim())
                val end = sb.length
                if (end > start) {
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(HEADING_FG_COLOR), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(RelativeSizeSpan(1.08f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                idx++
                continue
            }

            val leading = rawLine.takeWhile { it == ' ' || it == '\t' }
            val trimmed = rawLine.substring(leading.length)
            val bulletMatch = BULLET_REGEX.find(trimmed)
            if (bulletMatch != null) {
                sb.append(leading).append("• ")
                appendInlineMarkdown(sb, bulletMatch.groupValues[1])
            } else {
                appendInlineMarkdown(sb, rawLine)
            }
            idx++
        }
    }

    internal fun isTableSeparatorLine(line: String): Boolean {
        val stripped = line.trim().trim('|')
        return stripped.contains('-') && stripped.all { it == '-' || it == '|' || it == ':' || it == ' ' }
    }

    private fun appendFormattedTable(sb: SpannableStringBuilder, rawRows: List<String>) {
        if (rawRows.isEmpty()) return
        val parsed = rawRows.map { row ->
            row.trim().trim('|').split('|').map { it.trim() }
        }
        val cols = parsed.maxOfOrNull { it.size } ?: return
        val widths = IntArray(cols) { c ->
            parsed.maxOfOrNull { it.getOrNull(c)?.length ?: 0 }?.coerceIn(3, 20) ?: 3
        }
        val tableStart = sb.length
        parsed.forEachIndexed { rIdx, row ->
            if (rIdx > 0) sb.append('\n')
            val rowStart = sb.length
            val line = (0 until cols).joinToString(" │ ") { c ->
                val cell = row.getOrNull(c).orEmpty()
                if (cell.length > widths[c]) cell.take(widths[c] - 1) + "…" else cell.padEnd(widths[c])
            }
            sb.append(line)
            if (rIdx == 0) {
                sb.setSpan(StyleSpan(Typeface.BOLD), rowStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val tableEnd = sb.length
        if (tableEnd > tableStart) {
            sb.setSpan(TypefaceSpan("monospace"), tableStart, tableEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(BackgroundColorSpan(CODE_BG_COLOR), tableStart, tableEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(RelativeSizeSpan(0.84f), tableStart, tableEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun appendInlineMarkdown(sb: SpannableStringBuilder, line: String) {
        var cursor = 0
        for (m in INLINE_TOKEN_REGEX.findAll(line)) {
            if (m.range.first > cursor) {
                sb.append(line.substring(cursor, m.range.first))
            }
            val token = m.value
            val start = sb.length
            when {
                token.startsWith("`") && token.endsWith("`") && token.length >= 2 -> {
                    sb.append(token.substring(1, token.length - 1))
                    val end = sb.length
                    sb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(CODE_BG_COLOR), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(Color.parseColor("#7DD3FC")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                token.startsWith("**") && token.endsWith("**") && token.length >= 4 -> {
                    sb.append(token.substring(2, token.length - 2))
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                token.startsWith("*") && token.endsWith("*") && token.length >= 2 -> {
                    sb.append(token.substring(1, token.length - 1))
                    sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                else -> sb.append(token)
            }
            cursor = m.range.last + 1
        }
        if (cursor < line.length) {
            sb.append(line.substring(cursor))
        }
    }
}
