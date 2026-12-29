package com.web4cause.offlineai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class CustomFaqItem(
    val keywords: List<String>,
    val answer: String
)

data class JarvisLead(
    val timestamp: String,
    val sender: String,
    val topic: String,
    val incoming: String,
    val reply: String
)

/**
 * Persistent local store for Jarvis:
 * - Editable custom business FAQs (no APK rebuild needed)
 * - Contact blocklist (never auto-reply to VIP/family contacts)
 * - Active schedule helper (supports overnight windows like 21 -> 9)
 * - Persistent reply log & per-contact topic continuity
 */
object JarvisStore {
    private const val FILE_NAME = "jarvis_data.json"
    private const val MAX_LOG_ITEMS = 30
    private const val MAX_LEADS = 100
    private const val MAX_TOPICS = 200
    private val lock = Any()

    private fun readRoot(filesDir: File): JSONObject = synchronized(lock) {
        runCatching {
            val file = File(filesDir, FILE_NAME)
            if (!file.exists()) JSONObject() else JSONObject(file.readText(Charsets.UTF_8))
        }.getOrDefault(JSONObject())
    }

    private fun writeRoot(filesDir: File, root: JSONObject) = synchronized(lock) {
        runCatching {
            val file = File(filesDir, FILE_NAME)
            val temp = File(filesDir, "$FILE_NAME.tmp")
            temp.writeText(root.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                if (file.exists()) file.delete()
                temp.renameTo(file)
            }
        }
    }

    // ---------- Custom Business FAQs ----------

