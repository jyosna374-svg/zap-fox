package com.example.transfer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

sealed interface QueuedBatchItem {
    val id: String
    val displayName: String

    data class Folder(
        val treeUri: Uri,
        override val displayName: String,
        val fileCount: Int = 0,
        val totalBytes: Long = 0L,
        val isScanning: Boolean = true
    ) : QueuedBatchItem {
        override val id: String get() = "folder:${treeUri}"
    }

    data class SingleFile(
        val uri: Uri,
        override val displayName: String,
        val sizeBytes: Long = 0L
    ) : QueuedBatchItem {
        override val id: String get() = "file:${uri}"
    }
}

enum class BatchZipPhase {
    IDLE,
    SCANNING,
    ZIPPING,
    READY,
    EXTRACTING,
    FAILED
}

data class BatchZipProgress(
    val phase: BatchZipPhase = BatchZipPhase.IDLE,
    val batchName: String = "",
    val currentFileName: String = "",
    val filesProcessed: Int = 0,
    val totalFiles: Int = 0,
    val bytesProcessed: Long = 0L,
    val totalBytes: Long = 0L,
    val storedCount: Int = 0,
    val deflatedCount: Int = 0,
    val outputZipBytes: Long = 0L,
    val stagedZipPath: String = "",
    val errorMessage: String? = null
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (bytesProcessed.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalFiles > 0 -> (filesProcessed.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

data class BatchExtractResult(
    val batchName: String,
    val extractedFiles: Int,
    val extractedFolders: Int,
    val outputFolderLabel: String,
    val firstFileUri: String
)

private data class ScannedZipEntry(
    val uri: Uri,
    val relativePath: String,
    val sizeBytes: Long
)

/**
 * Play-compliant SAF multi-folder & multi-file Smart Auto ZIP engine:
 * - Recursively walks multiple user-selected folders via DocumentsContract (zero broad storage permissions).
 * - Smart Auto Compression: uses zero-CPU ZipEntry.STORED for already-compressed media (MP4/JPG/HEIC/PNG/MP3/APK/ZIP)
 *   and Deflate for compressible documents/text/code.
 * - Embeds a standard ZIP comment ("ZAPFOX_FOLDER_BATCH_V1:<name>") so receiving ZapFox phones automatically
 *   extract the entire folder hierarchy intact into Downloads/ZapFox/<BatchName>/ with Zip-Slip protection,
 *   while non-ZapFox devices get a clean standard .zip archive.
 */
object BatchFolderZipEngine {

    const val BATCH_ZIP_COMMENT_PREFIX = "ZAPFOX_FOLDER_BATCH_V1:"
    private const val IO_BUFFER_SIZE = 262_144 // 256 KB streaming buffer
    private const val MAX_SCAN_DEPTH = 16

    private val preCompressedExtensions = setOf(
        "mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v", "ts", "flv", "wmv",
        "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "avif",
        "mp3", "aac", "m4a", "ogg", "opus", "flac", "wma",
        "zip", "rar", "7z", "gz", "bz2", "xz", "tar", "zst",
        "apk", "aab", "xapk", "jar", "pdf", "docx", "xlsx", "pptx", "epub"
    )

    fun shouldUseStoredMethod(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext.isNotBlank() && ext in preCompressedExtensions
    }

    fun getBatchZipDir(context: Context): File {
        return File(context.cacheDir, "batch_zips").apply { mkdirs() }
    }

    fun sanitizeName(raw: String, fallback: String = "ZapFox_Batch"): String {
        val cleaned = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('.', '_')
        return cleaned.ifBlank { fallback }.take(64)
    }

    fun resolveFolderDisplayName(context: Context, treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrDefault("")
        val docUri = runCatching {
            if (docId.isNotBlank()) DocumentsContract.buildDocumentUriUsingTree(treeUri, docId) else null
        }.getOrNull()
        if (docUri != null) {
            val queried = runCatching {
                context.contentResolver.query(
                    docUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            if (!queried.isNullOrBlank()) return queried
        }
        val tail = docId.substringAfterLast(':').substringAfterLast('/').ifBlank {
            treeUri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/').orEmpty()
        }
        return tail.ifBlank { "Folder" }
    }

    fun resolveFileMeta(context: Context, uri: Uri): Pair<String, Long> {
        var name = "file"
        var size = 0L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                }
            }
        }
        return name to size
    }

    /**
     * Counts all nested files and total bytes inside a SAF folder tree.
     */
    suspend fun inspectFolderStats(context: Context, treeUri: Uri): Pair<Int, Long> = withContext(Dispatchers.IO) {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return@withContext (0 to 0L)
        var count = 0
        var total = 0L

        suspend fun walk(parentDocId: String, depth: Int) {
            coroutineContext.ensureActive()
            if (depth > MAX_SCAN_DEPTH) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val subDirs = mutableListOf<String>()
                    while (c.moveToNext()) {
                        val childId = if (idIdx >= 0) c.getString(idIdx) else continue
                        val mime = if (mimeIdx >= 0 && !c.isNull(mimeIdx)) c.getString(mimeIdx) else ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            subDirs += childId
                        } else {
                            count++
                            val sz = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                            total += sz
                        }
                    }
                    for (sub in subDirs) {
                        walk(sub, depth + 1)
                    }
                }
            }
        }

        walk(rootDocId, 0)
        count to total
    }

    /**
     * Packs one or more queued folders & individual files into a Smart Auto ZIP archive in cacheDir/batch_zips/.
     * Already-compressed media uses zero-CPU STORED; text/docs use DEFLATED.
     */
    suspend fun createSmartBatchZip(
        context: Context,
        items: List<QueuedBatchItem>,
        batchName: String,
        markAsFolderBatch: Boolean = true,
        onProgress: (BatchZipProgress) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Select at least one folder or file."))
        }

        val cleanBatchName = sanitizeName(batchName, fallback = "ZapFox_Batch_${System.currentTimeMillis() % 10000}")
        val zipFile = File(getBatchZipDir(context), "${cleanBatchName}_${System.currentTimeMillis() % 100000}.zip")

        try {
            onProgress(
                BatchZipProgress(
                    phase = BatchZipPhase.SCANNING,
                    batchName = cleanBatchName,
                    currentFileName = "Scanning selected folders…"
                )
            )

            val entries = mutableListOf<ScannedZipEntry>()
            val usedRootNames = mutableSetOf<String>()

            fun uniqueRootName(base: String): String {
                val clean = sanitizeName(base, "Folder")
                if (usedRootNames.add(clean)) return clean
                var suffix = 2
                while (!usedRootNames.add("${clean}_$suffix")) suffix++
                return "${clean}_$suffix"
            }

            for (item in items) {
                coroutineContext.ensureActive()
                when (item) {
                    is QueuedBatchItem.Folder -> {
                        val rootFolderName = uniqueRootName(item.displayName)
                        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(item.treeUri) }.getOrNull()
                            ?: continue
                        collectFolderEntries(
                            context = context,
                            treeUri = item.treeUri,
                            parentDocId = rootDocId,
                            prefixPath = rootFolderName,
                            depth = 0,
                            out = entries
                        )
                    }
                    is QueuedBatchItem.SingleFile -> {
                        val cleanFile = sanitizeRelativeSegment(item.displayName)
                        val uniqueFile = deduplicateEntryPath(cleanFile, entries)
                        entries += ScannedZipEntry(
                            uri = item.uri,
                            relativePath = uniqueFile,
                            sizeBytes = item.sizeBytes
                        )
                    }
                }
            }

            if (entries.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("The selected folder(s) contain no files to zip."))
            }

            val totalFiles = entries.size
            val totalBytes = entries.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            var processedFiles = 0
            var processedBytes = 0L
            var storedCount = 0
            var deflatedCount = 0
            val buffer = ByteArray(IO_BUFFER_SIZE)

            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile), IO_BUFFER_SIZE)).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                if (markAsFolderBatch) {
                    zos.setComment("$BATCH_ZIP_COMMENT_PREFIX$cleanBatchName")
                }

                for (entrySpec in entries) {
                    coroutineContext.ensureActive()
                    val useStored = shouldUseStoredMethod(entrySpec.relativePath)

                    if (useStored) {
                        val crcAndSize = computeCrcAndSize(context, entrySpec.uri, buffer)
                        if (crcAndSize != null && crcAndSize.second >= 0L) {
                            val (crc, exactSize) = crcAndSize
                            val zipEntry = ZipEntry(entrySpec.relativePath).apply {
                                method = ZipEntry.STORED
                                size = exactSize
                                compressedSize = exactSize
                                this.crc = crc
                            }
                            zos.putNextEntry(zipEntry)
                            context.contentResolver.openInputStream(entrySpec.uri)?.use { rawIn ->
                                BufferedInputStream(rawIn, IO_BUFFER_SIZE).use { input ->
                                    while (true) {
                                        coroutineContext.ensureActive()
                                        val read = input.read(buffer)
                                        if (read <= 0) break
                                        zos.write(buffer, 0, read)
                                        processedBytes += read
                                        onProgress(
                                            BatchZipProgress(
                                                phase = BatchZipPhase.ZIPPING,
                                                batchName = cleanBatchName,
                                                currentFileName = entrySpec.relativePath,
                                                filesProcessed = processedFiles,
                                                totalFiles = totalFiles,
                                                bytesProcessed = processedBytes,
                                                totalBytes = maxOf(totalBytes, processedBytes),
                                                storedCount = storedCount,
                                                deflatedCount = deflatedCount
                                            )
                                        )
                                    }
                                }
                            }
                            zos.closeEntry()
                            storedCount++
                            processedFiles++
                            continue
                        }
                    }

                    // Deflate path (documents, text, code, or fallback when STORED pre-scan unavailable)
                    val zipEntry = ZipEntry(entrySpec.relativePath).apply {
                        method = ZipEntry.DEFLATED
                    }
                    zos.putNextEntry(zipEntry)
                    context.contentResolver.openInputStream(entrySpec.uri)?.use { rawIn ->
                        BufferedInputStream(rawIn, IO_BUFFER_SIZE).use { input ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                zos.write(buffer, 0, read)
                                processedBytes += read
                                onProgress(
                                    BatchZipProgress(
                                        phase = BatchZipPhase.ZIPPING,
                                        batchName = cleanBatchName,
                                        currentFileName = entrySpec.relativePath,
                                        filesProcessed = processedFiles,
                                        totalFiles = totalFiles,
                                        bytesProcessed = processedBytes,
                                        totalBytes = maxOf(totalBytes, processedBytes),
                                        storedCount = storedCount,
                                        deflatedCount = deflatedCount
                                    )
                                )
                            }
                        }
                    }
                    zos.closeEntry()
                    deflatedCount++
                    processedFiles++
                }
            }

            val finalSize = zipFile.length()
            onProgress(
                BatchZipProgress(
                    phase = BatchZipPhase.READY,
                    batchName = cleanBatchName,
                    currentFileName = zipFile.name,
                    filesProcessed = totalFiles,
                    totalFiles = totalFiles,
                    bytesProcessed = totalBytes,
                    totalBytes = totalBytes,
                    storedCount = storedCount,
                    deflatedCount = deflatedCount,
                    outputZipBytes = finalSize,
                    stagedZipPath = zipFile.absolutePath
                )
            )
            Result.success(zipFile)
        } catch (ce: CancellationException) {
            runCatching { zipFile.delete() }
            throw ce
        } catch (e: Exception) {
            runCatching { zipFile.delete() }
            onProgress(
                BatchZipProgress(
                    phase = BatchZipPhase.FAILED,
                    batchName = cleanBatchName,
                    errorMessage = e.message ?: "Failed to create folder ZIP"
                )
            )
            Result.failure(e)
        }
    }

    /**
     * Checks if a received .zip file carries the ZapFox folder-batch comment marker.
     * Returns the clean batch name if so, or null if it is a regular user .zip archive.
     */
    fun detectZapFoxBatchName(zipFile: File): String? {
        if (!zipFile.exists() || !zipFile.name.endsWith(".zip", ignoreCase = true)) return null
        return runCatching {
            ZipFile(zipFile).use { zf ->
                val comment = zf.comment.orEmpty()
                if (comment.startsWith(BATCH_ZIP_COMMENT_PREFIX)) {
                    sanitizeName(comment.removePrefix(BATCH_ZIP_COMMENT_PREFIX), fallback = zipFile.nameWithoutExtension)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    /**
     * Safely extracts a ZapFox folder-batch ZIP directly into Downloads/ZapFox/<BatchName>/...
     * with full Zip-Slip path traversal protection and zero broad storage permissions.
     */
    suspend fun extractBatchZipSafely(
        context: Context,
        zipFile: File,
        batchNameOverride: String? = null,
        onProgress: (extractedFiles: Int, currentEntry: String) -> Unit = { _, _ -> }
    ): Result<BatchExtractResult> = withContext(Dispatchers.IO) {
        if (!zipFile.exists()) {
            return@withContext Result.failure(IllegalStateException("ZIP archive missing on disk"))
        }
        val detectedName = batchNameOverride?.takeIf { it.isNotBlank() }
            ?: detectZapFoxBatchName(zipFile)
            ?: zipFile.nameWithoutExtension
        val safeBatchRoot = sanitizeName(detectedName, "ZapFox_Folders")

        val uniqueFolders = mutableSetOf<String>()
        var extractedFiles = 0
        var firstSavedUri = ""
        val buffer = ByteArray(IO_BUFFER_SIZE)

        try {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile), IO_BUFFER_SIZE)).use { zis ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zis.nextEntry ?: break
                    val cleanRelPath = sanitizeZipEntryPath(entry.name)
                    if (cleanRelPath.isEmpty()) {
                        zis.closeEntry()
                        continue
                    }

                    if (entry.isDirectory) {
                        uniqueFolders.add(cleanRelPath.trimEnd('/'))
                        zis.closeEntry()
                        continue
                    }

                    val lastSlash = cleanRelPath.lastIndexOf('/')
                    val subDir = if (lastSlash > 0) cleanRelPath.substring(0, lastSlash) else ""
                    val fileName = if (lastSlash >= 0) cleanRelPath.substring(lastSlash + 1) else cleanRelPath
                    if (fileName.isBlank()) {
                        zis.closeEntry()
                        continue
                    }
                    if (subDir.isNotBlank()) {
                        uniqueFolders.add(subDir)
                    }

                    val mime = guessMimeType(fileName)
                    val savedUri = writeExtractedEntry(
                        context = context,
                        batchRoot = safeBatchRoot,
                        subDir = subDir,
                        fileName = fileName,
                        mimeType = mime,
                        input = zis,
                        buffer = buffer
                    )
                    if (firstSavedUri.isBlank() && savedUri.isNotBlank()) {
                        firstSavedUri = savedUri
                    }
                    extractedFiles++
                    onProgress(extractedFiles, cleanRelPath)
                    zis.closeEntry()
                }
            }

            if (extractedFiles == 0) {
                return@withContext Result.failure(IllegalStateException("Batch ZIP contained no extractable files"))
            }

            val folderCount = uniqueFolders.size.coerceAtLeast(1)
            val label = "Downloads/ZapFox/$safeBatchRoot ($folderCount folder${if (folderCount == 1) "" else "s"} • $extractedFiles files)"
            Result.success(
                BatchExtractResult(
                    batchName = safeBatchRoot,
                    extractedFiles = extractedFiles,
                    extractedFolders = folderCount,
                    outputFolderLabel = label,
                    firstFileUri = firstSavedUri
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Deletes old temporary staged batch ZIPs (default > 24h) while keeping any paths referenced by paused transfers.
     */
    fun cleanupOldBatchZips(context: Context, protectedPaths: Set<String> = emptySet(), maxAgeMs: Long = 24L * 60L * 60L * 1000L) {
        val now = System.currentTimeMillis()
        getBatchZipDir(context).listFiles()?.forEach { file ->
            if (file.isFile && file.absolutePath !in protectedPaths && (now - file.lastModified()) > maxAgeMs) {
                runCatching { file.delete() }
            }
        }
    }

    private suspend fun collectFolderEntries(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        prefixPath: String,
        depth: Int,
        out: MutableList<ScannedZipEntry>
    ) {
        coroutineContext.ensureActive()
        if (depth > MAX_SCAN_DEPTH) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val subDirs = mutableListOf<Pair<String, String>>()
                while (c.moveToNext()) {
                    val childId = if (idIdx >= 0) c.getString(idIdx) else continue
                    val rawName = if (nameIdx >= 0 && !c.isNull(nameIdx)) c.getString(nameIdx) else "item"
                    val cleanSeg = sanitizeRelativeSegment(rawName)
                    val mime = if (mimeIdx >= 0 && !c.isNull(mimeIdx)) c.getString(mimeIdx) else ""
                    val childPath = "$prefixPath/$cleanSeg"
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        subDirs += childId to childPath
                    } else {
                        val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        out += ScannedZipEntry(
                            uri = docUri,
                            relativePath = deduplicateEntryPath(childPath, out),
                            sizeBytes = size
                        )
                    }
                }
                for ((subId, subPath) in subDirs) {
                    collectFolderEntries(context, treeUri, subId, subPath, depth + 1, out)
                }
            }
        }
    }

    private fun computeCrcAndSize(context: Context, uri: Uri, buffer: ByteArray): Pair<Long, Long>? {
        return runCatching {
            val crc = CRC32()
            var total = 0L
            context.contentResolver.openInputStream(uri)?.use { rawIn ->
                BufferedInputStream(rawIn, buffer.size).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        crc.update(buffer, 0, read)
                        total += read
                    }
                }
            } ?: return null
            crc.value to total
        }.getOrNull()
    }

    private fun writeExtractedEntry(
        context: Context,
        batchRoot: String,
        subDir: String,
        fileName: String,
        mimeType: String,
        input: ZipInputStream,
        buffer: ByteArray
    ): String {
        val relativeDir = buildString {
            append(Environment.DIRECTORY_DOWNLOADS)
            append("/ZapFox/")
            append(batchRoot)
            if (subDir.isNotBlank()) {
                append("/")
                append(subDir)
            }
            append("/")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                var ok = false
                try {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        BufferedOutputStream(out, buffer.size).use { bos ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                bos.write(buffer, 0, read)
                            }
                            bos.flush()
                        }
                    }
                    ok = true
                } finally {
                    if (ok) {
                        val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                        runCatching { context.contentResolver.update(uri, publish, null, null) }
                    } else {
                        runCatching { context.contentResolver.delete(uri, null, null) }
                    }
                }
                if (ok) return uri.toString()
            }
        }

        // Fallback for Android 7–9 or if MediaStore insert declined
        val baseDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
            "ZapFox/$batchRoot"
        ).apply { mkdirs() }
        val targetDir = if (subDir.isNotBlank()) File(baseDir, subDir) else baseDir
        // Zip-Slip canonical boundary verification
        if (!targetDir.canonicalPath.startsWith(baseDir.canonicalPath)) {
            throw SecurityException("Blocked unsafe ZIP path: $subDir/$fileName")
        }
        targetDir.mkdirs()
        val outFile = File(targetDir, fileName)
        if (!outFile.canonicalPath.startsWith(baseDir.canonicalPath)) {
            throw SecurityException("Blocked unsafe ZIP file: $fileName")
        }
        BufferedOutputStream(FileOutputStream(outFile), buffer.size).use { bos ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                bos.write(buffer, 0, read)
            }
            bos.flush()
        }
        return Uri.fromFile(outFile).toString()
    }

    /**
     * Prevents Zip-Slip path traversal: normalizes slashes, rejects "..", removes empty/dot segments.
     */
    private fun sanitizeZipEntryPath(rawEntryName: String): String {
        val normalized = rawEntryName.replace('\\', '/')
        val segments = normalized.split('/').mapNotNull { seg ->
            val trimmed = seg.trim()
            when {
                trimmed.isEmpty() || trimmed == "." -> null
                trimmed == ".." -> return "" // Reject entire traversal entry
                else -> sanitizeRelativeSegment(trimmed)
            }
        }
        return segments.joinToString("/")
    }

    private fun sanitizeRelativeSegment(raw: String): String {
        return raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .ifBlank { "file" }
    }

    private fun deduplicateEntryPath(candidate: String, existing: List<ScannedZipEntry>): String {
        if (existing.none { it.relativePath.equals(candidate, ignoreCase = true) }) return candidate
        val dot = candidate.lastIndexOf('.')
        val slash = candidate.lastIndexOf('/')
        val hasExt = dot > slash
        val base = if (hasExt) candidate.substring(0, dot) else candidate
        val ext = if (hasExt) candidate.substring(dot) else ""
        var i = 2
        while (existing.any { it.relativePath.equals("${base}_$i$ext", ignoreCase = true) }) i++
        return "${base}_$i$ext"
    }

    private fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return if (ext.isNotBlank()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        } else {
            "application/octet-stream"
        }
    }
}
