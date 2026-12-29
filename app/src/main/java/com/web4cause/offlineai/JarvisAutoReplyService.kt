package com.web4cause.offlineai

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * On-device Jarvis Auto-Reply Assistant for WhatsApp Business.
 *
 * - Strictly locks to the selected WhatsApp package (default: com.whatsapp.w4b)
 *   AND the primary Android user profile (Process.myUserHandle() == User 0),
 *   so Xiaomi MIUI/HyperOS Dual App clones (User 999) are completely ignored.
 * - "Human First" delayed takeover (default 60s): waits for you to answer first;
 *   cancels automatically if you open/read the chat, reply yourself, or dismiss it.
 * - Message batching: combines rapid consecutive messages into one smart reply.
 * - Per-contact multi-turn memory + topic tracking for natural follow-up answers.
 * - Auto-pause when you jump into a chat so Jarvis never talks over you.
 */
class JarvisAutoReplyService : NotificationListenerService() {

    private class PendingConversation(
        val sender: String,
        val notificationKey: String,
        val bufferedMessages: MutableList<String>,
        var replyAction: Notification.Action,
        var remoteInput: RemoteInput,
        var fireAtMs: Long,
        var scheduledFuture: ScheduledFuture<*>? = null
    )

    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val lastReplyTimeBySender = ConcurrentHashMap<String, Long>()
    private val lastSeenSignature = ConcurrentHashMap<String, String>()
    private val greetedSenders = ConcurrentHashMap.newKeySet<String>()
    private val inFlightSenders = ConcurrentHashMap.newKeySet<String>()
    private val pausedUntilBySender = ConcurrentHashMap<String, Long>()
    private val pendingBySender = ConcurrentHashMap<String, PendingConversation>()
    private val keyToSender = ConcurrentHashMap<String, String>()
    private val historyBySender = ConcurrentHashMap<String, ArrayDeque<ChatMessage>>()
    private val lastTopicBySender = ConcurrentHashMap<String, String>()