    fun loadFaqs(filesDir: File): MutableList<CustomFaqItem> {
        val arr = readRoot(filesDir).optJSONArray("faqs") ?: return mutableListOf()
        val out = mutableListOf<CustomFaqItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val kwArr = obj.optJSONArray("keywords") ?: JSONArray()
            val keywords = buildList {
                for (j in 0 until kwArr.length()) {
                    val kw = kwArr.optString(j, "").trim()
                    if (kw.isNotEmpty()) add(kw)
                }
            }
            val answer = obj.optString("answer", "").trim()
            if (keywords.isNotEmpty() && answer.isNotEmpty()) {
                out.add(CustomFaqItem(keywords, answer))
            }
        }
        return out
    }

    fun saveFaqs(filesDir: File, faqs: List<CustomFaqItem>) = synchronized(lock) {
        val root = readRoot(filesDir)
        val arr = JSONArray()
        for (item in faqs) {
            val kwArr = JSONArray()
            item.keywords.forEach { kwArr.put(it.trim()) }
            arr.put(JSONObject().put("keywords", kwArr).put("answer", item.answer.trim()))
        }
        root.put("faqs", arr)
        writeRoot(filesDir, root)
    }

    fun addFaq(filesDir: File, keywordsCsv: String, answer: String): Boolean = synchronized(lock) {
        val kws = keywordsCsv.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val cleanAnswer = answer.trim()
        if (kws.isEmpty() || cleanAnswer.isEmpty()) return false
        val list = loadFaqs(filesDir)
        list.add(0, CustomFaqItem(kws, cleanAnswer))
        saveFaqs(filesDir, list)
        return true
    }

    // ---------- Blocklist ----------

    fun loadBlocklist(filesDir: File): MutableList<String> {
        val arr = readRoot(filesDir).optJSONArray("blocklist") ?: return mutableListOf()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val entry = arr.optString(i, "").trim()
            if (entry.isNotEmpty()) out.add(entry)
        }
        return out
    }

    fun saveBlocklist(filesDir: File, entries: List<String>) = synchronized(lock) {
        val root = readRoot(filesDir)
        val arr = JSONArray()
        entries.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase(Locale.US) }.forEach {
            arr.put(it)
        }
        root.put("blocklist", arr)
        writeRoot(filesDir, root)
    }

    fun isBlocked(filesDir: File, sender: String): Boolean {
        val lowerSender = sender.trim().lowercase(Locale.US)
        if (lowerSender.isEmpty()) return false
        return loadBlocklist(filesDir).any { blocked ->
            val needle = blocked.lowercase(Locale.US)
            needle.isNotEmpty() && lowerSender.contains(needle)
        }
    }

    // ---------- Active Schedule Helper ----------

    /**
     * Returns true if Jarvis is allowed to reply at [currentHour] (0..23).
     * Handles both daytime (e.g. 9..18) and overnight (e.g. 21..9) ranges.
     */
    fun isWithinSchedule(enabled: Boolean, startHour: Int, endHour: Int, currentHour: Int): Boolean {
        if (!enabled) return true
        val start = startHour.coerceIn(0, 23)
        val end = endHour.coerceIn(0, 23)
        val hour = currentHour.coerceIn(0, 23)
        return if (start == end) {
            true
        } else if (start < end) {
            hour in start until end
        } else {
            hour >= start || hour < end
        }
    }

    // ---------- Persistent Reply Log ----------

    fun loadLog(filesDir: File): List<String> {
        val arr = readRoot(filesDir).optJSONArray("log") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "")
                if (item.isNotEmpty()) add(item)
            }
        }
    }

    fun saveLog(filesDir: File, entries: List<String>) = synchronized(lock) {
        val root = readRoot(filesDir)
        val arr = JSONArray()
        entries.take(MAX_LOG_ITEMS).forEach { arr.put(it) }
        root.put("log", arr)
        writeRoot(filesDir, root)
    }

    // ---------- Persistent Per-Contact Topics ----------

    fun loadTopics(filesDir: File): MutableMap<String, String> {
        val obj = readRoot(filesDir).optJSONObject("topics") ?: return mutableMapOf()
        val out = mutableMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optString(k, "").trim()
            if (v.isNotEmpty()) out[k] = v
        }
        return out
    }

    fun saveTopic(filesDir: File, sender: String, topic: String) = synchronized(lock) {
        val root = readRoot(filesDir)
        val obj = root.optJSONObject("topics") ?: JSONObject()
        if (obj.length() > MAX_TOPICS) {
            root.put("topics", JSONObject().put(sender, topic))
        } else {
            obj.put(sender, topic)
            root.put("topics", obj)
        }
        writeRoot(filesDir, root)
    }

    // ---------- Lead Tracking & Excel Rows ----------

    fun recordLead(filesDir: File, lead: JarvisLead) = synchronized(lock) {
        val root = readRoot(filesDir)
        val existing = root.optJSONArray("leads") ?: JSONArray()
        val next = JSONArray()
        next.put(
            JSONObject()
                .put("timestamp", lead.timestamp)
                .put("sender", lead.sender)
                .put("topic", lead.topic)
                .put("incoming", lead.incoming.take(200))
                .put("reply", lead.reply.take(300))
        )
        for (i in 0 until minOf(existing.length(), MAX_LEADS - 1)) {
            next.put(existing.get(i))
        }
        root.put("leads", next)
        writeRoot(filesDir, root)
    }

    fun loadLeads(filesDir: File): List<JarvisLead> {
        val arr = readRoot(filesDir).optJSONArray("leads") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    JarvisLead(
                        timestamp = o.optString("timestamp"),
                        sender = o.optString("sender", "Unknown"),
                        topic = o.optString("topic", "general"),
                        incoming = o.optString("incoming"),
                        reply = o.optString("reply")
                    )
                )
            }
        }
    }

    fun buildLeadsSummary(leads: List<JarvisLead>): String {
        if (leads.isEmpty()) return "No WhatsApp Business leads recorded yet."
        val grouped = leads.groupBy { it.sender }
        return buildString {
            append("${grouped.size} unique contact(s) • ${leads.size} message(s)\n\n")
            for ((sender, items) in grouped) {
                val latest = items.first()
                append("• $sender (${items.size} msg, topic: ${latest.topic})\n")
                append("  Last (${latest.timestamp}): \"${latest.incoming.take(80)}\"\n\n")
            }
        }.trim()
    }

    fun leadsToExcelRows(leads: List<JarvisLead>): List<List<String>> {
        val rows = mutableListOf(listOf("Time", "Contact", "Topic", "Incoming Message", "Jarvis Reply"))
        for (lead in leads) {
            rows.add(listOf(lead.timestamp, lead.sender, lead.topic, lead.incoming, lead.reply))
        }
        return rows
    }

    // ---------- Portable Backup / Restore JSON ----------

    fun exportBackupJson(filesDir: File): String {
        val faqs = loadFaqs(filesDir)
        val blocklist = loadBlocklist(filesDir)
        val faqArr = JSONArray()
        faqs.forEach { f ->
            val kwArr = JSONArray()
            f.keywords.forEach { kwArr.put(it) }
            faqArr.put(JSONObject().put("keywords", kwArr).put("answer", f.answer))
        }
        val blArr = JSONArray()
        blocklist.forEach { blArr.put(it) }
        return JSONObject()
            .put("app", "Offline Ai by web4cause.com")
            .put("faqs", faqArr)
            .put("blocklist", blArr)
            .toString(2)
    }

    fun importBackupJson(filesDir: File, jsonText: String): Result<Pair<Int, Int>> = runCatching {
        val obj = JSONObject(jsonText)
        val faqArr = obj.optJSONArray("faqs") ?: JSONArray()
        val blArr = obj.optJSONArray("blocklist") ?: JSONArray()
        val faqs = mutableListOf<CustomFaqItem>()
        for (i in 0 until faqArr.length()) {
            val fo = faqArr.optJSONObject(i) ?: continue
            val kwArr = fo.optJSONArray("keywords") ?: continue
            val kws = buildList {
                for (j in 0 until kwArr.length()) {
                    val kw = kwArr.optString(j).trim()
                    if (kw.isNotEmpty()) add(kw)
                }
            }
            val ans = fo.optString("answer").trim()
            if (kws.isNotEmpty() && ans.isNotEmpty()) faqs.add(CustomFaqItem(kws, ans))
        }
        val bl = buildList {
            for (i in 0 until blArr.length()) {
                val entry = blArr.optString(i).trim()
                if (entry.isNotEmpty()) add(entry)
            }
        }
        saveFaqs(filesDir, faqs)
        saveBlocklist(filesDir, bl)
        faqs.size to bl.size
    }
}
