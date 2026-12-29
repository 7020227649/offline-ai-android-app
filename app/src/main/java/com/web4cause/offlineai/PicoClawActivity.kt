package com.web4cause.offlineai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.web4cause.offlineai.databinding.ActivityPicoclawBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PicoClawActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPicoclawBinding
    private lateinit var settings: AppSettings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPicoclawBinding.inflate(layoutInflater)
        setContentView(binding.root)
        settings = AppSettings(this)

        refreshStatus()

        binding.picoRunButton.setOnClickListener {
            val cmd = binding.picoCommandInput.text?.toString()?.trim().orEmpty()
            if (cmd.isNotEmpty()) {
                val msg = PicoClawActions.executeCommand(this, cmd)
                binding.picoResultText.text = msg
                refreshStatus()
            }
        }

        binding.btnFlashlight.setOnClickListener {
            val res = PicoClawActions.toggleFlashlight(this)
            val msg = res.fold(
                onSuccess = { on -> if (on) "Flashlight ON" else "Flashlight OFF" },
                onFailure = { "Error: ${it.message}" }
            )
            binding.picoResultText.text = msg
            binding.btnFlashlight.text = if (PicoClawActions.isTorchOn()) "Flashlight: ON" else "Flashlight"
        }

        binding.btnOpenCamera.setOnClickListener {
            val res = PicoClawActions.openCamera(this)
            binding.picoResultText.text = res.fold({ "Opened Camera." }, { "Error: ${it.message}" })
        }

        binding.btnAlarm.setOnClickListener { showAlarmDialog() }
        binding.btnTimer.setOnClickListener { showTimerDialog() }
        binding.btnCall.setOnClickListener { showCallDialog() }
        binding.btnSms.setOnClickListener { showSmsDialog() }
        binding.btnOpenApp.setOnClickListener { showOpenAppDialog() }
        binding.btnNavigate.setOnClickListener { showNavigateDialog() }

        binding.btnWifi.setOnClickListener {
            PicoClawActions.openSettings(this, Settings.ACTION_WIFI_SETTINGS)
        }
        binding.btnBluetooth.setOnClickListener {
            PicoClawActions.openSettings(this, Settings.ACTION_BLUETOOTH_SETTINGS)
        }
        binding.btnCalendar.setOnClickListener {
            promptSingleInput("Add Calendar Event", "Meeting title") { title ->
                PicoClawActions.openCalendarEvent(this, title)
            }
        }
        binding.btnBatterySaver.setOnClickListener {
            PicoClawActions.openSettings(this, Settings.ACTION_BATTERY_SAVER_SETTINGS)
        }

        binding.btnToggleApi.setOnClickListener {
            if (LocalOpenAiServer.isRunning()) {
                settings.autoApiServerEnabled = false
                LocalOpenAiServer.stop()
                Toast.makeText(this, "API Bridge stopped", Toast.LENGTH_SHORT).show()
            } else {
                settings.autoApiServerEnabled = true
                LocalOpenAiServer.start()
                    .onSuccess { Toast.makeText(this, "API Bridge started!", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, "Error: ${it.message}", Toast.LENGTH_SHORT).show() }
            }
            refreshStatus()
        }

        binding.btnSavePicoConfig.setOnClickListener {
            savePicoClawConfigToDownloads()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        binding.deviceStatusText.text = PicoClawActions.getDeviceStatusSummary(this)
        val running = LocalOpenAiServer.isRunning()
        val model = EngineHolder.engine.currentModelName() ?: "(No model loaded yet)"
        binding.picoStatusText.text = if (running) {
            "API Bridge LIVE • ${LocalOpenAiServer.BASE_URL}"
        } else {
            "12+ instant phone automations • Zero setup"
        }
        binding.apiServerInfoText.text = buildString {
            append("Status: ${if (running) "RUNNING (Auto)" else "STOPPED"}\n")
            append("Endpoint: ${LocalOpenAiServer.BASE_URL}\n")
            append("Active Model: $model\n")
            append("Requests served: ${LocalOpenAiServer.totalRequests()}")
        }
        binding.btnToggleApi.text = if (running) "Turn OFF" else "Turn ON"
        binding.btnToggleApi.setBackgroundResource(
            if (running) R.drawable.bg_pill_chip_active else R.drawable.bg_pill_chip
        )
    }

    private fun promptSingleInput(title: String, hint: String, onSubmit: (String) -> Unit) {
        val input = EditText(this).apply {
            this.hint = hint
            setPadding(48, 32, 48, 24)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Go") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) onSubmit(text)
            }
            .show()
    }

    private fun showAlarmDialog() {
        promptSingleInput("Set Alarm", "e.g. 7:30 am or 06:45") { text ->
            binding.picoResultText.text = PicoClawActions.executeCommand(this, "alarm $text")
        }
    }

    private fun showTimerDialog() {
        promptSingleInput("Set Timer", "e.g. 5 min or 30 sec") { text ->
            binding.picoResultText.text = PicoClawActions.executeCommand(this, "timer $text")
        }
    }

    private fun showCallDialog() {
        promptSingleInput("Call Phone Number", "e.g. +91 9876543210") { num ->
            binding.picoResultText.text = PicoClawActions.dialNumber(this, num).fold(
                { "Opened dialer for $num" },
                { "Error: ${it.message}" }
            )
        }
    }

    private fun showSmsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val numInput = EditText(this).apply { hint = "Phone number" }
        val bodyInput = EditText(this).apply { hint = "Message text" }
        box.addView(numInput)
        box.addView(bodyInput)
        AlertDialog.Builder(this)
            .setTitle("Send SMS")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open SMS") { _, _ ->
                val res = PicoClawActions.openSms(
                    this,
                    numInput.text?.toString().orEmpty(),
                    bodyInput.text?.toString().orEmpty()
                )
                binding.picoResultText.text = res.fold({ "Opened SMS app." }, { "Error: ${it.message}" })
            }
            .show()
    }

    private fun showOpenAppDialog() {
        promptSingleInput("Open Any App", "e.g. YouTube, WhatsApp, Chrome") { name ->
            binding.picoResultText.text = PicoClawActions.openAppByName(this, name).fold(
                { label -> "Opened $label." },
                { it.message ?: "App not found." }
            )
        }
    }

    private fun showNavigateDialog() {
        promptSingleInput("Navigate in Maps", "e.g. nearest hospital, airport") { place ->
            binding.picoResultText.text = PicoClawActions.openMaps(this, place).fold(
                { "Navigating to $place." },
                { "Error: ${it.message}" }
            )
        }
    }

    private fun savePicoClawConfigToDownloads() {
        val json = LocalOpenAiServer.picoClawConfigSnippet()
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("PicoClaw Config", json))

        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, "picoclaw_config.json")
                        put(MediaStore.Downloads.MIME_TYPE, "application/json")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: error("Downloads unavailable")
                    contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        ?: error("Write failed")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                    true
                }.getOrDefault(false)
            }
            val msg = if (saved) {
                "Saved Downloads/picoclaw_config.json & copied!"
            } else {
                "Copied PicoClaw config to clipboard!"
            }
            binding.picoResultText.text = msg
            Toast.makeText(this@PicoClawActivity, msg, Toast.LENGTH_LONG).show()
        }
    }
}
