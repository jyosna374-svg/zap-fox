package com.example.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.data.db.ClipboardDao
import com.example.data.db.ClipboardEntity
import com.example.data.db.ClipboardOrigin
import com.example.data.db.ClipboardType
import com.example.util.FormatUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

class ClipboardSyncManager(
    private val context: Context,
    private val clipboardDao: ClipboardDao,
    private val isAutoSyncEnabled: () -> Boolean,
    private val validityMsProvider: () -> Long,
    private val otpAutoClearEnabledProvider: () -> Boolean = { true },
    private val onClipboardSynced: (ClipboardEntity) -> Unit
) {
    companion object {
        private const val MAX_CLIPBOARD_IMAGE_BYTES = 16 * 1_048_576 // 16 MB max clipboard screenshot/image
        const val OTP_EXPIRY_MS = 5 * 60_000L

        private val OtpKeywordRegex = Regex(
            """\b(otp|code|pin|verify|verification|passcode|2fa|token)\b""",
            RegexOption.IGNORE_CASE
        )
        private val PureOtpRegex = Regex("""^\d{4,8}$""")
        private val OtpDigitsRegex = Regex("""\b(\d{4,8})\b""")

        fun isOtpClip(text: String): Boolean {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return false
            if (PureOtpRegex.matches(trimmed)) return true
            return OtpKeywordRegex.containsMatchIn(trimmed) && OtpDigitsRegex.containsMatchIn(trimmed)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private val clipboardCacheDir: File
        get() = File(context.cacheDir, "clipboard").apply { mkdirs() }

    private val _currentPhoneClip = MutableStateFlow("")
    val currentPhoneClip: StateFlow<String> = _currentPhoneClip.asStateFlow()

    val historyFlow: Flow<List<ClipboardEntity>> = clipboardDao.observeAll()

    @Volatile
    private var lastSyncedHash: String = ""

    private val primaryClipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!isAutoSyncEnabled()) return@OnPrimaryClipChangedListener
        inspectAndSyncSystemClipboard(force = false)
    }

    fun startObserving() {
        scope.launch { purgeExpiredEntries() }
        runCatching {
            clipboardManager.addPrimaryClipChangedListener(primaryClipListener)
            readSystemClipboardText()?.let { _currentPhoneClip.value = it }
        }
    }

    fun stopObserving() {
        runCatching {
            clipboardManager.removePrimaryClipChangedListener(primaryClipListener)
        }
    }

    /**
     * Android 10+ restricts clipboard reads to when the app holds window focus.
     * Calling this on WindowFocusChanged(true) automatically detects text OR images copied
     * in other apps (WhatsApp, Chrome, Gallery, Screenshots) and syncs straight to PC.
     */
    fun syncFromSystemClipboardOnFocus() {
        scope.launch { purgeExpiredEntries() }
        if (!isAutoSyncEnabled()) return
        inspectAndSyncSystemClipboard(force = false)
    }

    private fun inspectAndSyncSystemClipboard(force: Boolean) {
        val clip = runCatching { clipboardManager.primaryClip }.getOrNull() ?: return
        if (clip.itemCount <= 0) return
        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null) {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            if (mime.startsWith("image/")) {
                scope.launch {
                    val bytes = readUriBytesLimited(uri) ?: return@launch
                    pushImageBytesInternal(
                        bytes = bytes,
                        mimeType = mime,
                        label = "Copied Image",
                        origin = ClipboardOrigin.PHONE,
                        force = force
                    )
                }
                return
            }
        }
        val text = runCatching { item.coerceToText(context)?.toString()?.trim() }.getOrNull()
        if (!text.isNullOrBlank()) {
            _currentPhoneClip.value = text
            scope.launch {
                recordAndBroadcastText(text, ClipboardOrigin.PHONE, force = force)
            }
        }
    }

    fun readSystemClipboardText(): String? {
        return runCatching {
            val clip = clipboardManager.primaryClip ?: return null
            if (clip.itemCount <= 0) return null
            val item = clip.getItemAt(0)
            val uri = item.uri
            if (uri != null && context.contentResolver.getType(uri)?.startsWith("image/") == true) {
                return null
            }
            item.coerceToText(context)?.toString()?.trim()
        }.getOrNull()
    }

    suspend fun pushCurrentPhoneClipboardNow(): Boolean {
        val clip = withContext(Dispatchers.Main) {
            runCatching { clipboardManager.primaryClip }.getOrNull()
        } ?: return false
        if (clip.itemCount <= 0) return false
        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null) {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            if (mime.startsWith("image/")) {
                val bytes = readUriBytesLimited(uri) ?: return false
                pushImageBytesInternal(bytes, mime, "Phone Image", ClipboardOrigin.PHONE, force = true)
                return true
            }
        }
        val text = withContext(Dispatchers.Main) {
            runCatching { item.coerceToText(context)?.toString()?.trim() }.getOrNull()
        }
        if (text.isNullOrBlank()) return false
        _currentPhoneClip.value = text
        recordAndBroadcastText(text, ClipboardOrigin.PHONE, force = true)
        return true
    }

    suspend fun pushTextToPc(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        withContext(Dispatchers.Main) {
            setSystemClipboardTextInternal(clean)
        }
        _currentPhoneClip.value = clean
        recordAndBroadcastText(clean, ClipboardOrigin.PHONE, force = true)
    }

    suspend fun pushImageUriToPc(uri: Uri, label: String = "Screenshot / Image"): Boolean = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/png"
        val bytes = readUriBytesLimited(uri) ?: return@withContext false
        if (bytes.isEmpty()) return@withContext false
        val entity = pushImageBytesInternal(bytes, mime, label, ClipboardOrigin.PHONE, force = true) ?: return@withContext false
        withContext(Dispatchers.Main) {
            setSystemClipboardImageInternal(entity.imagePath)
        }
        true
    }

    suspend fun applyRemoteClipboardFromPc(content: String) {
        val clean = content.trim()
        if (clean.isBlank()) return
        val hash = FormatUtils.sha256Hex(clean)
        if (hash == lastSyncedHash) return
        lastSyncedHash = hash
        withContext(Dispatchers.Main) {
            setSystemClipboardTextInternal(clean)
        }
        _currentPhoneClip.value = clean
        recordAndBroadcastText(clean, ClipboardOrigin.PC, force = true)
    }

    suspend fun applyRemoteImageFromPc(bytes: ByteArray, mimeType: String, label: String = "PC Screenshot"): ClipboardEntity? =
        withContext(Dispatchers.IO) {
            if (bytes.isEmpty() || bytes.size > MAX_CLIPBOARD_IMAGE_BYTES) return@withContext null
            val safeMime = mimeType.takeIf { it.startsWith("image/") } ?: "image/png"
            val hash = FormatUtils.sha256Hex(bytes)
            if (hash == lastSyncedHash) return@withContext clipboardDao.getLatest()
            val entity = pushImageBytesInternal(bytes, safeMime, label, ClipboardOrigin.PC, force = true)
            if (entity != null) {
                withContext(Dispatchers.Main) {
                    setSystemClipboardImageInternal(entity.imagePath)
                }
            }
            entity
        }

    fun copyToSystemClipboard(content: String) {
        lastSyncedHash = FormatUtils.sha256Hex(content)
        setSystemClipboardTextInternal(content)
        _currentPhoneClip.value = content
    }

    fun copyEntryToSystemClipboard(entry: ClipboardEntity) {
        lastSyncedHash = entry.contentHash
        if (entry.type == ClipboardType.IMAGE && entry.imagePath.isNotBlank()) {
            setSystemClipboardImageInternal(entry.imagePath)
        } else {
            setSystemClipboardTextInternal(entry.content)
            _currentPhoneClip.value = entry.content
        }
    }

    suspend fun pushExistingEntryToPc(entry: ClipboardEntity): Boolean = withContext(Dispatchers.IO) {
        if (entry.type == ClipboardType.IMAGE && entry.imagePath.isNotBlank()) {
            val file = File(entry.imagePath)
            if (!file.exists()) return@withContext false
            val bytes = file.readBytes()
            pushImageBytesInternal(bytes, entry.mimeType, entry.content, ClipboardOrigin.PHONE, force = true)
            true
        } else {
            pushTextToPc(entry.content)
            true
        }
    }

    suspend fun saveImageEntryToGallery(entry: ClipboardEntity): Boolean = withContext(Dispatchers.IO) {
        if (entry.type != ClipboardType.IMAGE || entry.imagePath.isBlank()) return@withContext false
        val src = File(entry.imagePath)
        if (!src.exists()) return@withContext false
        val ext = if (entry.mimeType.contains("jpeg") || entry.mimeType.contains("jpg")) "jpg" else "png"
        val fileName = "ZapClip_${entry.createdAt}.$ext"
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, entry.mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ZapFox")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(src).use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } else {
                val destDir = File(context.filesDir, "received").apply { mkdirs() }
                src.copyTo(File(destDir, fileName), overwrite = true)
                true
            }
        }.getOrDefault(false)
    }

    suspend fun togglePin(entry: ClipboardEntity) = withContext(Dispatchers.IO) {
        val nextPinned = !entry.isPinned
        val nextExpiry = if (nextPinned) {
            0L
        } else {
            computeExpiry(
                now = System.currentTimeMillis(),
                text = if (entry.type != ClipboardType.IMAGE) entry.content else null
            )
        }
        clipboardDao.setPinnedAndExpiry(entry.id, nextPinned, nextExpiry)
    }

    suspend fun applyValidityToUnpinned() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val nextExpiry = computeExpiry(now)
        clipboardDao.updateUnpinnedExpiry(nextExpiry)
        purgeExpiredEntries()
    }

    suspend fun deleteEntry(id: Long) = withContext(Dispatchers.IO) {
        clipboardDao.getById(id)?.let { deleteCachedImageIfAny(it) }
        clipboardDao.deleteById(id)
    }

    suspend fun clearUnpinned() = withContext(Dispatchers.IO) {
        clipboardDao.getUnpinnedSnapshot().forEach { deleteCachedImageIfAny(it) }
        clipboardDao.clearUnpinned()
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        clipboardDao.getAllSnapshot().forEach { deleteCachedImageIfAny(it) }
        clipboardDao.clearAll()
        _currentPhoneClip.value = ""
    }

    suspend fun purgeExpiredEntries() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val expired = clipboardDao.getExpiredEntries(now)
        if (expired.isNotEmpty()) {
            expired.forEach { deleteCachedImageIfAny(it) }
            clipboardDao.deleteExpired(now)
        }
    }

    suspend fun getImageFileForEntry(id: Long): Pair<File, String>? = withContext(Dispatchers.IO) {
        val entry = clipboardDao.getById(id) ?: return@withContext null
        if (entry.type != ClipboardType.IMAGE || entry.imagePath.isBlank()) return@withContext null
        val file = File(entry.imagePath)
        if (!file.exists()) return@withContext null
        file to entry.mimeType
    }

    private fun computeExpiry(now: Long, text: String? = null): Long {
        val validityMs = validityMsProvider()
        val baseExpiry = if (validityMs > 0L) now + validityMs else 0L
        if (text != null && otpAutoClearEnabledProvider() && isOtpClip(text)) {
            val otpExpiry = now + OTP_EXPIRY_MS
            return if (baseExpiry == 0L || otpExpiry < baseExpiry) otpExpiry else baseExpiry
        }
        return baseExpiry
    }

    private fun deleteCachedImageIfAny(entry: ClipboardEntity) {
        if (entry.imagePath.isNotBlank()) {
            runCatching { File(entry.imagePath).delete() }
        }
    }

    private fun setSystemClipboardTextInternal(text: String) {
        runCatching {
            clipboardManager.setPrimaryClip(ClipData.newPlainText("ZapFox Sync", text))
        }
    }

    private fun setSystemClipboardImageInternal(imagePath: String) {
        runCatching {
            val file = File(imagePath)
            if (!file.exists()) return
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val clip = ClipData.newUri(context.contentResolver, "ZapFox Image", contentUri)
            clipboardManager.setPrimaryClip(clip)
        }
    }

    private fun readUriBytesLimited(uri: Uri): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(65_536)
                var total = 0
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    total += r
                    if (total > MAX_CLIPBOARD_IMAGE_BYTES) return null
                    out.write(buf, 0, r)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    private suspend fun recordAndBroadcastText(text: String, origin: String, force: Boolean = false) {
        purgeExpiredEntries()
        val hash = FormatUtils.sha256Hex(text)
        if (!force && hash == lastSyncedHash) return
        val latest = clipboardDao.getLatest()
        if (!force && latest != null && latest.contentHash == hash) {
            lastSyncedHash = hash
            return
        }
        lastSyncedHash = hash
        val now = System.currentTimeMillis()
        val entity = ClipboardEntity(
            content = text,
            contentHash = hash,
            origin = origin,
            type = ClipboardType.TEXT,
            mimeType = "text/plain",
            createdAt = now,
            expiresAt = computeExpiry(now, text = text)
        )
        val insertedId = clipboardDao.insert(entity)
        onClipboardSynced(entity.copy(id = insertedId))
    }

    private suspend fun pushImageBytesInternal(
        bytes: ByteArray,
        mimeType: String,
        label: String,
        origin: String,
        force: Boolean
    ): ClipboardEntity? {
        purgeExpiredEntries()
        val hash = FormatUtils.sha256Hex(bytes)
        if (!force && hash == lastSyncedHash) return null
        val latest = clipboardDao.getLatest()
        if (!force && latest != null && latest.contentHash == hash) {
            lastSyncedHash = hash
            return null
        }
        lastSyncedHash = hash
        val ext = when {
            mimeType.contains("jpeg") || mimeType.contains("jpg") -> "jpg"
            mimeType.contains("webp") -> "webp"
            else -> "png"
        }
        val now = System.currentTimeMillis()
        val file = File(clipboardCacheDir, "clip_${now}_${hash.take(8)}.$ext")
        file.writeBytes(bytes)
        val sizeStr = FormatUtils.formatBytes(bytes.size.toLong())
        val entity = ClipboardEntity(
            content = "$label ($sizeStr)",
            contentHash = hash,
            origin = origin,
            type = ClipboardType.IMAGE,
            imagePath = file.absolutePath,
            mimeType = mimeType,
            createdAt = now,
            expiresAt = computeExpiry(now)
        )
        val insertedId = clipboardDao.insert(entity)
        val saved = entity.copy(id = insertedId)
        onClipboardSynced(saved)
        return saved
    }
}
