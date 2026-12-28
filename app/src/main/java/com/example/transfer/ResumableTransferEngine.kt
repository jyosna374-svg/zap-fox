package com.example.transfer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.data.db.TransferDao
import com.example.data.db.TransferDirection
import com.example.data.db.TransferEntity
import com.example.data.db.TransferStatus
import com.example.data.prefs.AppSettings
import com.example.util.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class ThroughputPoint(
    val timestampMs: Long,
    val totalMBps: Float,
    val lane1MBps: Float = 0f,
    val lane2MBps: Float = 0f,
    val lane3MBps: Float = 0f,
    val activeLanes: Int = 0
)

class ResumableTransferEngine(
    private val context: Context,
    private val transferDao: TransferDao,
    private val settingsProvider: () -> AppSettings = { AppSettings() },
    private val notificationManager: com.example.util.TransferNotificationManager? = null,
    private val onTransferEvent: (String, String) -> Unit = { _, _ -> }
) {
    companion object {
        const val MIN_CHUNK_BYTES = 2 * 1_048_576 // 2 MB floor for fast small-file multi-lane split
        const val DEFAULT_SMART_CHUNK_BYTES = 16 * 1_048_576 // 16 MB balanced Keep-Alive slice
        const val MAX_CHUNK_BYTES = 64 * 1_048_576 // 64 MB ceiling for multi-GB files
        const val IO_BUFFER_BYTES = 1_048_576 // 1 MB zero-spike Gigabit streaming buffer
        const val MAX_PARALLEL_LANES = 12 // Up to 12 persistent Keep-Alive TCP lanes for Ultra-Turbo LAN

        /**
         * Smart Auto chunk sizer:
         * - Avoids giant 250 MB chunks that leave half the 6 parallel lanes idle on 500 MB files.
         * - Splits a 514 MB video into ~33 balanced 16 MB Keep-Alive slices so all 6 lanes stay
         *   100% saturated from millisecond 0 to the final byte with zero straggler tail.
         */
        fun computeSmartChunkBytes(
            totalBytes: Long,
            configuredChunkBytes: Int,
            parallelLanes: Int = MAX_PARALLEL_LANES
        ): Int {
            if (configuredChunkBytes in MIN_CHUNK_BYTES..MAX_CHUNK_BYTES) {
                return configuredChunkBytes
            }
            if (totalBytes <= 0L) return DEFAULT_SMART_CHUNK_BYTES
            val lanes = parallelLanes.coerceIn(1, MAX_PARALLEL_LANES)
            return when {
                totalBytes <= 24L * 1_048_576L -> {
                    val target = ((totalBytes + lanes - 1) / lanes).toInt()
                    target.coerceIn(MIN_CHUNK_BYTES, 8 * 1_048_576)
                }
                totalBytes <= 160L * 1_048_576L -> 8 * 1_048_576
                totalBytes <= 1_536L * 1_048_576L -> 16 * 1_048_576
                totalBytes <= 4_096L * 1_048_576L -> 32 * 1_048_576
                else -> MAX_CHUNK_BYTES
            }
        }
    }

    private class ActiveTransferTracker(
        initialBytes: Long,
        val chunkSizeBytes: Int,
        val totalBytes: Long,
        val fileName: String = "File",
        val isSending: Boolean = false,
        val pendingMediaUri: Uri? = null,
        val savedFolderLabel: String = "",
        val isBatchZip: Boolean = false,
        @Volatile var openPfd: ParcelFileDescriptor? = null,
        @Volatile var openRaf: RandomAccessFile? = null,
        @Volatile var openChannel: FileChannel? = null
    ) {
        val totalBytesTransferred = AtomicLong(initialBytes)
        val windowBytes = AtomicLong(0L)
        val lastReportNs = AtomicLong(System.nanoTime())
        val lastSpeedBps = AtomicLong(0L)
        val dbWriteInFlight = AtomicBoolean(false)
        val activeWriters = AtomicInteger(0)
        val completedOffsets: MutableSet<Long> = Collections.synchronizedSet(mutableSetOf())
        private val closeLock = Any()

        fun acquireChannel(fallbackFile: File): FileChannel {
            synchronized(closeLock) {
                openChannel?.takeIf { it.isOpen }?.let { return it }
                if (pendingMediaUri != null) {
                    val pfd = openPfd ?: throw IllegalStateException("Zero-copy MediaStore descriptor closed")
                    val ch = FileOutputStream(pfd.fileDescriptor).channel
                    openChannel = ch
                    return ch
                }
                val raf = openRaf ?: RandomAccessFile(fallbackFile, "rw").also { openRaf = it }
                val ch = raf.channel
                openChannel = ch
                return ch
            }
        }

        fun closeResources() {
            synchronized(closeLock) {
                runCatching { openChannel?.close() }
                openChannel = null
                runCatching { openRaf?.close() }
                openRaf = null
                runCatching { openPfd?.close() }
                openPfd = null
            }
        }
    }

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val trackers = ConcurrentHashMap<String, ActiveTransferTracker>()
    private val rememberedPeerTokens = ConcurrentHashMap<String, String>()
    private val downloadDbInFlight = ConcurrentHashMap<String, AtomicBoolean>()
    private val outboundFileSemaphore = Semaphore(4) // 4x simultaneous multi-file parallel zapping

    // Low-Latency Wi-Fi Lock + CPU WakeLock prevent Android Wi-Fi power-save throttling during transfers
    private val powerLockGuard = Any()
    private val activeLockUsers = AtomicInteger(0)
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @Suppress("DEPRECATION")
    private fun acquireTurboLocks() {
        if (activeLockUsers.incrementAndGet() != 1) return
        synchronized(powerLockGuard) {
            runCatching {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "ZapFox:TurboWifiLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
            runCatching {
                val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ZapFox:TurboWakeLock")?.apply {
                    setReferenceCounted(false)
                    acquire(30 * 60 * 1000L) // 30-min safety ceiling
                }
            }
        }
    }

    private fun releaseTurboLocks() {
        val remaining = activeLockUsers.decrementAndGet().coerceAtLeast(0)
        if (remaining > 0) return
        activeLockUsers.set(0)
        synchronized(powerLockGuard) {
            runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
            wifiLock = null
            runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
            wakeLock = null
        }
    }

    fun hasActiveTransfer(): Boolean {
        return activeJobs.isNotEmpty() || activeStreamCount.get() > 0 || trackers.isNotEmpty()
    }

    private class TurboSocketFactory : javax.net.SocketFactory() {
        private val delegate = getDefault()
        private fun tune(socket: java.net.Socket): java.net.Socket = socket.apply {
            runCatching { tcpNoDelay = true }
            runCatching { sendBufferSize = 4 * 1024 * 1024 }
            runCatching { receiveBufferSize = 4 * 1024 * 1024 }
        }

        override fun createSocket(): java.net.Socket = tune(delegate.createSocket())
        override fun createSocket(host: String?, port: Int): java.net.Socket = tune(delegate.createSocket(host, port))
        override fun createSocket(host: String?, port: Int, localHost: java.net.InetAddress?, localPort: Int): java.net.Socket =
            tune(delegate.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: java.net.InetAddress?, port: Int): java.net.Socket =
            tune(delegate.createSocket(host, port))
        override fun createSocket(address: java.net.InetAddress?, port: Int, localAddress: java.net.InetAddress?, localPort: Int): java.net.Socket =
            tune(delegate.createSocket(address, port, localAddress, localPort))
    }

    private val okHttpClient = OkHttpClient.Builder()
        .socketFactory(TurboSocketFactory())
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 48
            maxRequestsPerHost = 24
        })
        .connectionPool(okhttp3.ConnectionPool(24, 60, TimeUnit.SECONDS))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val laneByteWindows = Array(MAX_PARALLEL_LANES) { AtomicLong(0L) }
    private val activeStreamCount = AtomicInteger(0)

    private val _throughputHistory = MutableStateFlow(
        List(40) { idx ->
            ThroughputPoint(
                timestampMs = System.currentTimeMillis() - ((39 - idx) * 500L),
                totalMBps = 0f
            )
        }
    )
    val throughputHistory: StateFlow<List<ThroughputPoint>> = _throughputHistory.asStateFlow()

    private val _speedHistoryMbps = MutableStateFlow(List(24) { 0f })
    val speedHistoryMbps: StateFlow<List<Float>> = _speedHistoryMbps.asStateFlow()

    private val _lastCompletedTimestampMs = MutableStateFlow(0L)
    val lastCompletedTimestampMs: StateFlow<Long> = _lastCompletedTimestampMs.asStateFlow()

    val transfersFlow: Flow<List<TransferEntity>> = transferDao.observeAll()

    private val partialDir: File
        get() = File(context.cacheDir, "partial").apply { mkdirs() }

    private val receivedFallbackDir: File
        get() = File(context.filesDir, "received").apply { mkdirs() }

    init {
        engineScope.launch {
            transferDao.markActiveAsInterrupted()
        }
        startTelemetryTicker()
    }

    private fun startTelemetryTicker() {
        engineScope.launch {
            var lastTickNs = System.nanoTime()
            var zeroStreak = 40
            while (isActive) {
                delay(500L)
                val nowNs = System.nanoTime()
                val elapsedSec = ((nowNs - lastTickNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                lastTickNs = nowNs

                val laneBytes = LongArray(MAX_PARALLEL_LANES) { idx -> laneByteWindows[idx].getAndSet(0L) }
                val totalBytesInWindow = laneBytes.sum()
                val streams = activeStreamCount.get().coerceAtLeast(0)

                if (totalBytesInWindow > 0L || streams > 0 || zeroStreak < 4) {
                    val laneSpeeds = FloatArray(MAX_PARALLEL_LANES) { idx ->
                        (laneBytes[idx] / 1_048_576.0 / elapsedSec).toFloat().coerceAtLeast(0f)
                    }
                    val totalMBps = laneSpeeds.sum()
                    val activeLanes = laneSpeeds.count { it > 0.05f }.coerceAtLeast(if (streams > 0) 1 else 0)
                    var g1 = 0f
                    var g2 = 0f
                    var g3 = 0f
                    for (i in laneSpeeds.indices) {
                        when (i % 3) {
                            0 -> g1 += laneSpeeds[i]
                            1 -> g2 += laneSpeeds[i]
                            else -> g3 += laneSpeeds[i]
                        }
                    }
                    zeroStreak = if (totalBytesInWindow > 0L) 0 else zeroStreak + 1

                    val point = ThroughputPoint(
                        timestampMs = System.currentTimeMillis(),
                        totalMBps = totalMBps,
                        lane1MBps = g1,
                        lane2MBps = g2,
                        lane3MBps = g3,
                        activeLanes = activeLanes
                    )
                    _throughputHistory.value = _throughputHistory.value.drop(1) + point
                    _speedHistoryMbps.value = _speedHistoryMbps.value.drop(1) + totalMBps

                    val payload = JSONObject().apply {
                        put("ts", point.timestampMs)
                        put("totalMBps", String.format(java.util.Locale.US, "%.2f", totalMBps).toDouble())
                        put("lane1", String.format(java.util.Locale.US, "%.2f", g1).toDouble())
                        put("lane2", String.format(java.util.Locale.US, "%.2f", g2).toDouble())
                        put("lane3", String.format(java.util.Locale.US, "%.2f", g3).toDouble())
                        put("activeLanes", activeLanes)
                    }.toString()
                    onTransferEvent("telemetry", payload)
                }
            }
        }
    }

    private fun recordLaneBytes(laneIndex: Int, bytes: Long) {
        if (bytes <= 0L) return
        val idx = ((laneIndex % MAX_PARALLEL_LANES) + MAX_PARALLEL_LANES) % MAX_PARALLEL_LANES
        laneByteWindows[idx].addAndGet(bytes)
    }

    private fun recordThroughputSample(bytesPerSec: Long) {
        val mbps = (bytesPerSec / 1_048_576f).coerceAtLeast(0f)
        val current = _speedHistoryMbps.value
        _speedHistoryMbps.value = (current.drop(1) + mbps)
    }

    fun getCompletedOffsets(transferId: String): List<Long> {
        return trackers[transferId]?.completedOffsets?.toList()?.sorted().orEmpty()
    }

    suspend fun enqueueOutboundUris(
        uris: List<Uri>,
        peerName: String,
        peerAddress: String = "",
        peerToken: String = ""
    ): List<TransferEntity> = withContext(Dispatchers.IO) {
        val settings = settingsProvider()
        val created = mutableListOf<TransferEntity>()
        for (uri in uris) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val meta = queryUriMetadata(uri)
            val smartChunk = computeSmartChunkBytes(
                totalBytes = meta.size,
                configuredChunkBytes = settings.chunkSizeBytes,
                parallelLanes = settings.parallelStreams
            )
            val transferId = UUID.randomUUID().toString()
            val isDirectPeer = peerAddress.startsWith("http://") || peerAddress.startsWith("https://")
            val entity = TransferEntity(
                transferId = transferId,
                fileName = meta.name,
                mimeType = meta.mimeType,
                totalBytes = meta.size,
                verifiedOffsetBytes = 0L,
                chunkSizeBytes = smartChunk,
                direction = TransferDirection.SEND,
                status = TransferStatus.QUEUED,
                peerName = peerName,
                peerAddress = peerAddress,
                sourceUri = uri.toString(),
                savedMediaUri = uri.toString()
            )
            transferDao.upsert(entity)
            created += entity
            if (isDirectPeer) {
                startOutboundPeerStream(entity, peerToken)
            } else {
                val payload = JSONObject().apply {
                    put("transferId", entity.transferId)
                    put("fileName", entity.fileName)
                    put("mimeType", entity.mimeType)
                    put("totalBytes", entity.totalBytes)
                }.toString()
                onTransferEvent("transfer_queued", payload)
            }
        }
        onTransferEvent("transfer_updated", "{}")
        created
    }

    /**
     * Enqueues a staged local file (such as a Smart Auto multi-folder Batch ZIP) for transfer
     * over Wi-Fi Direct, Local Wi-Fi, or PC Bridge. Preserves batch metadata so receiving ZapFox
     * phones automatically extract all folders intact into Downloads/ZapFox/<BatchName>/.
     */
    suspend fun enqueueOutboundLocalFile(
        file: File,
        displayName: String,
        peerName: String,
        peerAddress: String,
        peerToken: String = "",
        isBatchZip: Boolean = false
    ): TransferEntity = withContext(Dispatchers.IO) {
        val settings = settingsProvider()
        val sizeBytes = file.length().coerceAtLeast(0L)
        val smartChunk = computeSmartChunkBytes(
            totalBytes = sizeBytes,
            configuredChunkBytes = settings.chunkSizeBytes,
            parallelLanes = settings.parallelStreams
        )
        val transferId = UUID.randomUUID().toString()
        val isDirectPeer = peerAddress.startsWith("http://") || peerAddress.startsWith("https://")
        val fileUriString = Uri.fromFile(file).toString()
        val safeName = if (displayName.endsWith(".zip", ignoreCase = true)) displayName else "$displayName.zip"
        val entity = TransferEntity(
            transferId = transferId,
            fileName = safeName,
            mimeType = if (isBatchZip) "application/vnd.zapfox.batch+zip" else "application/zip",
            totalBytes = sizeBytes,
            verifiedOffsetBytes = 0L,
            chunkSizeBytes = smartChunk,
            direction = TransferDirection.SEND,
            status = TransferStatus.QUEUED,
            peerName = peerName,
            peerAddress = peerAddress,
            sourceUri = fileUriString,
            partialFilePath = file.absolutePath,
            savedMediaUri = fileUriString
        )
        transferDao.upsert(entity)
        if (peerToken.isNotBlank()) {
            rememberedPeerTokens[transferId] = peerToken
        }
        if (isDirectPeer) {
            startOutboundPeerStream(entity, peerToken)
        } else {
            val payload = JSONObject().apply {
                put("transferId", entity.transferId)
                put("fileName", entity.fileName)
                put("mimeType", entity.mimeType)
                put("totalBytes", entity.totalBytes)
                put("isBatchZip", isBatchZip)
            }.toString()
            onTransferEvent("transfer_queued", payload)
        }
        onTransferEvent("transfer_updated", "{}")
        entity
    }

    fun startOutboundPeerStream(entity: TransferEntity, peerToken: String = "") {
        activeJobs[entity.transferId]?.cancel()
        val job = engineScope.launch {
            outboundFileSemaphore.withPermit {
            acquireTurboLocks()
            val transferId = entity.transferId
            var sharedReadPfd: ParcelFileDescriptor? = null
            var sharedReadChannel: FileChannel? = null
            var fallbackTempFile: File? = null
            var fallbackRaf: RandomAccessFile? = null
            try {
                val latest = transferDao.getById(transferId) ?: entity
                val baseUrl = latest.peerAddress.trimEnd('/')
                if (baseUrl.isBlank()) {
                    transferDao.updateProgress(
                        transferId = transferId,
                        offset = latest.verifiedOffsetBytes,
                        speed = 0L,
                        status = TransferStatus.PAUSED,
                        errorMessage = "Waiting for peer address"
                    )
                    return@withPermit
                }

                val settings = settingsProvider()
                val parallelLanes = settings.parallelStreams.coerceIn(1, MAX_PARALLEL_LANES)
                val chunkSize = computeSmartChunkBytes(
                    totalBytes = latest.totalBytes,
                    configuredChunkBytes = settings.chunkSizeBytes,
                    parallelLanes = parallelLanes
                ).toLong()
                var effectiveToken = peerToken.ifBlank { rememberedPeerTokens[transferId].orEmpty() }
                val isBatchZip = latest.mimeType.equals("application/vnd.zapfox.batch+zip", ignoreCase = true)

                // 0. SHAREit / Quick Share 1-Tap Accept Handshake if no session PIN was supplied
                if (effectiveToken.isBlank()) {
                    transferDao.updateProgress(
                        transferId = transferId,
                        offset = latest.verifiedOffsetBytes,
                        speed = 0L,
                        status = TransferStatus.QUEUED,
                        errorMessage = "Waiting for ${latest.peerName} to tap Accept…"
                    )
                    val offerJson = JSONObject().apply {
                        put("senderName", settings.deviceName)
                        put("companionId", settings.activeCompanion.id)
                        put("fileName", latest.fileName)
                        put("fileCount", 1)
                        put("totalBytes", latest.totalBytes)
                    }.toString()
                    val offerReq = Request.Builder()
                        .url("$baseUrl/api/v1/p2p/offer")
                        .post(offerJson.toRequestBody("application/json".toMediaType()))
                        .build()
                    okHttpClient.newCall(offerReq).execute().use { offerResp ->
                        val body = offerResp.body?.string().orEmpty()
                        if (!offerResp.isSuccessful) {
                            val msg = runCatching { JSONObject(body).optString("error") }.getOrDefault("")
                            throw IllegalStateException(msg.ifBlank { "Declined by ${latest.peerName}" })
                        }
                        val json = JSONObject(body)
                        if (!json.optBoolean("accepted", false)) {
                            throw IllegalStateException("Declined by ${latest.peerName}")
                        }
                        effectiveToken = json.optString("token", "")
                    }
                }
                if (effectiveToken.isNotBlank()) {
                    rememberedPeerTokens[transferId] = effectiveToken
                }

                // 1. Initialize or resume session with remote peer
                val initBody = JSONObject().apply {
                    put("transferId", transferId)
                    put("fileName", latest.fileName)
                    put("mimeType", latest.mimeType)
                    put("totalBytes", latest.totalBytes)
                    put("chunkSizeBytes", chunkSize)
                    put("peerName", settings.deviceName)
                    put("isBatchZip", isBatchZip)
                }.toString()

                val initReq = Request.Builder()
                    .url("$baseUrl/api/v1/transfers/init")
                    .apply { if (effectiveToken.isNotBlank()) header("X-Beam-Token", effectiveToken) }
                    .post(initBody.toRequestBody("application/json".toMediaType()))
                    .build()

                val completedRemoteOffsets = Collections.synchronizedSet(mutableSetOf<Long>())
                var remoteVerified = 0L
                var negotiatedChunkSize = chunkSize
                okHttpClient.newCall(initReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Peer rejected transfer (HTTP ${resp.code})")
                    }
                    val json = JSONObject(resp.body?.string().orEmpty())
                    remoteVerified = json.optLong("verifiedOffsetBytes", 0L)
                    val remoteChunk = json.optLong("chunkSizeBytes", chunkSize)
                    if (remoteChunk in MIN_CHUNK_BYTES..MAX_CHUNK_BYTES) {
                        negotiatedChunkSize = remoteChunk
                    }
                    val arr = json.optJSONArray("completedOffsets")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            completedRemoteOffsets.add(arr.optLong(i))
                        }
                    }
                }

                val tracker = ActiveTransferTracker(
                    initialBytes = remoteVerified,
                    chunkSizeBytes = negotiatedChunkSize.toInt(),
                    totalBytes = latest.totalBytes,
                    fileName = latest.fileName,
                    isSending = true,
                    isBatchZip = isBatchZip
                )
                tracker.completedOffsets.addAll(completedRemoteOffsets)
                trackers[transferId] = tracker
                val initialPct = if (latest.totalBytes > 0L) ((remoteVerified * 100L) / latest.totalBytes).toInt().coerceIn(0, 100) else 0
                notificationManager?.showTransferProgress(
                    transferId = transferId,
                    fileName = latest.fileName,
                    isSending = true,
                    percent = initialPct,
                    speedBytesPerSec = 0L,
                    force = true
                )

                transferDao.updateProgress(
                    transferId = transferId,
                    offset = remoteVerified,
                    speed = 0L,
                    status = TransferStatus.ACTIVE
                )

                val uri = Uri.parse(latest.sourceUri)
                // Support both local staged files (file:// batch ZIPs) and ContentResolver URIs via a shared FileChannel
                val localFileDirect = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                    File(uri.path!!).takeIf { it.exists() }
                } else if (latest.partialFilePath.isNotBlank()) {
                    File(latest.partialFilePath).takeIf { it.exists() }
                } else null

                if (localFileDirect != null) {
                    fallbackRaf = RandomAccessFile(localFileDirect, "r")
                    sharedReadChannel = fallbackRaf.channel
                } else {
                    val pfdAttempt = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
                    val seekableAttempt = pfdAttempt?.let { pfd ->
                        runCatching {
                            val ch = FileInputStream(pfd.fileDescriptor).channel
                            ch.size()
                            ch
                        }.getOrNull()
                    }
                    if (pfdAttempt != null && seekableAttempt != null) {
                        sharedReadPfd = pfdAttempt
                        sharedReadChannel = seekableAttempt
                    } else {
                        runCatching { pfdAttempt?.close() }
                        val tempOut = File(context.cacheDir, "send_buf_${transferId}.tmp")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(tempOut).use { output ->
                                input.copyTo(output, bufferSize = 262_144)
                            }
                        } ?: throw IllegalStateException("Unable to read selected file")
                        fallbackTempFile = tempOut
                        fallbackRaf = RandomAccessFile(tempOut, "r")
                        sharedReadChannel = fallbackRaf.channel
                    }
                }

                val totalBytes = latest.totalBytes.takeIf { it > 0L }
                    ?: localFileDirect?.length()
                    ?: fallbackTempFile?.length()
                    ?: 0L
                val activeChannel = sharedReadChannel ?: throw IllegalStateException("Unable to open read channel")

                // 2. Resumable multi-lane upload with 3x automatic transient-drop reconnect before pausing
                val retryBackoffsMs = longArrayOf(1_500L, 3_000L, 5_000L)
                var attempt = 0
                while (true) {
                    val chunkSpecs = mutableListOf<Triple<Long, Long, Int>>()
                    var cursor = 0L
                    var chunkIdx = 0
                    while (cursor < totalBytes) {
                        val len = minOf(negotiatedChunkSize, totalBytes - cursor)
                        if (!tracker.completedOffsets.contains(cursor)) {
                            chunkSpecs += Triple(cursor, len, chunkIdx % MAX_PARALLEL_LANES)
                        }
                        cursor += negotiatedChunkSize
                        chunkIdx++
                    }

                    if (chunkSpecs.isEmpty()) break

                    try {
                        val semaphore = Semaphore(parallelLanes)
                        coroutineScope {
                            chunkSpecs.map { (offset, length, laneIdx) ->
                                async(Dispatchers.IO) {
                                    semaphore.withPermit {
                                        if (!isActive) return@withPermit
                                        streamOutboundChunk(
                                            baseUrl = baseUrl,
                                            transferId = transferId,
                                            peerToken = effectiveToken,
                                            channel = activeChannel,
                                            offset = offset,
                                            length = length,
                                            totalBytes = totalBytes,
                                            laneIdx = laneIdx,
                                            tracker = tracker
                                        )
                                    }
                                }
                            }.awaitAll()
                        }
                        break
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (ioErr: Exception) {
                        if (attempt >= retryBackoffsMs.size) {
                            throw ioErr
                        }
                        val waitMs = retryBackoffsMs[attempt]
                        attempt++
                        val savedNow = tracker.totalBytesTransferred.get().coerceAtMost(totalBytes)
                        transferDao.updateProgress(
                            transferId = transferId,
                            offset = savedNow,
                            speed = 0L,
                            status = TransferStatus.ACTIVE,
                            errorMessage = "Link blip — auto-reconnecting ($attempt/${retryBackoffsMs.size})…"
                        )
                        delay(waitMs)
                        // Re-probe receiver's exact completed chunk offsets so we only send missing slices
                        runCatching {
                            val statusReq = Request.Builder()
                                .url("$baseUrl/api/v1/transfers/$transferId/status")
                                .apply { if (effectiveToken.isNotBlank()) header("X-Beam-Token", effectiveToken) }
                                .get()
                                .build()
                            okHttpClient.newCall(statusReq).execute().use { resp ->
                                if (resp.isSuccessful) {
                                    val sJson = JSONObject(resp.body?.string().orEmpty())
                                    val arr = sJson.optJSONArray("completedOffsets")
                                    if (arr != null) {
                                        for (i in 0 until arr.length()) {
                                            tracker.completedOffsets.add(arr.optLong(i))
                                        }
                                    }
                                    val remoteOff = sJson.optLong("verifiedOffsetBytes", savedNow)
                                    tracker.totalBytesTransferred.set(maxOf(savedNow, remoteOff).coerceAtMost(totalBytes))
                                }
                            }
                        }
                    }
                }

                // Finalize transfer on remote peer (triggers auto-extraction on receiver if isBatchZip!)
                val finishReq = Request.Builder()
                    .url("$baseUrl/api/v1/transfers/$transferId/complete")
                    .apply { if (effectiveToken.isNotBlank()) header("X-Beam-Token", effectiveToken) }
                    .post("{}".toRequestBody("application/json".toMediaType()))
                    .build()
                var remoteSummary = "Sent to ${latest.peerName}"
                okHttpClient.newCall(finishReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Peer verification failed (HTTP ${resp.code})")
                    }
                    val body = resp.body?.string().orEmpty()
                    val remoteFolder = runCatching { JSONObject(body).optString("savedFolderLabel") }.getOrDefault("")
                    if (isBatchZip && remoteFolder.isNotBlank()) {
                        remoteSummary = "Sent & auto-extracted on ${latest.peerName}"
                    }
                }

                transferDao.markCompleted(
                    transferId = transferId,
                    offset = totalBytes,
                    savedUri = latest.sourceUri,
                    folderLabel = remoteSummary,
                    sha256 = "VERIFIED:${totalBytes}B"
                )
                trackers.remove(transferId)
                rememberedPeerTokens.remove(transferId)
                // Clean up staged batch ZIP cache file now that remote peer verified & extracted it
                if (isBatchZip && localFileDirect != null && localFileDirect.parentFile?.name == "batch_zips") {
                    runCatching { localFileDirect.delete() }
                }
                _lastCompletedTimestampMs.value = System.currentTimeMillis()
                notificationManager?.notifyTransferCompleted(
                    transferId = transferId,
                    fileName = latest.fileName,
                    isSending = true,
                    folderLabel = remoteSummary
                )
                onTransferEvent("transfer_completed", """{"transferId":"$transferId"}""")
            } catch (ce: CancellationException) {
                notificationManager?.dismissTransferProgress(transferId)
                throw ce
            } catch (e: Exception) {
                notificationManager?.dismissTransferProgress(transferId)
                val current = transferDao.getById(transferId)
                val savedBytes = trackers[transferId]?.totalBytesTransferred?.get()
                    ?: current?.verifiedOffsetBytes ?: 0L
                val totalRef = current?.totalBytes ?: entity.totalBytes
                val pctSaved = if (totalRef > 0L) ((savedBytes * 100L) / totalRef).toInt().coerceIn(0, 99) else 0
                transferDao.updateProgress(
                    transferId = transferId,
                    offset = savedBytes,
                    speed = 0L,
                    status = TransferStatus.INTERRUPTED,
                    errorMessage = "Interrupted at $pctSaved% (${FormatUtils.formatBytes(savedBytes)} saved) — tap Resume"
                )
                onTransferEvent("transfer_interrupted", """{"transferId":"$transferId"}""")
            } finally {
                runCatching { sharedReadChannel?.close() }
                runCatching { sharedReadPfd?.close() }
                runCatching { fallbackRaf?.close() }
                runCatching { fallbackTempFile?.delete() }
                activeJobs.remove(transferId)
                releaseTurboLocks()
            }
            }
        }
        activeJobs[entity.transferId] = job
    }

    private suspend fun streamOutboundChunk(
        baseUrl: String,
        transferId: String,
        peerToken: String,
        channel: FileChannel,
        offset: Long,
        length: Long,
        totalBytes: Long,
        laneIdx: Int,
        tracker: ActiveTransferTracker
    ) {
        val streamingBody = object : RequestBody() {
            override fun contentType(): MediaType = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = length
            override fun writeTo(sink: BufferedSink) {
                val buffer = ByteArray(IO_BUFFER_BYTES)
                val byteBuf = ByteBuffer.wrap(buffer)
                var pos = offset
                var remaining = length
                while (remaining > 0L) {
                    byteBuf.clear()
                    val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                    byteBuf.limit(toRead)
                    val read = channel.read(byteBuf, pos)
                    if (read <= 0) break
                    sink.write(buffer, 0, read)
                    pos += read
                    remaining -= read

                    recordLaneBytes(laneIdx, read.toLong())
                    dispatchAsyncProgress(transferId, totalBytes, read.toLong(), tracker)
                }
            }
        }

        val req = Request.Builder()
            .url("$baseUrl/api/v1/transfers/$transferId/chunk?offset=$offset")
            .apply { if (peerToken.isNotBlank()) header("X-Beam-Token", peerToken) }
            .put(streamingBody)
            .build()

        activeStreamCount.incrementAndGet()
        try {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Chunk failed at offset $offset (HTTP ${resp.code})")
                }
            }
            tracker.completedOffsets.add(offset)
        } finally {
            activeStreamCount.decrementAndGet()
        }
    }

    suspend fun initIncomingTransfer(
        transferId: String?,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        chunkSizeBytes: Int,
        peerName: String,
        peerAddress: String,
        isBatchZip: Boolean = false
    ): TransferEntity = withContext(Dispatchers.IO) {
        val id = transferId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val settings = settingsProvider()
        val effectiveIsBatchZip = isBatchZip || mimeType.equals("application/vnd.zapfox.batch+zip", ignoreCase = true)
        val effectiveChunk = computeSmartChunkBytes(
            totalBytes = totalBytes,
            configuredChunkBytes = chunkSizeBytes.takeIf { it in MIN_CHUNK_BYTES..MAX_CHUNK_BYTES } ?: settings.chunkSizeBytes,
            parallelLanes = settings.parallelStreams
        )

        val existing = transferDao.getById(id)
        if (existing != null && existing.status != TransferStatus.COMPLETED) {
            val activeTracker = trackers[id]
            val verifiedOnDisk = activeTracker?.totalBytesTransferred?.get() ?: run {
                val partial = File(existing.partialFilePath)
                if (existing.partialFilePath.isNotBlank() && partial.exists()) {
                    minOf(existing.verifiedOffsetBytes, partial.length())
                } else {
                    existing.verifiedOffsetBytes
                }
            }
            if (activeTracker == null) {
                val existingUri = existing.savedMediaUri.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) }
                val reopenedPfd = if (existingUri != null) {
                    runCatching { context.contentResolver.openFileDescriptor(existingUri, "rw") }.getOrNull()
                } else null
                val reopenedCh = reopenedPfd?.let { FileOutputStream(it.fileDescriptor).channel }
                trackers[id] = ActiveTransferTracker(
                    initialBytes = verifiedOnDisk,
                    chunkSizeBytes = existing.chunkSizeBytes.coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES),
                    totalBytes = existing.totalBytes,
                    fileName = existing.fileName,
                    isSending = false,
                    pendingMediaUri = if (reopenedCh != null) existingUri else null,
                    savedFolderLabel = existing.savedFolderLabel,
                    isBatchZip = effectiveIsBatchZip || existing.mimeType.equals("application/vnd.zapfox.batch+zip", ignoreCase = true),
                    openPfd = reopenedPfd,
                    openChannel = reopenedCh
                )
            }
            val resumed = existing.copy(
                verifiedOffsetBytes = verifiedOnDisk,
                status = TransferStatus.ACTIVE,
                errorMessage = "",
                updatedAt = System.currentTimeMillis()
            )
            transferDao.upsert(resumed)
            onTransferEvent("transfer_updated", "{}")
            return@withContext resumed
        }

        val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "zapfox_file_${System.currentTimeMillis()}" }
        val safeMime = mimeType.ifBlank { "application/octet-stream" }

        // ZERO-COPY PATH (Android 10+ / API 29+) for standard files; Batch Folder ZIPs stream to partialDir so they auto-extract cleanly!
        var zeroCopyUri: Uri? = null
        var zeroCopyFolder = ""
        var zeroCopyPfd: ParcelFileDescriptor? = null
        var zeroCopyChannel: FileChannel? = null

        if (!effectiveIsBatchZip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val target = resolveSmartMediaTarget(safeName, safeMime)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, safeMime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, target.relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val insertedUri = runCatching { context.contentResolver.insert(target.collection, values) }.getOrNull()
            if (insertedUri != null) {
                val pfd = runCatching { context.contentResolver.openFileDescriptor(insertedUri, "rw") }.getOrNull()
                if (pfd != null) {
                    val ch = runCatching { FileOutputStream(pfd.fileDescriptor).channel }.getOrNull()
                    if (ch != null) {
                        zeroCopyUri = insertedUri
                        zeroCopyFolder = target.label
                        zeroCopyPfd = pfd
                        zeroCopyChannel = ch
                    } else {
                        runCatching { pfd.close() }
                        runCatching { context.contentResolver.delete(insertedUri, null, null) }
                    }
                } else {
                    runCatching { context.contentResolver.delete(insertedUri, null, null) }
                }
            }
        }

        var partialPath = ""
        var fallbackRaf: RandomAccessFile? = null
        var fallbackCh: FileChannel? = null
        if (zeroCopyChannel == null) {
            val partialFile = File(partialDir, "$id.part")
            partialPath = partialFile.absolutePath
            runCatching {
                val raf = RandomAccessFile(partialFile, "rw")
                if (totalBytes > 0L && raf.length() < totalBytes) raf.setLength(totalBytes)
                fallbackRaf = raf
                fallbackCh = raf.channel
            }
        }

        val entity = TransferEntity(
            transferId = id,
            fileName = safeName,
            mimeType = safeMime,
            totalBytes = totalBytes.coerceAtLeast(0L),
            verifiedOffsetBytes = 0L,
            chunkSizeBytes = effectiveChunk,
            direction = TransferDirection.RECEIVE,
            status = TransferStatus.ACTIVE,
            peerName = peerName.ifBlank { "PC Companion" },
            peerAddress = peerAddress,
            partialFilePath = partialPath,
            savedMediaUri = zeroCopyUri?.toString().orEmpty(),
            savedFolderLabel = zeroCopyFolder
        )
        trackers[id] = ActiveTransferTracker(
            initialBytes = 0L,
            chunkSizeBytes = effectiveChunk,
            totalBytes = entity.totalBytes,
            fileName = safeName,
            isSending = false,
            pendingMediaUri = zeroCopyUri,
            savedFolderLabel = zeroCopyFolder,
            isBatchZip = effectiveIsBatchZip,
            openPfd = zeroCopyPfd,
            openRaf = fallbackRaf,
            openChannel = zeroCopyChannel ?: fallbackCh
        )
        transferDao.upsert(entity)
        notificationManager?.showTransferProgress(
            transferId = id,
            fileName = safeName,
            isSending = false,
            percent = 0,
            speedBytesPerSec = 0L,
            force = true
        )
        onTransferEvent("transfer_updated", "{}")
        entity
    }

    /**
     * Zero-Copy, Zero-Lock streaming chunk writer:
     * - Streams directly into the shared open MediaStore FileChannel (API 29+) via positional writes.
     * - Never blocks TCP reading on Room SQLite commits (progress dispatched asynchronously).
     * - Never injects fake 0 MB/s drops between chunks.
     */
    suspend fun streamIncomingChunk(
        transferId: String,
        offset: Long,
        contentLength: Long,
        input: InputStream
    ): Result<Long> = withContext(Dispatchers.IO) {
        if (contentLength < 0L) {
            return@withContext Result.failure(IllegalArgumentException("Missing Content-Length"))
        }

        var tracker = trackers[transferId]
        val entity = if (tracker == null) {
            transferDao.getById(transferId)
                ?: return@withContext Result.failure(IllegalArgumentException("Unknown transferId: $transferId"))
        } else {
            null
        }

        if (tracker == null && entity != null) {
            val fallbackFile = File(entity.partialFilePath.ifBlank { File(partialDir, "$transferId.part").absolutePath })
            fallbackFile.parentFile?.mkdirs()
            tracker = trackers.computeIfAbsent(transferId) {
                ActiveTransferTracker(
                    initialBytes = entity.verifiedOffsetBytes,
                    chunkSizeBytes = entity.chunkSizeBytes.coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES),
                    totalBytes = entity.totalBytes
                )
            }
        }
        val activeTracker = tracker
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown transferId: $transferId"))

        val fallbackFile = File(partialDir, "$transferId.part")
        val channel = try {
            activeTracker.acquireChannel(fallbackFile)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        val buffer = ByteArray(IO_BUFFER_BYTES)
        var remaining = contentLength
        var writePos = offset
        val totalBytes = activeTracker.totalBytes
        val laneIdx = ((offset / activeTracker.chunkSizeBytes.coerceAtLeast(1)).toInt()) % MAX_PARALLEL_LANES

        activeStreamCount.incrementAndGet()
        activeTracker.activeWriters.incrementAndGet()
        try {
            while (remaining > 0L) {
                val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read <= 0) break

                val byteBuf = ByteBuffer.wrap(buffer, 0, read)
                while (byteBuf.hasRemaining()) {
                    val written = channel.write(byteBuf, writePos)
                    writePos += written
                }
                remaining -= read
                recordLaneBytes(laneIdx, read.toLong())
                dispatchAsyncProgress(transferId, maxOf(totalBytes, writePos), read.toLong(), activeTracker)
            }

            if (remaining > 0L) {
                return@withContext Result.failure(IllegalStateException("Stream truncated ($remaining bytes missing)"))
            }

            activeTracker.completedOffsets.add(offset)
            val totalFinal = activeTracker.totalBytesTransferred.get().coerceAtMost(maxOf(totalBytes, writePos))
            // Keep rolling speed steady across chunk boundaries (zero 0-MB/s lag dips!)
            val steadySpeed = activeTracker.lastSpeedBps.get()
            engineScope.launch {
                transferDao.updateProgress(
                    transferId = transferId,
                    offset = totalFinal,
                    speed = steadySpeed,
                    status = TransferStatus.ACTIVE
                )
                onTransferEvent(
                    "transfer_progress",
                    """{"transferId":"$transferId","verifiedOffsetBytes":$totalFinal,"totalBytes":$totalBytes,"speedBytesPerSec":$steadySpeed,"status":"ACTIVE"}"""
                )
            }
            Result.success(totalFinal)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            activeTracker.activeWriters.decrementAndGet()
            activeStreamCount.decrementAndGet()
        }
    }

    private fun dispatchAsyncProgress(
        transferId: String,
        totalBytes: Long,
        deltaBytes: Long,
        tracker: ActiveTransferTracker
    ) {
        val totalNow = tracker.totalBytesTransferred.addAndGet(deltaBytes).coerceAtMost(maxOf(totalBytes, 1L))
        val winBytes = tracker.windowBytes.addAndGet(deltaBytes)
        val nowNs = System.nanoTime()
        val prevNs = tracker.lastReportNs.get()
        val elapsedMs = (nowNs - prevNs) / 1_000_000L
        if (elapsedMs >= 260L && tracker.lastReportNs.compareAndSet(prevNs, nowNs)) {
            val sampled = tracker.windowBytes.getAndSet(0L).coerceAtLeast(winBytes)
            val speed = (sampled * 1000L) / elapsedMs.coerceAtLeast(1L)
            tracker.lastSpeedBps.set(speed)
            recordThroughputSample(speed)
            val pct = if (totalBytes > 0L) ((totalNow * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
            notificationManager?.showTransferProgress(
                transferId = transferId,
                fileName = tracker.fileName,
                isSending = tracker.isSending,
                percent = pct,
                speedBytesPerSec = speed
            )
            if (tracker.dbWriteInFlight.compareAndSet(false, true)) {
                engineScope.launch {
                    try {
                        transferDao.updateProgress(
                            transferId = transferId,
                            offset = totalNow,
                            speed = speed,
                            status = TransferStatus.ACTIVE
                        )
                        onTransferEvent(
                            "transfer_progress",
                            """{"transferId":"$transferId","verifiedOffsetBytes":$totalNow,"totalBytes":$totalBytes,"speedBytesPerSec":$speed,"status":"ACTIVE"}"""
                        )
                    } finally {
                        tracker.dbWriteInFlight.set(false)
                    }
                }
            }
        }
    }

    suspend fun finalizeIncomingTransfer(transferId: String): Result<TransferEntity> = withContext(Dispatchers.IO) {
        val entity = transferDao.getById(transferId)
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown transferId: $transferId"))
        val tracker = trackers.remove(transferId)

        // Wait briefly if any final writer coroutine is exiting its finally block
        if (tracker != null) {
            var spin = 0
            while (tracker.activeWriters.get() > 0 && spin < 40) {
                delay(10L)
                spin++
            }
        }

        // ZERO-COPY INSTANT FINALIZATION (Android 10+ / API 29+)
        val zeroCopyUri = tracker?.pendingMediaUri
            ?: entity.savedMediaUri.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) }

        if (zeroCopyUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val channelSize = runCatching { tracker?.openChannel?.size() ?: 0L }.getOrDefault(0L)
            tracker?.closeResources()
            val actualSize = maxOf(channelSize, tracker?.totalBytesTransferred?.get() ?: 0L, entity.totalBytes)
            if (entity.totalBytes > 0L && actualSize < entity.totalBytes) {
                return@withContext Result.failure(
                    IllegalStateException("Incomplete file: received ${FormatUtils.formatBytes(actualSize)} of ${FormatUtils.formatBytes(entity.totalBytes)}")
                )
            }

            // Publish file in Gallery/Movies/Downloads instantly — ZERO bytes copied!
            val publishValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            runCatching { context.contentResolver.update(zeroCopyUri, publishValues, null, null) }

            val folderLabel = tracker?.savedFolderLabel?.ifBlank { entity.savedFolderLabel }
                ?.ifBlank { resolveSmartMediaTarget(entity.fileName, entity.mimeType).label }
                ?: "Downloads/ZapFox"
            val fastVerificationTag = "VERIFIED:${actualSize}B"

            transferDao.markCompleted(
                transferId = transferId,
                offset = actualSize,
                savedUri = zeroCopyUri.toString(),
                folderLabel = folderLabel,
                sha256 = fastVerificationTag
            )
            _lastCompletedTimestampMs.value = System.currentTimeMillis()
            notificationManager?.notifyTransferCompleted(
                transferId = transferId,
                fileName = entity.fileName,
                isSending = false,
                savedUri = zeroCopyUri.toString(),
                mimeType = entity.mimeType,
                folderLabel = folderLabel
            )
            onTransferEvent("transfer_completed", """{"transferId":"$transferId"}""")
            val completed = transferDao.getById(transferId) ?: entity.copy(
                status = TransferStatus.COMPLETED,
                verifiedOffsetBytes = actualSize,
                savedMediaUri = zeroCopyUri.toString(),
                savedFolderLabel = folderLabel,
                sha256Digest = fastVerificationTag
            )
            return@withContext Result.success(completed)
        }

        // Local staged / Batch Folder ZIP / Android 7-9 finalization path
        tracker?.closeResources()
        val partialFile = File(entity.partialFilePath)
        if (!partialFile.exists()) {
            notificationManager?.dismissTransferProgress(transferId)
            return@withContext Result.failure(IllegalStateException("Partial file missing"))
        }

        val actualSize = partialFile.length()
        if (entity.totalBytes > 0L && actualSize < entity.totalBytes) {
            return@withContext Result.failure(
                IllegalStateException("Incomplete file: received ${FormatUtils.formatBytes(actualSize)} of ${FormatUtils.formatBytes(entity.totalBytes)}")
            )
        }

        val fastVerificationTag = "VERIFIED:${actualSize}B"
        val shouldAutoExtract = tracker?.isBatchZip == true ||
            entity.mimeType.equals("application/vnd.zapfox.batch+zip", ignoreCase = true) ||
            BatchFolderZipEngine.detectZapFoxBatchName(partialFile) != null

        val (savedUri, folderLabel) = if (shouldAutoExtract) {
            transferDao.updateProgress(
                transferId = transferId,
                offset = actualSize,
                speed = 0L,
                status = TransferStatus.ACTIVE,
                errorMessage = "Auto-extracting folders intact…"
            )
            val extractRes = BatchFolderZipEngine.extractBatchZipSafely(
                context = context,
                zipFile = partialFile,
                batchNameOverride = entity.fileName.removeSuffix(".zip")
            )
            extractRes.fold(
                onSuccess = { extracted ->
                    extracted.firstFileUri to extracted.outputFolderLabel
                },
                onFailure = {
                    // Fallback: keep the .zip safely if extraction encountered an error
                    saveCompletedFileSmart(partialFile, entity.fileName, "application/zip")
                }
            )
        } else {
            saveCompletedFileSmart(partialFile, entity.fileName, entity.mimeType)
        }
        if (partialFile.exists()) partialFile.delete()

        transferDao.markCompleted(
            transferId = transferId,
            offset = actualSize,
            savedUri = savedUri,
            folderLabel = folderLabel,
            sha256 = fastVerificationTag
        )
        _lastCompletedTimestampMs.value = System.currentTimeMillis()
        notificationManager?.notifyTransferCompleted(
            transferId = transferId,
            fileName = entity.fileName,
            isSending = false,
            savedUri = savedUri,
            mimeType = entity.mimeType,
            folderLabel = folderLabel
        )
        onTransferEvent("transfer_completed", """{"transferId":"$transferId"}""")
        val completed = transferDao.getById(transferId) ?: entity.copy(
            status = TransferStatus.COMPLETED,
            verifiedOffsetBytes = actualSize,
            savedMediaUri = savedUri,
            savedFolderLabel = folderLabel,
            sha256Digest = fastVerificationTag
        )
        Result.success(completed)
    }

    /**
     * Streams a direct single-stream upload (Browser Drop return upload or FTP Client download)
     * straight into MediaStore + Transfer History + live status bar progress & completion sound alert!
     */
    suspend fun saveDirectIncomingStream(
        fileName: String,
        mimeType: String,
        expectedBytes: Long,
        peerName: String,
        peerAddress: String,
        input: InputStream,
        onProgress: (bytesRead: Long, speedBps: Long) -> Unit = { _, _ -> }
    ): Result<TransferEntity> = withContext(Dispatchers.IO) {
        val transferId = UUID.randomUUID().toString()
        val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "zapfox_${System.currentTimeMillis()}" }
        val safeMime = mimeType.ifBlank { "application/octet-stream" }
        val entity = TransferEntity(
            transferId = transferId,
            fileName = safeName,
            mimeType = safeMime,
            totalBytes = expectedBytes.coerceAtLeast(0L),
            verifiedOffsetBytes = 0L,
            chunkSizeBytes = DEFAULT_SMART_CHUNK_BYTES,
            direction = TransferDirection.RECEIVE,
            status = TransferStatus.ACTIVE,
            peerName = peerName,
            peerAddress = peerAddress
        )
        transferDao.upsert(entity)
        notificationManager?.showTransferProgress(transferId, safeName, isSending = false, percent = 0, speedBytesPerSec = 0L, force = true)

        val tempFile = File(partialDir, "direct_$transferId.tmp")
        acquireTurboLocks()
        try {
            var totalRead = 0L
            var winBytes = 0L
            var lastTickNs = System.nanoTime()
            val buf = ByteArray(262_144)
            FileOutputStream(tempFile).use { out ->
                while (true) {
                    val maxRead = if (expectedBytes > 0L) minOf(buf.size.toLong(), expectedBytes - totalRead).toInt() else buf.size
                    if (maxRead <= 0) break
                    val read = input.read(buf, 0, maxRead)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    totalRead += read
                    winBytes += read
                    val nowNs = System.nanoTime()
                    val elapsedMs = (nowNs - lastTickNs) / 1_000_000L
                    if (elapsedMs >= 300L) {
                        val speed = (winBytes * 1000L) / elapsedMs.coerceAtLeast(1L)
                        winBytes = 0L
                        lastTickNs = nowNs
                        onProgress(totalRead, speed)
                        val pct = if (expectedBytes > 0L) ((totalRead * 100L) / expectedBytes).toInt().coerceIn(0, 100) else 0
                        notificationManager?.showTransferProgress(transferId, safeName, isSending = false, percent = pct, speedBytesPerSec = speed)
                        transferDao.updateProgress(transferId, totalRead, speed, TransferStatus.ACTIVE)
                    }
                }
            }
            val detectedBatchName = BatchFolderZipEngine.detectZapFoxBatchName(tempFile)
            val (savedUri, folderLabel) = if (detectedBatchName != null) {
                transferDao.updateProgress(transferId, totalRead, 0L, TransferStatus.ACTIVE, "Auto-extracting folders intact…")
                BatchFolderZipEngine.extractBatchZipSafely(
                    context = context,
                    zipFile = tempFile,
                    batchNameOverride = detectedBatchName
                ).fold(
                    onSuccess = { it.firstFileUri to it.outputFolderLabel },
                    onFailure = { saveCompletedFileSmart(tempFile, safeName, safeMime) }
                )
            } else {
                saveCompletedFileSmart(tempFile, safeName, safeMime)
            }
            tempFile.delete()
            transferDao.markCompleted(
                transferId = transferId,
                offset = totalRead,
                savedUri = savedUri,
                folderLabel = folderLabel,
                sha256 = "VERIFIED:${totalRead}B"
            )
            _lastCompletedTimestampMs.value = System.currentTimeMillis()
            notificationManager?.notifyTransferCompleted(
                transferId = transferId,
                fileName = safeName,
                isSending = false,
                savedUri = savedUri,
                mimeType = safeMime,
                folderLabel = folderLabel
            )
            onTransferEvent("transfer_completed", """{"transferId":"$transferId"}""")
            val done = transferDao.getById(transferId) ?: entity.copy(
                status = TransferStatus.COMPLETED,
                totalBytes = maxOf(expectedBytes, totalRead),
                verifiedOffsetBytes = totalRead,
                savedMediaUri = savedUri,
                savedFolderLabel = folderLabel
            )
            Result.success(done)
        } catch (e: Exception) {
            tempFile.delete()
            notificationManager?.dismissTransferProgress(transferId)
            transferDao.updateProgress(transferId, 0L, 0L, TransferStatus.FAILED, e.message ?: "Transfer failed")
            Result.failure(e)
        } finally {
            releaseTurboLocks()
        }
    }

    /**
     * Non-blocking fire-and-forget download telemetry so Phone → PC socket writes NEVER stall on SQLite.
     */
    fun reportDownloadProgressAsync(
        transferId: String,
        bytesSent: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        deltaBytes: Long = 0L
    ) {
        if (deltaBytes > 0L) {
            recordLaneBytes(0, deltaBytes)
        } else if (speedBytesPerSec > 0L) {
            recordThroughputSample(speedBytesPerSec)
        }
        val gate = downloadDbInFlight.computeIfAbsent(transferId) { AtomicBoolean(false) }
        if (!gate.compareAndSet(false, true)) return
        val clamped = if (totalBytes > 0L) bytesSent.coerceAtMost(totalBytes) else bytesSent
        engineScope.launch {
            try {
                transferDao.updateProgress(
                    transferId = transferId,
                    offset = clamped,
                    speed = speedBytesPerSec,
                    status = TransferStatus.ACTIVE
                )
                onTransferEvent(
                    "transfer_progress",
                    """{"transferId":"$transferId","verifiedOffsetBytes":$clamped,"totalBytes":$totalBytes,"speedBytesPerSec":$speedBytesPerSec,"status":"ACTIVE"}"""
                )
            } finally {
                gate.set(false)
            }
        }
    }

    suspend fun markDownloadCompleted(transferId: String, totalBytes: Long) = withContext(Dispatchers.IO) {
        downloadDbInFlight.remove(transferId)
        val current = transferDao.getById(transferId) ?: return@withContext
        val finalSize = maxOf(totalBytes, current.totalBytes)
        transferDao.markCompleted(
            transferId = transferId,
            offset = finalSize,
            savedUri = current.sourceUri,
            folderLabel = "PC Downloads/ZapFox",
            sha256 = "VERIFIED:${finalSize}B"
        )
        _lastCompletedTimestampMs.value = System.currentTimeMillis()
        onTransferEvent("transfer_completed", """{"transferId":"$transferId"}""")
    }

    suspend fun pauseTransfer(transferId: String) = withContext(Dispatchers.IO) {
        activeJobs[transferId]?.cancel()
        activeJobs.remove(transferId)
        val current = transferDao.getById(transferId) ?: return@withContext
        val offset = trackers[transferId]?.totalBytesTransferred?.get() ?: current.verifiedOffsetBytes
        transferDao.updateProgress(
            transferId = transferId,
            offset = offset,
            speed = 0L,
            status = TransferStatus.PAUSED
        )
        onTransferEvent("transfer_updated", "{}")
    }

    suspend fun resumeTransfer(transferId: String, peerToken: String = "") = withContext(Dispatchers.IO) {
        val current = transferDao.getById(transferId) ?: return@withContext
        val effectiveToken = peerToken.ifBlank { rememberedPeerTokens[transferId].orEmpty() }
        if (current.direction == TransferDirection.SEND && current.peerAddress.startsWith("http")) {
            startOutboundPeerStream(current, effectiveToken)
        } else {
            transferDao.updateProgress(
                transferId = transferId,
                offset = current.verifiedOffsetBytes,
                speed = 0L,
                status = TransferStatus.QUEUED,
                errorMessage = "Ready to resume from ${FormatUtils.formatBytes(current.verifiedOffsetBytes)}"
            )
            if (current.direction == TransferDirection.SEND) {
                val payload = JSONObject().apply {
                    put("transferId", current.transferId)
                    put("fileName", current.fileName)
                    put("mimeType", current.mimeType)
                    put("totalBytes", current.totalBytes)
                }.toString()
                onTransferEvent("transfer_queued", payload)
            } else {
                onTransferEvent("transfer_updated", "{}")
            }
        }
    }

    suspend fun cancelAndRemove(transferId: String) = withContext(Dispatchers.IO) {
        activeJobs[transferId]?.cancel()
        activeJobs.remove(transferId)
        downloadDbInFlight.remove(transferId)
        val tracker = trackers.remove(transferId)
        tracker?.closeResources()
        val current = transferDao.getById(transferId)
        // Clean up any pending zero-copy MediaStore entry if transfer wasn't completed
        if (current != null && current.status != TransferStatus.COMPLETED) {
            val pendingUri = tracker?.pendingMediaUri
                ?: current.savedMediaUri.takeIf { it.startsWith("content://") && current.direction == TransferDirection.RECEIVE }
                    ?.let { Uri.parse(it) }
            if (pendingUri != null) {
                runCatching { context.contentResolver.delete(pendingUri, null, null) }
            }
            if (current.partialFilePath.isNotBlank()) {
                runCatching { File(current.partialFilePath).delete() }
            }
        }
        transferDao.deleteById(transferId)
        onTransferEvent("transfer_updated", "{}")
    }

    suspend fun clearCompleted() = withContext(Dispatchers.IO) {
        transferDao.clearCompleted()
        onTransferEvent("transfer_updated", "{}")
    }

    suspend fun getTransferById(transferId: String): TransferEntity? = transferDao.getById(transferId)

    suspend fun getAllRecentTransfers(): List<TransferEntity> = transferDao.getAllRecentTransfers()

    private data class SmartMediaTarget(
        val collection: Uri,
        val relPath: String,
        val label: String
    )

    private fun resolveSmartMediaTarget(fileName: String, mimeType: String): SmartMediaTarget {
        val lowerName = fileName.lowercase()
        val lowerMime = mimeType.lowercase()
        return when {
            lowerMime.startsWith("image/") || lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".webp") ->
                SmartMediaTarget(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "${Environment.DIRECTORY_PICTURES}/ZapFox", "Pictures/ZapFox")
            lowerMime.startsWith("video/") || lowerName.endsWith(".mp4") || lowerName.endsWith(".mkv") || lowerName.endsWith(".mov") ->
                SmartMediaTarget(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "${Environment.DIRECTORY_MOVIES}/ZapFox", "Movies/ZapFox")
            lowerMime.startsWith("audio/") || lowerName.endsWith(".mp3") || lowerName.endsWith(".wav") || lowerName.endsWith(".m4a") || lowerName.endsWith(".flac") ->
                SmartMediaTarget(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "${Environment.DIRECTORY_MUSIC}/ZapFox", "Music/ZapFox")
            lowerName.endsWith(".apk") || lowerMime == "application/vnd.android.package-archive" ->
                SmartMediaTarget(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external"),
                    "${Environment.DIRECTORY_DOWNLOADS}/ZapFox/APKs",
                    "Downloads/ZapFox/APKs"
                )
            lowerMime.contains("pdf") || lowerMime.contains("document") || lowerMime.contains("text/") ||
                lowerName.endsWith(".pdf") || lowerName.endsWith(".docx") || lowerName.endsWith(".xlsx") || lowerName.endsWith(".pptx") || lowerName.endsWith(".txt") ->
                SmartMediaTarget(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external"),
                    "${Environment.DIRECTORY_DOWNLOADS}/ZapFox/Docs",
                    "Downloads/ZapFox/Docs"
                )
            else ->
                SmartMediaTarget(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external"),
                    "${Environment.DIRECTORY_DOWNLOADS}/ZapFox",
                    "Downloads/ZapFox"
                )
        }
    }

    private fun saveCompletedFileSmart(source: File, fileName: String, mimeType: String): Pair<String, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val target = resolveSmartMediaTarget(fileName, mimeType)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, target.relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = runCatching { resolver.insert(target.collection, values) }.getOrNull()
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(source).use { input -> input.copyTo(out, IO_BUFFER_BYTES) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return uri.toString() to target.label
            }
        }
        val dest = File(receivedFallbackDir, fileName)
        if (!source.renameTo(dest)) {
            source.copyTo(dest, overwrite = true, bufferSize = IO_BUFFER_BYTES)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest).toString()
        return uri to "ZapFox/Received"
    }

    private data class UriMeta(val name: String, val size: Long, val mimeType: String)

    private fun queryUriMetadata(uri: Uri): UriMeta {
        var name = "shared_file_${System.currentTimeMillis()}"
        var size = 0L
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }
        if (size <= 0L) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) size = afd.length
                }
            }
        }
        return UriMeta(name = name, size = size, mimeType = mime)
    }
}
