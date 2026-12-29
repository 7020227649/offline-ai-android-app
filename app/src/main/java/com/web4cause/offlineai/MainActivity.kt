package com.web4cause.offlineai

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.SimpleItemAnimator
import com.web4cause.offlineai.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: AppSettings
    private val messages = mutableListOf<ChatMessage>()
    private val conversationHistory = mutableListOf<ChatMessage>()
    private var currentThread = ChatThread()
    private lateinit var adapter: ChatAdapter
    private val engine get() = EngineHolder.engine
    private var isBusy = false
    private var isGenerating = false
    private var stopRequested = false
    private var pendingImage: ProcessedImage? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lastSpeedText: String? = null
    private var activeCapabilities: ModelCapabilities = ModelCapabilities()
    private var sessionUnlocked = false

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val MAX_CONTEXT_TURNS = 8
    }

    private val pickModelLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                copyAndLoadModel(uri)
            }
        }

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                attachImage(uri)
            }
        }

    private val pickDocLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                indexDocument(uri)
            }
        }

    private val voiceInputLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                if (!spoken.isNullOrEmpty()) {
                    binding.messageInput.setText(spoken)
                    sendMessage()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        val savedTheme = getSharedPreferences("offline_ai_prefs", Context.MODE_PRIVATE)
            .getString("theme_mode", AppSettings.THEME_DARK) ?: AppSettings.THEME_DARK
        applyThemeMode(savedTheme)
        CrashLogger.install(filesDir)
        setTheme(R.style.Theme_OfflineAi)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        settings = AppSettings(this)
        JarvisLog.init(filesDir)

        showLastCrashIfAny()

        adapter = ChatAdapter(
            messages = messages,
            onRunHtml = { block -> launchHtmlPreview(block) },
            onCopyCode = { block ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Code", block.code))
                Toast.makeText(this, "Code copied!", Toast.LENGTH_SHORT).show()
            },
            onSaveCode = { block -> saveCodeBlockToDownloads(block) },
            onMessageLongClick = { message, position ->
                showMessageActions(message, position)
            }
        )
        binding.chatRecyclerView.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        (binding.chatRecyclerView.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.chatRecyclerView.adapter = adapter

        updateWebToggleUi()
        updateThinkToggleUi()
        updateAutoSpeakUi()
        updateApiBridgeUi()
        initTextToSpeech()
        loadSavedChatHistory()
        autoLoadLastModel()
        if (settings.jarvisAlwaysOnEnabled && !JarvisForegroundService.isRunning()) {
            JarvisForegroundService.start(this)
        }
        maybeAuthenticateAppLock()
        handleIncomingIntent(intent)
        maybeShowOnboarding()

        binding.chatsButton.setOnClickListener {
            if (!isBusy) showChatsDialog()
        }

        binding.modelsButton.setOnClickListener {
            if (!isBusy) showModelsDialog()
        }

        binding.loadModelButton.setOnClickListener {
            if (!isBusy) pickModelLauncher.launch(arrayOf("*/*"))
        }

        binding.settingsButton.setOnClickListener {
            if (!isBusy) showSettingsDialog()
        }

        binding.clearChatButton.setOnClickListener {
            if (!isBusy) {
                clearPendingImage(deleteFile = true)
                conversationHistory.clear()
                currentThread.messages.clear()
                currentThread.title = "New Chat"
                ChatThreadStore.saveOrUpdate(filesDir, currentThread)
                adapter.clear()
                ImageAttachmentHelper.clearCache()
                addSystemNotice(getString(R.string.welcome_message))
                binding.quickPromptsBar.visibility = View.VISIBLE
            }
        }

        val quickClick = View.OnClickListener { v ->
            val label = (v as? Button)?.text?.toString().orEmpty()
            if (label.isNotEmpty() && !isBusy && !isGenerating) {
                sendMessage(overrideText = label)
            }
        }
        binding.quickPrompt1.setOnClickListener(quickClick)
        binding.quickPrompt2.setOnClickListener(quickClick)
        binding.quickPrompt3.setOnClickListener(quickClick)
        binding.quickPrompt4.setOnClickListener(quickClick)

        binding.attachImageButton.setOnClickListener {
            if (!isBusy) pickImageLauncher.launch("image/*")
        }

        binding.docsButton.setOnClickListener {
            if (!isBusy) showDocsDialog()
        }

        binding.memoryButton.setOnClickListener {
            if (!isBusy) showMemoryDialog()
        }

        binding.thinkToggleButton.setOnClickListener {
            settings.thinkModeEnabled = !settings.thinkModeEnabled
            updateThinkToggleUi()
        }

        binding.voiceButton.setOnClickListener {
            if (!isBusy && !isGenerating) launchVoiceInput()
        }

        binding.autoSpeakToggleButton.setOnClickListener {
            settings.autoSpeakEnabled = !settings.autoSpeakEnabled
            updateAutoSpeakUi()
        }

        binding.removeAttachmentButton.setOnClickListener {
            clearPendingImage(deleteFile = true)
        }

        binding.webSearchToggleButton.setOnClickListener {
            settings.webSearchEnabled = !settings.webSearchEnabled
            updateWebToggleUi()
        }

        binding.mindMapButton.setOnClickListener {
            if (!isBusy) {
                startActivity(Intent(this, MindMapActivity::class.java))
            }
        }

        binding.pptButton.setOnClickListener {
            if (!isBusy) {
                startActivity(Intent(this, PresentationActivity::class.java))
            }
        }

        binding.apiBridgeButton.setOnClickListener {
            startActivity(Intent(this, PicoClawActivity::class.java))
        }

        binding.sendButton.setOnClickListener {
            if (isGenerating) {
                requestStopGeneration()
            } else {
                sendMessage()
            }
        }

        binding.messageInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                if (!isGenerating) sendMessage()
                true
            } else {
                false
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        incoming ?: return
        if (incoming.getBooleanExtra(OfflineAiWidgetProvider.EXTRA_START_VOICE, false)) {
            incoming.removeExtra(OfflineAiWidgetProvider.EXTRA_START_VOICE)
            if (!isBusy && !isGenerating) launchVoiceInput()
            return
        }
        if (incoming.action != Intent.ACTION_SEND) return
        val mime = incoming.type.orEmpty().lowercase(Locale.US)
        when {
            mime.startsWith("image/") -> {
                @Suppress("DEPRECATION")
                val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: return
                attachImage(uri)
            }
            mime == "application/pdf" ||
                mime.contains("wordprocessingml") ||
                mime.contains("spreadsheetml") -> {
                @Suppress("DEPRECATION")
                val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: return
                indexDocument(uri)
            }
            mime.startsWith("text/") -> {
                val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)?.trim()
                if (!sharedText.isNullOrEmpty()) {
                    binding.messageInput.setText(sharedText)
                    binding.messageInput.setSelection(sharedText.length)
                    Toast.makeText(this, "Shared text ready — tap Send!", Toast.LENGTH_SHORT).show()
                } else {
                    @Suppress("DEPRECATION")
                    val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    if (uri != null) indexDocument(uri)
                }
            }
        }
    }

    private fun canUseAppLock(): Boolean {
        val mgr = androidx.biometric.BiometricManager.from(this)
        val allowed = androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
            androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
        return mgr.canAuthenticate(allowed) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
    }

    private fun maybeAuthenticateAppLock() {
        if (!settings.appLockEnabled || sessionUnlocked) return
        if (!canUseAppLock()) {
            sessionUnlocked = true
            return
        }
        val executor = androidx.core.content.ContextCompat.getMainExecutor(this)
        val prompt = androidx.biometric.BiometricPrompt(
            this,
            executor,
            object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                    sessionUnlocked = true
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    Toast.makeText(this@MainActivity, "Unlock required: $errString", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        )
        val info = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Offline Ai")
            .setSubtitle("Verify to view private chats & documents")
            .setAllowedAuthenticators(
                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        runCatching { prompt.authenticate(info) }.onFailure { sessionUnlocked = true }
    }

    private fun updateWebToggleUi() {
        val enabled = settings.webSearchEnabled
        binding.webSearchToggleButton.text = getString(
            if (enabled) R.string.web_search_on else R.string.web_search_off
        )
        binding.webSearchToggleButton.setBackgroundResource(
            if (enabled) R.drawable.bg_pill_chip_active else R.drawable.bg_pill_chip
        )
        binding.webSearchToggleButton.alpha = if (enabled) 1.0f else 0.78f
    }

    private fun updateThinkToggleUi() {
        val enabled = settings.thinkModeEnabled
        binding.thinkToggleButton.text = getString(
            if (enabled) R.string.think_on else R.string.think_off
        )
        binding.thinkToggleButton.setBackgroundResource(
            if (enabled) R.drawable.bg_pill_chip_active else R.drawable.bg_pill_chip
        )
        binding.thinkToggleButton.alpha = if (enabled) 1.0f else 0.78f
    }

    private fun updateAutoSpeakUi() {
        val enabled = settings.autoSpeakEnabled
        binding.autoSpeakToggleButton.text = getString(
            if (enabled) R.string.tts_on else R.string.tts_off
        )
        binding.autoSpeakToggleButton.setBackgroundResource(
            if (enabled) R.drawable.bg_pill_chip_active else R.drawable.bg_pill_chip
        )
        binding.autoSpeakToggleButton.alpha = if (enabled) 1.0f else 0.78f
    }

    private fun updateApiBridgeUi() {
        val active = LocalOpenAiServer.isRunning()
        binding.apiBridgeButton.text = getString(
            if (active) R.string.api_bridge_on else R.string.api_bridge_off
        )
        binding.apiBridgeButton.setBackgroundResource(
            if (active) R.drawable.bg_pill_chip_active else R.drawable.bg_pill_chip
        )
    }

    private fun pulseView(view: View) {
        // No-op: removed press animation for rock-solid Android 10 responsiveness.
    }

    private fun setStatusDotState(colorHex: Int, pulsing: Boolean) {
        val dot = binding.statusDot
        dot.alpha = 1f
        (dot.background as? GradientDrawable)?.setColor(colorHex)
    }

    private fun showLastCrashIfAny() {
        val crash = CrashLogger.consumeLastCrash(filesDir) ?: return
        if (isFinishing || isDestroyed) return
        runCatching {
            AlertDialog.Builder(this)
                .setTitle("Previous crash report")
                .setMessage(crash.take(1500))
                .setPositiveButton("Copy") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Offline Ai Crash", crash))
                    Toast.makeText(this, "Crash log copied", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Dismiss", null)
                .show()
        }
    }

    private fun totalRamGb(): Double {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 4.0
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem / (1024.0 * 1024.0 * 1024.0)
    }

    private fun recommendedContextSize(): Int {
        val totalGb = totalRamGb()
        return when {
            totalGb >= 5.5 -> 2048
            totalGb >= 3.5 -> 1536
            else -> 1024
        }
    }

    private fun initTextToSpeech() {
        runCatching {
            tts = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    applyTtsLanguage()
                    ttsReady = true
                }
            }
        }
    }

    private fun applyTtsLanguage() {
        val tag = settings.voiceLanguageTag
        val locale = if (tag.isNotBlank()) Locale.forLanguageTag(tag) else Locale.getDefault()
        runCatching { tts?.language = locale }
    }

    private fun launchVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            if (settings.voiceLanguageTag.isNotBlank()) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.voiceLanguageTag)
            }
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Offline Ai")
        }
        runCatching {
            voiceInputLauncher.launch(intent)
        }.onFailure {
            Toast.makeText(this, "Voice input is not available on this device.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun speakText(text: String) {
        if (!ttsReady || tts == null) {
            Toast.makeText(this, "Text-to-speech is not ready yet.", Toast.LENGTH_SHORT).show()
            return
        }
        val clean = MarkdownHelper.toPlainAnswer(text)
        if (clean.isEmpty()) return
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "offline_ai_${System.currentTimeMillis()}")
    }

    private fun showChatsDialog() {
        val allThreads = ChatThreadStore.loadAll(filesDir)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val searchInput = EditText(this).apply {
            hint = "Search chats…"
            setSingleLine(true)
        }
        val listView = android.widget.ListView(this)
        var shownThreads = allThreads.toList()
        val listAdapter = android.widget.ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            shownThreads.map { t ->
                val activeMark = if (t.id == currentThread.id) "● " else ""
                "$activeMark${t.title} (${t.messages.size})"
            }.toMutableList()
        )
        listView.adapter = listAdapter

        fun refreshList(query: String) {
            shownThreads = ChatThreadStore.search(filesDir, query)
            listAdapter.clear()
            listAdapter.addAll(shownThreads.map { t ->
                val activeMark = if (t.id == currentThread.id) "● " else ""
                "$activeMark${t.title} (${t.messages.size})"
            })
            listAdapter.notifyDataSetChanged()
        }

        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshList(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        box.addView(searchInput)
        box.addView(listView)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Chats (${allThreads.size})")
            .setView(box)
            .setPositiveButton("+ New Chat") { _, _ ->
                startNewChatThread()
            }
            .setNeutralButton("Export / Pinned") { _, _ ->
                showCurrentThreadExtrasDialog()
            }
            .setNegativeButton("Close", null)
            .create()

        listView.setOnItemClickListener { _, _, pos, _ ->
            val chosen = shownThreads.getOrNull(pos) ?: return@setOnItemClickListener
            dialog.dismiss()
            switchToThread(chosen)
        }

        listView.setOnItemLongClickListener { _, _, pos, _ ->
            val chosen = shownThreads.getOrNull(pos) ?: return@setOnItemLongClickListener true
            AlertDialog.Builder(this)
                .setTitle(chosen.title)
                .setItems(arrayOf("Rename", "Delete")) { _, action ->
                    if (action == 0) {
                        val input = EditText(this).apply {
                            setText(chosen.title)
                            setSelection(chosen.title.length)
                        }
                        AlertDialog.Builder(this)
                            .setTitle("Rename Chat")
                            .setView(input)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ ->
                                val nextTitle = input.text?.toString().orEmpty()
                                ChatThreadStore.rename(filesDir, chosen.id, nextTitle)
                                if (currentThread.id == chosen.id) {
                                    currentThread.title = nextTitle.trim().ifEmpty { currentThread.title }
                                }
                                refreshList(searchInput.text?.toString().orEmpty())
                            }
                            .show()
                    } else {
                        ChatThreadStore.delete(filesDir, chosen.id)
                        if (currentThread.id == chosen.id) {
                            val next = ChatThreadStore.loadAll(filesDir).firstOrNull()
                            if (next != null) switchToThread(next) else startNewChatThread()
                        }
                        refreshList(searchInput.text?.toString().orEmpty())
                    }
                }
                .show()
            true
        }

        dialog.show()
    }

    private fun startNewChatThread() {
        clearPendingImage(deleteFile = true)
        currentThread = ChatThread(title = "New Chat")
        ChatThreadStore.setActiveThreadId(filesDir, currentThread.id)
        conversationHistory.clear()
        adapter.clear()
        addSystemNotice(getString(R.string.welcome_message))
        binding.quickPromptsBar.visibility = View.VISIBLE
    }

    private fun switchToThread(thread: ChatThread) {
        clearPendingImage(deleteFile = true)
        currentThread = thread
        ChatThreadStore.setActiveThreadId(filesDir, thread.id)
        conversationHistory.clear()
        conversationHistory.addAll(thread.messages)
        if (thread.messages.isEmpty()) {
            adapter.clear()
            addSystemNotice(getString(R.string.welcome_message))
            binding.quickPromptsBar.visibility = View.VISIBLE
        } else {
            adapter.replaceAll(thread.messages)
            binding.quickPromptsBar.visibility = View.GONE
            scrollToBottom()
        }
    }

    private fun showCurrentThreadExtrasDialog() {
        AlertDialog.Builder(this)
            .setTitle(currentThread.title)
            .setItems(arrayOf("Export Full Chat (.md)", "Export Full Chat (.docx)", "View Pinned Messages")) { _, which ->
                when (which) {
                    0 -> exportCurrentThreadAsMarkdown()
                    1 -> {
                        val md = ChatThreadStore.exportAsMarkdown(currentThread)
                        exportMessageAsDocx(currentThread.title, md)
                    }
                    2 -> {
                        val pinned = conversationHistory.filter { it.pinned }
                        val body = if (pinned.isEmpty()) {
                            "No pinned messages yet. Long-press any message and tap Pin."
                        } else {
                            pinned.joinToString("\n\n---\n\n") {
                                "${if (it.isUser) "You" else "Offline Ai"}: ${it.text.take(300)}"
                            }
                        }
                        AlertDialog.Builder(this)
                            .setTitle("Pinned Messages (${pinned.size})")
                            .setMessage(body)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun exportCurrentThreadAsMarkdown() {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(cacheDir, "exports").apply { mkdirs() }
                    val slug = currentThread.title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(32).ifEmpty { "chat" }
                    val out = File(dir, "$slug.md")
                    out.writeText(ChatThreadStore.exportAsMarkdown(currentThread), Charsets.UTF_8)
                    out
                }.getOrNull()
            }
            if (isFinishing || isDestroyed) return@launch
            if (file == null) {
                Toast.makeText(this@MainActivity, "Failed to export Markdown", Toast.LENGTH_SHORT).show()
                return@launch
            }
            shareExportedFile(file, "text/markdown", "Share Chat Markdown (.md)")
        }
    }

    private fun showDocsDialog() {
        val docs = LocalRagEngine.listDocuments(filesDir)
        val items = mutableListOf("+ Add File (.docx, .xlsx, .pdf, .txt, .csv, .md)")
        docs.forEach { d ->
            items.add("${d.name} (${d.chunkCount} chunks)")
        }
        if (docs.isNotEmpty()) {
            items.add("Clear all documents")
        }

        AlertDialog.Builder(this)
            .setTitle("Docs / Excel / Google Files")
            .setItems(items.toTypedArray()) { _, which ->
                when {
                    which == 0 -> pickDocLauncher.launch(
                        arrayOf(
                            "text/*",
                            "application/pdf",
                            "application/json",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "*/*"
                        )
                    )
                    docs.isNotEmpty() && which == items.lastIndex -> {
                        LocalRagEngine.clearAll(filesDir)
                        addSystemNotice("Cleared all indexed local documents.")
                    }
                    else -> {
                        val doc = docs[which - 1]
                        AlertDialog.Builder(this)
                            .setTitle("Remove ${doc.name}?")
                            .setMessage("Remove this document from local RAG search?")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Remove") { _, _ ->
                                LocalRagEngine.removeDocument(filesDir, doc.id)
                                addSystemNotice("Removed document: ${doc.name}")
                            }
                            .show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun indexDocument(uri: Uri) {
        setBusy(true)
        binding.statusText.text = getString(R.string.status_reading_doc)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = File(queryDisplayName(uri) ?: "document.txt").name
                    val maxBytes = 10 * 1024 * 1024
                    val bytes = contentResolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            if (out.size() + r > maxBytes) {
                                error("File is too large (max 10 MB).")
                            }
                            out.write(buf, 0, r)
                        }
                        out.toByteArray()
                    } ?: error("Could not read selected file")
                    LocalRagEngine.addDocument(filesDir, name, bytes).getOrThrow()
                }
            }
            if (isFinishing || isDestroyed) return@launch
            result.onSuccess { meta ->
                addSystemNotice("Indexed \"${meta.name}\" (${meta.chunkCount} chunks). Ask questions about it anytime!")
            }.onFailure { err ->
                addSystemNotice("Document error: ${err.message}")
            }
            restoreReadyStatus()
            setBusy(false)
        }
    }

    private fun showMemoryDialog() {
        val facts = UserMemoryStore.loadAll(filesDir)
        val items = mutableListOf("+ Add memory fact")
        items.addAll(facts)
        if (facts.isNotEmpty()) items.add("Clear all memories")

        AlertDialog.Builder(this)
            .setTitle("Long-Term Memory")
            .setItems(items.toTypedArray()) { _, which ->
                when {
                    which == 0 -> {
                        val input = EditText(this).apply {
                            hint = "e.g. I prefer short bullet answers"
                            setPadding(48, 32, 48, 24)
                        }
                        AlertDialog.Builder(this)
                            .setTitle("Remember a fact")
                            .setView(input)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ ->
                                val fact = input.text?.toString()?.trim().orEmpty()
                                if (UserMemoryStore.add(filesDir, fact)) {
                                    addSystemNotice("Remembered: $fact")
                                }
                            }
                            .show()
                    }
                    facts.isNotEmpty() && which == items.lastIndex -> {
                        UserMemoryStore.clearAll(filesDir)
                        addSystemNotice("Cleared all saved memories.")
                    }
                    else -> {
                        val factIdx = which - 1
                        val fact = facts[factIdx]
                        AlertDialog.Builder(this)
                            .setTitle("Forget memory?")
                            .setMessage(fact)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Forget") { _, _ ->
                                UserMemoryStore.removeAt(filesDir, factIdx)
                                addSystemNotice("Forgot: $fact")
                            }
                            .show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun attachImage(uri: Uri) {
        setBusy(true)
        binding.statusText.text = getString(R.string.status_reading_image)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                ImageAttachmentHelper.processImage(this@MainActivity, uri)
            }
            if (isFinishing || isDestroyed) return@launch
            result.onSuccess { processed ->
                clearPendingImage(deleteFile = true)
                pendingImage = processed
                val thumb = ImageAttachmentHelper.decodeThumbnail(processed.savedFile.absolutePath, maxDim = 160)
                binding.attachmentPreviewImage.setImageBitmap(thumb)
                binding.attachmentPreviewLabel.text = if (processed.extractedText.isNotEmpty()) {
                    "Image ready (${processed.width}×${processed.height}) • ${processed.extractedText.length} chars OCR"
                } else {
                    "Image ready (${processed.width}×${processed.height}) • No text detected"
                }
                binding.attachmentPreviewBar.visibility = View.VISIBLE
            }.onFailure { err ->
                addSystemNotice("Could not attach image: ${err.message}")
            }
            restoreReadyStatus()
            setBusy(false)
        }
    }

    private fun clearPendingImage(deleteFile: Boolean) {
        val prev = pendingImage
        pendingImage = null
        binding.attachmentPreviewImage.setImageDrawable(null)
        binding.attachmentPreviewBar.visibility = View.GONE
        if (deleteFile && prev != null) {
            prev.savedFile.delete()
        }
    }

    private fun restoreReadyStatus() {
        val modelName = engine.currentModelName()
        if (modelName != null) {
            val base = getString(R.string.status_ready, modelName)
            binding.statusText.text = if (lastSpeedText != null) "$base • $lastSpeedText" else base
            setStatusDotState(android.graphics.Color.parseColor("#10B981"), pulsing = false)
        } else {
            binding.statusText.text = getString(R.string.status_no_model)
            setStatusDotState(android.graphics.Color.parseColor("#64748B"), pulsing = false)
        }
    }

    private fun autoLoadLastModel() {
        val crashGuardPrefs = getSharedPreferences("offline_ai_guard", Context.MODE_PRIVATE)
        val crashedFile = crashGuardPrefs.getString("pending_load_file", null)
        if (!crashedFile.isNullOrBlank()) {
            // Previous launch crashed/was killed while loading this model; avoid crash loop!
            crashGuardPrefs.edit().remove("pending_load_file").apply()
            addSystemNotice(
                "Skipped auto-loading \"$crashedFile\" because the app closed unexpectedly while loading it. " +
                    "Try a smaller model like SmolLM2-135M or Qwen2.5-0.5B."
            )
            return
        }

        val last = settings.lastModelFile
        val preferred = if (!last.isNullOrBlank()) File(filesDir, last) else null
        val target = when {
            preferred != null && preferred.exists() && preferred.length() >= ModelCatalog.MIN_MODEL_BYTES -> preferred
            else -> ModelCatalog.downloadedFiles(filesDir).firstOrNull()
        }
        if (target != null) {
            loadLocalFile(target)
        }
    }

    private fun maybeShowOnboarding() {
        if (settings.onboardingShown) return
        if (ModelCatalog.downloadedFiles(filesDir).isNotEmpty()) {
            settings.onboardingShown = true
            return
        }
        val recommendedId = ModelCatalog.recommendedModelIdForRamGb(totalRamGb())
        val recSpec = ModelCatalog.builtInModels.firstOrNull { it.id == recommendedId }
            ?: ModelCatalog.builtInModels.first()
        val msg = "Welcome to Offline Ai by web4cause.com!\n\n" +
            "Step 1: Download the best model for your phone:\n" +
            "• ${recSpec.displayName} (~${ModelCatalog.formatBytes(recSpec.approxSizeBytes)})\n\n" +
            "Step 2 (Optional): Open PicoClaw Hub to set up Jarvis WhatsApp Business auto-reply."

        AlertDialog.Builder(this)
            .setTitle("Quick Setup (2 Steps)")
            .setMessage(msg)
            .setPositiveButton("Download Best Model") { _, _ ->
                settings.onboardingShown = true
                downloadModel(recSpec)
            }
            .setNeutralButton("Setup Jarvis") { _, _ ->
                settings.onboardingShown = true
                startActivity(Intent(this, PicoClawActivity::class.java))
            }
            .setNegativeButton("Later") { _, _ ->
                settings.onboardingShown = true
            }
            .show()
    }

    private fun showModelsDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_models, null)
        val summaryText = dialogView.findViewById<TextView>(R.id.storageSummaryText)
        val searchOnlineBtn = dialogView.findViewById<Button>(R.id.searchOnlineModelsButton)
        val benchmarkBtn = dialogView.findViewById<Button>(R.id.benchmarkModelButton)
        val filterBar = dialogView.findViewById<LinearLayout>(R.id.modelFilterBar)
        val container = dialogView.findViewById<LinearLayout>(R.id.modelsContainer)

        val totalBytes = ModelCatalog.totalStorageBytes(filesDir)
        val freeBytes = filesDir.usableSpace
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val ramSummary = if (am != null) {
            "  •  RAM: ${ModelCatalog.formatBytes(memInfo.availMem)} / ${ModelCatalog.formatBytes(memInfo.totalMem)}"
        } else {
            ""
        }
        summaryText.text =
            "Used: ${ModelCatalog.formatBytes(totalBytes)}  •  Free: ${ModelCatalog.formatBytes(freeBytes)}$ramSummary"

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.models_button)
            .setView(dialogView)
            .setNegativeButton("Close", null)
            .create()

        searchOnlineBtn.setOnClickListener {
            dialog.dismiss()
            showOnlineModelSearchDialog()
        }

        benchmarkBtn.setOnClickListener {
            dialog.dismiss()
            runActiveModelBenchmark()
        }

        val activeFile = engine.currentModelName()
        val ramGb = totalRamGb()
        val recommendedId = ModelCatalog.recommendedModelIdForRamGb(ramGb)
        val specs = ModelCatalog.allAvailable(filesDir)

        val filters = listOf("All", "⚡ Fast", "🧠 Think", "💻 Code", "👁 Vision", "📚 RAG")
        var selectedFilter = "All"
        val capsCache = specs.associate { spec ->
            val file = File(filesDir, spec.fileName)
            val isDl = file.exists() && file.length() >= ModelCatalog.MIN_MODEL_BYTES
            val meta = if (isDl) GgufMetadataReader.read(file) else null
            spec.id to ModelCapabilitiesDetector.detect(
                nameOrFile = "${spec.displayName} ${spec.fileName}",
                sizeBytes = if (isDl) file.length() else spec.approxSizeBytes,
                metadata = meta
            )
        }

        fun matchesFilter(spec: ModelSpec): Boolean {
            val caps = capsCache[spec.id] ?: return true
            return when (selectedFilter) {
                "⚡ Fast" -> caps.isFastTier
                "🧠 Think" -> caps.hasNativeThinking
                "💻 Code" -> caps.isCodingSpecialist
                "👁 Vision" -> caps.isVisionCapable
                "📚 RAG" -> caps.isRagStrong
                else -> true
            }
        }

        fun renderModelList() {
            container.removeAllViews()
            val filtered = specs.filter { matchesFilter(it) }
            for (spec in filtered) {
                val itemView = LayoutInflater.from(this).inflate(R.layout.item_model, container, false)
                val nameText = itemView.findViewById<TextView>(R.id.modelNameText)
                val subtitleText = itemView.findViewById<TextView>(R.id.modelSubtitleText)
                val metaText = itemView.findViewById<TextView>(R.id.modelMetaText)
                val primaryBtn = itemView.findViewById<Button>(R.id.modelPrimaryButton)
                val deleteBtn = itemView.findViewById<Button>(R.id.modelDeleteButton)

                val file = File(filesDir, spec.fileName)
                val partFile = ModelDownloader.partialFile(filesDir, spec.fileName)
                val isDownloaded = file.exists() && file.length() >= ModelCatalog.MIN_MODEL_BYTES
                val isPartial = !isDownloaded && partFile.exists() && partFile.length() > 0L
                val isActive = isDownloaded && spec.fileName == activeFile
                val isBestForPhone = spec.id == recommendedId
                val caps = capsCache[spec.id] ?: ModelCapabilities()
                val meta = caps.metadata

                nameText.text = buildString {
                    append(spec.displayName)
                    if (isActive) append("  •  Active")
                    else if (isBestForPhone) append("  ★ Best for phone")
                }
                val metaSummary = meta?.formatSummary().orEmpty()
                subtitleText.text = buildString {
                    append(caps.formatBadges())
                    if (metaSummary.isNotBlank()) append("\nGGUF: $metaSummary")
                    else append("\n${spec.subtitle}")
                }
                val savedBench = settings.getModelBenchmark(spec.fileName)
                val benchSuffix = if (savedBench > 0f) String.format(Locale.US, " • %.1f tok/s", savedBench) else ""
                metaText.text = when {
                    isDownloaded -> "Downloaded • ${ModelCatalog.formatBytes(file.length())}$benchSuffix"
                    isPartial -> {
                        val pct = ((partFile.length() * 100L) / spec.approxSizeBytes.coerceAtLeast(1L)).coerceIn(1, 99)
                        "Paused • ${ModelCatalog.formatBytes(partFile.length())} / ~${ModelCatalog.formatBytes(spec.approxSizeBytes)} ($pct%)"
                    }
                    else -> "Download size • ~${ModelCatalog.formatBytes(spec.approxSizeBytes)}"
                }

                if (isActive) {
                    primaryBtn.text = getString(R.string.loaded_badge)
                    primaryBtn.isEnabled = false
                } else if (isDownloaded) {
                    primaryBtn.text = getString(R.string.load_button)
                    primaryBtn.isEnabled = true
                    primaryBtn.setOnClickListener {
                        dialog.dismiss()
                        loadLocalFile(file)
                    }
                } else if (spec.downloadUrl != null) {
                    primaryBtn.text = if (isPartial) "Resume" else getString(R.string.download_button)
                    primaryBtn.isEnabled = true
                    primaryBtn.setOnClickListener {
                        dialog.dismiss()
                        downloadModel(spec)
                    }
                } else {
                    primaryBtn.visibility = View.GONE
                }

                if (isDownloaded) {
                    deleteBtn.visibility = View.VISIBLE
                    deleteBtn.setOnClickListener {
                        dialog.dismiss()
                        confirmDeleteModel(spec, file, isActive)
                    }
                } else {
                    deleteBtn.visibility = View.GONE
                }

                container.addView(itemView)
            }
        }

        val dpPx = (6 * resources.displayMetrics.density).toInt()
        val padH = (12 * resources.displayMetrics.density).toInt()
        val filterButtons = mutableListOf<Pair<String, Button>>()
        fun updateFilterStyles() {
            for ((label, btn) in filterButtons) {
                btn.setBackgroundResource(
                    if (label == selectedFilter) R.drawable.bg_pill_chip_active else R.drawable.bg_pill_chip
                )
            }
        }
        for (label in filters) {
            val btn = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 11.5f
                setTextColor(getColor(R.color.text_primary))
                setPadding(padH, dpPx, padH, dpPx)
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dpPx }
                setOnClickListener {
                    selectedFilter = label
                    updateFilterStyles()
                    renderModelList()
                }
            }
            filterButtons.add(label to btn)
            filterBar.addView(btn)
        }
        updateFilterStyles()
        renderModelList()

        dialog.show()
    }

    private fun showOnlineModelSearchDialog() {
        val input = EditText(this).apply {
            hint = "e.g. qwen3, llama, gemma, phi, smollm"
            setSingleLine(true)
            setPadding(48, 32, 48, 24)
        }
        AlertDialog.Builder(this)
            .setTitle("Search Hugging Face GGUF")
            .setMessage("Search any new GGUF model released online — no app update needed.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Search") { _, _ ->
                val query = input.text?.toString()?.trim().orEmpty()
                if (query.isNotEmpty()) {
                    runOnlineModelSearch(query)
                }
            }
            .show()
    }

    private fun runOnlineModelSearch(query: String) {
        setBusy(true)
        binding.statusText.text = "Searching Hugging Face for \"$query\"…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { HfModelSearch.searchRepos(query) }
            if (isFinishing || isDestroyed) return@launch
            setBusy(false)
            result.onSuccess { repos ->
                if (repos.isEmpty()) {
                    Toast.makeText(this@MainActivity, "No GGUF models found for \"$query\"", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }
                val labels = repos.map {
                    "${it.id}\n${HfModelSearch.formatDownloads(it.downloads)}  •  ${it.likes} likes"
                }.toTypedArray()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Results for \"$query\"")
                    .setItems(labels) { _, idx ->
                        loadOnlineRepoFiles(repos[idx].id)
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }.onFailure { err ->
                addSystemNotice("Model search failed: ${err.message}")
            }
        }
    }

    private fun loadOnlineRepoFiles(repoId: String) {
        setBusy(true)
        binding.statusText.text = "Fetching files in $repoId…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { HfModelSearch.listGgufFiles(repoId) }
            if (isFinishing || isDestroyed) return@launch
            setBusy(false)
            result.onSuccess { files ->
                if (files.isEmpty()) {
                    Toast.makeText(this@MainActivity, "No standalone .gguf files in $repoId", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }
                val labels = files.map { f ->
                    val tag = if (f.isRecommended) " ★ Recommended" else ""
                    val sizeText = if (f.sizeBytes > 0L) ModelCatalog.formatBytes(f.sizeBytes) else "Unknown size"
                    val warn = if (f.sizeBytes > 2_600_000_000L) " (Large!)" else ""
                    val caps = ModelCapabilitiesDetector.detect(
                        nameOrFile = "$repoId ${f.fileName}",
                        sizeBytes = f.sizeBytes,
                        repoHasMmproj = f.hasVisionProjector
                    )
                    "${f.fileName}\n$sizeText$tag$warn • ${caps.formatBadges()}"
                }.toTypedArray()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(repoId)
                    .setItems(labels) { _, idx ->
                        val chosen = files[idx]
                        val safeFileName = File(chosen.fileName).name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val spec = ModelSpec(
                            id = "hf-${chosen.repoId}-$safeFileName",
                            displayName = safeFileName.removeSuffix(".gguf"),
                            subtitle = "Hugging Face • ${chosen.repoId}",
                            fileName = safeFileName,
                            downloadUrl = chosen.downloadUrl,
                            approxSizeBytes = chosen.sizeBytes.coerceAtLeast(ModelCatalog.MIN_MODEL_BYTES)
                        )
                        downloadModel(spec)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }.onFailure { err ->
                addSystemNotice("Could not load repo files: ${err.message}")
            }
        }
    }

    private fun confirmDeleteModel(spec: ModelSpec, file: File, isActive: Boolean) {
        AlertDialog.Builder(this)
            .setTitle("Delete ${spec.displayName}?")
            .setMessage("This frees ${ModelCatalog.formatBytes(file.length())} of storage on your phone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (isActive) {
                    engine.release()
                    activeCapabilities = ModelCapabilities()
                    lastSpeedText = null
                    JarvisForegroundService.refreshNotification(applicationContext)
                    restoreReadyStatus()
                }
                if (settings.lastModelFile == file.name) {
                    settings.lastModelFile = null
                }
                val deleted = file.delete()
                if (deleted) {
                    addSystemNotice("Deleted model: ${spec.displayName}")
                } else {
                    addSystemNotice("Could not delete ${spec.displayName}")
                }
            }
            .show()
    }

    private fun runActiveModelBenchmark() {
        val modelName = engine.currentModelName()
        if (modelName == null) {
            Toast.makeText(this, "Load a model first to benchmark it.", Toast.LENGTH_SHORT).show()
            return
        }
        if (isBusy || isGenerating) return
        setBusy(true)
        binding.statusText.text = "Benchmarking $modelName…"
        lifecycleScope.launch {
            val chunks = java.util.concurrent.atomic.AtomicInteger(0)
            val start = android.os.SystemClock.uptimeMillis()
            val res = withContext(Dispatchers.IO) {
                engine.generateStream(
                    history = listOf(ChatMessage(text = "Count from 1 to 25 separated by commas.", isUser = true)),
                    config = GenerationConfig(temperature = 0.0f, maxTokens = 48, systemPrompt = "")
                ) { chunks.incrementAndGet() }
            }
            if (isFinishing || isDestroyed) return@launch
            val secs = ((android.os.SystemClock.uptimeMillis() - start) / 1000.0).coerceAtLeast(0.1)
            val tokPerSec = (chunks.get() / secs).toFloat()
            res.onSuccess {
                settings.saveModelBenchmark(modelName, tokPerSec)
                lastSpeedText = String.format(Locale.US, "%.1f tok/s", tokPerSec)
                addSystemNotice(
                    String.format(
                        Locale.US,
                        "Benchmark complete for %s: %.1f tok/s (%d chunks in %.1fs).",
                        modelName,
                        tokPerSec,
                        chunks.get(),
                        secs
                    )
                )
            }.onFailure { err ->
                addSystemNotice("Benchmark failed: ${err.message}")
            }
            setBusy(false)
        }
    }

    private fun showSettingsDialog() {
        val current = settings.loadGenerationConfig()
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)

        val tempLabel = view.findViewById<TextView>(R.id.tempLabel)
        val tempSeekBar = view.findViewById<SeekBar>(R.id.tempSeekBar)
        val maxTokensLabel = view.findViewById<TextView>(R.id.maxTokensLabel)
        val maxTokensSeekBar = view.findViewById<SeekBar>(R.id.maxTokensSeekBar)
        val systemPromptInput = view.findViewById<EditText>(R.id.systemPromptInput)
        val templatesBtn = view.findViewById<Button>(R.id.templatesButton)
        val threadCountBtn = view.findViewById<Button>(R.id.threadCountButton)
        val voiceLangBtn = view.findViewById<Button>(R.id.voiceLangButton)
        val checkUpdatesBtn = view.findViewById<Button>(R.id.checkUpdatesButton)
        val appLockBtn = view.findViewById<Button>(R.id.appLockButton)
        val agentToolsBtn = view.findViewById<Button>(R.id.agentToolsButton)
        val themeModeBtn = view.findViewById<Button>(R.id.themeModeButton)

        val themeOptions = listOf(
            AppSettings.THEME_DARK to "Theme: Dark",
            AppSettings.THEME_LIGHT to "Theme: Light",
            AppSettings.THEME_SYSTEM to "Theme: System"
        )
        var selectedThemeIdx = themeOptions.indexOfFirst { it.first == settings.themeMode }.coerceAtLeast(0)
        themeModeBtn.text = themeOptions[selectedThemeIdx].second
        themeModeBtn.setOnClickListener {
            selectedThemeIdx = (selectedThemeIdx + 1) % themeOptions.size
            themeModeBtn.text = themeOptions[selectedThemeIdx].second
        }

        var selectedAgentTools = settings.agentToolsEnabled
        fun toolsLabel(on: Boolean) = if (on) "AI Tools: ON" else "AI Tools: OFF"
        agentToolsBtn.text = toolsLabel(selectedAgentTools)
        agentToolsBtn.setOnClickListener {
            selectedAgentTools = !selectedAgentTools
            agentToolsBtn.text = toolsLabel(selectedAgentTools)
        }

        var selectedAppLock = settings.appLockEnabled
        fun appLockLabel(on: Boolean) = if (on) "App Lock: ON (Fingerprint / PIN)" else "App Lock: OFF"
        appLockBtn.text = appLockLabel(selectedAppLock)
        appLockBtn.setOnClickListener {
            if (!selectedAppLock && !canUseAppLock()) {
                Toast.makeText(this, "Set up a phone PIN or fingerprint first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            selectedAppLock = !selectedAppLock
            appLockBtn.text = appLockLabel(selectedAppLock)
        }

        val threadOptions = intArrayOf(0, 2, 4, 6, 8)
        var selectedThreads = settings.threadCount
        fun threadLabel(t: Int) = if (t == 0) "CPU: Auto" else "CPU: $t threads"
        threadCountBtn.text = threadLabel(selectedThreads)
        threadCountBtn.setOnClickListener {
            val nextIdx = (threadOptions.indexOf(selectedThreads) + 1) % threadOptions.size
            selectedThreads = threadOptions[nextIdx]
            threadCountBtn.text = threadLabel(selectedThreads)
        }

        val langOptions = listOf("" to "Voice: Auto", "en-IN" to "Voice: English", "hi-IN" to "Voice: हिन्दी", "mr-IN" to "Voice: मराठी")
        var selectedLangIdx = langOptions.indexOfFirst { it.first == settings.voiceLanguageTag }.coerceAtLeast(0)
        voiceLangBtn.text = langOptions[selectedLangIdx].second
        voiceLangBtn.setOnClickListener {
            selectedLangIdx = (selectedLangIdx + 1) % langOptions.size
            voiceLangBtn.text = langOptions[selectedLangIdx].second
        }

        templatesBtn.setOnClickListener {
            val titles = PromptTemplates.all.map { "${it.title}\n${it.description}" }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Prompt Templates")
                .setItems(titles) { _, idx ->
                    systemPromptInput.setText(PromptTemplates.all[idx].systemPrompt)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        checkUpdatesBtn.setOnClickListener {
            checkForAppUpdates()
        }

        var selectedTemp = current.temperature
        var selectedMaxTokens = current.maxTokens

        fun updateLabels() {
            tempLabel.text = String.format(Locale.US, "Temperature: %.1f (0.0 = focused, 1.5 = creative)", selectedTemp)
            maxTokensLabel.text = "Max reply tokens: $selectedMaxTokens"
        }

        tempSeekBar.progress = (selectedTemp * 10).toInt().coerceIn(0, 15)
        maxTokensSeekBar.progress = ((selectedMaxTokens - 64) / 64).coerceIn(0, 15)
        systemPromptInput.setText(current.systemPrompt)
        updateLabels()

        tempSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                selectedTemp = progress / 10.0f
                updateLabels()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        maxTokensSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                selectedMaxTokens = 64 + progress * 64
                updateLabels()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_button)
            .setView(view)
            .setNeutralButton("Reset") { _, _ ->
                settings.saveGenerationConfig(GenerationConfig())
                addSystemNotice("Settings reset to defaults.")
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                settings.saveGenerationConfig(
                    GenerationConfig(
                        temperature = selectedTemp,
                        maxTokens = selectedMaxTokens,
                        systemPrompt = systemPromptInput.text?.toString().orEmpty()
                    )
                )
                settings.threadCount = selectedThreads
                settings.voiceLanguageTag = langOptions[selectedLangIdx].first
                settings.appLockEnabled = selectedAppLock
                settings.agentToolsEnabled = selectedAgentTools
                val nextTheme = themeOptions[selectedThemeIdx].first
                val themeChanged = nextTheme != settings.themeMode
                settings.themeMode = nextTheme
                if (selectedAppLock) sessionUnlocked = true
                applyTtsLanguage()
                if (themeChanged) {
                    applyThemeMode(nextTheme)
                    recreate()
                }
                addSystemNotice(
                    String.format(
                        Locale.US,
                        "Saved settings (temp=%.1f, maxTokens=%d, %s, %s)",
                        selectedTemp,
                        selectedMaxTokens,
                        threadLabel(selectedThreads),
                        langOptions[selectedLangIdx].second
                    )
                )
            }
            .show()
    }

    private fun checkForAppUpdates() {
        val currentVer = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        }.getOrDefault("2.8.0")
        Toast.makeText(this, "Checking for updates…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { UpdateChecker.check(currentVer) }
            if (isFinishing || isDestroyed) return@launch
            res.onSuccess { info ->
                val title = if (info.isNewer) "Update available: ${info.latestTag}" else "Up to date ($currentVer)"
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(title)
                    .setMessage(info.notes.ifBlank { "Latest: ${info.latestTag}" })
                    .setPositiveButton("Open GitHub") { _, _ ->
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl)))
                        }
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "Update check failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadSavedChatHistory() {
        val all = ChatThreadStore.loadAll(filesDir)
        val activeId = ChatThreadStore.getActiveThreadId(filesDir)
        val target = all.firstOrNull { it.id == activeId } ?: all.firstOrNull()
        if (target == null || target.messages.isEmpty()) {
            currentThread = target ?: ChatThread(title = "New Chat")
            ChatThreadStore.setActiveThreadId(filesDir, currentThread.id)
            addSystemNotice(getString(R.string.welcome_message))
            binding.quickPromptsBar.visibility = View.VISIBLE
            return
        }
        currentThread = target
        binding.quickPromptsBar.visibility = View.GONE
        conversationHistory.addAll(target.messages)
        for (msg in target.messages) {
            adapter.addMessage(msg)
        }
        binding.chatRecyclerView.scrollToPosition(messages.lastIndex)
    }

    private fun persistChatHistory() {
        if (currentThread.title == "New Chat") {
            conversationHistory.firstOrNull { it.isUser }?.text?.let { first ->
                currentThread.title = ChatThreadStore.suggestTitle(first)
            }
        }
        currentThread.messages.clear()
        currentThread.messages.addAll(conversationHistory)
        val threadSnapshot = ChatThread(
            id = currentThread.id,
            title = currentThread.title,
            updatedAt = System.currentTimeMillis(),
            messages = currentThread.messages.toMutableList()
        )
        lifecycleScope.launch(Dispatchers.IO) {
            ChatThreadStore.saveOrUpdate(filesDir, threadSnapshot)
        }
    }

    private fun setBusy(busy: Boolean) {
        isBusy = busy
        binding.modelsButton.isEnabled = !busy
        binding.loadModelButton.isEnabled = !busy
        binding.settingsButton.isEnabled = !busy
        binding.clearChatButton.isEnabled = !busy
        binding.attachImageButton.isEnabled = !busy
        binding.docsButton.isEnabled = !busy
        binding.memoryButton.isEnabled = !busy
        binding.thinkToggleButton.isEnabled = !busy
        binding.voiceButton.isEnabled = !busy
        binding.sendButton.isEnabled = !busy || isGenerating
        if (busy) {
            setStatusDotState(android.graphics.Color.parseColor("#38BDF8"), pulsing = true)
        } else {
            restoreReadyStatus()
        }
    }

    private fun setGenerating(generating: Boolean) {
        isGenerating = generating
        isBusy = generating
        binding.modelsButton.isEnabled = !generating
        binding.loadModelButton.isEnabled = !generating
        binding.settingsButton.isEnabled = !generating
        binding.clearChatButton.isEnabled = !generating
        binding.attachImageButton.isEnabled = !generating
        binding.docsButton.isEnabled = !generating
        binding.memoryButton.isEnabled = !generating
        binding.thinkToggleButton.isEnabled = !generating
        binding.voiceButton.isEnabled = !generating
        binding.sendButton.isEnabled = true
        binding.sendButton.text = getString(if (generating) R.string.stop else R.string.send)
        binding.sendButton.setBackgroundResource(
            if (generating) R.drawable.bg_stop_button else R.drawable.bg_send_button
        )
        pulseView(binding.sendButton)
        if (generating) {
            setStatusDotState(android.graphics.Color.parseColor("#38BDF8"), pulsing = true)
        } else {
            restoreReadyStatus()
        }
    }

    private fun requestStopGeneration() {
        if (!isGenerating || stopRequested) return
        stopRequested = true
        binding.sendButton.isEnabled = false
        binding.statusText.text = getString(R.string.status_stopping)
        engine.stopGeneration()
    }

    private fun sendMessage(overrideText: String? = null) {
        if (isBusy || isGenerating) return
        val attached = if (overrideText == null) pendingImage else null
        val rawText = (overrideText ?: binding.messageInput.text?.toString().orEmpty()).trim()
        if (rawText.isEmpty() && attached == null) return

        // Smart router runs before the LLM for instant math, date/time, and Mind Map / PPT actions.
        var doWebSearch = settings.webSearchEnabled
        if (attached == null) {
            val remembered = UserMemoryStore.captureFromUserMessage(filesDir, rawText)
            when (val action = SmartRouter.route(rawText, settings.webSearchEnabled)) {
                is RouteAction.OpenMindMap -> {
                    if (overrideText == null) binding.messageInput.setText("")
                    runCatching {
                        startActivity(
                            Intent(this, MindMapActivity::class.java).apply {
                                putExtra(MindMapActivity.EXTRA_INITIAL_TOPIC, action.topic)
                            }
                        )
                    }.onFailure { Toast.makeText(this, "Could not open Mind Map", Toast.LENGTH_SHORT).show() }
                    return
                }
                is RouteAction.OpenPpt -> {
                    if (overrideText == null) binding.messageInput.setText("")
                    runCatching {
                        startActivity(
                            Intent(this, PresentationActivity::class.java).apply {
                                putExtra(PresentationActivity.EXTRA_INITIAL_TOPIC, action.topic)
                            }
                        )
                    }.onFailure { Toast.makeText(this, "Could not open PPT Studio", Toast.LENGTH_SHORT).show() }
                    return
                }
                is RouteAction.OpenPicoClaw -> {
                    if (overrideText == null) binding.messageInput.setText("")
                    binding.quickPromptsBar.visibility = View.GONE
                    val status = PicoClawActions.executeCommand(this, action.command)
                    val uMsg = ChatMessage(text = rawText, isUser = true)
                    val aMsg = ChatMessage(text = status, isUser = false)
                    conversationHistory.add(uMsg)
                    conversationHistory.add(aMsg)
                    addChatBubble(uMsg)
                    addChatBubble(aMsg)
                    persistChatHistory()
                    return
                }
                is RouteAction.InstantReply -> {
                    if (overrideText == null) binding.messageInput.setText("")
                    binding.quickPromptsBar.visibility = View.GONE
                    val uMsg = ChatMessage(text = rawText, isUser = true)
                    val aMsg = ChatMessage(text = action.text, isUser = false)
                    conversationHistory.add(uMsg)
                    conversationHistory.add(aMsg)
                    addChatBubble(uMsg)
                    addChatBubble(aMsg)
                    persistChatHistory()
                    return
                }
                is RouteAction.RunLlm -> {
                    doWebSearch = action.autoWebSearch
                    if (remembered != null) {
                        addSystemNotice("Saved to Memory: \"$remembered\"")
                    }
                }
            }
        }

        if (!engine.isModelLoaded()) {
            addSystemNotice("No model loaded yet. Tap Models to download or load one first.")
            return
        }

        if (overrideText == null) {
            binding.messageInput.setText("")
            if (attached != null) {
                clearPendingImage(deleteFile = false)
            }
        }
        binding.quickPromptsBar.visibility = View.GONE

        val displayUserText = rawText.ifEmpty { "Describe/read this image." }
        val userMsg = ChatMessage(
            text = displayUserText,
            isUser = true,
            imagePath = attached?.savedFile?.absolutePath
        )
        conversationHistory.add(userMsg)
        addChatBubble(userMsg)

        val assistantIdx = addChatBubble(ChatMessage(text = "…", isUser = false))
        val baseConfig = settings.loadGenerationConfig()
        val memoryBlock = UserMemoryStore.formatForSystemPrompt(filesDir)
        val allowTools = settings.agentToolsEnabled &&
            activeCapabilities.supportsTools &&
            attached == null &&
            !SmartRouter.shouldSkipWebSearch(rawText)
        val toolInstruction = if (allowTools) AgentToolExecutor.toolSystemPrompt() else ""
        val thinkInstruction = ModelCapabilitiesDetector.thinkingInstructionFor(
            caps = activeCapabilities,
            userWantsThinking = settings.thinkModeEnabled
        )
        val combinedSystemPrompt = listOf(baseConfig.systemPrompt, memoryBlock.trim(), toolInstruction, thinkInstruction)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        val genConfig = baseConfig.copy(
            maxTokens = ModelCapabilitiesDetector.recommendedMaxTokens(
                baseMaxTokens = baseConfig.maxTokens,
                caps = activeCapabilities,
                userWantsThinking = settings.thinkModeEnabled
            ),
            systemPrompt = combinedSystemPrompt
        )

        stopRequested = false
        setGenerating(true)

        val buffer = StringBuilder()

        lifecycleScope.launch {
            val ragContext = withContext(Dispatchers.IO) {
                val customFaqs = JarvisStore.loadFaqs(filesDir)
                val businessContext = BusinessKnowledge.retrieveContext(
                    displayUserText,
                    maxChunks = 3,
                    strictForGeneralChat = true,
                    customFaqs = customFaqs
                )
                val docCtx = LocalRagEngine.retrieveContext(filesDir, displayUserText, topK = 3)
                listOf(businessContext, docCtx).filter { it.isNotBlank() }.joinToString("\n\n")
            }

            // Optional live web search + deep page reader
            var pageExcerpt = ""
            val searchResults = if (doWebSearch && !stopRequested) {
                binding.statusText.text = getString(R.string.status_searching)
                val query = buildSearchQuery(rawText, attached)
                if (query.isNotBlank()) {
                    withContext(Dispatchers.IO) {
                        val hits = WebSearchClient.search(query)
                        if (hits.isNotEmpty() && !stopRequested) {
                            pageExcerpt = WebSearchClient.fetchPageExcerpt(hits.first().url)
                        }
                        hits
                    }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

            if (stopRequested) {
                adapter.updateMessageText(assistantIdx, "[Stopped]")
                if (conversationHistory.isNotEmpty() && conversationHistory.last() == userMsg) {
                    conversationHistory.removeAt(conversationHistory.lastIndex)
                }
                stopRequested = false
                restoreReadyStatus()
                setGenerating(false)
                return@launch
            }

            // Build grounded prompt for THIS turn without polluting saved chat history.
            // Strip prior "Thinking: ... Answer:" traces when feeding history back to the LLM
            // so tiny models don't waste context tokens or get confused.
            val promptTurns = conversationHistory.takeLast(MAX_CONTEXT_TURNS).mapIndexed { idx, msg ->
                if (!msg.isUser && idx < MAX_CONTEXT_TURNS) {
                    msg.copy(text = stripDisplayedThinking(msg.text))
                } else {
                    msg
                }
            }.toMutableList()
            val augmentedLast = buildAugmentedUserPrompt(
                userText = displayUserText,
                attached = attached,
                ragContext = ragContext,
                searchResults = searchResults,
                pageExcerpt = pageExcerpt
            )
            if (promptTurns.isNotEmpty()) {
                promptTurns[promptTurns.lastIndex] = promptTurns.last().copy(text = augmentedLast)
            }

            binding.statusText.text = getString(R.string.status_thinking)

            val lastUiPostMs = java.util.concurrent.atomic.AtomicLong(0L)
            val pendingUiUpdate = java.util.concurrent.atomic.AtomicBoolean(false)
            val generationDone = java.util.concurrent.atomic.AtomicBoolean(false)
            val chunkCount = java.util.concurrent.atomic.AtomicInteger(0)
            val genStartMs = android.os.SystemClock.uptimeMillis()

            val result = withContext(Dispatchers.IO) {
                engine.generateStream(promptTurns, genConfig) { chunk ->
                    buffer.append(chunk)
                    chunkCount.incrementAndGet()
                    val now = android.os.SystemClock.uptimeMillis()
                    if (!generationDone.get() && !pendingUiUpdate.get() && (now - lastUiPostMs.get() >= 65L)) {
                        if (pendingUiUpdate.compareAndSet(false, true)) {
                            lastUiPostMs.set(now)
                            val snapshotText = AgentToolExecutor.stripToolTags(buffer.toString())
                            runOnUiThread {
                                pendingUiUpdate.set(false)
                                if (!generationDone.get() && !isFinishing && !isDestroyed) {
                                    updateStreamingBubbleInPlace(assistantIdx, snapshotText)
                                }
                            }
                        }
                    }
                }
            }
            generationDone.set(true)
            if (isFinishing || isDestroyed) return@launch

            val elapsedSec = ((android.os.SystemClock.uptimeMillis() - genStartMs) / 1000.0).coerceAtLeast(0.1)
            val totalChunks = chunkCount.get()
            if (totalChunks > 0) {
                lastSpeedText = String.format(Locale.US, "%.1f tok/s", totalChunks / elapsedSec)
            }

            var usedToolName = ""
            var usedToolDetail = ""
            if (result.isSuccess && allowTools && !stopRequested) {
                val toolCall = AgentToolExecutor.parseToolCall(buffer.toString())
                if (toolCall != null) {
                    binding.statusText.text = "Running tool: ${toolCall.name}…"
                    when (toolCall.name) {
                        "mind_map" -> {
                            runCatching {
                                startActivity(Intent(this@MainActivity, MindMapActivity::class.java).apply {
                                    putExtra(MindMapActivity.EXTRA_INITIAL_TOPIC, toolCall.arg.ifBlank { rawText })
                                })
                            }
                            val msgText = "Opened Mind Map Studio for \"${toolCall.arg.ifBlank { rawText }}\"."
                            val detail = "topic: ${toolCall.arg.ifBlank { rawText }}"
                            adapter.updateMessageResult(assistantIdx, msgText, "", toolCall.name, detail)
                            conversationHistory.add(ChatMessage(text = msgText, isUser = false, toolName = toolCall.name, toolDetail = detail))
                            persistChatHistory()
                            stopRequested = false
                            restoreReadyStatus()
                            setGenerating(false)
                            return@launch
                        }
                        "create_ppt" -> {
                            runCatching {
                                startActivity(Intent(this@MainActivity, PresentationActivity::class.java).apply {
                                    putExtra(PresentationActivity.EXTRA_INITIAL_TOPIC, toolCall.arg.ifBlank { rawText })
                                })
                            }
                            val msgText = "Opened PPT Studio for \"${toolCall.arg.ifBlank { rawText }}\"."
                            val detail = "topic: ${toolCall.arg.ifBlank { rawText }}"
                            adapter.updateMessageResult(assistantIdx, msgText, "", toolCall.name, detail)
                            conversationHistory.add(ChatMessage(text = msgText, isUser = false, toolName = toolCall.name, toolDetail = detail))
                            persistChatHistory()
                            stopRequested = false
                            restoreReadyStatus()
                            setGenerating(false)
                            return@launch
                        }
                        else -> {
                            val toolOut = withContext(Dispatchers.IO) {
                                when (toolCall.name) {
                                    "web_search" -> {
                                        if (searchResults.isNotEmpty()) {
                                            WebSearchClient.formatContext(searchResults, pageExcerpt)
                                        } else {
                                            val hits = WebSearchClient.search(toolCall.arg.ifBlank { rawText })
                                            WebSearchClient.formatContext(hits)
                                        }
                                    }
                                    "calc" -> SmartRouter.evaluateMath(toolCall.arg)?.toString() ?: "Invalid math expression"
                                    "device_status" -> PicoClawActions.getDeviceStatusSummary(this@MainActivity)
                                    "docs_search" -> LocalRagEngine.retrieveContext(filesDir, toolCall.arg.ifBlank { rawText }, topK = 3)
                                    "flashlight" -> PicoClawActions.executeCommand(this@MainActivity, "flashlight ${toolCall.arg}")
                                    "open_app" -> PicoClawActions.executeCommand(this@MainActivity, "open ${toolCall.arg}")
                                    "set_alarm" -> PicoClawActions.executeCommand(this@MainActivity, "alarm ${toolCall.arg}")
                                    "set_timer" -> PicoClawActions.executeCommand(this@MainActivity, "timer ${toolCall.arg}")
                                    else -> ""
                                }
                            }
                            if (toolOut.isNotBlank() && !isFinishing && !isDestroyed) {
                                usedToolName = toolCall.name
                                usedToolDetail = buildString {
                                    if (toolCall.arg.isNotBlank()) append("arg: ${toolCall.arg}\n")
                                    append(toolOut.take(360))
                                }
                                buffer.setLength(0)
                                val followPrompt = promptTurns.toMutableList().apply {
                                    add(
                                        ChatMessage(
                                            text = "Tool result from ${toolCall.name}:\n$toolOut\n\nAnswer the user concisely using this result.",
                                            isUser = true
                                        )
                                    )
                                }
                                val followConfig = genConfig.copy(
                                    systemPrompt = listOf(baseConfig.systemPrompt, memoryBlock.trim(), thinkInstruction)
                                        .filter { it.isNotBlank() }
                                        .joinToString("\n\n")
                                )
                                val followDone = java.util.concurrent.atomic.AtomicBoolean(false)
                                val followPending = java.util.concurrent.atomic.AtomicBoolean(false)
                                val followLastMs = java.util.concurrent.atomic.AtomicLong(0L)
                                withContext(Dispatchers.IO) {
                                    engine.generateStream(followPrompt, followConfig) { chunk ->
                                        buffer.append(chunk)
                                        val now = android.os.SystemClock.uptimeMillis()
                                        if (!followDone.get() && !followPending.get() && (now - followLastMs.get() >= 65L)) {
                                            if (followPending.compareAndSet(false, true)) {
                                                followLastMs.set(now)
                                                val snap = AgentToolExecutor.stripToolTags(buffer.toString())
                                                runOnUiThread {
                                                    followPending.set(false)
                                                    if (!followDone.get() && !isFinishing && !isDestroyed) {
                                                        updateStreamingBubbleInPlace(assistantIdx, snap)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                followDone.set(true)
                            }
                        }
                    }
                }
            }

            val rawReply = AgentToolExecutor.stripToolTags(buffer.toString()).trim()
            val promptTokens = TokenStatsHelper.estimateTokens(
                promptTurns.joinToString("\n") { it.text } + genConfig.systemPrompt
            )
            val outputTokens = TokenStatsHelper.estimateTokens(rawReply)
            val statsLine = if (rawReply.isNotEmpty()) {
                TokenStatsHelper.formatOfflineStats(
                    promptTokens = promptTokens,
                    outputTokens = outputTokens,
                    elapsedSeconds = elapsedSec,
                    chunksCount = totalChunks
                )
            } else {
                ""
            }
            val sourcesFooter = if (searchResults.isNotEmpty() && !stopRequested && rawReply.isNotEmpty()) {
                WebSearchClient.formatSourcesFooter(searchResults)
            } else {
                ""
            }

            result.onSuccess {
                val displayText = when {
                    rawReply.isNotEmpty() && stopRequested -> "$rawReply\n[Stopped]"
                    rawReply.isNotEmpty() -> "$rawReply$sourcesFooter"
                    stopRequested -> "[Stopped]"
                    else -> "(No response generated. Try rephrasing your prompt.)"
                }
                adapter.updateMessageResult(assistantIdx, displayText, statsLine, usedToolName, usedToolDetail)
                scrollToBottom()
                if (rawReply.isNotEmpty()) {
                    conversationHistory.add(
                        ChatMessage(
                            text = displayText,
                            isUser = false,
                            statsLine = statsLine,
                            toolName = usedToolName,
                            toolDetail = usedToolDetail
                        )
                    )
                    if (settings.autoSpeakEnabled && !stopRequested) {
                        speakText(rawReply)
                    }
                } else {
                    if (conversationHistory.isNotEmpty() && conversationHistory.last() == userMsg) {
                        conversationHistory.removeAt(conversationHistory.lastIndex)
                    }
                }
                persistChatHistory()
            }.onFailure { err ->
                adapter.updateMessageText(assistantIdx, "Error: ${err.message}")
                if (conversationHistory.isNotEmpty() && conversationHistory.last() == userMsg) {
                    conversationHistory.removeAt(conversationHistory.lastIndex)
                }
                persistChatHistory()
            }

            stopRequested = false
            restoreReadyStatus()
            setGenerating(false)
        }
    }

    private fun buildSearchQuery(userText: String, attached: ProcessedImage?): String {
        if (userText.isNotBlank()) return userText
        return attached?.extractedText
            ?.lineSequence()
            ?.firstOrNull { it.trim().length > 3 }
            ?.trim()
            ?.take(80)
            .orEmpty()
    }

    private fun buildAugmentedUserPrompt(
        userText: String,
        attached: ProcessedImage?,
        ragContext: String,
        searchResults: List<WebSearchResult>,
        pageExcerpt: String
    ): String = buildString {
        if (attached != null) {
            append("[Attached image: ${attached.width}x${attached.height} px")
            if (attached.extractedText.isNotEmpty()) {
                append(". Text extracted from image via OCR:\n${attached.extractedText}")
            } else {
                append(". No readable text was detected in this image (local tiny models are text-only).")
            }
            append("]\n\n")
        }
        if (ragContext.isNotBlank()) {
            append(ragContext)
            append("\n\n")
        }
        if (searchResults.isNotEmpty()) {
            append(WebSearchClient.formatContext(searchResults, pageExcerpt))
            append("\n\n")
        }
        append(userText)
    }

    private fun downloadModel(spec: ModelSpec) {
        val url = spec.downloadUrl ?: return
        val dest = File(filesDir, spec.fileName)
        val temp = ModelDownloader.partialFile(filesDir, spec.fileName)
        val alreadyBytes = if (temp.exists()) temp.length() else 0L
        val remainingNeeded = (spec.approxSizeBytes - alreadyBytes).coerceAtLeast(0L) + 50_000_000L
        if (filesDir.usableSpace < remainingNeeded) {
            addSystemNotice(
                "Not enough storage to download ${spec.displayName}. " +
                    "Need ~${ModelCatalog.formatBytes(remainingNeeded)}, " +
                    "available: ${ModelCatalog.formatBytes(filesDir.usableSpace)}."
            )
            return
        }
        setBusy(true)
        binding.statusText.text = if (alreadyBytes > 0L) {
            "Resuming ${spec.displayName}…"
        } else {
            "Downloading ${spec.displayName}…"
        }

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                ModelDownloader.downloadWithResume(
                    context = applicationContext,
                    initialUrl = url,
                    dest = dest,
                    temp = temp,
                    displayName = spec.displayName
                ) { pct, _, _ ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            binding.statusText.text = "Downloading ${spec.displayName}… $pct%"
                        }
                    }
                }
            }
            if (isFinishing || isDestroyed) return@launch

            result.onSuccess { file ->
                loadLocalFile(file)
            }.onFailure { err ->
                // Keep .part file so the user can resume seamlessly from Models!
                restoreReadyStatus()
                addSystemNotice("Download paused: ${err.message}")
                setBusy(false)
            }
        }
    }

    private fun copyAndLoadModel(uri: Uri) {
        setBusy(true)
        binding.statusText.text = "Importing model…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val rawName = queryDisplayName(uri) ?: "model.gguf"
                    val safeName = File(rawName).name.ifBlank { "model.gguf" }
                    val dest = File(filesDir, safeName)
                    val temp = File(filesDir, "$safeName.part")

                    val input = contentResolver.openInputStream(uri)
                        ?: error("Could not open selected file")
                    input.use { stream ->
                        temp.outputStream().use { out ->
                            stream.copyTo(out)
                        }
                    }

                    if (temp.length() < ModelCatalog.MIN_MODEL_BYTES || !ModelDownloader.hasGgufMagic(temp)) {
                        temp.delete()
                        error("Selected file is not a valid GGUF model (missing GGUF header)")
                    }
                    if (dest.exists()) dest.delete()
                    if (!temp.renameTo(dest)) {
                        temp.delete()
                        error("Could not save imported model")
                    }
                    dest
                }
            }

            result.onSuccess { file ->
                loadLocalFile(file)
            }.onFailure { err ->
                binding.statusText.text = getString(R.string.status_no_model)
                addSystemNotice("Import failed: ${err.message}")
                setBusy(false)
            }
        }
    }

    private fun loadLocalFile(file: File) {
        val crashGuardPrefs = getSharedPreferences("offline_ai_guard", Context.MODE_PRIVATE)
        crashGuardPrefs.edit().putString("pending_load_file", file.name).apply()
        val ctxSize = recommendedContextSize()
        setBusy(true)
        binding.statusText.text = "Loading ${file.name}…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val loadedName = engine.loadModel(file, maxCtx = ctxSize, threadOverride = settings.threadCount).getOrThrow()
                    val meta = GgufMetadataReader.read(file)
                    val caps = ModelCapabilitiesDetector.detect(
                        nameOrFile = loadedName,
                        sizeBytes = file.length(),
                        metadata = meta
                    )
                    loadedName to caps
                }
            }
            crashGuardPrefs.edit().remove("pending_load_file").apply()
            if (isFinishing || isDestroyed) return@launch
            result.onSuccess { (name, caps) ->
                activeCapabilities = caps
                settings.lastModelFile = name
                lastSpeedText = null
                binding.statusText.text = getString(R.string.status_ready, name)
                JarvisForegroundService.refreshNotification(applicationContext)
                val ggufLine = caps.metadata?.formatSummary()?.takeIf { it.isNotBlank() }?.let { "\nGGUF: $it" }.orEmpty()
                addSystemNotice("Loaded model: $name (ctx=$ctxSize)\n${caps.formatBadges()} • Best for: ${caps.bestForHint()}$ggufLine")
                // Automatically start the local PicoClaw API bridge on IO thread so non-techy users don't have to configure anything.
                if (settings.autoApiServerEnabled && !LocalOpenAiServer.isRunning()) {
                    withContext(Dispatchers.IO) {
                        LocalOpenAiServer.start()
                    }
                    if (!isFinishing && !isDestroyed) {
                        updateApiBridgeUi()
                    }
                }
            }.onFailure { err ->
                activeCapabilities = ModelCapabilities()
                binding.statusText.text = getString(R.string.status_no_model)
                addSystemNotice("Error loading model: ${err.message}")
            }
            setBusy(false)
        }
    }

    private fun showMessageActions(message: ChatMessage, position: Int) {
        val retryPrompt: String? = if (message.isUser) {
            message.text
        } else {
            (position - 1 downTo 0)
                .mapNotNull { adapter.messageAt(it) }
                .firstOrNull { it.isUser }
                ?.text
        }

        val typedBlocks = MarkdownHelper.extractTypedCodeBlocks(message.text)
        val htmlBlock = typedBlocks.firstOrNull { CodeFileHelper.isHtmlPreviewable(it) }
        val options = mutableListOf(
            "Copy",
            if (message.pinned) "Unpin" else "Pin",
            "Speak",
            "Share",
            "Export .DOCX (Word / Google Docs)",
            "Export .XLSX (Excel / Google Sheets)",
            "Open as Mind Map",
            "Create PPT"
        )
        if (htmlBlock != null) {
            options.add("Run HTML Preview")
        }
        if (typedBlocks.isNotEmpty()) {
            options.add("Copy Code Block")
            options.add("Save Code to Downloads")
        }
        if (message.isUser && !isBusy && !isGenerating) {
            options.add("Edit & Re-run")
        }
        if (!retryPrompt.isNullOrBlank() && !isBusy && !isGenerating) {
            options.add("Retry")
        }

        AlertDialog.Builder(this)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Copy" -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Offline Ai", message.text))
                        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                    }
                    "Run HTML Preview" -> {
                        if (htmlBlock != null) launchHtmlPreview(htmlBlock)
                    }
                    "Copy Code Block" -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Code", typedBlocks.first().code))
                        Toast.makeText(this, "Code block copied!", Toast.LENGTH_SHORT).show()
                    }
                    "Save Code to Downloads" -> {
                        saveCodeBlockToDownloads(typedBlocks.first())
                    }
                    "Pin", "Unpin" -> {
                        val nextPinned = !message.pinned
                        adapter.updatePinned(position, nextPinned)
                        val histIdx = conversationHistory.indexOfFirst { it.id == message.id }
                        if (histIdx >= 0) {
                            conversationHistory[histIdx] = conversationHistory[histIdx].copy(pinned = nextPinned)
                            persistChatHistory()
                        }
                    }
                    "Edit & Re-run" -> {
                        val input = EditText(this).apply {
                            setText(message.text)
                            setSelection(message.text.length)
                            minLines = 2
                        }
                        AlertDialog.Builder(this)
                            .setTitle("Edit & Re-run Prompt")
                            .setView(input)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Send") { _, _ ->
                                val edited = input.text?.toString()?.trim().orEmpty()
                                if (edited.isNotEmpty()) {
                                    val liveIdx = (0 until adapter.itemCount).firstOrNull { adapter.messageAt(it)?.id == message.id }
                                    if (liveIdx != null) {
                                        adapter.truncateFrom(liveIdx)
                                    }
                                    val histIdx = conversationHistory.indexOfFirst { it.id == message.id }
                                    if (histIdx >= 0) {
                                        conversationHistory.subList(histIdx, conversationHistory.size).clear()
                                    }
                                    sendMessage(overrideText = edited)
                                }
                            }
                            .show()
                    }
                    "Speak" -> speakText(message.text)
                    "Export .DOCX (Word / Google Docs)" -> exportMessageAsDocx(
                        title = retryPrompt?.take(50)?.ifBlank { "Offline Ai Document" } ?: "Offline Ai Document",
                        body = message.text
                    )
                    "Export .XLSX (Excel / Google Sheets)" -> exportMessageAsXlsx(
                        title = retryPrompt?.take(30)?.ifBlank { "Sheet1" } ?: "Sheet1",
                        body = message.text
                    )
                    "Share" -> {
                        runCatching {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, message.text)
                            }
                            startActivity(Intent.createChooser(sendIntent, "Share message"))
                        }.onFailure { err ->
                            Toast.makeText(this, "Could not open share sheet: ${err.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                    "Open as Mind Map" -> {
                        runCatching {
                            val intent = Intent(this, MindMapActivity::class.java).apply {
                                putExtra(MindMapActivity.EXTRA_INITIAL_TOPIC, retryPrompt ?: "Mind Map")
                                putExtra(MindMapActivity.EXTRA_INITIAL_OUTLINE, message.text)
                            }
                            startActivity(intent)
                        }.onFailure {
                            Toast.makeText(this, "Could not open Mind Map", Toast.LENGTH_SHORT).show()
                        }
                    }
                    "Create PPT" -> {
                        runCatching {
                            val intent = Intent(this, PresentationActivity::class.java).apply {
                                putExtra(PresentationActivity.EXTRA_INITIAL_TOPIC, retryPrompt ?: "Presentation")
                                putExtra(PresentationActivity.EXTRA_INITIAL_TEXT, message.text)
                            }
                            startActivity(intent)
                        }.onFailure {
                            Toast.makeText(this, "Could not open PPT Studio", Toast.LENGTH_SHORT).show()
                        }
                    }
                    "Retry" -> {
                        if (!retryPrompt.isNullOrBlank()) {
                            sendMessage(overrideText = retryPrompt)
                        }
                    }
                }
            }
            .show()
    }

    private fun launchHtmlPreview(block: CodeBlock) {
        runCatching {
            startActivity(
                Intent(this, WebPreviewActivity::class.java).apply {
                    putExtra(WebPreviewActivity.EXTRA_HTML_CODE, block.code)
                    putExtra(WebPreviewActivity.EXTRA_TITLE, "Offline Live Preview")
                }
            )
        }.onFailure { err ->
            Toast.makeText(this, "Could not open HTML preview: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveCodeBlockToDownloads(block: CodeBlock) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                CodeFileHelper.saveToDownloads(applicationContext, block)
            }
            if (isFinishing || isDestroyed) return@launch
            res.onSuccess { path ->
                Toast.makeText(this@MainActivity, "Saved $path", Toast.LENGTH_LONG).show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "Save failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun exportMessageAsDocx(title: String, body: String) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(cacheDir, "exports").apply { mkdirs() }
                    val slug = title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(32).ifEmpty { "document" }
                    OfficeFileUtils.writeDocx(title, body, File(dir, "$slug.docx"))
                }.getOrNull()
            }
            if (file == null) {
                Toast.makeText(this@MainActivity, "Failed to export .docx", Toast.LENGTH_SHORT).show()
                return@launch
            }
            shareExportedFile(
                file,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "Open / Share Word Doc (.docx)"
            )
        }
    }

    private fun exportMessageAsXlsx(title: String, body: String) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(cacheDir, "exports").apply { mkdirs() }
                    val slug = title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(32).ifEmpty { "spreadsheet" }
                    val rows = OfficeFileUtils.parseTableRows(body)
                    OfficeFileUtils.writeXlsx(title, rows, File(dir, "$slug.xlsx"))
                }.getOrNull()
            }
            if (file == null) {
                Toast.makeText(this@MainActivity, "Failed to export .xlsx", Toast.LENGTH_SHORT).show()
                return@launch
            }
            shareExportedFile(
                file,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "Open / Share Excel Sheet (.xlsx)"
            )
        }
    }

    private fun shareExportedFile(file: File, mimeType: String, chooserTitle: String) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, chooserTitle))
        }.onFailure { err ->
            Toast.makeText(this, "Could not open share sheet: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /** Formats <think>...</think> blocks live so users can watch the AI's reasoning + final answer. */
    private fun formatThinkBlocks(raw: String): String {
        val trimmed = raw.trimStart()
        if (!trimmed.contains("<think>", ignoreCase = true) && !trimmed.contains("</think>", ignoreCase = true)) {
            return raw
        }
        val formatted = trimmed
            .replace(Regex("""<think>\s*""", RegexOption.IGNORE_CASE), "💭 Thinking:\n")
            .replace(Regex("""\s*</think>\s*""", RegexOption.IGNORE_CASE), "\n\nAnswer:\n")
        return formatted.trim()
    }

    /** Strips displayed thinking block and sources footer when sending prior turns back to the model. */
    private fun stripDisplayedThinking(text: String): String = MarkdownHelper.toPlainAnswer(text)

    /**
     * Updates the visible bubble directly (collapsible thinking card + Markdown)
     * without forcing a full RecyclerView rebind/layout pass.
     */
    private fun updateStreamingBubbleInPlace(index: Int, text: String) {
        if (index !in messages.indices) return
        val shouldFollow = !binding.chatRecyclerView.canScrollVertically(1)
        val updated = messages[index].copy(text = text)
        messages[index] = updated
        val holder = binding.chatRecyclerView.findViewHolderForAdapterPosition(index)
            as? ChatAdapter.MessageViewHolder
        if (holder != null) {
            adapter.bindThinkingAndText(holder, updated)
        } else {
            adapter.notifyItemChanged(index, ChatAdapter.PAYLOAD_TEXT)
        }
        if (shouldFollow) {
            binding.chatRecyclerView.scrollToPosition(index)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun scrollToBottom() {
        val lastIdx = messages.lastIndex
        if (lastIdx >= 0 && !isFinishing && !isDestroyed) {
            binding.chatRecyclerView.scrollToPosition(lastIdx)
        }
    }

    private fun addChatBubble(message: ChatMessage): Int {
        val idx = adapter.addMessage(message)
        scrollToBottom()
        return idx
    }

    private fun addSystemNotice(text: String) {
        adapter.addMessage(ChatMessage(text = text, isUser = false))
        scrollToBottom()
    }

    private fun applyThemeMode(mode: String) {
        val nightMode = when (mode) {
            AppSettings.THEME_LIGHT -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            AppSettings.THEME_SYSTEM -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            else -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        }
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(nightMode)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_MODERATE) {
            ImageAttachmentHelper.clearCache()
        }
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL && !isGenerating && engine.isModelLoaded() && !JarvisForegroundService.isRunning()) {
            engine.release()
            lastSpeedText = null
            restoreReadyStatus()
            addSystemNotice("Released loaded model to prevent a low-memory crash. Tap Models to reload.")
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        if (isFinishing && !JarvisForegroundService.isRunning()) {
            LocalOpenAiServer.stop()
            engine.release()
        }
        super.onDestroy()
    }
}
