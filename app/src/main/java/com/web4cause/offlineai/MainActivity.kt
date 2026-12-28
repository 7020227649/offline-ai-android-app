package com.web4cause.offlineai

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.inputmethod.EditorInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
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
    private lateinit var adapter: ChatAdapter
    private val engine = LocalModelEngine()
    private var isBusy = false

    companion object {
        private const val SMOLLM2_FILE = "SmolLM2-135M-Instruct-Q4_K_M.gguf"
        private const val SMOLLM2_URL =
            "https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-Q4_K_M.gguf"
        private const val MIN_MODEL_BYTES = 1_000_000L
        private const val MAX_REDIRECTS = 5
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
        binding.chatRecyclerView.adapter = adapter

        addMessage(getString(R.string.welcome_message), isUser = false)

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
                adapter.clear()
                addMessage(getString(R.string.welcome_message), isUser = false)
            }
        }

        binding.sendButton.setOnClickListener {
            sendMessage()
        }

        binding.messageInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage()
                true
            } else {
                false
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        isBusy = busy
        binding.downloadModelButton.isEnabled = !busy
        binding.loadModelButton.isEnabled = !busy
        binding.sendButton.isEnabled = !busy
        binding.clearChatButton.isEnabled = !busy
    }

    private fun sendMessage() {
        if (isBusy) return
        val text = binding.messageInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return

        if (!engine.isModelLoaded()) {
            addMessage("No model loaded yet. Tap Get SmolLM2 or Load GGUF first.", isUser = false)
            return
        }

        binding.messageInput.setText("")
        addMessage(text, isUser = true)
        setBusy(true)
        binding.statusText.text = getString(R.string.status_thinking)

        lifecycleScope.launch {
            val reply = withContext(Dispatchers.IO) {
                runCatching { engine.generate(text) }
                    .getOrElse { "Error generating reply: ${it.message}" }
            }
            addMessage(reply, isUser = false)
            val modelName = engine.currentModelName()
            binding.statusText.text = if (modelName != null) {
                getString(R.string.status_ready, modelName)
            } else {
                getString(R.string.status_no_model)
            }
            setBusy(false)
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
                addMessage("Download failed: ${err.message}", isUser = false)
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
                addMessage("Import failed: ${err.message}", isUser = false)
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
                addMessage("Loaded model: $name", isUser = false)
            }.onFailure { err ->
                binding.statusText.text = getString(R.string.status_no_model)
                addMessage("Error loading model: ${err.message}", isUser = false)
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

    private fun addMessage(text: String, isUser: Boolean) {
        adapter.addMessage(ChatMessage(text, isUser))
        binding.chatRecyclerView.scrollToPosition(messages.lastIndex)
    }

    override fun onDestroy() {
        engine.release()
        super.onDestroy()
    }
}
