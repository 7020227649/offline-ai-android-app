package com.web4cause.offlineai

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.inputmethod.EditorInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.SimpleItemAnimator
import com.web4cause.offlineai.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val messages = mutableListOf<ChatMessage>()
    private val conversationHistory = mutableListOf<ChatMessage>()
    private lateinit var adapter: ChatAdapter
    private val engine = LocalModelEngine()
    private var isBusy = false
    private var isGenerating = false
    private var stopRequested = false

    companion object {
        private const val SMOLLM2_FILE = "SmolLM2-135M-Instruct-Q4_K_M.gguf"
        private const val SMOLLM2_URL =
            "https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-Q4_K_M.gguf"
        private const val MIN_MODEL_BYTES = 1_000_000L
        private const val MAX_REDIRECTS = 5
        private const val MAX_CONTEXT_TURNS = 8
    }

    private val pickModelLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                copyAndLoadModel(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = ChatAdapter(messages)
        binding.chatRecyclerView.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        // Disable change flicker during live token streaming
        (binding.chatRecyclerView.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.chatRecyclerView.adapter = adapter

        loadSavedChatHistory()

        // Clean up any leftover partial download from a previous interrupted run
        File(filesDir, "$SMOLLM2_FILE.part").delete()

        // Auto-load SmolLM2 if a complete cached copy exists
        val cachedModel = File(filesDir, SMOLLM2_FILE)
        if (cachedModel.exists() && cachedModel.length() >= MIN_MODEL_BYTES) {
            loadLocalFile(cachedModel)
        }

        binding.downloadModelButton.setOnClickListener {
            if (!isBusy) downloadSmolLM2()
        }

        binding.loadModelButton.setOnClickListener {
            if (!isBusy) pickModelLauncher.launch(arrayOf("*/*"))
        }

        binding.clearChatButton.setOnClickListener {
            if (!isBusy) {
                conversationHistory.clear()
                adapter.clear()
                ChatStorage.clear(filesDir)
                addSystemNotice(getString(R.string.welcome_message))
            }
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

    private fun loadSavedChatHistory() {
        val saved = ChatStorage.load(filesDir)
        if (saved.isEmpty()) {
            addSystemNotice(getString(R.string.welcome_message))
            return
        }
        conversationHistory.addAll(saved.takeLast(MAX_CONTEXT_TURNS))
        for (msg in saved) {
            adapter.addMessage(msg)
        }
        binding.chatRecyclerView.scrollToPosition(messages.lastIndex)
    }

    private fun persistChatHistory() {
        // Persist the actual conversation messages in order
        val snapshot = conversationHistory.toList()
        lifecycleScope.launch(Dispatchers.IO) {
            ChatStorage.save(filesDir, snapshot)
        }
    }

    private fun setBusy(busy: Boolean) {
        isBusy = busy
        binding.downloadModelButton.isEnabled = !busy
        binding.loadModelButton.isEnabled = !busy
        binding.clearChatButton.isEnabled = !busy
        binding.sendButton.isEnabled = !busy || isGenerating
    }

    private fun setGenerating(generating: Boolean) {
        isGenerating = generating
        isBusy = generating
        binding.downloadModelButton.isEnabled = !generating
        binding.loadModelButton.isEnabled = !generating
        binding.clearChatButton.isEnabled = !generating
        binding.sendButton.isEnabled = true
        binding.sendButton.text = getString(if (generating) R.string.stop else R.string.send)
    }

    private fun requestStopGeneration() {
        if (!isGenerating || stopRequested) return
        stopRequested = true
        binding.sendButton.isEnabled = false
        binding.statusText.text = getString(R.string.status_stopping)
        engine.stopGeneration()
    }

    private fun sendMessage() {
        if (isBusy || isGenerating) return
        val text = binding.messageInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return

        if (!engine.isModelLoaded()) {
            addSystemNotice("No model loaded yet. Tap Get SmolLM2 or Load GGUF first.")
            return
        }

        binding.messageInput.setText("")
        val userMsg = ChatMessage(text = text, isUser = true)
        conversationHistory.add(userMsg)
        addChatBubble(userMsg)

        val assistantIdx = addChatBubble(ChatMessage(text = "…", isUser = false))
        val contextSnapshot = conversationHistory.takeLast(MAX_CONTEXT_TURNS)

        stopRequested = false
        setGenerating(true)
        binding.statusText.text = getString(R.string.status_thinking)

        val buffer = StringBuilder()

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                engine.generateStream(contextSnapshot, maxTokens = 256) { chunk ->
                    buffer.append(chunk)
                    val snapshotText = buffer.toString()
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            adapter.updateMessageText(assistantIdx, snapshotText)
                            binding.chatRecyclerView.scrollToPosition(assistantIdx)
                        }
                    }
                }
            }

            val finalReply = buffer.toString().trim()
            result.onSuccess {
                val displayText = when {
                    finalReply.isNotEmpty() && stopRequested -> "$finalReply\n[Stopped]"
                    finalReply.isNotEmpty() -> finalReply
                    stopRequested -> "[Stopped]"
                    else -> "(No response generated. Try rephrasing your prompt.)"
                }
                adapter.updateMessageText(assistantIdx, displayText)
                if (finalReply.isNotEmpty()) {
                    conversationHistory.add(ChatMessage(text = finalReply, isUser = false))
                } else {
                    // Remove unanswered user turn if nothing was produced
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
            val modelName = engine.currentModelName()
            binding.statusText.text = if (modelName != null) {
                getString(R.string.status_ready, modelName)
            } else {
                getString(R.string.status_no_model)
            }
            setGenerating(false)
        }
    }

    private fun openWithRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            conn.connect()
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    error("Redirect missing Location header (HTTP $code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                error("HTTP $code")
            }
        }
        error("Too many redirects")
    }

    private fun downloadSmolLM2() {
        val dest = File(filesDir, SMOLLM2_FILE)
        val temp = File(filesDir, "$SMOLLM2_FILE.part")
        setBusy(true)
        binding.statusText.text = "Downloading SmolLM2-135M…"

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = openWithRedirects(SMOLLM2_URL)
                    try {
                        val total = conn.contentLengthLong
                        var downloaded = 0L
                        var lastPct = -1

                        conn.inputStream.use { input ->
                            temp.outputStream().use { output ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    output.write(buf, 0, read)
                                    downloaded += read
                                    if (total > 0) {
                                        val pct = ((downloaded * 100) / total).toInt()
                                        if (pct != lastPct) {
                                            lastPct = pct
                                            withContext(Dispatchers.Main) {
                                                binding.statusText.text =
                                                    "Downloading SmolLM2-135M… $pct%"
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (downloaded < MIN_MODEL_BYTES || (total > 0 && downloaded < total)) {
                            error("Incomplete download ($downloaded bytes)")
                        }
                        if (dest.exists()) dest.delete()
                        if (!temp.renameTo(dest)) {
                            error("Could not finalize downloaded file")
                        }
                        dest
                    } finally {
                        conn.disconnect()
                    }
                }
            }

            result.onSuccess { file ->
                loadLocalFile(file)
            }.onFailure { err ->
                temp.delete()
                binding.statusText.text = getString(R.string.status_no_model)
                addSystemNotice("Download failed: ${err.message}")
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

                    if (temp.length() < MIN_MODEL_BYTES) {
                        temp.delete()
                        error("Selected file is too small to be a valid GGUF model")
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
        setBusy(true)
        binding.statusText.text = "Loading ${file.name}…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { engine.loadModel(file) }
            result.onSuccess { name ->
                binding.statusText.text = getString(R.string.status_ready, name)
                addSystemNotice("Loaded model: $name")
            }.onFailure { err ->
                binding.statusText.text = getString(R.string.status_no_model)
                addSystemNotice("Error loading model: ${err.message}")
            }
            setBusy(false)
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

    private fun addChatBubble(message: ChatMessage): Int {
        val idx = adapter.addMessage(message)
        binding.chatRecyclerView.scrollToPosition(idx)
        return idx
    }

    private fun addSystemNotice(text: String) {
        val idx = adapter.addMessage(ChatMessage(text = text, isUser = false))
        binding.chatRecyclerView.scrollToPosition(idx)
    }

    override fun onDestroy() {
        engine.release()
        super.onDestroy()
    }
}
