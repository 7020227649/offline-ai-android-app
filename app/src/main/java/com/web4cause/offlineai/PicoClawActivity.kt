package com.web4cause.offlineai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.inputmethod.EditorInfo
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
        JarvisLog.init(filesDir)

        PicoClawActions.registerTorchCallback(this)
        refreshStatus()

        binding.picoCommandInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEND) {
                binding.picoRunButton.performClick()
                true
            } else {
                false
            }
        }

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
            PicoClawActions.openSettings(this, Settings.ACTION_WIFI_SETTINGS).onFailure {
                reportActionError("Could not open Wi-Fi settings: ${it.message}")
            }
        }
        binding.btnBluetooth.setOnClickListener {
            PicoClawActions.openSettings(this, Settings.ACTION_BLUETOOTH_SETTINGS).onFailure {
                reportActionError("Could not open Bluetooth settings: ${it.message}")
            }
        }
        binding.btnCalendar.setOnClickListener {
            promptSingleInput("Add Calendar Event", "Meeting title") { title ->
                PicoClawActions.openCalendarEvent(this, title).fold(
                    onSuccess = { binding.picoResultText.text = "Opened Calendar event creator." },
                    onFailure = { reportActionError("Could not open Calendar: ${it.message}") }
                )
            }
        }
        binding.btnBatterySaver.setOnClickListener {
            PicoClawActions.openSettings(this, Settings.ACTION_BATTERY_SAVER_SETTINGS).onFailure {
                reportActionError("Could not open Battery Saver: ${it.message}")
            }
        }

        binding.btnToggleApi.setOnClickListener {
            if (LocalOpenAiServer.isRunning()) {
                settings.autoApiServerEnabled = false
                LocalOpenAiServer.stop()
                Toast.makeText(this, "API Bridge stopped", Toast.LENGTH_SHORT).show()
                refreshStatus()
            } else {
                settings.autoApiServerEnabled = true
                binding.btnToggleApi.isEnabled = false
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) { LocalOpenAiServer.start() }
                    if (isFinishing || isDestroyed) return@launch
                    binding.btnToggleApi.isEnabled = true
                    res.onSuccess { Toast.makeText(this@PicoClawActivity, "API Bridge started!", Toast.LENGTH_SHORT).show() }
                        .onFailure { Toast.makeText(this@PicoClawActivity, "Error: ${it.message}", Toast.LENGTH_SHORT).show() }
                    refreshStatus()
                }
            }
        }

        binding.btnSavePicoConfig.setOnClickListener {
            savePicoClawConfigToDownloads()
        }

        binding.btnJarvisToggle.setOnClickListener {
            settings.jarvisEnabled = !settings.jarvisEnabled
            if (settings.jarvisEnabled && !isNotificationAccessEnabled()) {
                Toast.makeText(
                    this,
                    "Enable Notification Access for Offline Ai so Jarvis can reply!",
                    Toast.LENGTH_LONG
                ).show()
            }
            refreshStatus()
        }

        binding.btnJarvisConfig.setOnClickListener {
            showJarvisSetupDialog()
        }

        binding.btnNotifAccess.setOnClickListener {
            runCatching {
                startActivity(android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }.onFailure {
                Toast.makeText(this, "Open Settings → Notifications → Notification Access", Toast.LENGTH_LONG).show()
            }
        }

        binding.btnBatteryUnrestricted.setOnClickListener {
            runCatching {
                startActivity(android.content.Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure {
                PicoClawActions.openSettings(this, Settings.ACTION_BATTERY_SAVER_SETTINGS).onFailure { err ->
                    reportActionError("Could not open battery settings: ${err.message}")
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        binding.btnFlashlight.text = if (PicoClawActions.isTorchOn()) "Flashlight: ON" else "Flashlight"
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

        val jarvisOn = settings.jarvisEnabled
        val notifOk = isNotificationAccessEnabled()
        val targetLabel = if (settings.jarvisTargetPackage == JarvisAutoReplyService.PKG_WHATSAPP_BUSINESS) {
            "WhatsApp Business (User 0 only)"
        } else {
            "Normal WhatsApp (User 0 only)"
        }
        binding.btnJarvisToggle.text = if (jarvisOn) "${settings.jarvisName}: ON" else "${settings.jarvisName}: OFF"
        binding.btnJarvisToggle.setBackgroundResource(
            if (jarvisOn) R.drawable.bg_pill_chip_active else R.drawable.bg_pill_chip
        )
        binding.jarvisStatusText.text = buildString {
            append("Target: $targetLabel\n")
            append("Ignores Xiaomi Dual App clones & other WhatsApps.\n")
            append("Wait before takeover: ${if (settings.jarvisDelaySeconds == 0) "Instant (0s)" else "${settings.jarvisDelaySeconds}s"}")
            append(" • Auto-pause: ${settings.jarvisPauseMinutes}m\n")
            if (settings.jarvisScheduleEnabled) {
                append(String.format("Active hours: %02d:00 → %02d:00\n", settings.jarvisScheduleStartHour, settings.jarvisScheduleEndHour))
            }
            val faqCount = JarvisStore.loadFaqs(filesDir).size
            val blockedCount = JarvisStore.loadBlocklist(filesDir).size
            append("Always-On: ${if (JarvisForegroundService.isRunning()) "ACTIVE ✓" else "OFF"}")
            append(" • Custom FAQs: $faqCount • Blocked: $blockedCount\n")
            val pending = JarvisAutoReplyService.pendingCount()
            val paused = JarvisAutoReplyService.activePausedCount()
            if (pending > 0 || paused > 0) {
                append("Waiting to reply: $pending • Paused chats: $paused\n")
            }
            append("Notification Access: ${if (notifOk) "GRANTED ✓" else "NOT GRANTED (tap below)"}\n")
            append("Groups: ${if (settings.jarvisIgnoreGroups) "Ignored" else "Replying"}")
        }
        binding.jarvisLogText.text = JarvisLog.formatAll()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun reportActionError(message: String) {
        binding.picoResultText.text = message
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun isNotificationAccessEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        return enabled.split(':').any { entry ->
            ComponentName.unflattenFromString(entry)?.packageName == packageName
        }
    }

    private fun showJarvisSetupDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(6))
        }
        val nameInput = EditText(this).apply {
            hint = "Assistant name (e.g. Jarvis)"
            setText(settings.jarvisName)
        }
        val rulesInput = EditText(this).apply {
            hint = "Optional reply rule (e.g. say I'm in a meeting)"
            minLines = 2
            setText(settings.jarvisRules)
        }
        val isBusiness = settings.jarvisTargetPackage == JarvisAutoReplyService.PKG_WHATSAPP_BUSINESS
        val targetBtn = android.widget.CheckBox(this).apply {
            text = "Only WhatsApp Business (com.whatsapp.w4b, User 0)"
            isChecked = isBusiness
        }
        val ignoreGroupsCb = android.widget.CheckBox(this).apply {
            text = "Ignore group chats"
            isChecked = settings.jarvisIgnoreGroups
        }
        val delayOptions = intArrayOf(0, 30, 60, 120)
        var selectedDelay = delayOptions.minByOrNull { kotlin.math.abs(it - settings.jarvisDelaySeconds) } ?: 60
        val delayLabel = android.widget.TextView(this).apply {
            text = "Wait before Jarvis replies (cancels if you reply first):"
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(8), 0, dp(4))
        }
        val delayBtn = android.widget.Button(this).apply {
            fun label(sec: Int) = if (sec == 0) "Delay: Instant (0s)" else "Delay: ${sec}s (${if (sec == 60) "1 min — recommended" else "${sec} sec"})"
            text = label(selectedDelay)
            isAllCaps = false
            setOnClickListener {
                val nextIdx = (delayOptions.indexOf(selectedDelay) + 1) % delayOptions.size
                selectedDelay = delayOptions[nextIdx]
                text = label(selectedDelay)
            }
        }
        val alwaysOnCb = android.widget.CheckBox(this).apply {
            text = "Always-On Mode (keeps model & API alive in background)"
            isChecked = settings.jarvisAlwaysOnEnabled
        }
        val scheduleCb = android.widget.CheckBox(this).apply {
            text = "Only reply during scheduled hours"
            isChecked = settings.jarvisScheduleEnabled
        }
        val scheduleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(4))
        }
        val startHourInput = EditText(this).apply {
            hint = "Start hr (0-23)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(settings.jarvisScheduleStartHour.toString())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val endHourInput = EditText(this).apply {
            hint = "End hr (0-23)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(settings.jarvisScheduleEndHour.toString())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        scheduleRow.addView(startHourInput)
        scheduleRow.addView(endHourInput)

        val toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(4))
        }
        val editFaqBtn = android.widget.Button(this).apply {
            text = "Edit Custom FAQs"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showCustomFaqsDialog() }
        }
        val blocklistBtn = android.widget.Button(this).apply {
            text = "Blocked Contacts"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showBlocklistDialog() }
        }
        toolsRow.addView(editFaqBtn)
        toolsRow.addView(blocklistBtn)

        box.addView(nameInput)
        box.addView(rulesInput)
        box.addView(targetBtn)
        box.addView(ignoreGroupsCb)
        box.addView(alwaysOnCb)
        box.addView(scheduleCb)
        box.addView(scheduleRow)
        box.addView(delayLabel)
        box.addView(delayBtn)
        box.addView(toolsRow)

        AlertDialog.Builder(this)
            .setTitle("Setup Jarvis Auto-Reply")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setNeutralButton("Business Info") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Built-in Business Knowledge")
                    .setMessage(BusinessKnowledge.fullSummary())
                    .setPositiveButton("OK", null)
                    .setNeutralButton("Clear Log") { _, _ ->
                        JarvisLog.clear()
                        refreshStatus()
                    }
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                settings.jarvisName = nameInput.text?.toString().orEmpty()
                settings.jarvisRules = rulesInput.text?.toString().orEmpty()
                settings.jarvisTargetPackage = if (targetBtn.isChecked) {
                    JarvisAutoReplyService.PKG_WHATSAPP_BUSINESS
                } else {
                    JarvisAutoReplyService.PKG_WHATSAPP_NORMAL
                }
                settings.jarvisIgnoreGroups = ignoreGroupsCb.isChecked
                settings.jarvisDelaySeconds = selectedDelay
                settings.jarvisScheduleEnabled = scheduleCb.isChecked
                settings.jarvisScheduleStartHour = startHourInput.text?.toString()?.toIntOrNull()?.coerceIn(0, 23) ?: 21
                settings.jarvisScheduleEndHour = endHourInput.text?.toString()?.toIntOrNull()?.coerceIn(0, 23) ?: 9
                settings.jarvisAlwaysOnEnabled = alwaysOnCb.isChecked
                if (alwaysOnCb.isChecked) {
                    JarvisForegroundService.start(this).onFailure { err ->
                        Toast.makeText(this, "Always-On error: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    JarvisForegroundService.stop(this)
                }
                refreshStatus()
                Toast.makeText(this, "Saved Jarvis settings!", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showCustomFaqsDialog() {
        val faqs = JarvisStore.loadFaqs(filesDir)
        val labels = mutableListOf("+ Add Custom FAQ")
        faqs.forEach { f ->
            labels.add("${f.keywords.joinToString(", ")} → ${f.answer.take(45)}")
        }
        AlertDialog.Builder(this)
            .setTitle("Custom Business FAQs (${faqs.size})")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    val box = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(20), dp(12), dp(20), dp(6))
                    }
                    val kwInput = EditText(this).apply {
                        hint = "Keywords (comma separated, e.g. discount, coupon)"
                    }
                    val ansInput = EditText(this).apply {
                        hint = "Verified reply text (include URL if helpful)"
                        minLines = 3
                    }
                    box.addView(kwInput)
                    box.addView(ansInput)
                    AlertDialog.Builder(this)
                        .setTitle("Add FAQ")
                        .setView(box)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Save") { _, _ ->
                            if (JarvisStore.addFaq(filesDir, kwInput.text?.toString().orEmpty(), ansInput.text?.toString().orEmpty())) {
                                Toast.makeText(this, "FAQ saved! No rebuild needed.", Toast.LENGTH_SHORT).show()
                                refreshStatus()
                            } else {
                                Toast.makeText(this, "Enter keywords and answer.", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .show()
                } else {
                    val idx = which - 1
                    val target = faqs[idx]
                    AlertDialog.Builder(this)
                        .setTitle(target.keywords.joinToString(", "))
                        .setMessage(target.answer)
                        .setNegativeButton("Close", null)
                        .setPositiveButton("Delete") { _, _ ->
                            faqs.removeAt(idx)
                            JarvisStore.saveFaqs(filesDir, faqs)
                            refreshStatus()
                        }
                        .show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showBlocklistDialog() {
        val list = JarvisStore.loadBlocklist(filesDir)
        val labels = mutableListOf("+ Block Contact / Number")
        labels.addAll(list)
        AlertDialog.Builder(this)
            .setTitle("Never Auto-Reply To (${list.size})")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    promptSingleInput("Block Contact", "Name or phone digits (e.g. Mom, +919876)") { entry ->
                        list.add(entry)
                        JarvisStore.saveBlocklist(filesDir, list)
                        refreshStatus()
                        Toast.makeText(this, "Blocked \"$entry\" from Jarvis replies", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val idx = which - 1
                    val name = list[idx]
                    AlertDialog.Builder(this)
                        .setTitle("Unblock \"$name\"?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Unblock") { _, _ ->
                            list.removeAt(idx)
                            JarvisStore.saveBlocklist(filesDir, list)
                            refreshStatus()
                        }
                        .show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun promptSingleInput(title: String, hint: String, onSubmit: (String) -> Unit) {
        val input = EditText(this).apply {
            this.hint = hint
            setPadding(dp(20), dp(14), dp(20), dp(10))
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
            setPadding(dp(20), dp(12), dp(20), dp(6))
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
            if (isFinishing || isDestroyed) return@launch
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
