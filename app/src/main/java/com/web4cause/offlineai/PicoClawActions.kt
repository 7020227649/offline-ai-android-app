package com.web4cause.offlineai

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import java.util.Locale

/**
 * Real, permission-safe Android 10+ phone automations powering the PicoClaw Hub GUI.
 * Zero root, zero Termux required — every action handles missing apps gracefully.
 */
object PicoClawActions {

    @Volatile
    private var torchOn = false
    @Volatile
    private var backCameraId: String? = null
    @Volatile
    private var torchCallbackRegistered = false

    fun isTorchOn(): Boolean = torchOn

    fun registerTorchCallback(context: Context) {
        if (torchCallbackRegistered) return
        synchronized(this) {
            if (torchCallbackRegistered) return
            runCatching {
                val cm = context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val targetId = findTorchCameraId(cm)
                backCameraId = targetId
                cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (backCameraId == null || cameraId == backCameraId) {
                            torchOn = enabled
                        }
                    }
                }, android.os.Handler(android.os.Looper.getMainLooper()))
                torchCallbackRegistered = true
            }
        }
    }

    private fun findTorchCameraId(cm: CameraManager): String? {
        return cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }

    fun toggleFlashlight(context: Context, forceState: Boolean? = null): Result<Boolean> = runCatching {
        registerTorchCallback(context)
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = backCameraId ?: findTorchCameraId(cm)?.also { backCameraId = it }
            ?: error("No flashlight available on this device")

        val next = forceState ?: !torchOn
        cm.setTorchMode(cameraId, next)
        torchOn = next
        next
    }

    fun openAppByName(context: Context, appQuery: String): Result<String> = runCatching {
        val q = appQuery.trim().lowercase(Locale.US)
        require(q.isNotEmpty()) { "Enter an app name" }

        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)

        val match = apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase(Locale.US)
            label == q
        } ?: apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase(Locale.US)
            label.contains(q)
        } ?: apps.firstOrNull { info ->
            info.activityInfo.packageName.lowercase(Locale.US).contains(q)
        } ?: error("App \"$appQuery\" not found on this phone")

        val pkg = match.activityInfo.packageName
        val label = match.loadLabel(pm).toString()
        val launch = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: error("Could not launch \"$label\"")
        context.startActivity(launch)
        label
    }

    fun openCamera(context: Context): Result<Unit> = runCatching {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun setAlarm(context: Context, hour: Int, minute: Int, message: String = "Offline Ai Alarm"): Result<Unit> =
        runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

    fun setTimer(context: Context, seconds: Int, message: String = "Offline Ai Timer"): Result<Unit> =
        runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

    fun dialNumber(context: Context, number: String): Result<Unit> = runCatching {
        val clean = number.replace(Regex("[^0-9+*#]"), "")
        require(clean.isNotEmpty()) { "Enter a valid phone number" }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun openSms(context: Context, number: String, body: String): Result<Unit> = runCatching {
        val clean = number.replace(Regex("[^0-9+*#]"), "")
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$clean")).apply {
            putExtra("sms_body", body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun openMaps(context: Context, destination: String): Result<Unit> = runCatching {
        val encoded = Uri.encode(destination.trim())
        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(navIntent) }.getOrElse { context.startActivity(fallback) }
    }

    fun openSettings(context: Context, action: String): Result<Unit> = runCatching {
        val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.startActivity(intent)
    }

    fun openCalendarEvent(context: Context, title: String): Result<Unit> = runCatching {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title.ifBlank { "Offline Ai Event" })
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun openWebUrl(context: Context, urlOrQuery: String): Result<Unit> = runCatching {
        val trimmed = urlOrQuery.trim()
        val url = when {
            trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun getDeviceStatusSummary(context: Context): String {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val availRam = ModelCatalog.formatBytes(memInfo.availMem)
        val totalRam = ModelCatalog.formatBytes(memInfo.totalMem)

        val freeStorage = runCatching {
            ModelCatalog.formatBytes(StatFs(Environment.getDataDirectory().path).availableBytes)
        }.getOrDefault("N/A")

        return buildString {
            append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
            append("Battery: ${if (pct >= 0) "$pct%" else "N/A"}${if (charging) " (Charging)" else ""}\n")
            append("RAM: $availRam free / $totalRam total\n")
            append("Storage free: $freeStorage")
        }
    }

    /** Executes a natural-language phone command and returns a friendly status message. */
    fun executeCommand(context: Context, raw: String): String {
        val text = raw.trim()
        val lower = text.lowercase(Locale.US)

        return when {
            lower.contains("flashlight") || lower.contains("torch") -> {
                val force = when {
                    lower.contains("off") -> false
                    lower.contains("on") -> true
                    else -> null
                }
                toggleFlashlight(context, force).fold(
                    onSuccess = { on -> if (on) "Flashlight turned ON." else "Flashlight turned OFF." },
                    onFailure = { "Flashlight error: ${it.message}" }
                )
            }
            lower.startsWith("open camera") || lower == "camera" -> {
                openCamera(context).fold(
                    onSuccess = { "Opened Camera." },
                    onFailure = { "Could not open Camera: ${it.message}" }
                )
            }
            lower.contains("wifi") || lower.contains("wi-fi") -> {
                openSettings(context, Settings.ACTION_WIFI_SETTINGS).fold(
                    onSuccess = { "Opened Wi-Fi settings." },
                    onFailure = { "Could not open Wi-Fi settings." }
                )
            }
            lower.contains("bluetooth") -> {
                openSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS).fold(
                    onSuccess = { "Opened Bluetooth settings." },
                    onFailure = { "Could not open Bluetooth settings." }
                )
            }
            lower.contains("battery") -> {
                if (lower.contains("setting") || lower.contains("saver")) {
                    openSettings(context, Settings.ACTION_BATTERY_SAVER_SETTINGS)
                }
                getDeviceStatusSummary(context)
            }
            lower.contains("alarm") -> {
                val match = Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""", RegexOption.IGNORE_CASE).find(lower)
                if (match != null) {
                    var h = match.groupValues[1].toIntOrNull() ?: 7
                    val m = match.groupValues[2].toIntOrNull() ?: 0
                    val ampm = match.groupValues[3].lowercase(Locale.US)
                    if (m !in 0..59 || (ampm.isNotEmpty() && h !in 1..12) || (ampm.isEmpty() && h !in 0..23)) {
                        "Invalid alarm time. Try e.g. \"alarm 7:30 am\" or \"alarm 18:45\"."
                    } else {
                        if (ampm == "pm" && h < 12) h += 12
                        if (ampm == "am" && h == 12) h = 0
                        setAlarm(context, h, m).fold(
                            onSuccess = { String.format(Locale.US, "Alarm set for %02d:%02d.", h, m) },
                            onFailure = { "Could not set alarm: ${it.message}" }
                        )
                    }
                } else {
                    setAlarm(context, 7, 0).fold(
                        onSuccess = { "Opened alarm dialog (7:00 AM)." },
                        onFailure = { "Could not open alarm app." }
                    )
                }
            }
            lower.contains("timer") -> {
                val match = Regex("""(\d+)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)?\b""", RegexOption.IGNORE_CASE).find(lower)
                val amount = match?.groupValues?.get(1)?.toIntOrNull() ?: 5
                val unit = match?.groupValues?.get(2)?.lowercase(Locale.US).orEmpty()
                val secs = when {
                    unit.startsWith("s") -> amount
                    unit.startsWith("h") -> amount * 3600
                    else -> amount * 60
                }
                setTimer(context, secs).fold(
                    onSuccess = { "Started ${secs}s timer." },
                    onFailure = { "Could not set timer: ${it.message}" }
                )
            }
            lower.startsWith("call ") -> {
                val num = text.substring(5).trim()
                dialNumber(context, num).fold(
                    onSuccess = { "Opened dialer for $num." },
                    onFailure = { "Could not dial: ${it.message}" }
                )
            }
            lower.startsWith("navigate to ") || lower.startsWith("directions to ") -> {
                val place = text.substringAfter(" to ").trim()
                openMaps(context, place).fold(
                    onSuccess = { "Opening navigation to $place." },
                    onFailure = { "Could not open maps: ${it.message}" }
                )
            }
            lower.startsWith("open ") -> {
                val target = text.substring(5).trim()
                if (target.contains('.') && !target.contains(' ')) {
                    openWebUrl(context, target).fold(
                        onSuccess = { "Opened $target." },
                        onFailure = { "Could not open $target." }
                    )
                } else {
                    openAppByName(context, target).fold(
                        onSuccess = { label -> "Opened $label." },
                        onFailure = { it.message ?: "App not found." }
                    )
                }
            }
            lower.startsWith("search ") -> {
                val q = text.substring(7).trim()
                openWebUrl(context, q).fold(
                    onSuccess = { "Searching web for \"$q\"." },
                    onFailure = { "Could not open browser." }
                )
            }
            lower.contains("calendar") || lower.contains("event") || lower.contains("meeting") -> {
                openCalendarEvent(context, text).fold(
                    onSuccess = { "Opened Calendar event creator." },
                    onFailure = { "Could not open Calendar." }
                )
            }
            else -> "Try: \"turn on flashlight\", \"set alarm 7:30 am\", \"set timer 5 min\", \"open YouTube\", \"call 12345\", \"navigate to airport\", or \"battery\"."
        }
    }
}
