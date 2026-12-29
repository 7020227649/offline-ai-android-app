package com.web4cause.offlineai

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.web4cause.offlineai.databinding.ActivityMindMapBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MindMapActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_INITIAL_TOPIC = "initial_topic"
        const val EXTRA_INITIAL_OUTLINE = "initial_outline"
    }

    private lateinit var binding: ActivityMindMapBinding
    private lateinit var settings: AppSettings
    private val engine get() = EngineHolder.engine

    private var currentDoc: MindMapDocument? = null
    private var selectedNodeId: String? = null
    private var isWorking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMindMapBinding.inflate(layoutInflater)
        setContentView(binding.root)
        settings = AppSettings(this)

        binding.mindMapView.setOnNodeSelectedListener { node ->
            selectedNodeId = node.id
            updateSelectedLabel()
        }

        binding.generateMapButton.setOnClickListener {
            if (!isWorking) {
                val topic = binding.topicInput.text?.toString()?.trim().orEmpty()
                if (topic.isNotEmpty()) generateMindMap(topic)
            }
        }

        binding.savedMapsButton.setOnClickListener {
            if (!isWorking) showSavedMapsDialog()
        }

        binding.exportMapButton.setOnClickListener {
            if (!isWorking) showExportDialog()
        }

        binding.addChildButton.setOnClickListener {
            if (!isWorking) promptAddChild()
        }

        binding.editNodeButton.setOnClickListener {
            if (!isWorking) promptEditNode()
        }

        binding.expandAiButton.setOnClickListener {
            if (!isWorking) expandSelectedWithAi()
        }

        binding.deleteNodeButton.setOnClickListener {
            if (!isWorking) deleteSelectedNode()
        }

        binding.fitMapButton.setOnClickListener {
            binding.mindMapView.fitToScreen()
        }

        val initialOutline = intent.getStringExtra(EXTRA_INITIAL_OUTLINE)
        val initialTopic = intent.getStringExtra(EXTRA_INITIAL_TOPIC)
        if (!initialOutline.isNullOrBlank()) {
            val title = initialTopic?.take(40)?.ifBlank { "Mind Map" } ?: "Mind Map"
            val root = MindMapParser.parseFromAiOutput(initialOutline, title)
            setDocument(MindMapDocument(title = root.label, root = root), save = true, fit = true)
            binding.topicInput.setText(root.label)
            binding.mapStatusText.text = "Created from chat (${root.countNodes()} nodes)"
        } else {
            val latest = MindMapStorage.loadAll(filesDir).firstOrNull()
            if (latest != null) {
                setDocument(latest, save = false, fit = true)
                binding.topicInput.setText(latest.title)
                binding.mapStatusText.text = "Loaded \"${latest.title}\" (${latest.root.countNodes()} nodes)"
            } else {
                val starter = MindNode(
                    label = "My Idea",
                    children = mutableListOf(
                        MindNode(label = "Goals"),
                        MindNode(label = "Steps"),
                        MindNode(label = "Notes")
                    )
                )
                setDocument(MindMapDocument(title = "My Idea", root = starter), save = false, fit = true)
            }
        }
    }

    private fun setWorking(working: Boolean) {
        isWorking = working
        binding.generateMapButton.isEnabled = !working
        binding.savedMapsButton.isEnabled = !working
        binding.exportMapButton.isEnabled = !working
        binding.addChildButton.isEnabled = !working
        binding.editNodeButton.isEnabled = !working
        binding.expandAiButton.isEnabled = !working
        binding.deleteNodeButton.isEnabled = !working
    }

    private fun setDocument(doc: MindMapDocument, save: Boolean, fit: Boolean) {
        currentDoc = doc
        val validSelection = selectedNodeId?.takeIf { doc.root.findById(it) != null } ?: doc.root.id
        selectedNodeId = validSelection
        binding.mindMapView.setMindMap(doc.root, selectId = validSelection, fitView = fit)
        updateSelectedLabel()
        if (save) {
            lifecycleScope.launch(Dispatchers.IO) {
                MindMapStorage.saveOrUpdate(filesDir, doc)
            }
        }
    }

    private fun selectedNode(): MindNode? {
        val doc = currentDoc ?: return null
        val id = selectedNodeId ?: return doc.root
        return doc.root.findById(id) ?: doc.root
    }

    private fun updateSelectedLabel() {
        val node = selectedNode()
        binding.selectedNodeText.text = if (node != null) {
            "Selected: ${node.label}  •  Tap any node to edit or expand"
        } else {
            "No node selected"
        }
    }

    private fun generateMindMap(topic: String) {
        if (!engine.isModelLoaded()) {
            Toast.makeText(this, "Load a model in chat first.", Toast.LENGTH_SHORT).show()
            return
        }

        setWorking(true)
        val genConfig = settings.loadGenerationConfig().copy(
            maxTokens = settings.loadGenerationConfig().maxTokens.coerceAtLeast(320),
            systemPrompt = "You are a concise mind map architect. Output only indented bullet points."
        )
        val useWeb = settings.webSearchEnabled
        val buffer = StringBuilder()

        lifecycleScope.launch {
            val webContext = if (useWeb) {
                binding.mapStatusText.text = "Searching web for \"$topic\"…"
                val hits = withContext(Dispatchers.IO) { WebSearchClient.search(topic) }
                WebSearchClient.formatContext(hits)
            } else {
                ""
            }

            if (isFinishing || isDestroyed) return@launch
            binding.mapStatusText.text = "Generating mind map…"
            val prompt = MindMapParser.buildGenerationPrompt(topic, webContext)
            val result = withContext(Dispatchers.IO) {
                engine.generateStream(
                    history = listOf(ChatMessage(text = prompt, isUser = true)),
                    config = genConfig
                ) { chunk ->
                    buffer.append(chunk)
                }
            }
            if (isFinishing || isDestroyed) return@launch

            result.onSuccess {
                val root = MindMapParser.parseFromAiOutput(buffer.toString(), topic)
                val doc = MindMapDocument(title = topic, root = root)
                setDocument(doc, save = true, fit = true)
                binding.mapStatusText.text = "Generated \"${doc.title}\" (${root.countNodes()} nodes)"
            }.onFailure { err ->
                binding.mapStatusText.text = "Error: ${err.message}"
            }
            setWorking(false)
        }
    }

    private fun expandSelectedWithAi() {
        val doc = currentDoc ?: return
        val node = selectedNode() ?: return
        if (!engine.isModelLoaded()) {
            Toast.makeText(this, "Load a model in chat first.", Toast.LENGTH_SHORT).show()
            return
        }

        setWorking(true)
        binding.mapStatusText.text = "Expanding \"${node.label}\" with AI…"
        val path = buildPathString(doc.root, node.id)
        val prompt = MindMapParser.buildExpandPrompt(doc.title, node.label, path)
        val genConfig = settings.loadGenerationConfig().copy(
            maxTokens = 160,
            systemPrompt = "Output only 3 to 5 concise bullet points starting with '- '."
        )
        val buffer = StringBuilder()

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                engine.generateStream(
                    history = listOf(ChatMessage(text = prompt, isUser = true)),
                    config = genConfig
                ) { chunk ->
                    buffer.append(chunk)
                }
            }
            if (isFinishing || isDestroyed) return@launch

            result.onSuccess {
                val items = MindMapParser.parseFlatBullets(buffer.toString(), maxItems = 5)
                if (items.isEmpty()) {
                    binding.mapStatusText.text = "No new sub-ideas generated. Try again."
                } else {
                    for (item in items) {
                        node.children.add(MindNode(label = item))
                    }
                    setDocument(doc, save = true, fit = true)
                    binding.mapStatusText.text = "Added ${items.size} branches to \"${node.label}\""
                }
            }.onFailure { err ->
                binding.mapStatusText.text = "Expand error: ${err.message}"
            }
            setWorking(false)
        }
    }

    private fun buildPathString(root: MindNode, targetId: String): String {
        val path = mutableListOf<String>()
        fun dfs(node: MindNode): Boolean {
            path.add(node.label)
            if (node.id == targetId) return true
            for (c in node.children) {
                if (dfs(c)) return true
            }
            path.removeAt(path.lastIndex)
            return false
        }
        dfs(root)
        return path.joinToString(" > ")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun promptAddChild() {
        val doc = currentDoc ?: return
        val parent = selectedNode() ?: return
        val input = EditText(this).apply {
            hint = "New branch name"
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }
        AlertDialog.Builder(this)
            .setTitle("Add child to \"${parent.label}\"")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    val child = MindNode(label = text)
                    parent.children.add(child)
                    selectedNodeId = child.id
                    setDocument(doc, save = true, fit = false)
                    binding.mapStatusText.text = "Added \"$text\""
                }
            }
            .show()
    }

    private fun promptEditNode() {
        val doc = currentDoc ?: return
        val node = selectedNode() ?: return
        val input = EditText(this).apply {
            setText(node.label)
            setSelection(node.label.length)
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }
        AlertDialog.Builder(this)
            .setTitle("Rename node")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    node.label = text
                    if (node.id == doc.root.id) doc.title = text
                    setDocument(doc, save = true, fit = false)
                    binding.mapStatusText.text = "Renamed to \"$text\""
                }
            }
            .show()
    }

    private fun deleteSelectedNode() {
        val doc = currentDoc ?: return
        val node = selectedNode() ?: return
        if (node.id == doc.root.id) {
            Toast.makeText(this, "Cannot delete root node. Use Rename instead.", Toast.LENGTH_SHORT).show()
            return
        }
        val parent = doc.root.findParentOf(node.id)
        if (doc.root.deleteById(node.id)) {
            selectedNodeId = parent?.id ?: doc.root.id
            setDocument(doc, save = true, fit = false)
            binding.mapStatusText.text = "Deleted \"${node.label}\""
        }
    }

    private fun showSavedMapsDialog() {
        val list = MindMapStorage.loadAll(filesDir)
        if (list.isEmpty()) {
            Toast.makeText(this, "No saved mind maps yet.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = list.map { "${it.title} (${it.root.countNodes()} nodes)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Saved Mind Maps")
            .setItems(labels) { _, idx ->
                val chosen = list[idx]
                AlertDialog.Builder(this)
                    .setTitle(chosen.title)
                    .setItems(arrayOf("Open", "Delete")) { _, action ->
                        if (action == 0) {
                            setDocument(chosen, save = false, fit = true)
                            binding.topicInput.setText(chosen.title)
                            binding.mapStatusText.text = "Loaded \"${chosen.title}\""
                        } else {
                            MindMapStorage.delete(filesDir, chosen.id)
                            binding.mapStatusText.text = "Deleted saved map \"${chosen.title}\""
                        }
                    }
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showExportDialog() {
        val doc = currentDoc ?: return
        AlertDialog.Builder(this)
            .setTitle("Export Mind Map")
            .setItems(arrayOf("Share as PNG Image", "Share as Text Outline")) { _, which ->
                if (which == 0) {
                    shareAsPng(doc)
                } else {
                    runCatching {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, doc.title)
                            putExtra(Intent.EXTRA_TEXT, "${doc.title}\n\n${doc.root.toOutlineText()}")
                        }
                        startActivity(Intent.createChooser(shareIntent, "Share Mind Map Outline"))
                    }.onFailure { err ->
                        Toast.makeText(this, "Could not share outline: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun shareAsPng(doc: MindMapDocument) {
        val bmp = binding.mindMapView.renderToBitmap()
        if (bmp == null) {
            Toast.makeText(this, "Nothing to export yet.", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(cacheDir, "exports").apply { mkdirs() }
                    val out = File(dir, "mindmap_${System.currentTimeMillis()}.png")
                    out.outputStream().use { stream ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
                    }
                    bmp.recycle()
                    out
                }.getOrNull()
            }
            if (isFinishing || isDestroyed) return@launch
            if (file == null) {
                Toast.makeText(this@MindMapActivity, "Failed to export PNG.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            runCatching {
                val uri = FileProvider.getUriForFile(
                    this@MindMapActivity,
                    "${packageName}.fileprovider",
                    file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, doc.title)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "Share Mind Map PNG"))
            }.onFailure { err ->
                Toast.makeText(this@MindMapActivity, "Could not share PNG: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroy() {
        if (isWorking) {
            engine.stopGeneration()
        }
        super.onDestroy()
    }
}
