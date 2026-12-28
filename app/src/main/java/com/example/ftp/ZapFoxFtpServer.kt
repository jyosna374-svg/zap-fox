package com.example.ftp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.example.cloud.CloudCryptoAndMedia
import com.example.data.prefs.AppSettings
import com.example.util.NetworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin RFC-959 Passive-Mode FTP Server for ZapFox.
 * - Zero broad storage permissions: serves either ZapFox's ready-to-use local FTP Exchange folder
 *   or any phone folder explicitly selected by the user via Android SAF (ACTION_OPEN_DOCUMENT_TREE).
 * - Zero login by default (Anonymous Wi-Fi access) with optional Username/Password & Read-Only mode.
 */
class ZapFoxFtpServer(
    private val context: Context,
    private val settingsProvider: () -> AppSettings
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val activeClientCount = AtomicInteger(0)
    private val activeTransferCount = AtomicInteger(0)
    @Volatile
    private var lastActivityMs: Long = System.currentTimeMillis()

    fun recordActivity() {
        lastActivityMs = System.currentTimeMillis()
    }

    fun getLastActivityMs(): Long = lastActivityMs

    fun hasActiveTransfer(): Boolean = activeTransferCount.get() > 0

    fun updateIdleRemainingSec(sec: Int) {
        val current = _state.value
        if (current.idleRemainingSec != sec) {
            _state.value = current.copy(idleRemainingSec = sec)
        }
    }

    private val _state = MutableStateFlow(FtpServerState(localIp = NetworkUtils.getLocalIpv4Address()))
    val state: StateFlow<FtpServerState> = _state.asStateFlow()

    val defaultShareDir: File
        get() = File(context.filesDir, "ftp_share").apply { mkdirs() }

    private data class VirtualEntry(
        val name: String,
        val isDir: Boolean,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val localFile: File? = null,
        val docId: String? = null
    )

    private interface FtpStorageRoot {
        fun list(relPath: String): List<VirtualEntry>?
        fun stat(relPath: String): VirtualEntry?
        fun openInput(relPath: String): InputStream?
        fun openOutput(relPath: String): OutputStream?
        fun mkdir(relPath: String): Boolean
        fun delete(relPath: String): Boolean
        fun rename(fromRel: String, toRel: String): Boolean
        fun countTopLevelItems(): Int
        fun resolveUri(relPath: String): Uri?
    }

    private inner class LocalFileRoot(private val rootDir: File) : FtpStorageRoot {
        private fun resolveSafe(relPath: String): File? {
            val clean = relPath.trim('/').replace('\\', '/')
            val target = if (clean.isEmpty()) rootDir else File(rootDir, clean)
            val rootCanon = rootDir.canonicalPath
            val targetCanon = runCatching { target.canonicalPath }.getOrNull() ?: return null
            if (targetCanon != rootCanon && !targetCanon.startsWith(rootCanon + File.separator)) return null
            return target
        }

        override fun list(relPath: String): List<VirtualEntry>? {
            val dir = resolveSafe(relPath) ?: return null
            if (!dir.exists() || !dir.isDirectory) return null
            return dir.listFiles().orEmpty()
                .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
                .map { f ->
                    VirtualEntry(
                        name = f.name,
                        isDir = f.isDirectory,
                        sizeBytes = if (f.isDirectory) 0L else f.length(),
                        lastModifiedMs = f.lastModified(),
                        localFile = f
                    )
                }
        }

        override fun stat(relPath: String): VirtualEntry? {
            val f = resolveSafe(relPath) ?: return null
            if (!f.exists()) return null
            return VirtualEntry(
                name = f.name.ifBlank { "/" },
                isDir = f.isDirectory,
                sizeBytes = if (f.isDirectory) 0L else f.length(),
                lastModifiedMs = f.lastModified(),
                localFile = f
            )
        }

        override fun openInput(relPath: String): InputStream? {
            val f = resolveSafe(relPath) ?: return null
            if (!f.exists() || f.isDirectory) return null
            return FileInputStream(f)
        }

        override fun openOutput(relPath: String): OutputStream? {
            val f = resolveSafe(relPath) ?: return null
            f.parentFile?.mkdirs()
            return FileOutputStream(f)
        }

        override fun mkdir(relPath: String): Boolean {
            val f = resolveSafe(relPath) ?: return false
            return f.mkdirs() || f.isDirectory
        }

        override fun delete(relPath: String): Boolean {
            val f = resolveSafe(relPath) ?: return false
            if (f.canonicalPath == rootDir.canonicalPath) return false
            return if (f.isDirectory) f.deleteRecursively() else f.delete()
        }

        override fun rename(fromRel: String, toRel: String): Boolean {
            val src = resolveSafe(fromRel) ?: return false
            val dst = resolveSafe(toRel) ?: return false
            if (!src.exists()) return false
            return src.renameTo(dst)
        }

        override fun countTopLevelItems(): Int = rootDir.listFiles()?.size ?: 0

        override fun resolveUri(relPath: String): Uri? {
            val f = resolveSafe(relPath) ?: return null
            if (!f.exists() || f.isDirectory) return null
            return Uri.fromFile(f)
        }
    }

    private inner class SafTreeRoot(private val treeUri: Uri) : FtpStorageRoot {
        private val resolver = context.contentResolver
        private val rootDocId: String = DocumentsContract.getTreeDocumentId(treeUri)

        private fun listChildrenByDocId(parentDocId: String): List<VirtualEntry> {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            val out = mutableListOf<VirtualEntry>()
            runCatching {
                resolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    while (c.moveToNext()) {
                        val docId = if (idIdx >= 0) c.getString(idIdx) else continue
                        val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else continue
                        if (name.isBlank()) continue
                        val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                        val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L
                        val mod = if (modIdx >= 0 && !c.isNull(modIdx)) c.getLong(modIdx) else System.currentTimeMillis()
                        val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                        out += VirtualEntry(name = name, isDir = isDir, sizeBytes = size, lastModifiedMs = mod, docId = docId)
                    }
                }
            }
            return out.sortedWith(compareByDescending<VirtualEntry> { it.isDir }.thenBy { it.name.lowercase(Locale.US) })
        }

        private fun resolveEntry(relPath: String): VirtualEntry? {
            val stack = ArrayDeque<String>()
            for (part in relPath.replace('\\', '/').split('/')) {
                when {
                    part.isBlank() || part == "." -> Unit
                    part == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                    else -> stack.addLast(part)
                }
            }
            val segments = stack.toList()
            if (segments.isEmpty()) {
                return VirtualEntry(name = "/", isDir = true, sizeBytes = 0L, lastModifiedMs = System.currentTimeMillis(), docId = rootDocId)
            }
            var currentDocId = rootDocId
            var currentEntry: VirtualEntry? = null
            for (seg in segments) {
                val children = listChildrenByDocId(currentDocId)
                val match = children.firstOrNull { it.name == seg }
                    ?: children.firstOrNull { it.name.equals(seg, ignoreCase = true) }
                    ?: return null
                currentEntry = match
                currentDocId = match.docId ?: return null
            }
            return currentEntry
        }

        override fun list(relPath: String): List<VirtualEntry>? {
            val entry = resolveEntry(relPath) ?: return null
            if (!entry.isDir) return null
            val docId = entry.docId ?: return null
            return listChildrenByDocId(docId)
        }

        override fun stat(relPath: String): VirtualEntry? = resolveEntry(relPath)

        override fun openInput(relPath: String): InputStream? {
            val entry = resolveEntry(relPath) ?: return null
            if (entry.isDir || entry.docId == null) return null
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.docId)
            return runCatching { resolver.openInputStream(docUri) }.getOrNull()
        }

        override fun openOutput(relPath: String): OutputStream? {
            val segments = relPath.split('/').filter { it.isNotBlank() }
            if (segments.isEmpty()) return null
            val fileName = segments.last()
            val parentPath = "/" + segments.dropLast(1).joinToString("/")
            val parent = resolveEntry(parentPath) ?: return null
            if (!parent.isDir || parent.docId == null) return null
            val existing = listChildrenByDocId(parent.docId).firstOrNull { it.name == fileName }
            val targetDocUri = if (existing?.docId != null && !existing.isDir) {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, existing.docId)
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parent.docId)
                val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
                val resolvedMime = if (ext.isNotBlank()) {
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
                } else {
                    "application/octet-stream"
                }
                runCatching {
                    DocumentsContract.createDocument(resolver, parentUri, resolvedMime, fileName)
                }.getOrNull() ?: return null
            }
            return runCatching { resolver.openOutputStream(targetDocUri, "wt") }.getOrNull()
        }

        override fun mkdir(relPath: String): Boolean {
            val segments = relPath.split('/').filter { it.isNotBlank() }
            if (segments.isEmpty()) return false
            val dirName = segments.last()
            val parentPath = "/" + segments.dropLast(1).joinToString("/")
            val parent = resolveEntry(parentPath) ?: return false
            if (!parent.isDir || parent.docId == null) return false
            val existing = listChildrenByDocId(parent.docId).firstOrNull { it.name.equals(dirName, ignoreCase = true) }
            if (existing != null) return existing.isDir
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parent.docId)
            return runCatching {
                DocumentsContract.createDocument(resolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, dirName) != null
            }.getOrDefault(false)
        }

        override fun delete(relPath: String): Boolean {
            val entry = resolveEntry(relPath) ?: return false
            if (entry.docId == null || entry.docId == rootDocId) return false
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.docId)
            return runCatching { DocumentsContract.deleteDocument(resolver, docUri) }.getOrDefault(false)
        }

        override fun rename(fromRel: String, toRel: String): Boolean {
            val src = resolveEntry(fromRel) ?: return false
            val newName = toRel.trimEnd('/').substringAfterLast('/')
            if (src.docId == null || newName.isBlank()) return false
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, src.docId)
            return runCatching { DocumentsContract.renameDocument(resolver, docUri, newName) != null }.getOrDefault(false)
        }

        override fun countTopLevelItems(): Int = listChildrenByDocId(rootDocId).size

        override fun resolveUri(relPath: String): Uri? {
            val entry = resolveEntry(relPath) ?: return null
            if (entry.isDir || entry.docId == null) return null
            return DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.docId)
        }
    }

    private fun currentStorageRoot(): Pair<FtpStorageRoot, Boolean> {
        val treeUriStr = settingsProvider().ftpTreeUri
        if (treeUriStr.isNotBlank()) {
            val parsed = runCatching { Uri.parse(treeUriStr) }.getOrNull()
            if (parsed != null) {
                val root = runCatching { SafTreeRoot(parsed) }.getOrNull()
                if (root != null) return root to true
            }
        }
        return LocalFileRoot(defaultShareDir) to false
    }

    suspend fun addUrisToDefaultFolder(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        var copied = 0
        val dir = defaultShareDir
        for (uri in uris) {
            val meta = CloudCryptoAndMedia.queryUriMeta(context, uri)
            val safeName = meta.fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file_${System.currentTimeMillis()}" }
            val dest = File(dir, safeName)
            val ok = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output, 131_072) }
                }
                true
            }.getOrDefault(false)
            if (ok) copied++
        }
        refreshMetadata()
        copied
    }

    fun refreshMetadata() {
        val s = settingsProvider()
        val (root, isCustom) = currentStorageRoot()
        val count = runCatching { root.countTopLevelItems() }.getOrDefault(0)
        _state.value = _state.value.copy(
            localIp = NetworkUtils.getLocalIpv4Address(),
            port = if (_state.value.isRunning) _state.value.port else s.ftpPort,
            anonymousAllowed = s.ftpAnonymous,
            username = s.ftpUsername,
            password = s.ftpPassword,
            readOnly = s.ftpReadOnly,
            folderLabel = if (isCustom) s.ftpFolderLabel else "ZapFox FTP Folder",
            usingCustomFolder = isCustom,
            sharedFileCount = count
        )
    }

    fun start(): Result<FtpServerState> {
        val s = settingsProvider()
        val port = s.ftpPort.coerceIn(1024, 65535)
        if (_state.value.isRunning && _state.value.port == port) {
            refreshMetadata()
            return Result.success(_state.value)
        }
        stop()
        val ip = NetworkUtils.getLocalIpv4Address()
        val (root, isCustom) = currentStorageRoot()
        val count = runCatching { root.countTopLevelItems() }.getOrDefault(0)
        return try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(port))
            serverSocket = ss
            recordActivity()
            val live = FtpServerState(
                isRunning = true,
                localIp = ip,
                port = port,
                anonymousAllowed = s.ftpAnonymous,
                username = s.ftpUsername,
                password = s.ftpPassword,
                readOnly = s.ftpReadOnly,
                folderLabel = if (isCustom) s.ftpFolderLabel else "ZapFox FTP Folder",
                usingCustomFolder = isCustom,
                sharedFileCount = count,
                connectedClients = 0,
                idleRemainingSec = 0,
                lastError = null
            )
            _state.value = live
            acceptJob = scope.launch {
                while (isActive && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        launch { handleFtpClient(client) }
                    } catch (_: Exception) {
                        if (ss.isClosed) break
                    }
                }
            }
            Result.success(live)
        } catch (e: Exception) {
            val err = e.message ?: "Failed to bind FTP port $port"
            _state.value = _state.value.copy(isRunning = false, lastError = err)
            Result.failure(IllegalStateException(err))
        }
    }

    fun setWebFileManagerEndpoint(webPort: Int, active: Boolean) {
        _state.value = _state.value.copy(
            webPort = webPort,
            isWebFileManagerActive = active && _state.value.isRunning
        )
    }

    fun listPublic(relPath: String): List<FtpStorageEntry>? {
        recordActivity()
        val safePath = normalizePath("/", relPath)
        val (root, _) = currentStorageRoot()
        return root.list(safePath)?.map {
            FtpStorageEntry(
                name = it.name,
                isDir = it.isDir,
                sizeBytes = it.sizeBytes,
                lastModifiedMs = it.lastModifiedMs
            )
        }
    }

    fun statPublic(relPath: String): FtpStorageEntry? {
        recordActivity()
        val safePath = normalizePath("/", relPath)
        val (root, _) = currentStorageRoot()
        return root.stat(safePath)?.let {
            FtpStorageEntry(
                name = it.name,
                isDir = it.isDir,
                sizeBytes = it.sizeBytes,
                lastModifiedMs = it.lastModifiedMs
            )
        }
    }

    fun openInputPublic(relPath: String): InputStream? {
        recordActivity()
        val safePath = normalizePath("/", relPath)
        val (root, _) = currentStorageRoot()
        return root.openInput(safePath)
    }

    fun openOutputPublic(relPath: String): OutputStream? {
        if (settingsProvider().ftpReadOnly) return null
        recordActivity()
        val safePath = normalizePath("/", relPath)
        val (root, _) = currentStorageRoot()
        return root.openOutput(safePath)
    }

    fun mkdirPublic(relPath: String): Boolean {
        if (settingsProvider().ftpReadOnly) return false
        recordActivity()
        val safePath = normalizePath("/", relPath)
        val (root, _) = currentStorageRoot()
        val ok = root.mkdir(safePath)
        if (ok) refreshMetadata()
        return ok
    }

    fun deletePublic(relPath: String): Boolean {
        if (settingsProvider().ftpReadOnly) return false
        recordActivity()
        val safePath = normalizePath("/", relPath)
        if (safePath == "/") return false
        val (root, _) = currentStorageRoot()
        val ok = root.delete(safePath)
        if (ok) refreshMetadata()
        return ok
    }

    fun renamePublic(fromRel: String, toRel: String): Boolean {
        if (settingsProvider().ftpReadOnly) return false
        recordActivity()
        val safeFrom = normalizePath("/", fromRel)
        val safeTo = normalizePath("/", toRel)
        if (safeFrom == "/" || safeTo == "/") return false
        val (root, _) = currentStorageRoot()
        val ok = root.rename(safeFrom, safeTo)
        if (ok) refreshMetadata()
        return ok
    }

    fun streamFolderAsZipPublic(relPath: String, output: OutputStream): Boolean {
        recordActivity()
        val safePath = normalizePath("/", relPath)
        val (root, _) = currentStorageRoot()
        val st = root.stat(safePath) ?: return false
        if (!st.isDir) return false
        activeTransferCount.incrementAndGet()
        val zos = ZipOutputStream(output).apply { setLevel(Deflater.BEST_SPEED) }
        val buf = ByteArray(131_072)

        fun walk(currentRel: String, zipPrefix: String, depth: Int) {
            if (depth > 20) return
            val items = root.list(currentRel).orEmpty()
            if (items.isEmpty() && zipPrefix.isNotBlank()) {
                zos.putNextEntry(ZipEntry("$zipPrefix/"))
                zos.closeEntry()
                return
            }
            for (item in items) {
                val safeName = item.name.replace('\\', '_').replace('/', '_')
                if (safeName.isBlank() || safeName == "." || safeName == "..") continue
                val childRel = if (currentRel == "/") "/$safeName" else "$currentRel/$safeName"
                val entryName = if (zipPrefix.isBlank()) safeName else "$zipPrefix/$safeName"
                if (item.isDir) {
                    walk(childRel, entryName, depth + 1)
                } else {
                    root.openInput(childRel)?.use { input ->
                        val entry = ZipEntry(entryName).apply {
                            time = item.lastModifiedMs
                        }
                        zos.putNextEntry(entry)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                        }
                        zos.closeEntry()
                    }
                }
            }
        }

        return try {
            walk(safePath, "", 0)
            zos.finish()
            zos.flush()
            true
        } catch (_: Exception) {
            false
        } finally {
            activeTransferCount.decrementAndGet()
            recordActivity()
        }
    }

    fun deleteBatchPublic(relPaths: List<String>): Int {
        if (settingsProvider().ftpReadOnly) return 0
        recordActivity()
        val (root, _) = currentStorageRoot()
        var deletedCount = 0
        relPaths.distinct().forEach { raw ->
            val safePath = normalizePath("/", raw)
            if (safePath != "/" && root.delete(safePath)) {
                deletedCount++
            }
        }
        if (deletedCount > 0) refreshMetadata()
        return deletedCount
    }

    fun streamSelectedAsZipPublic(relPaths: List<String>, output: OutputStream): Boolean {
        recordActivity()
        activeTransferCount.incrementAndGet()
        val (root, _) = currentStorageRoot()
        val zos = ZipOutputStream(output).apply { setLevel(Deflater.BEST_SPEED) }
        val buf = ByteArray(131_072)
        val usedEntries = HashSet<String>()

        fun uniqueEntryName(base: String, isDir: Boolean): String {
            var candidate = base
            var counter = 2
            val checkKey = if (isDir) "$candidate/" else candidate
            if (usedEntries.add(checkKey)) return candidate
            val dot = if (!isDir) base.lastIndexOf('.') else -1
            while (true) {
                candidate = if (dot > 0) {
                    "${base.substring(0, dot)} ($counter)${base.substring(dot)}"
                } else {
                    "$base ($counter)"
                }
                val key = if (isDir) "$candidate/" else candidate
                if (usedEntries.add(key)) return candidate
                counter++
            }
        }

        fun walk(currentRel: String, zipPrefix: String, depth: Int) {
            if (depth > 20) return
            val items = root.list(currentRel).orEmpty()
            if (items.isEmpty() && zipPrefix.isNotBlank()) {
                zos.putNextEntry(ZipEntry("$zipPrefix/"))
                zos.closeEntry()
                return
            }
            for (item in items) {
                val safeName = item.name.replace('\\', '_').replace('/', '_')
                if (safeName.isBlank() || safeName == "." || safeName == "..") continue
                val childRel = if (currentRel == "/") "/$safeName" else "$currentRel/$safeName"
                val entryName = if (zipPrefix.isBlank()) safeName else "$zipPrefix/$safeName"
                if (item.isDir) {
                    walk(childRel, entryName, depth + 1)
                } else {
                    root.openInput(childRel)?.use { input ->
                        val entry = ZipEntry(entryName).apply {
                            time = item.lastModifiedMs
                        }
                        zos.putNextEntry(entry)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                        }
                        zos.closeEntry()
                    }
                }
            }
        }

        return try {
            var addedAny = false
            relPaths.distinct().forEach { raw ->
                val safePath = normalizePath("/", raw)
                if (safePath == "/") return@forEach
                val st = root.stat(safePath) ?: return@forEach
                val baseName = st.name.replace('\\', '_').replace('/', '_')
                if (baseName.isBlank() || baseName == "." || baseName == "..") return@forEach
                if (st.isDir) {
                    val dirEntry = uniqueEntryName(baseName, true)
                    walk(safePath, dirEntry, 0)
                    addedAny = true
                } else {
                    val fileEntry = uniqueEntryName(baseName, false)
                    root.openInput(safePath)?.use { input ->
                        val entry = ZipEntry(fileEntry).apply {
                            time = st.lastModifiedMs
                        }
                        zos.putNextEntry(entry)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                        }
                        zos.closeEntry()
                        addedAny = true
                    }
                }
            }
            if (!addedAny) {
                zos.putNextEntry(ZipEntry("empty.txt"))
                zos.write("No files were available to archive.".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            zos.finish()
            zos.flush()
            true
        } catch (_: Exception) {
            false
        } finally {
            activeTransferCount.decrementAndGet()
            recordActivity()
        }
    }

    fun generateThumbnailPublic(relPath: String, maxSizePx: Int = 280): ByteArray? {
        recordActivity()
        val safePath = normalizePath("/", relPath)
        val (root, _) = currentStorageRoot()
        val stat = root.stat(safePath) ?: return null
        if (stat.isDir) return null
        val ext = stat.name.substringAfterLast('.', "").lowercase(Locale.US)
        val isImage = ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif")
        val isVideo = ext in setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v")
        if (!isImage && !isVideo) return null

        val bmp: Bitmap = runCatching {
            if (isImage) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                root.openInput(safePath)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                while ((bounds.outWidth / sample) > maxSizePx * 2 || (bounds.outHeight / sample) > maxSizePx * 2) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val raw = root.openInput(safePath)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                raw?.let { scaleDownBitmap(it, maxSizePx) }
            } else {
                val uri = root.resolveUri(safePath) ?: return null
                val retriever = MediaMetadataRetriever()
                try {
                    if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                        retriever.setDataSource(uri.path)
                    } else {
                        retriever.setDataSource(context, uri)
                    }
                    val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSizePx, maxSizePx)
                            ?: retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSizePx, maxSizePx)
                    } else {
                        retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }
                    frame?.let { scaleDownBitmap(it, maxSizePx) }
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }.getOrNull() ?: return null

        return try {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 76, out)
            out.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            bmp.recycle()
        }
    }

    private fun scaleDownBitmap(src: Bitmap, maxSizePx: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxSizePx && h <= maxSizePx) return src
        val ratio = minOf(maxSizePx.toFloat() / w.toFloat(), maxSizePx.toFloat() / h.toFloat())
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, nw, nh, true)
        if (scaled !== src) src.recycle()
        return scaled
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeClientCount.set(0)
        activeTransferCount.set(0)
        _state.value = _state.value.copy(
            isRunning = false,
            isWebFileManagerActive = false,
            connectedClients = 0,
            idleRemainingSec = 0
        )
    }

    private fun handleFtpClient(controlSocket: Socket) {
        recordActivity()
        val count = activeClientCount.incrementAndGet()
        _state.value = _state.value.copy(connectedClients = count)
        var passiveSocket: ServerSocket? = null
        var activeTarget: Pair<String, Int>? = null
        try {
            controlSocket.soTimeout = 180_000
            val reader = BufferedReader(InputStreamReader(controlSocket.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(controlSocket.getOutputStream(), Charsets.UTF_8))

            fun send(code: Int, message: String) {
                writer.write("$code $message\r\n")
                writer.flush()
            }

            fun openDataSocket(): Socket? {
                val ps = passiveSocket
                if (ps != null) {
                    return runCatching {
                        ps.soTimeout = 30_000
                        ps.accept().apply {
                            runCatching { tcpNoDelay = true }
                            runCatching { sendBufferSize = 2 * 1024 * 1024 }
                            runCatching { receiveBufferSize = 2 * 1024 * 1024 }
                        }
                    }.getOrNull().also {
                        runCatching { ps.close() }
                        passiveSocket = null
                    }
                }
                val target = activeTarget ?: return null
                activeTarget = null
                return runCatching {
                    Socket().apply {
                        runCatching { tcpNoDelay = true }
                        runCatching { sendBufferSize = 2 * 1024 * 1024 }
                        runCatching { receiveBufferSize = 2 * 1024 * 1024 }
                        connect(InetSocketAddress(target.first, target.second), 15_000)
                        soTimeout = 30_000
                    }
                }.getOrNull()
            }

            fun formatUnixDate(lastModifiedMs: Long): String {
                val sixMonthsMs = 180L * 24L * 60L * 60L * 1000L
                val isRecent = kotlin.math.abs(System.currentTimeMillis() - lastModifiedMs) < sixMonthsMs
                val pattern = if (isRecent) "MMM dd HH:mm" else "MMM dd  yyyy"
                return SimpleDateFormat(pattern, Locale.US).format(Date(lastModifiedMs))
            }

            fun formatUtcMdtm(lastModifiedMs: Long): String {
                return SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.format(Date(lastModifiedMs))
            }

            fun stripLeadingListFlags(rawArg: String): String {
                var remaining = rawArg.trim()
                while (remaining.startsWith("-")) {
                    val spaceIdx = remaining.indexOf(' ')
                    val token = if (spaceIdx >= 0) remaining.substring(0, spaceIdx) else remaining
                    if (token.matches(Regex("^-[a-zA-Z]+$"))) {
                        remaining = if (spaceIdx >= 0) remaining.substring(spaceIdx + 1).trimStart() else ""
                    } else {
                        break
                    }
                }
                return remaining
            }

            var currentDir = "/"
            var suppliedUser = ""
            var authenticated = false
            var restartOffset = 0L
            var renameFrom: String? = null

            send(220, "ZapFox FTP Server Ready")

            while (true) {
                val line = reader.readLine() ?: break
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                recordActivity()
                val spaceIdx = trimmed.indexOf(' ')
                val cmd = (if (spaceIdx >= 0) trimmed.substring(0, spaceIdx) else trimmed).uppercase(Locale.US)
                val arg = if (spaceIdx >= 0) trimmed.substring(spaceIdx + 1).trim() else ""

                val settings = settingsProvider()
                val (root, _) = currentStorageRoot()

                when (cmd) {
                    "USER" -> {
                        suppliedUser = arg
                        // Standard RFC-959: always respond 331 so Windows File Explorer / WinINet sends PASS cleanly
                        if (settings.ftpAnonymous) {
                            send(331, "Anonymous login ok, send any password")
                        } else {
                            send(331, "Password required for $arg")
                        }
                    }
                    "PASS" -> {
                        if (settings.ftpAnonymous) {
                            authenticated = true
                            send(230, "Anonymous access granted")
                        } else if (suppliedUser == settings.ftpUsername && arg == settings.ftpPassword) {
                            authenticated = true
                            send(230, "User logged in")
                        } else {
                            authenticated = false
                            send(530, "Login incorrect")
                        }
                    }
                    "SYST" -> send(215, "UNIX Type: L8")
                    "FEAT" -> {
                        writer.write("211-Features:\r\n UTF8\r\n SIZE\r\n MDTM\r\n REST STREAM\r\n PASV\r\n EPSV\r\n MLST type*;size*;modify*;\r\n MLSD\r\n211 End\r\n")
                        writer.flush()
                    }
                    "OPTS" -> {
                        if (arg.startsWith("UTF8", ignoreCase = true)) send(200, "UTF8 enabled")
                        else send(200, "OK")
                    }
                    "CLNT" -> send(200, "Client noted")
                    "TYPE" -> send(200, "Type set to $arg")
                    "STRU" -> if (arg.equals("F", ignoreCase = true)) send(200, "Structure set to File") else send(504, "Unsupported structure")
                    "MODE" -> if (arg.equals("S", ignoreCase = true)) send(200, "Mode set to Stream") else send(504, "Unsupported mode")
                    "ALLO" -> send(200, "ALLO ignored")
                    "ABOR" -> {
                        runCatching { passiveSocket?.close() }
                        passiveSocket = null
                        activeTarget = null
                        send(226, "Abort successful")
                    }
                    "STAT" -> {
                        if (arg.isBlank()) send(211, "ZapFox FTP Server Ready")
                        else {
                            val st = root.stat(normalizePath(currentDir, arg))
                            if (st != null) send(213, "${st.name} ${st.sizeBytes}") else send(550, "Not found")
                        }
                    }
                    "NOOP" -> send(200, "OK")
                    "QUIT" -> {
                        send(221, "Goodbye")
                        break
                    }
                    else -> {
                        if (!authenticated) {
                            if (settings.ftpAnonymous) {
                                authenticated = true
                            } else {
                                send(530, "Please login with USER and PASS")
                                continue
                            }
                        }
                        when (cmd) {
                            "PWD", "XPWD" -> send(257, "\"$currentDir\" is current directory")
                            "CWD", "XCWD" -> {
                                val next = normalizePath(currentDir, arg)
                                val st = root.stat(next)
                                if (st != null && st.isDir) {
                                    currentDir = next
                                    send(250, "Directory changed to $currentDir")
                                } else {
                                    send(550, "Directory not found")
                                }
                            }
                            "CDUP", "XCUP" -> {
                                currentDir = parentPath(currentDir)
                                send(250, "Directory changed to $currentDir")
                            }
                            "PORT" -> {
                                runCatching { passiveSocket?.close() }
                                passiveSocket = null
                                val nums = arg.split(',').mapNotNull { it.trim().toIntOrNull() }
                                if (nums.size == 6 && nums.all { it in 0..255 }) {
                                    val targetIp = "${nums[0]}.${nums[1]}.${nums[2]}.${nums[3]}"
                                    val targetPort = nums[4] * 256 + nums[5]
                                    activeTarget = targetIp to targetPort
                                    send(200, "PORT command successful")
                                } else {
                                    send(501, "Invalid PORT parameters")
                                }
                            }
                            "PASV" -> {
                                activeTarget = null
                                runCatching { passiveSocket?.close() }
                                val ps = ServerSocket(0)
                                passiveSocket = ps
                                val p = ps.localPort
                                val rawLocalIp = controlSocket.localAddress?.hostAddress
                                    ?.removePrefix("::ffff:")
                                    ?.substringBefore('%')
                                    ?.takeIf { it.count { c -> c == '.' } == 3 && !it.startsWith("127.") && it != "0.0.0.0" }
                                val ip = rawLocalIp ?: NetworkUtils.getLocalIpv4Address()
                                val octets = ip.split('.').mapNotNull { it.toIntOrNull() }
                                if (octets.size == 4) {
                                    send(227, "Entering Passive Mode (${octets[0]},${octets[1]},${octets[2]},${octets[3]},${p / 256},${p % 256})")
                                } else {
                                    send(425, "Cannot determine passive IP")
                                }
                            }
                            "EPSV" -> {
                                activeTarget = null
                                runCatching { passiveSocket?.close() }
                                val ps = ServerSocket(0)
                                passiveSocket = ps
                                send(229, "Entering Extended Passive Mode (|||${ps.localPort}|)")
                            }
                            "SIZE" -> {
                                val target = normalizePath(currentDir, arg)
                                val st = root.stat(target)
                                if (st != null && !st.isDir) send(213, st.sizeBytes.toString())
                                else send(550, "File not found")
                            }
                            "MDTM" -> {
                                val target = normalizePath(currentDir, arg)
                                val st = root.stat(target)
                                if (st != null) send(213, formatUtcMdtm(st.lastModifiedMs))
                                else send(550, "File not found")
                            }
                            "MLST" -> {
                                val target = if (arg.isBlank()) currentDir else normalizePath(currentDir, arg)
                                val st = root.stat(target)
                                if (st == null) {
                                    send(550, "Not found")
                                } else {
                                    val type = if (st.isDir) "dir" else "file"
                                    val mfmt = formatUtcMdtm(st.lastModifiedMs)
                                    writer.write("250-Listing $target\r\n type=$type;size=${st.sizeBytes};modify=$mfmt; ${st.name}\r\n250 End\r\n")
                                    writer.flush()
                                }
                            }
                            "REST" -> {
                                restartOffset = arg.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                                send(350, "Restarting at $restartOffset")
                            }
                            "LIST", "NLST", "MLSD" -> {
                                val cleanArg = stripLeadingListFlags(arg)
                                val targetPath = if (cleanArg.isBlank()) currentDir else normalizePath(currentDir, cleanArg)
                                val items = root.list(targetPath)
                                if (items == null) {
                                    send(550, "Failed to list directory")
                                } else {
                                    send(150, "Opening data connection for directory listing")
                                    val dataSock = openDataSocket()
                                    if (dataSock == null) {
                                        send(425, "Use PASV or PORT first")
                                    } else {
                                        dataSock.use { ds ->
                                            val out = ds.getOutputStream()
                                            val listing = buildString {
                                                for (item in items) {
                                                    when (cmd) {
                                                        "NLST" -> append("${item.name}\r\n")
                                                        "MLSD" -> {
                                                            val type = if (item.isDir) "dir" else "file"
                                                            val mfmt = formatUtcMdtm(item.lastModifiedMs)
                                                            append("type=$type;size=${item.sizeBytes};modify=$mfmt; ${item.name}\r\n")
                                                        }
                                                        else -> {
                                                            val perm = if (item.isDir) "drwxr-xr-x" else "-rw-r--r--"
                                                            val dateStr = formatUnixDate(item.lastModifiedMs)
                                                            val sizeStr = item.sizeBytes.toString().padStart(10, ' ')
                                                            append("$perm 1 zapfox zapfox $sizeStr $dateStr ${item.name}\r\n")
                                                        }
                                                    }
                                                }
                                            }
                                            out.write(listing.toByteArray(Charsets.UTF_8))
                                            out.flush()
                                        }
                                        send(226, "Directory send OK")
                                    }
                                }
                            }
                            "RETR" -> {
                                val target = normalizePath(currentDir, arg)
                                val stream = root.openInput(target)
                                if (stream == null) {
                                    send(550, "File unavailable")
                                } else {
                                    send(150, "Opening BINARY data connection for $arg")
                                    val dataSock = openDataSocket()
                                    if (dataSock == null) {
                                        stream.close()
                                        send(425, "Use PASV first")
                                    } else {
                                        val skipBytes = restartOffset
                                        restartOffset = 0L
                                        activeTransferCount.incrementAndGet()
                                        try {
                                            stream.use { input ->
                                                dataSock.use { ds ->
                                                    if (skipBytes > 0L) input.skip(skipBytes)
                                                    val out = ds.getOutputStream()
                                                    val buf = ByteArray(512 * 1024)
                                                    while (true) {
                                                        val r = input.read(buf)
                                                        if (r <= 0) break
                                                        out.write(buf, 0, r)
                                                    }
                                                    out.flush()
                                                }
                                            }
                                            send(226, "Transfer complete")
                                        } finally {
                                            activeTransferCount.decrementAndGet()
                                            recordActivity()
                                        }
                                    }
                                }
                            }
                            "STOR" -> {
                                if (settings.ftpReadOnly) {
                                    send(550, "Server is in Read-Only mode")
                                } else {
                                    val target = normalizePath(currentDir, arg)
                                    val outStream = root.openOutput(target)
                                    if (outStream == null) {
                                        send(550, "Cannot create file")
                                    } else {
                                        send(150, "Ready to receive $arg")
                                        val dataSock = openDataSocket()
                                        if (dataSock == null) {
                                            outStream.close()
                                            send(425, "Use PASV first")
                                        } else {
                                            activeTransferCount.incrementAndGet()
                                            try {
                                                outStream.use { out ->
                                                    dataSock.use { ds ->
                                                        val input = ds.getInputStream()
                                                        val buf = ByteArray(512 * 1024)
                                                        while (true) {
                                                            val r = input.read(buf)
                                                            if (r <= 0) break
                                                            out.write(buf, 0, r)
                                                        }
                                                        out.flush()
                                                    }
                                                }
                                                refreshMetadata()
                                                send(226, "Transfer complete")
                                            } finally {
                                                activeTransferCount.decrementAndGet()
                                                recordActivity()
                                            }
                                        }
                                    }
                                }
                            }
                            "MKD", "XMKD" -> {
                                if (settings.ftpReadOnly) {
                                    send(550, "Server is in Read-Only mode")
                                } else {
                                    val target = normalizePath(currentDir, arg)
                                    if (root.mkdir(target)) {
                                        refreshMetadata()
                                        send(257, "\"$target\" created")
                                    } else {
                                        send(550, "Create directory failed")
                                    }
                                }
                            }
                            "DELE", "RMD", "XRMD" -> {
                                if (settings.ftpReadOnly) {
                                    send(550, "Server is in Read-Only mode")
                                } else {
                                    val target = normalizePath(currentDir, arg)
                                    if (root.delete(target)) {
                                        refreshMetadata()
                                        send(250, "Deleted")
                                    } else {
                                        send(550, "Delete failed")
                                    }
                                }
                            }
                            "RNFR" -> {
                                if (settings.ftpReadOnly) {
                                    send(550, "Server is in Read-Only mode")
                                } else {
                                    val target = normalizePath(currentDir, arg)
                                    if (root.stat(target) != null) {
                                        renameFrom = target
                                        send(350, "Ready for destination name")
                                    } else {
                                        send(550, "Source not found")
                                    }
                                }
                            }
                            "RNTO" -> {
                                val src = renameFrom
                                renameFrom = null
                                if (settings.ftpReadOnly || src == null) {
                                    send(550, "Rename not allowed")
                                } else {
                                    val dst = normalizePath(currentDir, arg)
                                    if (root.rename(src, dst)) send(250, "Rename successful")
                                    else send(550, "Rename failed")
                                }
                            }
                            else -> send(502, "Command $cmd not implemented")
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Client closed connection
        } finally {
            runCatching { passiveSocket?.close() }
            runCatching { controlSocket.close() }
            val remaining = activeClientCount.decrementAndGet().coerceAtLeast(0)
            _state.value = _state.value.copy(connectedClients = remaining)
        }
    }

    private fun normalizePath(currentDir: String, rawArg: String): String {
        val combined = if (rawArg.startsWith("/")) rawArg else {
            if (currentDir == "/") "/$rawArg" else "$currentDir/$rawArg"
        }
        val stack = ArrayDeque<String>()
        for (part in combined.split('/')) {
            when {
                part.isBlank() || part == "." -> Unit
                part == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return if (stack.isEmpty()) "/" else "/" + stack.joinToString("/")
    }

    private fun parentPath(currentDir: String): String {
        val parts = currentDir.split('/').filter { it.isNotBlank() }
        if (parts.size <= 1) return "/"
        return "/" + parts.dropLast(1).joinToString("/")
    }
}
