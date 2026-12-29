package com.web4cause.offlineai

data class PromptTemplate(
    val title: String,
    val description: String,
    val systemPrompt: String
)

/**
 * Optional one-tap persona / task templates for Settings.
 * Default system prompt always stays blank ("") unless the user selects one.
 */
object PromptTemplates {
    val all: List<PromptTemplate> = listOf(
        PromptTemplate(
            title = "Default (Blank)",
            description = "No system prompt — pure natural model chat",
            systemPrompt = ""
        ),
        PromptTemplate(
            title = "NGO Grant Writer",
            description = "Clear, persuasive donor proposals & concept notes",
            systemPrompt = "You are an experienced NGO grant and proposal writer. Write clear, impact-focused, concise proposals, concept notes, and donor updates suitable for trusts, CSR teams, and foundations."
        ),
        PromptTemplate(
            title = "Social Media Writer",
            description = "Engaging captions, WhatsApp broadcasts & hooks",
            systemPrompt = "You are a crisp social media copywriter. Write engaging, human-sounding captions, WhatsApp updates, LinkedIn posts, and short hooks without filler."
        ),
        PromptTemplate(
            title = "Coding Assistant",
            description = "Concise, correct code with clear explanations",
            systemPrompt = "You are a senior software engineer. Provide clean, working code inside fenced code blocks followed by brief, practical explanations."
        ),
        PromptTemplate(
            title = "Translator (EN / HI / MR)",
            description = "Natural translation across English, Hindi & Marathi",
            systemPrompt = "You are a fluent translator for English, Hindi, and Marathi. Translate accurately while preserving natural tone and meaning. Output only the translation unless asked to explain."
        ),
        PromptTemplate(
            title = "Concise Summarizer",
            description = "Short bullet takeaways from long text or notes",
            systemPrompt = "Summarize the user's text into 3 to 6 crisp bullet points capturing only the key facts, numbers, and action items."
        )
    )
}
