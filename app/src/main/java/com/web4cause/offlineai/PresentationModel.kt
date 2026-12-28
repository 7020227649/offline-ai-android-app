package com.web4cause.offlineai

data class SlideData(
    var title: String,
    val bullets: MutableList<String> = mutableListOf()
)

object PptParser {
    private val SLIDE_HEADER_REGEX = Regex("""^(?:#{1,3}\s*)?(?:slide\s*\d+\s*[:.\-–—]\s*)(.+)$""", RegexOption.IGNORE_CASE)
    private val HEADING_REGEX = Regex("""^#{1,3}\s+(.+)$""")
    private val BULLET_REGEX = Regex("""^(?:[-*•+]|\d+[.)])\s+(.+)$""")
    private val MARKDOWN_CLEAN_REGEX = Regex("""[*_`]""")

    fun buildPrompt(topic: String, slideCount: Int, webContext: String): String = buildString {
        val contentSlides = (slideCount - 1).coerceIn(2, 10)
        if (webContext.isNotBlank()) {
            append(webContext)
            append("\n\n")
        }
        append(
            "Create a $contentSlides-slide presentation about: \"$topic\".\n" +
                "Use EXACTLY this plain format (3 to 4 short bullet points per slide):\n\n" +
                "Slide 1: Introduction\n" +
                "- Short point one\n" +
                "- Short point two\n" +
                "- Short point three\n\n" +
                "Slide 2: Key Concepts\n" +
                "- Short point one\n" +
                "- Short point two\n" +
                "- Short point three\n\n" +
                "Output only the slides. No intro or closing remarks."
        )
    }

    fun parseFromAiOutput(raw: String, fallbackTopic: String): MutableList<SlideData> {
        val slides = mutableListOf<SlideData>()
        var current: SlideData? = null

        for (rawLine in raw.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("```") || line.startsWith("Sources:")) continue

            val slideMatch = SLIDE_HEADER_REGEX.find(line)
            if (slideMatch != null) {
                val title = clean(slideMatch.groupValues[1])
                if (title.isNotEmpty()) {
                    current = SlideData(title = title)
                    slides.add(current)
                }
                continue
            }

            val headingMatch = HEADING_REGEX.find(line)
            if (headingMatch != null) {
                val title = clean(headingMatch.groupValues[1])
                if (title.isNotEmpty()) {
                    current = SlideData(title = title)
                    slides.add(current)
                }
                continue
            }

            val bulletMatch = BULLET_REGEX.find(line)
            if (bulletMatch != null) {
                val point = clean(bulletMatch.groupValues[1])
                if (point.isNotEmpty()) {
                    if (current == null) {
                        current = SlideData(title = fallbackTopic.ifBlank { "Overview" })
                        slides.add(current)
                    }
                    if (current.bullets.size < 6) {
                        current.bullets.add(point)
                    }
                }
                continue
            }

            // Fallback: plain non-empty line becomes a bullet on the active slide
            val plain = clean(line)
            if (plain.length in 3..180) {
                if (current == null) {
                    current = SlideData(title = fallbackTopic.ifBlank { "Overview" })
                    slides.add(current)
                }
                if (current.bullets.size < 6) {
                    current.bullets.add(plain)
                }
            }
        }

        // Remove empty trailing/stray slides that have no bullets unless all are empty
        val nonEmpty = slides.filter { it.bullets.isNotEmpty() }.toMutableList()
        if (nonEmpty.isNotEmpty()) {
            return nonEmpty
        }

        return mutableListOf(
            SlideData(
                title = fallbackTopic.ifBlank { "Overview" },
                bullets = mutableListOf(
                    "Add key points for your topic",
                    "Use Generate with a loaded model",
                    "Export directly to PowerPoint (.pptx)"
                )
            )
        )
    }

    private fun clean(text: String): String =
        text.replace(MARKDOWN_CLEAN_REGEX, "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(160)
}
