package com.web4cause.offlineai

import java.util.UUID

data class MindNode(
    val id: String = UUID.randomUUID().toString(),
    var label: String,
    val children: MutableList<MindNode> = mutableListOf()
) {
    fun findById(targetId: String): MindNode? {
        if (id == targetId) return this
        for (child in children) {
            val found = child.findById(targetId)
            if (found != null) return found
        }
        return null
    }

    fun findParentOf(targetId: String): MindNode? {
        for (child in children) {
            if (child.id == targetId) return this
            val deeper = child.findParentOf(targetId)
            if (deeper != null) return deeper
        }
        return null
    }

    fun depthOf(targetId: String, current: Int = 0): Int {
        if (id == targetId) return current
        for (child in children) {
            val d = child.depthOf(targetId, current + 1)
            if (d >= 0) return d
        }
        return -1
    }

    fun deleteById(targetId: String): Boolean {
        val idx = children.indexOfFirst { it.id == targetId }
        if (idx >= 0) {
            children.removeAt(idx)
            return true
        }
        return children.any { it.deleteById(targetId) }
    }

    fun countNodes(): Int = 1 + children.sumOf { it.countNodes() }

    fun toOutlineText(indent: Int = 0): String = buildString {
        append("  ".repeat(indent))
        append("- ")
        append(label)
        for (child in children) {
            append("\n")
            append(child.toOutlineText(indent + 1))
        }
    }
}

data class MindMapDocument(
    val id: String = UUID.randomUUID().toString(),
    var title: String,
    var root: MindNode,
    var updatedAt: Long = System.currentTimeMillis()
)

object MindMapParser {
    private val BULLET_REGEX = Regex("""^(?:[-*•+]+|\d+[.)])\s+""")
    private val HEADING_REGEX = Regex("""^(#{1,6})\s+""")
    private val MARKDOWN_BOLD_REGEX = Regex("""[*_`]""")

    fun buildGenerationPrompt(topic: String, webContext: String): String = buildString {
        if (webContext.isNotBlank()) {
            append(webContext)
            append("\n\n")
        }
        append(
            "Create a clear mind map for the topic: \"$topic\".\n" +
                "Output ONLY an indented bullet list (2 spaces per level, max 3 levels, concise labels under 5 words each).\n" +
                "Do not add explanations or intros.\n\n" +
                "Example format:\n" +
                "- $topic\n" +
                "  - Main Idea 1\n" +
                "    - Detail A\n" +
                "    - Detail B\n" +
                "  - Main Idea 2\n" +
                "    - Detail C"
        )
    }

    fun buildExpandPrompt(mapTitle: String, nodeLabel: String, path: String): String =
        "For the mind map \"$mapTitle\", expand the branch \"$nodeLabel\" (path: $path).\n" +
            "Output ONLY 3 to 5 concise sub-items as bullet points starting with '- ' (under 5 words each).\n" +
            "No intros, no extra text."

    /**
     * Tolerantly parses LLM output (bullets, numbered lists, headings, or plain lines)
     * into a proper MindNode tree anchored at [fallbackRootTitle].
     */
    fun parseFromAiOutput(raw: String, fallbackRootTitle: String): MindNode {
        val entries = mutableListOf<Pair<Int, String>>()

        for (rawLine in raw.replace("\t", "  ").lines()) {
            val trimmedEnd = rawLine.trimEnd()
            if (trimmedEnd.isBlank()) continue

            val leadingSpaces = trimmedEnd.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            var content = trimmedEnd.substring(leadingSpaces).trim()

            // Ignore stop markers / code fences / chatter lines
            if (content.startsWith("```") || content.startsWith("Sources:")) break
            if (content.equals("Example format:", ignoreCase = true)) continue

            val headingMatch = HEADING_REGEX.find(content)
            val level: Int
            if (headingMatch != null) {
                level = (headingMatch.groupValues[1].length - 1).coerceIn(0, 4)
                content = content.substring(headingMatch.value.length).trim()
            } else {
                content = content.replaceFirst(BULLET_REGEX, "").trim()
                level = (leadingSpaces / 2).coerceIn(0, 4)
            }

            content = content
                .replace(MARKDOWN_BOLD_REGEX, "")
                .replace(Regex(""":\s*$"""), "")
                .trim()

            if (content.isBlank() || content.length > 80) continue
            entries.add(level to content)
        }

        if (entries.isEmpty()) {
            return MindNode(label = fallbackRootTitle.ifBlank { "Mind Map" })
        }

        // If the first line matches level 0, use it as root when concise; otherwise anchor under fallbackRootTitle
        val root: MindNode
        val startIndex: Int
        if (entries[0].first == 0 && entries.size > 1 && entries[1].first > 0) {
            root = MindNode(label = entries[0].second)
            startIndex = 1
        } else {
            root = MindNode(label = fallbackRootTitle.ifBlank { entries[0].second })
            startIndex = if (entries[0].second.equals(root.label, ignoreCase = true)) 1 else 0
        }

        // Stack of (level, node)
        val stack = ArrayDeque<Pair<Int, MindNode>>()
        stack.addLast(-1 to root)

        for (i in startIndex until entries.size) {
            val (rawLevel, text) = entries[i]
            val normalizedLevel = if (rawLevel == 0 && startIndex == 0) 1 else rawLevel.coerceAtLeast(1)

            while (stack.size > 1 && stack.last().first >= normalizedLevel) {
                stack.removeLast()
            }
            val node = MindNode(label = text)
            stack.last().second.children.add(node)
            stack.addLast(normalizedLevel to node)
        }

        return root
    }

    fun parseFlatBullets(raw: String, maxItems: Int = 6): List<String> {
        val result = mutableListOf<String>()
        for (line in raw.lines()) {
            var content = line.trim()
            if (content.isBlank() || content.startsWith("```") || content.startsWith("#")) continue
            content = content
                .replaceFirst(BULLET_REGEX, "")
                .replace(MARKDOWN_BOLD_REGEX, "")
                .replace(Regex(""":\s*$"""), "")
                .trim()
            if (content.length in 2..60 && !result.any { it.equals(content, ignoreCase = true) }) {
                result.add(content)
            }
            if (result.size >= maxItems) break
        }
        return result
    }
}
