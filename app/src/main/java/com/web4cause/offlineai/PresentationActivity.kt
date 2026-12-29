package com.web4cause.offlineai

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.web4cause.offlineai.databinding.ActivityPptBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class PresentationActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_INITIAL_TOPIC = "initial_topic"
        const val EXTRA_INITIAL_TEXT = "initial_text"
    }

    private lateinit var binding: ActivityPptBinding
    private lateinit var settings: AppSettings
    private val engine get() = EngineHolder.engine

    private val slideCounts = listOf(4, 6, 8)
    private var selectedSlideCount = 6
    private var deckTitle = "My Presentation"
    private val slides = mutableListOf<SlideData>()
    private var isWorking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPptBinding.inflate(layoutInflater)
        setContentView(binding.root)
        settings = AppSettings(this)

        binding.slideCountButton.setOnClickListener {
            val nextIdx = (slideCounts.indexOf(selectedSlideCount) + 1) % slideCounts.size
            selectedSlideCount = slideCounts[nextIdx]
            binding.slideCountButton.text = "$selectedSlideCount slides"
        }

        binding.generatePptButton.setOnClickListener {
            if (!isWorking) {
                val topic = binding.pptTopicInput.text?.toString()?.trim().orEmpty()
                if (topic.isNotEmpty()) generateDeck(topic)
            }
        }

        binding.addSlideButton.setOnClickListener {
            if (!isWorking) {
                val newSlide = SlideData(
                    title = "New Slide ${slides.size + 1}",
                    bullets = mutableListOf("Key point 1", "Key point 2")
                )
                slides.add(newSlide)
                renderSlides()
                showEditSlideDialog(slides.lastIndex)
            }
        }

        binding.exportPptButton.setOnClickListener {
            if (!isWorking) exportPptx()
        }

        val initialText = intent.getStringExtra(EXTRA_INITIAL_TEXT)
        val initialTopic = intent.getStringExtra(EXTRA_INITIAL_TOPIC)
        if (!initialText.isNullOrBlank()) {
            deckTitle = initialTopic?.take(60)?.ifBlank { "Presentation" } ?: "Presentation"
            slides.clear()
            slides.addAll(PptParser.parseFromAiOutput(initialText, deckTitle))
            binding.pptTopicInput.setText(deckTitle)
            binding.pptStatusText.text = "Created ${slides.size + 1} slides from chat"
        } else {
            slides.add(
                SlideData(
                    title = "Introduction",
                    bullets = mutableListOf(
                        "Enter a topic above and tap Generate",
                        "Edit any slide title or bullets before exporting",
                        "Tap Export .PPTX to open in PowerPoint or Google Slides"
                    )
                )
            )
        }
        renderSlides()
    }

    private fun setWorking(working: Boolean) {
        isWorking = working
        binding.generatePptButton.isEnabled = !working
        binding.addSlideButton.isEnabled = !working
        binding.exportPptButton.isEnabled = !working
        binding.slideCountButton.isEnabled = !working
    }

    private fun generateDeck(topic: String) {
        if (!engine.isModelLoaded()) {
            Toast.makeText(this, "Load a model in chat first.", Toast.LENGTH_SHORT).show()
            return
        }

        setWorking(true)
        deckTitle = topic
        val genConfig = settings.loadGenerationConfig().copy(
            maxTokens = settings.loadGenerationConfig().maxTokens.coerceAtLeast(512),
            systemPrompt = "You are a presentation designer. Output only Slide N: Title and bullet points."
        )
        val useWeb = settings.webSearchEnabled
        val buffer = StringBuilder()

        lifecycleScope.launch {
            val webContext = if (useWeb) {
                binding.pptStatusText.text = "Searching web for \"$topic\"…"
                val hits = withContext(Dispatchers.IO) { WebSearchClient.search(topic) }
                WebSearchClient.formatContext(hits)
            } else {
                ""
            }

            if (isFinishing || isDestroyed) return@launch
            binding.pptStatusText.text = "Generating $selectedSlideCount-slide deck…"
            val prompt = PptParser.buildPrompt(topic, selectedSlideCount, webContext)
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
                slides.clear()
                slides.addAll(PptParser.parseFromAiOutput(buffer.toString(), topic))
                renderSlides()
                binding.pptStatusText.text =
                    "Ready • ${slides.size + 1} slides (Title + ${slides.size} content)"
            }.onFailure { err ->
                binding.pptStatusText.text = "Error: ${err.message}"
            }
            setWorking(false)
        }
    }

    private fun renderSlides() {
        val container = binding.slidesContainer
        container.removeAllViews()

        // Title slide preview card
        val titleCard = LayoutInflater.from(this).inflate(R.layout.item_slide, container, false)
        titleCard.findViewById<TextView>(R.id.slideNumberText).text = "SLIDE 1 • TITLE SLIDE"
        titleCard.findViewById<TextView>(R.id.slideTitleText).text = deckTitle
        titleCard.findViewById<TextView>(R.id.slideBulletsText).text =
            "Generated by Offline Ai • web4cause.com"
        titleCard.findViewById<Button>(R.id.editSlideButton).setOnClickListener {
            showEditDeckTitleDialog()
        }
        titleCard.findViewById<Button>(R.id.deleteSlideButton).visibility = android.view.View.GONE
        container.addView(titleCard)

        slides.forEachIndexed { idx, slide ->
            val card = LayoutInflater.from(this).inflate(R.layout.item_slide, container, false)
            card.findViewById<TextView>(R.id.slideNumberText).text =
                "SLIDE ${idx + 2} OF ${slides.size + 1}"
            card.findViewById<TextView>(R.id.slideTitleText).text = slide.title
            card.findViewById<TextView>(R.id.slideBulletsText).text =
                slide.bullets.joinToString("\n") { "• $it" }
            card.findViewById<Button>(R.id.editSlideButton).setOnClickListener {
                showEditSlideDialog(idx)
            }
            card.findViewById<Button>(R.id.deleteSlideButton).setOnClickListener {
                slides.removeAt(idx)
                renderSlides()
            }
            container.addView(card)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showEditDeckTitleDialog() {
        val input = EditText(this).apply {
            setText(deckTitle)
            setSelection(deckTitle.length)
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }
        AlertDialog.Builder(this)
            .setTitle("Edit Deck Title")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    deckTitle = text
                    binding.pptTopicInput.setText(text)
                    renderSlides()
                }
            }
            .show()
    }

    private fun showEditSlideDialog(index: Int) {
        val slide = slides.getOrNull(index) ?: return
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(6))
        }
        val titleInput = EditText(this).apply {
            hint = "Slide title"
            setText(slide.title)
        }
        val bulletsInput = EditText(this).apply {
            hint = "One bullet point per line"
            minLines = 4
            setText(slide.bullets.joinToString("\n"))
        }
        wrapper.addView(titleInput)
        wrapper.addView(bulletsInput)

        AlertDialog.Builder(this)
            .setTitle("Edit Slide ${index + 2}")
            .setView(wrapper)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val newTitle = titleInput.text?.toString()?.trim().orEmpty()
                val newBullets = bulletsInput.text?.toString()
                    ?.lines()
                    ?.map { it.trim().removePrefix("•").removePrefix("-").trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                if (newTitle.isNotEmpty()) slide.title = newTitle
                slide.bullets.clear()
                slide.bullets.addAll(newBullets)
                renderSlides()
            }
            .show()
    }

    private fun exportPptx() {
        if (slides.isEmpty()) {
            Toast.makeText(this, "Add at least one slide first.", Toast.LENGTH_SHORT).show()
            return
        }
        setWorking(true)
        binding.pptStatusText.text = "Building .pptx file…"

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val safeSlug = deckTitle
                        .lowercase()
                        .replace(Regex("[^a-z0-9]+"), "_")
                        .trim('_')
                        .take(32)
                        .ifEmpty { "presentation" }
                    val exportDir = File(cacheDir, "exports").apply { mkdirs() }
                    val outFile = File(exportDir, "${safeSlug}.pptx")
                    PptxGenerator.generate(
                        deckTitle = deckTitle,
                        subtitle = "Generated by Offline Ai • web4cause.com",
                        slides = slides,
                        outFile = outFile
                    )
                }
            }

            if (isFinishing || isDestroyed) return@launch
            setWorking(false)
            result.onSuccess { file ->
                binding.pptStatusText.text = "Exported ${file.name} (${slides.size + 1} slides)"
                runCatching {
                    val uri = FileProvider.getUriForFile(
                        this@PresentationActivity,
                        "${packageName}.fileprovider",
                        file
                    )
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, deckTitle)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(shareIntent, "Share / Open PPTX"))
                }.onFailure { err ->
                    Toast.makeText(this@PresentationActivity, "Could not share PPTX: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }.onFailure { err ->
                binding.pptStatusText.text = "Export failed: ${err.message}"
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
