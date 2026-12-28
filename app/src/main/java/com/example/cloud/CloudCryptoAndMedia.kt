package com.example.cloud

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class PreparedCloudPayload(
    val tempFile: File,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val originalBytes: Long,
    val savedBytes: Long,
    val bundledZip: Boolean,
    val itemCount: Int,
    val dataSaverApplied: Boolean,
    val privacyScrubbed: Boolean
)

data class SavedReceiveResult(
    val primaryUri: String,
    val folderLabel: String,
    val extractedCount: Int
)

object CloudCryptoAndMedia {

    private const val PBKDF2_ITERATIONS = 12_000
    private const val AES_KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val STEGO_MAGIC = "BBV1"

    private val secureRandom = SecureRandom()

    fun generateSaltBase64(): String {
        val salt = ByteArray(16)
        secureRandom.nextBytes(salt)
        return Base64.encodeToString(salt, Base64.NO_WRAP)
    }

    fun deriveAesKey(dropKey: String, saltBase64: String, passphrase: String = ""): SecretKey {
        val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
        val secretMaterial = "$dropKey:${passphrase.trim()}".toCharArray()
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(secretMaterial, salt, PBKDF2_ITERATIONS, AES_KEY_BITS)
        val encoded = factory.generateSecret(spec).encoded
        return SecretKeySpec(encoded, "AES")
    }

