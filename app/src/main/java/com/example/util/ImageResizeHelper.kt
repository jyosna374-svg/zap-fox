package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class ImageUploadSize(
    val label: String,
    val maxDimPx: Int,
    val jpegQuality: Int
) {
    ORIGINAL("Original", 0, 100),
    HD("HD 1920px", 1920, 85),
    COMPACT("1280px", 1280, 75)
}

object ImageResizeHelper {

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp")

    fun isImageFile(fileName: String, mimeType: String = ""): Boolean {
        if (mimeType.startsWith("image/", ignoreCase = true)) return true
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    /**
     * Resizes and compresses [uri] into a temporary JPEG file under cacheDir/zapfox_resized.
     * Returns null when no resizing is needed or if the compressed output would not save space.
     */
    fun resizeImageToTempFile(
        context: Context,
        uri: Uri,
        originalName: String,
        originalSizeBytes: Long,
        preset: ImageUploadSize
    ): File? {
        if (preset == ImageUploadSize.ORIGINAL || preset.maxDimPx <= 0) return null
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val srcW = boundsOpts.outWidth
            val srcH = boundsOpts.outHeight
            if (srcW <= 0 || srcH <= 0) return@runCatching null

            val maxSide = maxOf(srcW, srcH)
            // Skip tiny images already smaller than target and compact in size
            if (maxSide <= preset.maxDimPx && originalSizeBytes in 1L..300_000L) {
                return@runCatching null
            }

            var sampleSize = 1
            while ((maxSide / sampleSize) > preset.maxDimPx * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@runCatching null

            val rotation = readExifRotationDegrees(context, uri)
            val rotated = if (rotation != 0f) {
                val matrix = Matrix().apply { postRotate(rotation) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val currentMax = maxOf(rotated.width, rotated.height)
            val scaled = if (currentMax > preset.maxDimPx) {
                val scale = preset.maxDimPx.toFloat() / currentMax.toFloat()
                val newW = (rotated.width * scale).toInt().coerceAtLeast(1)
                val newH = (rotated.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(rotated, newW, newH, true).also {
                    if (it !== rotated) rotated.recycle()
                }
            } else {
                rotated
            }

            val outDir = File(context.cacheDir, "zapfox_resized").apply { mkdirs() }
            val baseName = originalName.substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9._\\-]"), "_")
                .ifBlank { "zapfox_photo" }
                .take(48)
            val outFile = File(outDir, "${baseName}_${UUID.randomUUID().toString().take(6)}.jpg")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, preset.jpegQuality, fos)
            }
            scaled.recycle()

            if (!outFile.exists() || outFile.length() == 0L ||
                (originalSizeBytes > 0L && outFile.length() >= originalSizeBytes)
            ) {
                outFile.delete()
                null
            } else {
                outFile
            }
        }.getOrNull()
    }

    private fun readExifRotationDegrees(context: Context, uri: Uri): Float {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
    }
}
