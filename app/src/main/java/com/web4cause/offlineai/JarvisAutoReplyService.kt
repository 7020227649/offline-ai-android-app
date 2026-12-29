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
    private val inFlightSenders = ConcurrentHashMap.newKeySet<String>()

    companion object {
        const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
        const val PKG_WHATSAPP_NORMAL = "com.whatsapp"
        private const val COOLDOWN_MS = 8_000L
        private const val MAX_TRACKED_SENDERS = 200
        private val NEW_MESSAGES_REGEX = Regex("""^\d+\s+new\s+messages?\b""", RegexOption.IGNORE_CASE)
        private val CLOSED_THINK_REGEX = Regex("<think>.*?</think>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val UNCLOSED_THINK_REGEX = Regex("<think>.*$", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val STOP_TOKEN_REGEX = Regex("""</think>|<end_of_turn>|<\|end_of_turn\|>|<\|im_end\|>|<\|eot_id\|>|<\|endoftext\|>|<\|end\|>|</s>""")
        private val IGNORED_STATUS_TEXTS = setOf(
            "checking for new messages",
            "incoming voice call",
            "incoming video call",
            "missed voice call",
            "missed video call",
            "ongoing voice call",
            "ongoing video call",
            "ringing…",
            "ringing...",
            "waiting for this message"
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        runCatching { handleNotification(sbn) }
    }

    private fun handleNotification(sbn: StatusBarNotification?) {
        sbn ?: return
        val settings = AppSettings(this)
        if (!settings.jarvisEnabled) return

        // 1. Strict package lock (default: com.whatsapp.w4b — WhatsApp Business ONLY)
        if (sbn.packageName != settings.jarvisTargetPackage) return

        // 2. Strict User 0 lock (ignores Xiaomi Dual App / cloned WhatsApp copies in User 999)
        if (sbn.user != Process.myUserHandle()) return

        val notification = sbn.notification ?: return

        // Ignore grouped summary notifications and ongoing call/service banners
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras ?: return

        // Optional: skip group chats
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        if (settings.jarvisIgnoreGroups && isGroup) return

        val sender = extras.getString(Notification.EXTRA_CONVERSATION_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: return
        val incomingText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (incomingText.isEmpty()) return

        // Ignore WhatsApp internal status and call notifications
        val lowerIncoming = incomingText.lowercase()
        if (lowerIncoming in IGNORED_STATUS_TEXTS || NEW_MESSAGES_REGEX.containsMatchIn(incomingText)) {
            return
        }

        // Ignore duplicate re-posted notifications
        val sig = "$incomingText|${sbn.postTime / 3000L}"
        if (lastSeenSignature[sender] == sig) return
        lastSeenSignature[sender] = sig
        pruneCachesIfNeeded()

        // Avoid rapid loops or concurrent double-replies for the same contact
        val now = System.currentTimeMillis()
        val prev = lastReplyTimeBySender[sender] ?: 0L
        if (now - prev < COOLDOWN_MS) return

        // Locate Android RemoteInput reply action
        val replyPair = findReplyAction(notification) ?: return
        val (replyAction, remoteInput) = replyPair

        if (!inFlightSenders.add(sender)) return

        val assistantName = settings.jarvisName.ifBlank { "Jarvis" }
        val isFirstGreeting = !greetedSenders.contains(sender)
        val customNote = settings.jarvisRules

        val submitted = runCatching {
            worker.execute {
                try {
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
                            lastReplyTimeBySender[sender] = System.currentTimeMillis()
                            greetedSenders.add(sender)
                            JarvisLog.add(sender, incomingText, replyText)
                        }
                    }
                } finally {
                    inFlightSenders.remove(sender)
                }
            }
        }
        if (submitted.isFailure) {
            inFlightSenders.remove(sender)
        }
    }

    private fun pruneCachesIfNeeded() {
        val cutoff = System.currentTimeMillis() - 3_600_000L
        if (lastReplyTimeBySender.size > MAX_TRACKED_SENDERS) {
            lastReplyTimeBySender.entries.removeIf { it.value < cutoff }
            if (lastReplyTimeBySender.size > MAX_TRACKED_SENDERS) {
                lastReplyTimeBySender.clear()
            }
        }
        if (lastSeenSignature.size > MAX_TRACKED_SENDERS) {
            lastSeenSignature.clear()
        }
        if (greetedSenders.size > MAX_TRACKED_SENDERS * 2) {
            greetedSenders.clear()
        }
    }

    private fun generateJarvisReply(
        assistantName: String,
        sender: String,
        incomingText: String,
        isFirstGreeting: Boolean,
        customRules: String
    ): String {
        val businessContext = BusinessKnowledge.retrieveContext(
            incomingText,
            maxChunks = 3,
            strictForGeneralChat = false
        )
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
            .replace(CLOSED_THINK_REGEX, "")
            .replace(UNCLOSED_THINK_REGEX, "")
            .replace(STOP_TOKEN_REGEX, "")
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