    fun encryptChunk(plain: ByteArray, key: SecretKey): Pair<String, String> {
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plain)
        return Base64.encodeToString(iv, Base64.NO_WRAP) to Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    }

    fun decryptChunk(ivBase64: String, ciphertextBase64: String, key: SecretKey): ByteArray {
        val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
        val ciphertext = Base64.decode(ciphertextBase64, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    suspend fun preparePayloadForCloudDrop(
        context: Context,
        uris: List<Uri>,
        dataSaverEnabled: Boolean,
        privacyGhostMode: Boolean
    ): PreparedCloudPayload = withContext(Dispatchers.IO) {
        require(uris.isNotEmpty()) { "No files selected" }
        val cacheDir = File(context.cacheDir, "cloud_drops_tmp").apply { mkdirs() }
        val stamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())

        if (uris.size == 1) {
            val uri = uris.first()
            val meta = queryUriMeta(context, uri)
            val isImage = meta.mimeType.startsWith("image/", ignoreCase = true) &&
                !meta.mimeType.contains("gif", ignoreCase = true)

            if (isImage && (dataSaverEnabled || privacyGhostMode)) {
                val processed = processImageBytes(
                    context = context,
                    uri = uri,
                    dataSaver = dataSaverEnabled
                )
                if (processed != null) {
                    val baseName = meta.fileName.substringBeforeLast('.').ifBlank { "photo_$stamp" }
                    val outName = if (dataSaverEnabled) "${baseName}_opt.jpg" else "${baseName}_clean.jpg"
                    val outFile = File(cacheDir, "drop_${System.currentTimeMillis()}_$outName")
                    outFile.writeBytes(processed)
                    val saved = (meta.sizeBytes - processed.size.toLong()).coerceAtLeast(0L)
                    return@withContext PreparedCloudPayload(
                        tempFile = outFile,
                        fileName = outName,
                        mimeType = "image/jpeg",
                        totalBytes = processed.size.toLong(),
                        originalBytes = maxOf(meta.sizeBytes, processed.size.toLong()),
                        savedBytes = saved,
                        bundledZip = false,
                        itemCount = 1,
                        dataSaverApplied = dataSaverEnabled && saved > 0L,
                        privacyScrubbed = privacyGhostMode || dataSaverEnabled
                    )
                }
            }

            val outFile = File(cacheDir, "drop_${System.currentTimeMillis()}_${sanitizeFileName(meta.fileName)}")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: error("Unable to read selected file")
            val actualSize = outFile.length().coerceAtLeast(1L)
            return@withContext PreparedCloudPayload(
                tempFile = outFile,
                fileName = meta.fileName,
                mimeType = meta.mimeType,
                totalBytes = actualSize,
                originalBytes = actualSize,
                savedBytes = 0L,
                bundledZip = false,
                itemCount = 1,
                dataSaverApplied = false,
                privacyScrubbed = false
            )
        }

        // Multi-file Auto ZIP Bundler
        val zipName = "ZapFox_Bundle_$stamp.zip"
        val zipFile = File(cacheDir, "drop_${System.currentTimeMillis()}_$zipName")
        var totalOriginal = 0L
        var anyDataSaverApplied = false
        var anyPrivacyScrubbed = false
        val usedNames = HashSet<String>()

        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            uris.forEachIndexed { idx, uri ->
                val meta = queryUriMeta(context, uri)
                totalOriginal += meta.sizeBytes
                val isImage = meta.mimeType.startsWith("image/", ignoreCase = true) &&
                    !meta.mimeType.contains("gif", ignoreCase = true)

                var entryBytes: ByteArray? = null
                var entryName = sanitizeFileName(meta.fileName)
                if (isImage && (dataSaverEnabled || privacyGhostMode)) {
                    entryBytes = processImageBytes(context, uri, dataSaver = dataSaverEnabled)
                    if (entryBytes != null) {
                        val stem = entryName.substringBeforeLast('.').ifBlank { "photo_${idx + 1}" }
                        entryName = "$stem.jpg"
                        if (dataSaverEnabled && entryBytes.size < meta.sizeBytes) anyDataSaverApplied = true
                        anyPrivacyScrubbed = true
                    }
                }

                // Ensure unique zip entry names
                var uniqueName = entryName
                var dup = 1
                while (!usedNames.add(uniqueName)) {
                    val stem = entryName.substringBeforeLast('.')
                    val ext = entryName.substringAfterLast('.', "")
                    uniqueName = if (ext.isNotBlank()) "${stem}_$dup.$ext" else "${stem}_$dup"
                    dup++
                }

                zos.putNextEntry(ZipEntry(uniqueName))
                if (entryBytes != null) {
                    zos.write(entryBytes)
                } else {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        input.copyTo(zos, bufferSize = 64 * 1024)
                    }
                }
                zos.closeEntry()
            }
        }

        val zipBytes = zipFile.length().coerceAtLeast(1L)
        val saved = (totalOriginal - zipBytes).coerceAtLeast(0L)
        PreparedCloudPayload(
            tempFile = zipFile,
            fileName = zipName,
            mimeType = "application/zip",
            totalBytes = zipBytes,
            originalBytes = maxOf(totalOriginal, zipBytes),
            savedBytes = saved,
            bundledZip = true,
            itemCount = uris.size,
            dataSaverApplied = anyDataSaverApplied,
            privacyScrubbed = anyPrivacyScrubbed
        )
    }

    suspend fun saveReceivedFileOrUnzip(
        context: Context,
        tempFile: File,
        fileName: String,
        mimeType: String,
        autoUnzip: Boolean
    ): SavedReceiveResult = withContext(Dispatchers.IO) {
        if (autoUnzip && (fileName.endsWith(".zip", ignoreCase = true) || mimeType.contains("zip", ignoreCase = true))) {
            var count = 0
            var firstUri = ""
            var lastFolder = "Downloads/ZapFox"
            val extractDir = File(context.cacheDir, "unzip_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                ZipInputStream(FileInputStream(tempFile)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null && count < 200) {
                        if (!entry.isDirectory) {
                            val cleanName = sanitizeFileName(File(entry.name).name)
                            if (cleanName.isNotBlank() && !entry.name.contains("..")) {
                                val entryTemp = File(extractDir, cleanName)
                                FileOutputStream(entryTemp).use { out ->
                                    zis.copyTo(out, bufferSize = 64 * 1024)
                                }
                                val entryMime = guessMimeType(cleanName)
                                val saved = saveSingleFileToMediaStore(context, entryTemp, cleanName, entryMime)
                                if (firstUri.isBlank()) firstUri = saved.first
                                lastFolder = saved.second
                                count++
                                entryTemp.delete()
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } finally {
                extractDir.deleteRecursively()
            }
            if (count > 0) {
                return@withContext SavedReceiveResult(
                    primaryUri = firstUri,
                    folderLabel = if (count > 1) "Smart Folders ($count files)" else lastFolder,
                    extractedCount = count
                )
            }
        }

        val (uriStr, folder) = saveSingleFileToMediaStore(context, tempFile, fileName, mimeType)
        SavedReceiveResult(primaryUri = uriStr, folderLabel = folder, extractedCount = 1)
    }

    private fun processImageBytes(
        context: Context,
        uri: Uri,
        dataSaver: Boolean
    ): ByteArray? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = if (dataSaver) 1920 else 4096
            var sample = 1
            while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val finalBitmap = if (decoded.width > maxDim || decoded.height > maxDim) {
                val scale = minOf(maxDim.toFloat() / decoded.width, maxDim.toFloat() / decoded.height)
                val resized = Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (resized !== decoded) decoded.recycle()
                resized
            } else {
                decoded
            }

            // Re-encoding bitmap strips all EXIF GPS / Camera / Timestamp headers automatically!
            val quality = if (dataSaver) 76 else 95
            val baos = ByteArrayOutputStream()
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            finalBitmap.recycle()
            baos.toByteArray()
        }.getOrNull()
    }

    private fun saveSingleFileToMediaStore(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String
    ): Pair<String, String> {
        val cleanName = sanitizeFileName(fileName)
        val lowerMime = mimeType.lowercase(Locale.US)
        val (collection, relPath, folderLabel) = when {
            lowerMime.startsWith("image/") -> Triple(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "${Environment.DIRECTORY_PICTURES}/ZapFox",
                "Pictures/ZapFox"
            )
            lowerMime.startsWith("video/") -> Triple(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                "${Environment.DIRECTORY_MOVIES}/ZapFox",
                "Movies/ZapFox"
            )
            lowerMime.startsWith("audio/") -> Triple(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                "${Environment.DIRECTORY_MUSIC}/ZapFox",
                "Music/ZapFox"
            )
            else -> Triple(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Downloads.EXTERNAL_CONTENT_URI
                else MediaStore.Files.getContentUri("external"),
                "${Environment.DIRECTORY_DOWNLOADS}/ZapFox",
                "Downloads/ZapFox"
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(collection, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out, 64 * 1024) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                return uri.toString() to folderLabel
            }
        }

        val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ZapFox").apply { mkdirs() }
        val dst = File(fallbackDir, cleanName)
        sourceFile.copyTo(dst, overwrite = true)
        return Uri.fromFile(dst).toString() to "ZapFox"
    }

    data class UriFileMeta(val fileName: String, val mimeType: String, val sizeBytes: Long)

    fun queryUriMeta(context: Context, uri: Uri): UriFileMeta {
        var name = "beam_${System.currentTimeMillis()}"
        var size = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0 && !c.isNull(nIdx)) name = c.getString(nIdx)
                if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: guessMimeType(name)
        return UriFileMeta(name, mime, size.coerceAtLeast(0L))
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "beam_file_${System.currentTimeMillis()}" }
    }

    private fun guessMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "mkv", "mov" -> "video/mp4"
            "mp3", "m4a", "wav", "ogg" -> "audio/mpeg"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            "txt", "md", "json" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
