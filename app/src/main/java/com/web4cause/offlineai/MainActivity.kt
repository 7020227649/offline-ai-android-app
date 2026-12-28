package com.web4cause.offlineai

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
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

    companion object {
        private const val SMOLLM2_FILE = "SmolLM2-135M-Instruct-Q4_K_M.gguf"
        private const val SMOLLM2_URL =
            "https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-Q4_K_M.gguf"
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

        // Auto-load SmolLM2 if already downloaded
        val cachedModel = File(filesDir, SMOLLM2_FILE)
        if (cachedModel.exists() && cachedModel.length() > 1_000_000L) {
            loadLocalFile(cachedModel)
        }

        binding.downloadModelButton.setOnClickListener {
            downloadSmolLM2()
        }

        binding.loadModelButton.setOnClickListener {
            pickModelLauncher.launch(arrayOf("*/*"))
        }

        binding.sendButton.setOnClickListener {
            sendMessage()
        }
    }

    private fun sendMessage() {
        val text = binding.messageInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return

        binding.messageInput.setText("")
        addMessage(text, isUser = true)
        binding.sendButton.isEnabled = false

        lifecycleScope.launch {
            val reply = withContext(Dispatchers.IO) {
                engine.generate(text)
            }
            addMessage(reply, isUser = false)
            binding.sendButton.isEnabled = true
        }
    }

    private fun downloadSmolLM2() {
        val dest = File(filesDir, SMOLLM2_FILE)
        binding.downloadModelButton.isEnabled = false
        binding.loadModelButton.isEnabled = false
        binding.statusText.text = "Downloading SmolLM2-135M…"

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (URL(SMOLLM2_URL).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 15_000
                        readTimeout = 30_000
                    }
                    conn.connect()
                    if (conn.responseCode !in 200..299) {
                        error("HTTP ${conn.responseCode}")
                    }
                    val total = conn.contentLengthLong
                    var downloaded = 0L
                    var lastPct = -1

                    conn.inputStream.use { input ->
                        dest.outputStream().use { output ->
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
                                            binding.statusText.text = "Downloading SmolLM2-135M… $pct%"
                                        }
                                    }
                                }
                            }
                        }
                    }
                    conn.disconnect()
                    dest
                }
            }

            binding.downloadModelButton.isEnabled = true
            binding.loadModelButton.isEnabled = true

            result.onSuccess { file ->
                loadLocalFile(file)
            }.onFailure { err ->
                dest.delete()
                binding.statusText.text = getString(R.string.status_no_model)
                addMessage("Download failed: ${err.message}", isUser = false)
            }
        }
    }

    private fun copyAndLoadModel(uri: Uri) {
        binding.statusText.text = "Importing model…"
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val fileName = queryDisplayName(uri) ?: "model.gguf"
                val dest = File(filesDir, fileName)
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                dest
            }
            loadLocalFile(file)
        }
    }

    private fun loadLocalFile(file: File) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { engine.loadModel(file) }
            result.onSuccess { name ->
                binding.statusText.text = getString(R.string.status_ready, name)
                addMessage("Loaded model: $name", isUser = false)
            }.onFailure { err ->
                binding.statusText.text = getString(R.string.status_no_model)
                addMessage("Error loading model: ${err.message}", isUser = false)
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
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
