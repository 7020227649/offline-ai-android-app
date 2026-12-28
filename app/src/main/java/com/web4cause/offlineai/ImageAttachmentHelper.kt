package com.web4cause.offlineai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.max

data class ProcessedImage(
    val savedFile: File,
    val width: Int,
    val height: Int,
    val extractedText: String
)

/**
 * Copies user-selected images into app-private storage (downsampled to prevent OOM
 * on older Android 10 phones) and runs offline ML Kit OCR so text-only GGUF models
 * can read screenshots, notes, documents, and photos with text.
 */
object ImageAttachmentHelper {
    private const val MAX_DIMENSION = 1024
    private const val MAX_OCR_CHARS = 1200

    // Cache decoded thumbnails in RAM so scrolling RecyclerView never hits disk on UI thread.
    private val thumbnailCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearCache() {
        thumbnailCache.evictAll()
    }

    suspend fun processImage(context: Context, uri: Uri): Result<ProcessedImage> = runCatching {
        val attachmentsDir = File(context.filesDir, "attachments").apply { mkdirs() }
        val outFile = File(attachmentsDir, "img_${UUID.randomUUID()}.jpg")

        val bitmap = decodeDownsampled(context, uri, MAX_DIMENSION)
            ?: error("Could not decode image")

        val width = bitmap.width
        val height = bitmap.height

        outFile.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }

        val ocrText = runCatching { extractTextOffline(bitmap) }
            .getOrDefault("")
            .trim()
            .take(MAX_OCR_CHARS)

        ProcessedImage(
            savedFile = outFile,
            width = width,
            height = height,
            extractedText = ocrText
        )
    }

    private fun decodeDownsampled(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        val maxSide = max(boundsOpts.outWidth, boundsOpts.outHeight)
        if (maxSide <= 0) return null

        var sampleSize = 1
        while (maxSide / (sampleSize * 2) >= maxDim) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val curMax = max(raw.width, raw.height)
        if (curMax <= maxDim) return raw

        val scale = maxDim.toFloat() / curMax.toFloat()
        val targetW = max(1, (raw.width * scale).toInt())
        val targetH = max(1, (raw.height * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(raw, targetW, targetH, true)
        if (scaled !== raw) raw.recycle()
        return scaled
    }

    private suspend fun extractTextOffline(bitmap: Bitmap): String = suspendCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { result ->
                recognizer.close()
                cont.resume(result.text.orEmpty())
            }
            .addOnFailureListener {
                recognizer.close()
                cont.resume("")
            }
    }

    fun decodeThumbnail(path: String, maxDim: Int = 512): Bitmap? {
        val cacheKey = "$path@$maxDim"
        thumbnailCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return cached
        }
        val file = File(path)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        if (maxSide <= 0) return null

        var sampleSize = 1
        while (maxSide / (sampleSize * 2) >= maxDim) {
            sampleSize *= 2
        }
        val bmp = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSize }
        ) ?: return null
        thumbnailCache.put(cacheKey, bmp)
        return bmp
    }
}