    companion object {
        const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
        const val PKG_WHATSAPP_NORMAL = "com.whatsapp"
        private const val COOLDOWN_MS = 8_000L
        private const val SELF_REPLY_SUPPRESS_WINDOW_MS = 5_000L
        private const val BATCH_GRACE_MS = 8_000L
        private const val MAX_BUFFERED_MESSAGES = 5
        private const val MAX_BUFFERED_CHARS = 600
        private const val MAX_TURNS_PER_SENDER = 8
        private const val MAX_TRACKED_SENDERS = 200
        private val NEW_MESSAGES_REGEX = Regex("""^\d+\s+new\s+messages?\b""", RegexOption.IGNORE_CASE)
        private val CLOSED_THINK_REGEX = Regex("<think>.*?</think>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val UNCLOSED_THINK_REGEX = Regex("<think>.*$", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val STOP_TOKEN_REGEX = Regex("""</think>|<end_of_turn>|<\|end_of_turn\|>|<\|im_end\|>|<\|eot_id\|>|<\|endoftext\|>|<\|end\|>|</s>""")
        private val MEDIA_HINT_REGEX = Regex(
            """^(?:[📷🎥🎤📄🎵🎭🖼️📎]\s*)?(?:photo|image|video|voice message|audio|document|sticker|gif|contact card|location)(?:\s+\(\d+:\d+\))?$""",
            RegexOption.IGNORE_CASE
        )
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

        @Volatile
        private var activeInstance: JarvisAutoReplyService? = null

        fun pendingCount(): Int = activeInstance?.pendingBySender?.size ?: 0

        fun activePausedCount(): Int {
            val svc = activeInstance ?: return 0
            val now = System.currentTimeMillis()
            return svc.pausedUntilBySender.values.count { it > now }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        JarvisLog.init(filesDir)
        lastTopicBySender.putAll(JarvisStore.loadTopics(filesDir))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        runCatching { handleNotification(sbn) }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        runCatching { handleNotificationRemoved(sbn, reason) }
    }

    private fun handleNotificationRemoved(sbn: StatusBarNotification?, reason: Int) {
        sbn ?: return
        val settings = AppSettings(this)
        if (sbn.packageName != settings.jarvisTargetPackage) return
        if (sbn.user != Process.myUserHandle()) return

        val sender = keyToSender.remove(sbn.key) ?: return
        val now = System.currentTimeMillis()

        // Ignore removals triggered by Jarvis's own direct reply.
        val lastJarvisReply = lastReplyTimeBySender[sender] ?: 0L
        if (now - lastJarvisReply < SELF_REPLY_SUPPRESS_WINDOW_MS) return

        // Cancel pending takeover if user opened/read the chat or dismissed the notification.
        cancelPending(sender)

        if (reason == REASON_CLICK || reason == REASON_APP_CANCEL) {
            val pauseMs = settings.jarvisPauseMinutes.toLong() * 60_000L
            pausedUntilBySender[sender] = now + pauseMs
        }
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

        val now = System.currentTimeMillis()

        // Respect quiet hours / active schedule (e.g. only 21:00 -> 09:00)
        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (!JarvisStore.isWithinSchedule(
                settings.jarvisScheduleEnabled,
                settings.jarvisScheduleStartHour,
                settings.jarvisScheduleEndHour,
                currentHour
            )
        ) {
            return
        }

        // Respect VIP / family contact blocklist
        if (JarvisStore.isBlocked(filesDir, sender)) return

        // Detect when the user themselves just replied from the notification shade.
        if (isLatestMessageFromSelf(extras)) {
            val lastJarvisReply = lastReplyTimeBySender[sender] ?: 0L
            if (now - lastJarvisReply >= SELF_REPLY_SUPPRESS_WINDOW_MS) {
                cancelPending(sender)
                pausedUntilBySender[sender] = now + settings.jarvisPauseMinutes.toLong() * 60_000L
            }
            return
        }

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

        // Respect human-takeover pause when user recently joined this chat.
        val pausedUntil = pausedUntilBySender[sender] ?: 0L
        if (now < pausedUntil) {
            return
        }

        // Avoid rapid loops right after Jarvis replied.
        val prev = lastReplyTimeBySender[sender] ?: 0L
        if (now - prev < COOLDOWN_MS) return

        // Locate Android RemoteInput reply action
        val replyPair = findReplyAction(notification) ?: return
        val (replyAction, remoteInput) = replyPair

        keyToSender[sbn.key] = sender

        val delayMs = settings.jarvisDelaySeconds.toLong() * 1000L

        synchronized(pendingBySender) {
            val existing = pendingBySender[sender]
            if (existing != null) {
                // Batch rapid consecutive messages from the same sender into one thoughtful reply.
                val lastBuffered = existing.bufferedMessages.lastOrNull()
                if (!incomingText.equals(lastBuffered, ignoreCase = true) &&
                    existing.bufferedMessages.size < MAX_BUFFERED_MESSAGES
                ) {
                    existing.bufferedMessages.add(incomingText)
                }
                existing.replyAction = replyAction
                existing.remoteInput = remoteInput

                // If timer is almost up (< 8s left), extend briefly so we don't cut them off mid-thought.
                val remaining = existing.fireAtMs - now
                if (delayMs > 0L && remaining < BATCH_GRACE_MS) {
                    existing.scheduledFuture?.cancel(false)
                    existing.fireAtMs = now + BATCH_GRACE_MS
                    existing.scheduledFuture = scheduleReplyTask(sender, BATCH_GRACE_MS)
                }
                return
            }

            if (inFlightSenders.contains(sender)) return

            val pending = PendingConversation(
                sender = sender,
                notificationKey = sbn.key,
                bufferedMessages = mutableListOf(incomingText),
                replyAction = replyAction,
                remoteInput = remoteInput,
                fireAtMs = now + delayMs
            )
            pendingBySender[sender] = pending
            pending.scheduledFuture = scheduleReplyTask(sender, delayMs)
        }
    }

    private fun scheduleReplyTask(sender: String, delayMs: Long): ScheduledFuture<*>? {
        return runCatching {
            scheduler.schedule({ processPendingReply(sender) }, delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        }.onFailure {
            synchronized(pendingBySender) { pendingBySender.remove(sender) }
        }.getOrNull()
    }

    private fun cancelPending(sender: String) {
        synchronized(pendingBySender) {
            pendingBySender.remove(sender)?.scheduledFuture?.cancel(false)
        }
    }

    private fun processPendingReply(sender: String) {
        val settings = AppSettings(this)
        if (!settings.jarvisEnabled) {
            cancelPending(sender)
            return
        }

        val now = System.currentTimeMillis()
        if (now < (pausedUntilBySender[sender] ?: 0L)) {
            cancelPending(sender)
            return
        }

        val pending = synchronized(pendingBySender) { pendingBySender.remove(sender) } ?: return
        if (!inFlightSenders.add(sender)) return

        try {
            val combinedIncoming = pending.bufferedMessages
                .joinToString("\n")
                .trim()
                .take(MAX_BUFFERED_CHARS)
            if (combinedIncoming.isEmpty()) return

            val assistantName = settings.jarvisName.ifBlank { "Jarvis" }
            val isFirstGreeting = !greetedSenders.contains(sender)
            val isDelayedTakeover = settings.jarvisDelaySeconds > 0
            val customNote = settings.jarvisRules

            val isMediaOnly = MEDIA_HINT_REGEX.matches(combinedIncoming.trim())
            val replyText = if (isMediaOnly) {
                if (!settings.jarvisMediaAckEnabled) return
                val intro = if (isFirstGreeting) "Hi! I'm $assistantName, Sagar Deshmukh's assistant. " else ""
                "${intro}Thanks for sharing! Sagar will review this shortly."
            } else {
                generateJarvisReply(
                    assistantName = assistantName,
                    sender = sender,
                    incomingText = combinedIncoming,
                    isFirstGreeting = isFirstGreeting,
                    isDelayedTakeover = isDelayedTakeover,
                    customRules = customNote
                )
            }
            if (replyText.isNotBlank()) {
                val sent = sendDirectReply(pending.replyAction, pending.remoteInput, replyText)
                if (sent) {
                    lastReplyTimeBySender[sender] = System.currentTimeMillis()
                    greetedSenders.add(sender)
                    recordConversationTurn(sender, combinedIncoming, replyText)
                    val detectedTopic = BusinessKnowledge.detectTopic(combinedIncoming)
                        ?: if (isMediaOnly) "media" else lastTopicBySender[sender] ?: "general"
                    if (detectedTopic != "media" && detectedTopic != "general") {
                        lastTopicBySender[sender] = detectedTopic
                        JarvisStore.saveTopic(filesDir, sender, detectedTopic)
                    }
                    val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
                    JarvisStore.recordLead(
                        filesDir,
                        JarvisLead(ts, sender, detectedTopic, combinedIncoming.replace('\n', ' '), replyText)
                    )
                    JarvisLog.add(sender, combinedIncoming.replace('\n', ' '), replyText)
                }
            }
        } finally {
            inFlightSenders.remove(sender)
        }
    }

    /**
     * Checks MessagingStyle EXTRA_MESSAGES bundle (when present) to see whether
     * the latest message came from the user themselves (person == null or matches selfDisplayName).
     */
    @Suppress("DEPRECATION")
    private fun isLatestMessageFromSelf(extras: Bundle): Boolean = runCatching {
        val raw = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return false
        if (raw.isEmpty()) return false
        val lastBundle = raw.last() as? Bundle ?: return false
        val msgSender = lastBundle.getCharSequence("sender")?.toString()?.trim()
        val selfName = extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()?.trim()
        val hasSenderPerson = lastBundle.containsKey("sender_person") && lastBundle.get("sender_person") == null
        when {
            hasSenderPerson -> true
            !selfName.isNullOrEmpty() && !msgSender.isNullOrEmpty() && msgSender.equals(selfName, true) -> true
            else -> false
        }
    }.getOrDefault(false)

    private fun recordConversationTurn(sender: String, userText: String, assistantText: String) {
        val deque = historyBySender.computeIfAbsent(sender) { ArrayDeque() }
        synchronized(deque) {
            deque.addLast(ChatMessage(text = userText, isUser = true))
            deque.addLast(ChatMessage(text = assistantText, isUser = false))
            while (deque.size > MAX_TURNS_PER_SENDER) {
                deque.removeFirst()
            }
        }
    }

    private fun getConversationHistory(sender: String): List<ChatMessage> {
        val deque = historyBySender[sender] ?: return emptyList()
        return synchronized(deque) { deque.toList() }
    }

    private fun pruneCachesIfNeeded() {
        val now = System.currentTimeMillis()
        val cutoff = now - 3_600_000L
        if (pausedUntilBySender.size > MAX_TRACKED_SENDERS) {
            pausedUntilBySender.entries.removeIf { it.value < now }
        }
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
        if (historyBySender.size > MAX_TRACKED_SENDERS) {
            historyBySender.clear()
            lastTopicBySender.clear()
        }
        if (keyToSender.size > MAX_TRACKED_SENDERS * 2) {
            keyToSender.clear()
        }
    }

    private fun generateJarvisReply(
        assistantName: String,
        sender: String,
        incomingText: String,
        isFirstGreeting: Boolean,
        isDelayedTakeover: Boolean,
        customRules: String
    ): String {
        val previousTopic = lastTopicBySender[sender]
        val customFaqs = JarvisStore.loadFaqs(filesDir)
        val businessContext = BusinessKnowledge.retrieveContext(
            incomingText,
            maxChunks = 3,
            strictForGeneralChat = false,
            customFaqs = customFaqs
        )
        val engine = EngineHolder.engine
        if (!engine.isModelLoaded()) {
            return BusinessKnowledge.quickFallbackReply(
                query = incomingText,
                assistantName = assistantName,
                includeIntro = isFirstGreeting,
                previousTopic = previousTopic,
                isDelayedTakeover = isDelayedTakeover,
                customFaqs = customFaqs
            )
        }

        val systemInstruction = buildString {
            append("You are $assistantName, Sagar Deshmukh's polite personal assistant replying on WhatsApp Business. ")
            if (isFirstGreeting) {
                if (isDelayedTakeover) {
                    append("Start briefly with: \"Hi! I'm $assistantName, Sagar Deshmukh's assistant — Sagar is away right now, so I'm helping in the meantime.\" ")
                } else {
                    append("Start by introducing yourself briefly as $assistantName, Sagar Deshmukh's assistant. ")
                }
            } else {
                append("Continue the conversation naturally without re-introducing yourself. ")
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
            append("WhatsApp message from $sender:\n$incomingText")
        }

        val priorTurns = getConversationHistory(sender)
        val turns = buildList {
            addAll(priorTurns)
            add(ChatMessage(text = promptBody, isUser = true))
        }

        val config = GenerationConfig(
            temperature = 0.45f,
            maxTokens = 140,
            systemPrompt = systemInstruction
        )

        val sb = StringBuilder()
        val res = engine.generateStream(
            history = turns,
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
            BusinessKnowledge.quickFallbackReply(
                query = incomingText,
                assistantName = assistantName,
                includeIntro = isFirstGreeting,
                previousTopic = previousTopic,
                isDelayedTakeover = isDelayedTakeover,
                customFaqs = customFaqs
            )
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
        synchronized(pendingBySender) {
            pendingBySender.values.forEach { it.scheduledFuture?.cancel(false) }
            pendingBySender.clear()
        }
        scheduler.shutdownNow()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }
}
