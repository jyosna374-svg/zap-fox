package com.example.transfer

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

enum class RelayExpiry(val label: String, val code: String, val seconds: Int) {
    ONE_HOUR("1 Hour", "1h", 3600),
    TWELVE_HOURS("12 Hours", "12h", 43200),
    ONE_DAY("24 Hours", "24h", 86400)
}

enum class RelayUploadPhase {
    IDLE,
    PACKING,
    UPLOADING,
    READY,
    FAILED
}

data class InternetRelaySession(
    val phase: RelayUploadPhase = RelayUploadPhase.IDLE,
    val downloadUrl: String = "",
    val fileName: String = "",
    val totalBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val expiry: RelayExpiry = RelayExpiry.ONE_HOUR,
    val expiresAtMs: Long = 0L,
    val pinEnabled: Boolean = false,
    val pinCode: String = "",
    val burnAfterRead: Boolean = false,
    val maxDownloads: Int = 0,
    val senderNote: String = "",
    val remoteId: String = "",
    val deleteToken: String = "",
    val relayBaseUrl: String = "",
    val isCustomBrandedPage: Boolean = false,
    val providerName: String = "",
    val statusLabel: String = "",
    val isBatchZip: Boolean = false,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes <= 0L) 0f else (uploadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

enum class LinkHealthStatus {
    UNKNOWN,
    CHECKING,
    LIVE,
    EXPIRED,
    UNREACHABLE
}

data class SharedRelayLinkRecord(
    val id: String,
    val url: String,
    val fileName: String,
    val sizeBytes: Long,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val providerName: String,
    val isCustomBrandedPage: Boolean = false,
    val pinCode: String = "",
    val burnAfterRead: Boolean = false,
    val maxDownloads: Int = 0,
    val senderNote: String = "",
    val remoteId: String = "",
    val deleteToken: String = "",
    val relayBaseUrl: String = "",
    val sourceUriString: String = ""
) {
    val canRemoteDelete: Boolean
        get() = isCustomBrandedPage && remoteId.isNotBlank() && relayBaseUrl.isNotBlank() && deleteToken.isNotBlank()
}

/**
 * Ad-Free 4G/5G Internet Relay:
 * 1. Primary (when configured): User's self-hosted ZapFox Relay (Cloudflare Worker + R2)
 *    which serves a unique, ad-free animated download page with expiry timer, file size,
 *    optional SHA-256 PIN lock, and live streaming progress bar.
 * 2. Zero-config public fallbacks: tmpfiles.org (primary, reliable on 4G/5G; may show ads)
 *    -> Filebin.net -> temp.sh -> Litterbox -> 0x0.st -> Uguu.se.
 */
object ZeroLoginInternetRelay {

    private const val TMPFILES_API = "https://tmpfiles.org/api/v1/upload"
    private const val FILEBIN_BASE = "https://filebin.net"
    private const val TEMPSH_API = "https://temp.sh/upload"
    private const val LITTERBOX_API = "https://litterbox.catbox.moe/resources/internals/api.php"
    private const val UGUU_API = "https://uguu.se/upload"
    private const val OXO_API = "https://0x0.st"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val IO_BUFFER_BYTES = 131_072 // 128 KB WAN streaming buffer

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    // Dedicated HTTP/1.1 client avoids HTTP/2 RST_STREAM NO_ERROR resets on 0x0.st and 5G NAT proxies
    private val http1Client: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val healthClient: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    /**
     * Per-host HTTP/1.1 client with fast connect/read timeouts and a hard call timeout
     * proportional to file size so stalled relays fail over quickly instead of hanging at 100%.
     */
    private fun relayCallClientFor(totalBytes: Long): OkHttpClient {
        val writeTimeoutSec = (20L + (totalBytes.coerceAtLeast(0L) / (512L * 1024L))).coerceIn(30L, 300L)
        return http1Client.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
            .callTimeout(writeTimeoutSec + 35L, TimeUnit.SECONDS)
            .build()
    }

    fun normalizeRelayBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    /**
     * Returns true only when [raw] resolves to a syntactically valid http(s) URL
     * with a real domain name or IPv4 host (rejects bare words like "nubb").
     */
    fun isValidRelayBaseUrl(raw: String): Boolean {
        val normalized = normalizeRelayBaseUrl(raw)
        if (normalized.isBlank()) return false
        val parsed = normalized.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false
        val host = parsed.host
        return host.isNotBlank() &&
            host.contains('.') &&
            !host.startsWith('.') &&
            !host.endsWith('.') &&
            !host.contains("..")
    }

    data class RelayHealthInfo(
        val latencyMs: Long,
        val version: String = "",
        val supportsImagePreview: Boolean = false
    )

    suspend fun testCustomRelayHealth(rawBaseUrl: String): Result<Long> =
        testCustomRelayHealthDetails(rawBaseUrl).map { it.latencyMs }

    suspend fun testCustomRelayHealthDetails(rawBaseUrl: String): Result<RelayHealthInfo> = withContext(Dispatchers.IO) {
        if (!isValidRelayBaseUrl(rawBaseUrl)) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter a valid https:// Worker URL (e.g. https://zapfox-drop.yourname.workers.dev)")
            )
        }
        val base = normalizeRelayBaseUrl(rawBaseUrl)
        val startedNs = System.nanoTime()
        runCatching {
            val req = Request.Builder()
                .url("$base/api/health")
                .header("User-Agent", "ZapFox-Android/4.0")
                .get()
                .build()
            healthClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Relay returned HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                if (!json.optBoolean("ok", false)) {
                    throw IllegalStateException("Endpoint did not confirm ZapFox Relay status")
                }
                val version = json.optString("version", "")
                val supportsPreview = json.optBoolean("imagePreview", false) || version.startsWith("4")
                val latency = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                RelayHealthInfo(
                    latencyMs = latency,
                    version = version,
                    supportsImagePreview = supportsPreview
                )
            }
        }
    }

    suspend fun uploadFile(
        context: Context,
        sourceFile: File? = null,
        sourceUri: Uri? = null,
        displayName: String,
        totalBytes: Long,
        expiry: RelayExpiry = RelayExpiry.ONE_HOUR,
        isBatchZip: Boolean = false,
        customRelayUrl: String = "",
        customRelayToken: String = "",
        senderName: String = "ZapFox User",
        pinCode: String = "",
        burnAfterRead: Boolean = false,
        maxDownloads: Int = 0,
        senderNote: String = "",
        onStatus: (String) -> Unit = {},
        onProgress: (uploadedBytes: Long, speedBps: Long) -> Unit = { _, _ -> }
    ): Result<InternetRelaySession> = withContext(Dispatchers.IO) {
        val safeName = displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "zapfox_share.bin" }
        val exactBytes = when {
            sourceFile != null && sourceFile.exists() -> sourceFile.length()
            totalBytes > 0L -> totalBytes
            sourceUri != null -> BatchFolderZipEngine.resolveFileMeta(context, sourceUri).second
            else -> 0L
        }
        val errors = mutableListOf<String>()
        val normalizedRelay = normalizeRelayBaseUrl(customRelayUrl)
        val cleanPin = pinCode.filter { it.isDigit() }.take(4).takeIf { it.length == 4 }.orEmpty()
        val effectiveMaxDownloads = when {
            maxDownloads > 0 -> maxDownloads.coerceAtMost(100)
            burnAfterRead -> 1
            else -> 0
        }
        val cleanNote = senderNote.trim().take(240)

        // 1. Self-hosted ZapFox Relay (unique domain, zero ads, animated page, PIN gate, download limits, sender note, remote delete)
        if (normalizedRelay.isNotBlank()) {
            if (!isValidRelayBaseUrl(normalizedRelay)) {
                errors += "Invalid Custom Relay URL skipped"
            } else {
                onProgress(0L, 0L)
                onStatus("Uploading to your ZapFox Relay…")
                val customRes = runCatching {
                    uploadToCustomRelay(
                        context = context,
                        baseUrl = normalizedRelay,
                        bearerToken = customRelayToken.trim(),
                        sourceFile = sourceFile,
                        sourceUri = sourceUri,
                        fileName = safeName,
                        totalBytes = exactBytes,
                        expiry = expiry,
                        senderName = senderName,
                        pinCode = cleanPin,
                        burnAfterRead = effectiveMaxDownloads == 1 || burnAfterRead,
                        maxDownloads = effectiveMaxDownloads,
                        senderNote = cleanNote,
                        onProgress = onProgress,
                        onStatus = onStatus
                    )
                }
                customRes.getOrNull()?.let { session ->
                    return@withContext Result.success(session.copy(isBatchZip = isBatchZip))
                }
                val err = customRes.exceptionOrNull()
                if (err is CancellationException) throw err
                errors += "ZapFox Relay: ${err?.message ?: "failed"}"
            }
        }

        coroutineContext.ensureActive()

        // 2. tmpfiles.org (primary zero-config 4G/5G host; reliable on mobile carriers, may show ads)
        onProgress(0L, 0L)
        onStatus("Uploading via tmpfiles.org…")
        val tmpfilesRes = runCatching {
            uploadToTmpfiles(
                context = context,
                sourceFile = sourceFile,
                sourceUri = sourceUri,
                fileName = safeName,
                totalBytes = exactBytes,
                expiry = expiry,
                onProgress = onProgress,
                onStatus = onStatus
            )
        }
        tmpfilesRes.getOrNull()?.takeIf { it.startsWith("https://") }?.let { url ->
            return@withContext Result.success(
                InternetRelaySession(
                    phase = RelayUploadPhase.READY,
                    downloadUrl = url.trim(),
                    fileName = safeName,
                    totalBytes = exactBytes,
                    uploadedBytes = exactBytes,
                    expiry = expiry,
                    expiresAtMs = System.currentTimeMillis() + expiry.seconds * 1000L,
                    isCustomBrandedPage = false,
                    providerName = "tmpfiles.org",
                    isBatchZip = isBatchZip
                )
            )
        }
        tmpfilesRes.exceptionOrNull()?.let { err ->
            if (err is CancellationException) throw err
            errors += "tmpfiles.org: ${err.message ?: "unavailable"}"
        }

        coroutineContext.ensureActive()

        // 3. Filebin.net (backup zero-config relay)
        onProgress(0L, 0L)
        onStatus("Trying Filebin.net…")
        val filebinRes = runCatching {
            uploadToFilebin(
                context = context,
                sourceFile = sourceFile,
                sourceUri = sourceUri,
                fileName = safeName,
                totalBytes = exactBytes,
                onProgress = onProgress,
                onStatus = onStatus
            )
        }
        filebinRes.getOrNull()?.takeIf { it.startsWith("https://") }?.let { url ->
            return@withContext Result.success(
                InternetRelaySession(
                    phase = RelayUploadPhase.READY,
                    downloadUrl = url.trim(),
                    fileName = safeName,
                    totalBytes = exactBytes,
                    uploadedBytes = exactBytes,
                    expiry = expiry,
                    expiresAtMs = System.currentTimeMillis() + 6L * 86_400_000L,
                    isCustomBrandedPage = false,
                    providerName = "Filebin.net (Direct • No Ads)",
                    isBatchZip = isBatchZip
                )
            )
        }
        filebinRes.exceptionOrNull()?.let { err ->
            if (err is CancellationException) throw err
            errors += "Filebin: ${err.message ?: "unavailable"}"
        }

        coroutineContext.ensureActive()

        // 3. temp.sh (up to 4 GB, 3 days, direct link, zero ads)
        onProgress(0L, 0L)
        onStatus("Trying temp.sh…")
        val tempShRes = runCatching {
            uploadToTempSh(
                context = context,
                sourceFile = sourceFile,
                sourceUri = sourceUri,
                fileName = safeName,
                totalBytes = exactBytes,
                onProgress = onProgress,
                onStatus = onStatus
            )
        }
        tempShRes.getOrNull()?.takeIf { it.startsWith("https://") }?.let { url ->
            return@withContext Result.success(
                InternetRelaySession(
                    phase = RelayUploadPhase.READY,
                    downloadUrl = url.trim(),
                    fileName = safeName,
                    totalBytes = exactBytes,
                    uploadedBytes = exactBytes,
                    expiry = expiry,
                    expiresAtMs = System.currentTimeMillis() + 3L * 86_400_000L,
                    isCustomBrandedPage = false,
                    providerName = "temp.sh (Direct • No Ads)",
                    isBatchZip = isBatchZip
                )
            )
        }
        tempShRes.exceptionOrNull()?.let { err ->
            if (err is CancellationException) throw err
            errors += "temp.sh: ${err.message ?: "unavailable"}"
        }

        coroutineContext.ensureActive()

        // 4. Litterbox (up to 1 GB, selectable 1h/12h/24h expiry, direct link, zero ads)
        onProgress(0L, 0L)
        onStatus("Trying Litterbox…")
        val litterboxRes = runCatching {
            uploadToLitterbox(
                context = context,
                sourceFile = sourceFile,
                sourceUri = sourceUri,
                fileName = safeName,
                totalBytes = exactBytes,
                expiry = expiry,
                onProgress = onProgress,
                onStatus = onStatus
            )
        }
        litterboxRes.getOrNull()?.takeIf { it.startsWith("https://") }?.let { url ->
            return@withContext Result.success(
                InternetRelaySession(
                    phase = RelayUploadPhase.READY,
                    downloadUrl = url.trim(),
                    fileName = safeName,
                    totalBytes = exactBytes,
                    uploadedBytes = exactBytes,
                    expiry = expiry,
                    expiresAtMs = System.currentTimeMillis() + expiry.seconds * 1000L,
                    isCustomBrandedPage = false,
                    providerName = "Litterbox (Direct • No Ads)",
                    isBatchZip = isBatchZip
                )
            )
        }
        litterboxRes.exceptionOrNull()?.let { err ->
            if (err is CancellationException) throw err
            errors += "Litterbox: ${err.message ?: "unavailable"}"
        }

        coroutineContext.ensureActive()

        // 5. 0x0.st (minimalist direct download link over HTTP/1.1, zero ads)
        onProgress(0L, 0L)
        onStatus("Trying 0x0.st…")
        val oxoRes = runCatching {
            uploadTo0x0(
                context = context,
                sourceFile = sourceFile,
                sourceUri = sourceUri,
                fileName = safeName,
                totalBytes = exactBytes,
                onProgress = onProgress,
                onStatus = onStatus
            )
        }
        oxoRes.getOrNull()?.takeIf { it.startsWith("https://") }?.let { url ->
            return@withContext Result.success(
                InternetRelaySession(
                    phase = RelayUploadPhase.READY,
                    downloadUrl = url.trim(),
                    fileName = safeName,
                    totalBytes = exactBytes,
                    uploadedBytes = exactBytes,
                    expiry = expiry,
                    expiresAtMs = System.currentTimeMillis() + expiry.seconds * 1000L,
                    isCustomBrandedPage = false,
                    providerName = "0x0.st (Direct • No Ads)",
                    isBatchZip = isBatchZip
                )
            )
        }
        oxoRes.exceptionOrNull()?.let { err ->
            if (err is CancellationException) throw err
            errors += "0x0.st: ${err.message ?: "unavailable"}"
        }

        coroutineContext.ensureActive()

        // 6. Uguu.se (temporary direct download link over HTTP/1.1, zero ads)
        onProgress(0L, 0L)
        onStatus("Trying Uguu.se…")
        val uguuRes = runCatching {
            uploadToUguu(
                context = context,
                sourceFile = sourceFile,
                sourceUri = sourceUri,
                fileName = safeName,
                totalBytes = exactBytes,
                onProgress = onProgress,
                onStatus = onStatus
            )
        }
        uguuRes.getOrNull()?.takeIf { it.startsWith("https://") }?.let { url ->
            return@withContext Result.success(
                InternetRelaySession(
                    phase = RelayUploadPhase.READY,
                    downloadUrl = url.trim(),
                    fileName = safeName,
                    totalBytes = exactBytes,
                    uploadedBytes = exactBytes,
                    expiry = expiry,
                    expiresAtMs = System.currentTimeMillis() + 3 * 3600_000L,
                    isCustomBrandedPage = false,
                    providerName = "Uguu.se (Direct • No Ads)",
                    isBatchZip = isBatchZip
                )
            )
        }
        uguuRes.exceptionOrNull()?.let { err ->
            if (err is CancellationException) throw err
            errors += "Uguu: ${err.message ?: "unavailable"}"
        }

        val summary = if (errors.isEmpty()) {
            "Could not reach any upload relay. Check your internet connection or use Offline Hotspot QR."
        } else {
            "Relays unreachable (${errors.joinToString(" • ")}). Check connection or use Offline Hotspot QR."
        }
        Result.failure(IllegalStateException(summary))
    }

    suspend fun downloadFromUrl(
        url: String,
        transferEngine: ResumableTransferEngine
    ): Result<com.example.data.db.TransferEntity> = withContext(Dispatchers.IO) {
        val rawUrl = url.trim()
        val cleanUrl = if (rawUrl.contains("://tmpfiles.org/", ignoreCase = true) &&
            !rawUrl.contains("://tmpfiles.org/dl/", ignoreCase = true)
        ) {
            rawUrl.replaceFirst(Regex("https?://tmpfiles\\.org/", RegexOption.IGNORE_CASE), "https://tmpfiles.org/dl/")
        } else {
            rawUrl
        }
        val req = Request.Builder()
            .url(cleanUrl)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "*/*")
            .get()
            .build()

        try {
            http1Client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Download link expired or unavailable (HTTP ${resp.code})")
                    )
                }
                val body = resp.body ?: return@withContext Result.failure(IllegalStateException("Empty download response"))
                val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()
                    ?.takeIf { it.isNotBlank() && !it.startsWith("text/html") }
                    ?: "application/octet-stream"
                val contentDisposition = resp.header("Content-Disposition").orEmpty()
                val headerFileName = Regex("filename\\*?=(?:UTF-8''|\"?)([^\";]+)\"?", RegexOption.IGNORE_CASE)
                    .find(contentDisposition)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                val urlTailName = runCatching {
                    Uri.parse(cleanUrl).lastPathSegment?.takeIf { it.isNotBlank() && it.contains('.') }
                }.getOrNull()
                val fileName = (headerFileName ?: urlTailName ?: "zapfox_download_${System.currentTimeMillis() % 10000}.bin")
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                val expectedBytes = body.contentLength().coerceAtLeast(0L)

                transferEngine.saveDirectIncomingStream(
                    fileName = fileName,
                    mimeType = mime,
                    expectedBytes = expectedBytes,
                    peerName = "4G/5G Ad-Free Relay",
                    peerAddress = cleanUrl,
                    input = body.byteStream()
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkLinkStatus(url: String): LinkHealthStatus = withContext(Dispatchers.IO) {
        val clean = url.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return@withContext LinkHealthStatus.UNREACHABLE
        }
        val probeClient = healthClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
        return@withContext try {
            val headReq = Request.Builder()
                .url(clean)
                .header("User-Agent", BROWSER_UA)
                .head()
                .build()
            val headCode = probeClient.newCall(headReq).execute().use { it.code }
            when (headCode) {
                in 200..299 -> LinkHealthStatus.LIVE
                404, 410 -> LinkHealthStatus.EXPIRED
                403, 405, 501 -> {
                    val rangeReq = Request.Builder()
                        .url(clean)
                        .header("User-Agent", BROWSER_UA)
                        .header("Range", "bytes=0-0")
                        .get()
                        .build()
                    val getCode = probeClient.newCall(rangeReq).execute().use { it.code }
                    when (getCode) {
                        in 200..299 -> LinkHealthStatus.LIVE
                        404, 410 -> LinkHealthStatus.EXPIRED
                        else -> LinkHealthStatus.UNREACHABLE
                    }
                }
                else -> LinkHealthStatus.UNREACHABLE
            }
        } catch (_: Exception) {
            LinkHealthStatus.UNREACHABLE
        }
    }

    suspend fun deleteRemoteRelayLink(
        relayBaseUrl: String,
        remoteId: String,
        deleteToken: String,
        uploadToken: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val base = normalizeRelayBaseUrl(relayBaseUrl)
        if (base.isBlank() || remoteId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing relay endpoint or link ID"))
        }
        val token = deleteToken.ifBlank { uploadToken }.trim()
        if (token.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("No delete or upload token available"))
        }
        runCatching {
            val req = Request.Builder()
                .url("$base/api/delete/$remoteId")
                .header("User-Agent", "ZapFox-Android/2.0")
                .header("Authorization", "Bearer $token")
                .delete()
                .build()
            healthClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 404 && resp.code != 410) {
                    throw IllegalStateException("Remote delete failed (HTTP ${resp.code})")
                }
            }
        }
    }

    private fun uploadToCustomRelay(
        context: Context,
        baseUrl: String,
        bearerToken: String,
        sourceFile: File?,
        sourceUri: Uri?,
        fileName: String,
        totalBytes: Long,
        expiry: RelayExpiry,
        senderName: String,
        pinCode: String,
        burnAfterRead: Boolean,
        maxDownloads: Int,
        senderNote: String,
        onProgress: (Long, Long) -> Unit,
        onStatus: (String) -> Unit
    ): InternetRelaySession {
        val filePartBody = buildStreamingBody(context, sourceFile, sourceUri, totalBytes, "ZapFox Relay", onProgress, onStatus)
        val multipartBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, filePartBody)
            .addFormDataPart("fileName", fileName)
            .addFormDataPart("senderName", senderName)
            .addFormDataPart("expireSeconds", expiry.seconds.toString())
        if (pinCode.length == 4) {
            multipartBuilder.addFormDataPart("pin", pinCode)
        }
        if (burnAfterRead || maxDownloads == 1) {
            multipartBuilder.addFormDataPart("burnAfterRead", "1")
        }
        if (maxDownloads > 0) {
            multipartBuilder.addFormDataPart("maxDownloads", maxDownloads.toString())
        }
        if (senderNote.isNotBlank()) {
            multipartBuilder.addFormDataPart("senderNote", senderNote)
        }

        val reqBuilder = Request.Builder()
            .url("$baseUrl/api/upload")
            .header("User-Agent", "ZapFox-Android/3.0")
            .post(multipartBuilder.build())
        if (bearerToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $bearerToken")
        }

        val request = reqBuilder.build()
        val response = try {
            client.newCall(request).execute()
        } catch (io: IOException) {
            if (io.message?.contains("stream was reset", ignoreCase = true) == true) {
                http1Client.newCall(request).execute()
            } else {
                throw io
            }
        }
        response.use { resp ->
            val body = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(body).optString("error") }.getOrNull()
                throw IllegalStateException(msg?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}")
            }
            val json = JSONObject(body)
            val shareUrl = json.optString("url").trim()
            if (shareUrl.isBlank() || !shareUrl.startsWith("http", ignoreCase = true)) {
                throw IllegalStateException("Relay returned empty URL")
            }
            val host = runCatching { Uri.parse(baseUrl).host }.getOrNull().orEmpty().ifBlank { "ZapFox Relay" }
            val expiresAt = json.optLong("expiresAtMs", System.currentTimeMillis() + expiry.seconds * 1000L)
            val pinProtected = json.optBoolean("pinProtected", pinCode.length == 4)
            val returnedMax = json.optInt("maxDownloads", maxDownloads)
            val burnedFlag = json.optBoolean("burnAfterRead", burnAfterRead || returnedMax == 1)
            val returnedNote = json.optString("senderNote", senderNote).trim()
            return InternetRelaySession(
                phase = RelayUploadPhase.READY,
                downloadUrl = shareUrl,
                fileName = json.optString("fileName").ifBlank { fileName },
                totalBytes = totalBytes,
                uploadedBytes = totalBytes,
                expiry = expiry,
                expiresAtMs = expiresAt,
                pinEnabled = pinProtected,
                pinCode = if (pinProtected) pinCode else "",
                burnAfterRead = burnedFlag,
                maxDownloads = returnedMax,
                senderNote = returnedNote,
                remoteId = json.optString("id").trim(),
                deleteToken = json.optString("deleteToken").trim(),
                relayBaseUrl = baseUrl,
                isCustomBrandedPage = true,
                providerName = host
            )
        }
    }

    private fun uploadToTmpfiles(
        context: Context,
        sourceFile: File?,
        sourceUri: Uri?,
        fileName: String,
        totalBytes: Long,
        expiry: RelayExpiry,
        onProgress: (Long, Long) -> Unit,
        onStatus: (String) -> Unit
    ): String {
        val filePartBody = buildStreamingBody(context, sourceFile, sourceUri, totalBytes, "tmpfiles.org", onProgress, onStatus)
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, filePartBody)
            .addFormDataPart("expire", expiry.seconds.coerceIn(60, 172_800).toString())
            .build()

        val req = Request.Builder()
            .url(TMPFILES_API)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "application/json, */*")
            .post(multipart)
            .build()

        relayCallClientFor(totalBytes).newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val json = JSONObject(body)
            val rawUrl = json.optJSONObject("data")?.optString("url").orEmpty().trim()
            if (rawUrl.isBlank()) {
                throw IllegalStateException("Invalid response")
            }
            val httpsUrl = if (rawUrl.startsWith("http://", ignoreCase = true)) {
                "https://" + rawUrl.removePrefix("http://")
            } else {
                rawUrl
            }
            if (!httpsUrl.startsWith("https://")) {
                throw IllegalStateException("Invalid link URL")
            }
            return httpsUrl
        }
    }

    private fun uploadToTempSh(
        context: Context,
        sourceFile: File?,
        sourceUri: Uri?,
        fileName: String,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
        onStatus: (String) -> Unit
    ): String {
        val filePartBody = buildStreamingBody(context, sourceFile, sourceUri, totalBytes, "temp.sh", onProgress, onStatus)
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, filePartBody)
            .build()

        val req = Request.Builder()
            .url(TEMPSH_API)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "text/plain, */*")
            .post(multipart)
            .build()

        relayCallClientFor(totalBytes).newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty().trim()
            val url = body.lineSequence().firstOrNull()?.trim().orEmpty()
            if (!resp.isSuccessful || !url.startsWith("https://")) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            return url
        }
    }

    private fun uploadToLitterbox(
        context: Context,
        sourceFile: File?,
        sourceUri: Uri?,
        fileName: String,
        totalBytes: Long,
        expiry: RelayExpiry,
        onProgress: (Long, Long) -> Unit,
        onStatus: (String) -> Unit
    ): String {
        val filePartBody = buildStreamingBody(context, sourceFile, sourceUri, totalBytes, "Litterbox", onProgress, onStatus)
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("reqtype", "fileupload")
            .addFormDataPart("time", expiry.code)
            .addFormDataPart("fileToUpload", fileName, filePartBody)
            .build()

        val req = Request.Builder()
            .url(LITTERBOX_API)
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://litterbox.catbox.moe/")
            .header("Origin", "https://litterbox.catbox.moe")
            .header("Accept", "*/*")
            .post(multipart)
            .build()

        relayCallClientFor(totalBytes).newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful || !body.startsWith("https://")) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            return body
        }
    }

    private fun uploadToFilebin(
        context: Context,
        sourceFile: File?,
        sourceUri: Uri?,
        fileName: String,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
        onStatus: (String) -> Unit
    ): String {
        val binId = "zapfox-${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val safePart = fileName.replace(Regex("[^A-Za-z0-9._\\- ]"), "_").trim().ifBlank { "zapfox_share.bin" }
        val encodedName = URLEncoder.encode(safePart, "UTF-8").replace("+", "%20")
        val targetUrl = "$FILEBIN_BASE/$binId/$encodedName"
        val body = buildStreamingBody(context, sourceFile, sourceUri, totalBytes, "Filebin.net", onProgress, onStatus)

        val req = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "application/json")
            .post(body)
            .build()

        relayCallClientFor(totalBytes).newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val parsedUrl = runCatching {
                val json = JSONObject(respBody)
                val direct = json.optString("url").trim()
                if (direct.startsWith("https://")) {
                    direct
                } else {
                    val returnedBin = json.optJSONObject("bin")?.optString("id")?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?: binId
                    val returnedFile = json.optJSONObject("file")?.optString("filename")?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?: safePart
                    "$FILEBIN_BASE/$returnedBin/${URLEncoder.encode(returnedFile, "UTF-8").replace("+", "%20")}"
                }
            }.getOrDefault(targetUrl)
            return parsedUrl
        }
    }

    private fun uploadToUguu(
        context: Context,
        sourceFile: File?,
        sourceUri: Uri?,
        fileName: String,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
        onStatus: (String) -> Unit
    ): String {
        val filePartBody = buildStreamingBody(context, sourceFile, sourceUri, totalBytes, "Uguu.se", onProgress, onStatus)
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("files[]", fileName, filePartBody)
            .build()

        val req = Request.Builder()
            .url(UGUU_API)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "application/json")
            .post(multipart)
            .build()

        relayCallClientFor(totalBytes).newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val json = JSONObject(body)
            val files = json.optJSONArray("files")
            val directUrl = files?.optJSONObject(0)?.optString("url").orEmpty().trim()
            if (!directUrl.startsWith("https://")) {
                throw IllegalStateException("Empty URL from Uguu")
            }
            return directUrl
        }
    }

    private fun uploadTo0x0(
        context: Context,
        sourceFile: File?,
        sourceUri: Uri?,
        fileName: String,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
        onStatus: (String) -> Unit
    ): String {
        val filePartBody = buildStreamingBody(context, sourceFile, sourceUri, totalBytes, "0x0.st", onProgress, onStatus)
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, filePartBody)
            .build()

        val req = Request.Builder()
            .url(OXO_API)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "text/plain, */*")
            .post(multipart)
            .build()

        relayCallClientFor(totalBytes).newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful || !body.startsWith("https://")) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            return body
        }
    }

    private fun buildStreamingBody(
        context: Context,
        sourceFile: File?,
        sourceUri: Uri?,
        totalBytes: Long,
        hostLabel: String,
        onProgress: (uploadedBytes: Long, speedBps: Long) -> Unit,
        onStatus: (String) -> Unit
    ): RequestBody {
        return object : RequestBody() {
            override fun contentType(): MediaType = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = if (totalBytes > 0L) totalBytes else -1L

            override fun writeTo(sink: BufferedSink) {
                val inputStream = when {
                    sourceFile != null && sourceFile.exists() -> FileInputStream(sourceFile)
                    sourceUri != null -> context.contentResolver.openInputStream(sourceUri)
                    else -> null
                } ?: throw IllegalStateException("Unable to open file stream for upload")

                BufferedInputStream(inputStream, IO_BUFFER_BYTES).use { input ->
                    val buffer = ByteArray(IO_BUFFER_BYTES)
                    var uploaded = 0L
                    var winBytes = 0L
                    var lastTickNs = System.nanoTime()
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer, 0, read)
                        uploaded += read
                        winBytes += read
                        val nowNs = System.nanoTime()
                        val elapsedMs = (nowNs - lastTickNs) / 1_000_000L
                        if (elapsedMs >= 250L) {
                            val speed = (winBytes * 1000L) / elapsedMs.coerceAtLeast(1L)
                            winBytes = 0L
                            lastTickNs = nowNs
                            onProgress(uploaded, speed)
                        }
                    }
                    onProgress(uploaded, 0L)
                    onStatus("Finalizing link on $hostLabel…")
                }
            }
        }
    }
}
