package com.web4cause.offlineai

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * On-device Jarvis Auto-Reply Assistant for WhatsApp Business.
 *
 * Strictly isolates the selected WhatsApp package (default: com.whatsapp.w4b)
 * AND the primary Android user profile (Process.myUserHandle() == User 0),
 * so Xiaomi MIUI/HyperOS Dual App clones (User 999) and other WhatsApp copies
 * are completely ignored.
 */
class JarvisAutoReplyService : NotificationListenerService() {

    private val worker = Executors.newSingleThreadExecutor()
    private val lastReplyTimeBySender = ConcurrentHashMap<String, Long>()
    private val lastSeenSignature = ConcurrentHashMap<String, String>()
    private val greetedSenders = ConcurrentHashMap.newKeySet<String>()

    companion object {
        const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
        const val PKG_WHATSAPP_NORMAL = "com.whatsapp"
        private const val COOLDOWN_MS = 8_000L
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val settings = AppSettings(this)
        if (!settings.jarvisEnabled) return

        // 1. Strict package lock (default: com.whatsapp.w4b — WhatsApp Business ONLY)
        if (sbn.packageName != settings.jarvisTargetPackage) return

        // 2. Strict User 0 lock (ignores Xiaomi Dual App / cloned WhatsApp copies in User 999)
        if (sbn.user != Process.myUserHandle()) return

        val notification = sbn.notification ?: return

        // Ignore grouped summary notifications
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return

        // Optional: skip group chats
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        if (settings.jarvisIgnoreGroups && isGroup) return

        val sender = extras.getString(Notification.EXTRA_CONVERSATION_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: return
        val incomingText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (incomingText.isEmpty()) return

        // Ignore WhatsApp internal status messages
        if (incomingText.equals("Checking for new messages", true) ||
            incomingText.contains("new messages", true) && incomingText.first().isDigit()
        ) {
            return
        }

        // Ignore duplicate re-posted notifications
        val sig = "$incomingText|${sbn.postTime / 3000L}"
        if (lastSeenSignature[sender] == sig) return
        lastSeenSignature[sender] = sig

        // Avoid rapid loops with a per-contact cooldown
        val now = System.currentTimeMillis()
        val prev = lastReplyTimeBySender[sender] ?: 0L
        if (now - prev < COOLDOWN_MS) return

        // Locate Android RemoteInput reply action
        val replyPair = findReplyAction(notification) ?: return
        val (replyAction, remoteInput) = replyPair
        lastReplyTimeBySender[sender] = now

        val assistantName = settings.jarvisName.ifBlank { "Jarvis" }
        val isFirstGreeting = greetedSenders.add(sender)
        val customNote = settings.jarvisRules

        worker.execute {
            val replyText = generateJarvisReply(
                assistantName = assistantName,
                sender = sender,
                incomingText = incomingText,
                isFirstGreeting = isFirstGreeting,
                customRules = customNote
            )
            if (replyText.isNotBlank()) {
                val sent = sendDirectReply(replyAction, remoteInput, replyText)
                if (sent) {
                    JarvisLog.add(sender, incomingText, replyText)
                }
            }
        }
    }

    private fun generateJarvisReply(
        assistantName: String,
        sender: String,
        incomingText: String,
        isFirstGreeting: Boolean,
        customRules: String
    ): String {
        val introPrefix = if (isFirstGreeting) {
            "Hi! I'm $assistantName, Sagar Deshmukh's assistant. "
        } else {
            ""
        }

        val businessContext = BusinessKnowledge.retrieveContext(incomingText, maxChunks = 3)
        val engine = EngineHolder.engine
        if (!engine.isModelLoaded()) {
            return BusinessKnowledge.quickFallbackReply(incomingText, assistantName, isFirstGreeting)
        }

        val systemInstruction = buildString {
            append("You are $assistantName, Sagar Deshmukh's polite personal assistant replying on WhatsApp Business. ")
            if (isFirstGreeting) {
                append("Start by introducing yourself briefly as $assistantName, Sagar Deshmukh's assistant. ")
            }
            append("Answer accurately using ONLY the verified business facts below when relevant. Keep replies short (1-3 sentences), friendly, and include the exact website link when helpful.")
            if (customRules.isNotBlank()) {
                append(" Extra rule: $customRules")
            }
        }

        val promptBody = buildString {
            if (businessContext.isNotBlank()) {
                append(businessContext)
                append("\n\n")
            }
            append("WhatsApp message from $sender: $incomingText")
        }

        val config = GenerationConfig(
            temperature = 0.45f,
            maxTokens = 140,
            systemPrompt = systemInstruction
        )

        val sb = StringBuilder()
        val res = engine.generateStream(
            history = listOf(ChatMessage(text = promptBody, isUser = true)),
            config = config
        ) { chunk -> sb.append(chunk) }

        val output = sb.toString()
            .replace(Regex("<think>.*?</think>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .trim()

        return if (res.isSuccess && output.isNotEmpty()) {
            output.take(500)
        } else {
            BusinessKnowledge.quickFallbackReply(incomingText, assistantName, isFirstGreeting)
        }
    }

    private fun findReplyAction(notification: Notification): Pair<Notification.Action, RemoteInput>? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val remoteInputs = action.remoteInputs ?: continue
            val textInput = remoteInputs.firstOrNull { it.allowFreeFormInput }
            if (textInput != null && action.actionIntent != null) {
                return action to textInput
            }
        }
        return null
    }

    private fun sendDirectReply(
        action: Notification.Action,
        remoteInput: RemoteInput,
        replyText: String
    ): Boolean = runCatching {
        val intent = Intent()
        val bundle = Bundle().apply {
            putCharSequence(remoteInput.resultKey, replyText)
        }
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, bundle)
        action.actionIntent.send(this, 0, intent)
        true
    }.getOrDefault(false)

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
