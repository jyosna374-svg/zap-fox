package com.example

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.example.data.db.BeamBridgeDatabase
import com.example.data.db.ClipboardType
import com.example.data.db.PeerEntity
import com.example.data.db.PeerTransport
import com.example.data.prefs.AppSettings
import com.example.data.prefs.SettingsRepository
import com.example.discovery.LocalHotspotManager
import com.example.discovery.NearbyDiscoveryManager
import com.example.ftp.ZapFoxFtpClient
import com.example.ftp.ZapFoxFtpServer
import com.example.server.LocalBridgeServer
import com.example.server.ServerPurpose
import com.example.service.BeamBridgeForegroundService
import com.example.sync.ClipboardSyncManager
import com.example.transfer.ResumableTransferEngine
import com.example.util.CacheCleanupManager
import com.example.util.EnergyFeedbackManager
import com.example.util.NetworkUtils
import com.example.util.TransferNotificationManager
import com.example.widget.ZapFoxWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

class BeamBridgeApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: BeamBridgeDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var transferNotificationManager: TransferNotificationManager
        private set
    lateinit var transferEngine: ResumableTransferEngine
        private set
    lateinit var discoveryManager: NearbyDiscoveryManager
        private set
    lateinit var localHotspotManager: LocalHotspotManager
        private set
    lateinit var clipboardSyncManager: ClipboardSyncManager
        private set
    lateinit var bridgeServer: LocalBridgeServer
        private set
    lateinit var ftpServer: ZapFoxFtpServer
        private set
    lateinit var ftpClient: ZapFoxFtpClient
        private set
    lateinit var energyFeedback: EnergyFeedbackManager
        private set

    private val _currentSettings = MutableStateFlow(AppSettings())
    val currentSettings: StateFlow<AppSettings> = _currentSettings.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        database = BeamBridgeDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        discoveryManager = NearbyDiscoveryManager(this, database.peerDao())
        localHotspotManager = LocalHotspotManager(this)
        energyFeedback = EnergyFeedbackManager(this) { _currentSettings.value.soundHapticsEnabled }
        transferNotificationManager = TransferNotificationManager(this) { _currentSettings.value.soundHapticsEnabled }

        transferEngine = ResumableTransferEngine(
            context = this,
            transferDao = database.transferDao(),
            settingsProvider = { _currentSettings.value },
            notificationManager = transferNotificationManager,
            onTransferEvent = { eventName, payload ->
                if (::bridgeServer.isInitialized) {
                    bridgeServer.broadcastEvent(eventName, payload)
                }
            }
        )

        ftpServer = ZapFoxFtpServer(
            context = this,
            settingsProvider = { _currentSettings.value }
        )

        ftpClient = ZapFoxFtpClient(
            context = this,
            transferEngine = transferEngine,
            notificationManager = transferNotificationManager
        )

        clipboardSyncManager = ClipboardSyncManager(
            context = this,
            clipboardDao = database.clipboardDao(),
            isAutoSyncEnabled = { _currentSettings.value.clipboardAutoSync },
            validityMsProvider = { _currentSettings.value.clipboardValidityMs },
            otpAutoClearEnabledProvider = { false },
            onClipboardSynced = { entity ->
                if (::bridgeServer.isInitialized) {
                    val payload = JSONObject().apply {
                        put("id", entity.id)
                        put("type", entity.type)
                        put("origin", entity.origin)
                        put("content", entity.content)
                        put("mimeType", entity.mimeType)
                        if (entity.type == ClipboardType.IMAGE) {
                            put("imageUrl", "/api/v1/clipboard/image/${entity.id}")
                        }
                        put("hash", entity.contentHash)
                        put("ts", entity.createdAt)
                        put("expiresAt", entity.expiresAt)
                    }.toString()
                    bridgeServer.broadcastEvent("clipboard", payload)
                }
            }
        )

        bridgeServer = LocalBridgeServer(
            context = this,
            transferEngine = transferEngine,
            clipboardDao = database.clipboardDao(),
            settingsProvider = { _currentSettings.value },
            onRemoteClipboardReceived = { content ->
                clipboardSyncManager.applyRemoteClipboardFromPc(content)
            },
            onRemoteClipboardImageReceived = { bytes, mimeType, label ->
                clipboardSyncManager.applyRemoteImageFromPc(bytes, mimeType, label)
            },
            getClipboardImageFile = { id ->
                clipboardSyncManager.getImageFileForEntry(id)
            },
            onTogglePinClip = { id ->
                database.clipboardDao().getById(id)?.let { clipboardSyncManager.togglePin(it) }
            },
            onDeleteClip = { id ->
                clipboardSyncManager.deleteEntry(id)
            },
            onClearClips = { clearAll ->
                if (clearAll) clipboardSyncManager.clearAll() else clipboardSyncManager.clearUnpinned()
            },
            onUpdateClipValidity = { hours ->
                settingsRepository.setClipboardValidityHours(hours)
                clipboardSyncManager.applyValidityToUnpinned()
            },
            isTrustedPeerIp = { ip ->
                val saved = database.peerDao().observeAll().first()
                saved.any { it.isTrusted && it.ipAddress == ip }
            },
            onTrustPeerIp = { ip, name ->
                database.peerDao().upsert(
                    PeerEntity(
                        deviceId = "lan_$ip",
                        name = name,
                        transport = PeerTransport.LAN_NSD,
                        ipAddress = ip,
                        port = bridgeServer.state.value.port,
                        isTrusted = true,
                        lastSeenAt = System.currentTimeMillis()
                    )
                )
            },
            onCompanionSelected = { companion ->
                settingsRepository.setActiveCompanion(companion)
            },
            onIncomingP2pOffer = { offer ->
                transferNotificationManager.notifyIncomingOffer(
                    offerId = offer.offerId,
                    senderName = offer.senderName,
                    fileName = offer.fileName,
                    totalBytes = offer.totalBytes
                )
            },
            onPcDisconnectRequested = {
                // PC browser clicked Disconnect -> rotate PIN + Port immediately so old link/tab dies!
                rotatePcBridgeCredentialsAndPort()
            },
            onUpdatePcIdleMinutes = { mins ->
                settingsRepository.setPcIdleTimeoutMinutes(mins)
            },
            ftpServer = ftpServer
        )

        appScope.launch {
            settingsRepository.ensureSessionPinInitialized()
            settingsRepository.settingsFlow.collect { settings ->
                _currentSettings.value = settings
                ftpServer.refreshMetadata()
            }
        }

        appScope.launch {
            bridgeServer.state.collect { serverState ->
                discoveryManager.syncConnectedWebClients(serverState.connectedClientIps)
                ftpServer.setWebFileManagerEndpoint(serverState.port, serverState.isRunning)
                ZapFoxWidgetProvider.refreshAll(this@BeamBridgeApplication)
            }
        }

        appScope.launch {
            ftpServer.state.collect {
                ZapFoxWidgetProvider.refreshAll(this@BeamBridgeApplication)
            }
        }

        // Activity-Aware PC Bridge & FTP Idle Auto-Lock + Low-Battery Saver Watcher (never interrupts active transfers!)
        appScope.launch {
            var tickCount = 0
            var lowBatteryLatch = false
            while (isActive) {
                delay(1_000L)
                tickCount++
                val s = _currentSettings.value

                // 1) PC Bridge Idle Auto-Lock
                val state = bridgeServer.state.value
                val timeoutMin = s.pcIdleTimeoutMinutes
                if (!state.isPcBridgeActive || timeoutMin <= 0) {
                    if (state.pcIdleRemainingSec != 0) bridgeServer.updatePcIdleRemainingSec(0)
                } else if (transferEngine.hasActiveTransfer()) {
                    bridgeServer.recordPcActivity()
                } else {
                    val totalSec = timeoutMin * 60
                    val elapsedSec = ((System.currentTimeMillis() - bridgeServer.getLastPcActivityMs()) / 1_000L).toInt().coerceAtLeast(0)
                    val remainingSec = (totalSec - elapsedSec).coerceAtLeast(0)
                    bridgeServer.updatePcIdleRemainingSec(remainingSec)
                    if (tickCount % 15 == 0) {
                        bridgeServer.broadcastEvent("idle", """{"idleTimeoutMinutes":$timeoutMin,"idleRemainingSec":$remainingSec}""")
                    }
                    if (remainingSec == 0) {
                        settingsRepository.rotateSessionPin()
                        if (bridgeServer.activeBrowserDrop.value != null || localHotspotManager.state.value.isActive || ftpServer.state.value.isRunning) {
                            bridgeServer.downgradePcBridgeToMobileReceiver()
                        } else {
                            bridgeServer.disconnectAllPcSessions("idle_timeout")
                            BeamBridgeForegroundService.stop(this@BeamBridgeApplication)
                        }
                    }
                }

                // 2) FTP Server Idle Auto-Stop (Battery Saver)
                val ftpState = ftpServer.state.value
                val ftpTimeoutMin = s.ftpIdleTimeoutMinutes
                if (!ftpState.isRunning || ftpTimeoutMin <= 0) {
                    if (ftpState.idleRemainingSec != 0) ftpServer.updateIdleRemainingSec(0)
                } else if (ftpServer.hasActiveTransfer()) {
                    ftpServer.recordActivity()
                } else {
                    val totalSec = ftpTimeoutMin * 60
                    val elapsedSec = ((System.currentTimeMillis() - ftpServer.getLastActivityMs()) / 1_000L).toInt().coerceAtLeast(0)
                    val remainingSec = (totalSec - elapsedSec).coerceAtLeast(0)
                    ftpServer.updateIdleRemainingSec(remainingSec)
                    if (remainingSec == 0) {
                        stopFtpInternals()
                        if (!bridgeServer.state.value.isRunning) {
                            BeamBridgeForegroundService.stopFtpServer(this@BeamBridgeApplication)
                        } else {
                            BeamBridgeForegroundService.refreshNotification(this@BeamBridgeApplication)
                        }
                    }
                }
                // Low-battery auto-stop removed per simplified settings preference

                // 4) Periodic OTP / Expired Clipboard Purge
                if (tickCount % 30 == 0) {
                    clipboardSyncManager.purgeExpiredEntries()
                }
            }
        }

        clipboardSyncManager.startObserving()

        appScope.launch {
            val settings = settingsRepository.settingsFlow.first()
            if (settings.autoCleanupEnabled) {
                val allTransfers = runCatching { database.transferDao().observeAll().first() }.getOrDefault(emptyList())
                val protected = CacheCleanupManager.collectProtectedTargets(allTransfers)
                CacheCleanupManager.runCleanup(
                    context = this@BeamBridgeApplication,
                    protectedBatchPaths = protected.batchPaths,
                    protectedPartialNames = protected.partialNames
                )
            }
        }
    }

    suspend fun startBridgeInternals(
        deviceName: String,
        configuredPort: Int,
        purpose: ServerPurpose = ServerPurpose.PC_BRIDGE,
        forceRotatePortAndPin: Boolean = false
    ) {
        val current = bridgeServer.state.value
        val shouldRotate = purpose == ServerPurpose.PC_BRIDGE &&
            (_currentSettings.value.pcRotatePortOnSession || forceRotatePortAndPin) &&
            (forceRotatePortAndPin || !current.isPcBridgeActive)

        val effectivePort = if (shouldRotate) {
            settingsRepository.rotateSessionPin()
            NetworkUtils.pickFreshEphemeralPort(avoidPort = current.port)
        } else if (current.isRunning) {
            current.port
        } else {
            configuredPort
        }

        bridgeServer.start(effectivePort, purpose, forceRestart = shouldRotate)
        val livePort = bridgeServer.state.value.port
        discoveryManager.unregisterNsdService()
        discoveryManager.registerNsdService(deviceName, livePort)
    }

    suspend fun rotatePcBridgeCredentialsAndPort() {
        val s = _currentSettings.value
        val wasActive = bridgeServer.state.value.isPcBridgeActive
        settingsRepository.rotateSessionPin()
        if (!wasActive) return
        val nextPort = if (s.pcRotatePortOnSession) {
            NetworkUtils.pickFreshEphemeralPort(avoidPort = bridgeServer.state.value.port)
        } else {
            bridgeServer.state.value.port
        }
        bridgeServer.disconnectAllPcSessions("rotated")
        bridgeServer.start(nextPort, ServerPurpose.PC_BRIDGE, forceRestart = true)
        discoveryManager.unregisterNsdService()
        discoveryManager.registerNsdService(s.deviceName, bridgeServer.state.value.port)
        BeamBridgeForegroundService.refreshNotification(this)
    }

    fun stopBridgeInternals() {
        bridgeServer.disconnectAllPcSessions("stopped")
        bridgeServer.stop()
        discoveryManager.unregisterNsdService()
        localHotspotManager.stopLocalHotspot()
    }

    suspend fun startFtpInternals() {
        val result = ftpServer.start()
        if (result.isSuccess) {
            val s = settingsRepository.settingsFlow.first()
            if (!bridgeServer.state.value.isRunning) {
                startBridgeInternals(
                    deviceName = s.deviceName,
                    configuredPort = s.serverPort,
                    purpose = ServerPurpose.MOBILE_RECEIVER,
                    forceRotatePortAndPin = false
                )
            }
            val bs = bridgeServer.state.value
            ftpServer.setWebFileManagerEndpoint(bs.port, bs.isRunning)
        }
    }

    fun stopFtpInternals() {
        bridgeServer.clearFtpWebSessions()
        ftpServer.stop()
    }
}
