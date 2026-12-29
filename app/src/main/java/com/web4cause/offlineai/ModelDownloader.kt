package com.web4cause.offlineai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Resumable HTTP downloader for large GGUF models (up to 2.5 GB).
 * Supports HTTP Range resume, GGUF magic-header validation, and a compact
 * progress notification so users can safely switch apps while downloading.
 */
object ModelDownloader {
    private const val MAX_REDIRECTS = 5
    private const val CHANNEL_ID = "offline_ai_downloads"
    private const val NOTIF_ID = 4102

    fun hasGgufMagic(file: File): Boolean = runCatching {
        if (!file.exists() || file.length() < 4L) return false
        FileInputStream(file).use { fis ->
            val magic = ByteArray(4)
            if (fis.read(magic) != 4) return false
            magic[0] == 'G'.code.toByte() &&
                magic[1] == 'G'.code.toByte() &&
                magic[2] == 'U'.code.toByte() &&
                magic[3] == 'F'.code.toByte()
        }
    }.getOrDefault(false)

    fun partialFile(filesDir: File, fileName: String): File = File(filesDir, "$fileName.part")

    suspend fun downloadWithResume(
        context: Context,
        initialUrl: String,
        dest: File,
        temp: File,
        displayName: String,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = runCatching {
        ensureChannel(context)
        val existingBytes = if (temp.exists()) temp.length() else 0L
        val (conn, isResuming, resolvedTotal) = openResumableConnection(initialUrl, existingBytes)

        try {
            if (conn.responseCode == 416 && existingBytes >= ModelCatalog.MIN_MODEL_BYTES) {
                // Server reports range already complete — validate & finalize!
                if (!hasGgufMagic(temp)) {
                    temp.delete()
                    error("Downloaded file is not a valid GGUF model.")
                }
                finalizeAtomic(temp, dest)
                cancelNotification(context)
                return@runCatching dest
            }

            val startOffset = if (isResuming) existingBytes else 0L
            val total = if (resolvedTotal > 0L) resolvedTotal else -1L
            var downloaded = startOffset
            var lastPct = -1

            conn.inputStream.use { input ->
                FileOutputStream(temp, isResuming).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (total > 0L) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct, downloaded, total)
                                if (pct % 5 == 0 || pct == 100) {
                                    postProgressNotification(context, displayName, pct)
                                }
                            }
                        }
                    }
                }
            }

            if (downloaded < ModelCatalog.MIN_MODEL_BYTES || (total > 0L && downloaded < total)) {
                error("Download paused at ${ModelCatalog.formatBytes(downloaded)}. Tap Resume to continue.")
            }
            if (!hasGgufMagic(temp)) {
                temp.delete()
                error("Downloaded file is not a valid GGUF model (bad header).")
            }
            finalizeAtomic(temp, dest)
            cancelNotification(context)
            dest
        } catch (e: Throwable) {
            cancelNotification(context)
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun finalizeAtomic(temp: File, dest: File) {
        if (!temp.renameTo(dest)) {
            if (dest.exists()) dest.delete()
            if (!temp.renameTo(dest)) {
                error("Could not finalize downloaded model file.")
            }
        }
    }

    private data class ConnInfo(
        val conn: HttpURLConnection,
        val isResuming: Boolean,
        val totalBytes: Long
    )

    private fun openResumableConnection(initialUrl: String, existingBytes: Long): ConnInfo {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "OfflineAi/2.7 (web4cause.com)")
                if (existingBytes > 0L) {
                    setRequestProperty("Range", "bytes=$existingBytes-")
                }
            }
            conn.connect()
            val code = conn.responseCode
            when {
                code in 300..399 -> {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) error("Redirect missing Location header (HTTP $code)")
                    currentUrl = URL(URL(currentUrl), location).toString()
                }
                code == 206 -> {
                    val rangeHeader = conn.getHeaderField("Content-Range").orEmpty()
                    val totalFromRange = rangeHeader.substringAfter('/', "").toLongOrNull() ?: -1L
                    val total = if (totalFromRange > 0L) totalFromRange else existingBytes + conn.contentLengthLong
                    return ConnInfo(conn, isResuming = true, totalBytes = total)
                }
                code in 200..299 -> {
                    return ConnInfo(conn, isResuming = false, totalBytes = conn.contentLengthLong)
                }
                code == 416 && existingBytes > 0L -> {
                    return ConnInfo(conn, isResuming = true, totalBytes = existingBytes)
                }
                else -> {
                    conn.disconnect()
                    error("HTTP $code")
                }
            }
        }
        error("Too many redirects")
    }

    private fun ensureChannel(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Model Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun postProgressNotification(context: Context, name: String, pct: Int) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Downloading $name")
                .setContentText("$pct% complete")
                .setProgress(100, pct, false)
                .setOngoing(true)
                .setSilent(true)
                .build()
            nm.notify(NOTIF_ID, notif)
        }
    }

    private fun cancelNotification(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
        }
    }
}
