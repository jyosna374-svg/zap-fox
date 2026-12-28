package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.BeamBridgeApplication
import com.example.cloud.CloudCryptoAndMedia
import com.example.data.db.ClipboardEntity
import com.example.data.db.ClipboardType
import com.example.data.db.PeerTransport
import com.example.data.db.TransferEntity
import com.example.data.prefs.AppSettings
import com.example.discovery.DiscoveredPeer
import com.example.discovery.LocalHotspotState
import com.example.discovery.WifiDirectState
import com.example.ftp.FtpBookmark
import com.example.ftp.FtpClientState
import com.example.ftp.FtpRemoteItem
import com.example.ftp.FtpServerState
import com.example.server.BridgeServerState
import com.example.server.BrowserDropFile
import com.example.server.BrowserDropSession
import com.example.server.PendingP2pOffer
import com.example.service.BeamBridgeForegroundService
import com.example.transfer.BatchFolderZipEngine
import com.example.transfer.BatchZipPhase
import com.example.transfer.BatchZipProgress
import com.example.transfer.InternetRelaySession
import com.example.transfer.LinkHealthStatus
import com.example.transfer.QueuedBatchItem
import com.example.transfer.RelayExpiry
import com.example.transfer.RelayUploadPhase
import com.example.transfer.SharedRelayLinkRecord
import com.example.transfer.ThroughputPoint
import com.example.transfer.ZeroLoginInternetRelay
import com.example.ui.theme.ShonenCompanion
import com.example.ui.theme.ThemeMode
import com.example.util.CacheCleanupManager
import com.example.util.FormatUtils
import com.example.util.ImageResizeHelper
import com.example.util.ImageUploadSize
import com.example.util.InviteHelper
import com.example.util.NetworkLinkState
import com.example.util.NetworkUtils
import com.example.util.ScannedQrPayload
import com.example.util.WifiLinkAdvisor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

sealed interface PendingLaunchAction {
    data class DirectShareFiles(val uris: List<Uri>) : PendingLaunchAction
    data class DirectShareText(val text: String) : PendingLaunchAction
    data object OpenQuickSendPicker : PendingLaunchAction
    data object OpenPcBridge : PendingLaunchAction
    data object OpenReceiveHub : PendingLaunchAction
    data object OpenFtpScreen : PendingLaunchAction
}

enum class ReceiveSheetMode {
    NONE,
    NEARBY
}

data class PendingShareDraft(
    val draftId: String = UUID.randomUUID().toString(),
    val uris: List<Uri>,
    val primaryName: String,
    val itemCount: Int,
    val totalBytes: Long,
    val hasImages: Boolean,
    val preferBrowserDropTab: Boolean = false,
    val preferInternetRelayTab: Boolean = false,
    val stagedBatchZipPath: String = "",
    val isBatchZip: Boolean = false
)

class BeamBridgeViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as BeamBridgeApplication

    val settings: StateFlow<AppSettings> = app.currentSettings

    val serverState: StateFlow<BridgeServerState> = app.bridgeServer.state

    val pendingP2pOffer: StateFlow<PendingP2pOffer?> = app.bridgeServer.pendingOffer

    val activeBrowserDrop: StateFlow<BrowserDropSession?> = app.bridgeServer.activeBrowserDrop

    val hotspotState: StateFlow<LocalHotspotState> = app.localHotspotManager.state

    val wifiDirectState: StateFlow<WifiDirectState> = app.discoveryManager.wifiDirectState

    val isScanning: StateFlow<Boolean> = app.discoveryManager.isScanning

    val ftpServerState: StateFlow<FtpServerState> = app.ftpServer.state

    val ftpClientState: StateFlow<FtpClientState> = app.ftpClient.state

    val ftpBookmarks: StateFlow<List<FtpBookmark>> = settings
        .map { FtpBookmark.fromJsonList(it.ftpBookmarksJson) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val peers: StateFlow<List<DiscoveredPeer>> = combine(
        app.discoveryManager.livePeers,
        app.discoveryManager.savedPeersFlow
    ) { liveMap, savedList ->
        val merged = LinkedHashMap<String, DiscoveredPeer>()
        liveMap.values.forEach { merged[it.deviceId] = it }
        savedList.forEach { saved ->
            if (!merged.containsKey(saved.deviceId)) {
                merged[saved.deviceId] = DiscoveredPeer(
                    deviceId = saved.deviceId,
                    name = saved.name,
                    transport = saved.transport,
                    ipAddress = saved.ipAddress,
                    port = saved.port,
                    peerToken = saved.peerToken,
                    isTrusted = saved.isTrusted,
                    isOnline = false,
                    subtitle = if (saved.ipAddress.isNotBlank()) "${saved.ipAddress}:${saved.port} • Saved" else "Previously paired"
                )
            }
        }
        val filtered = merged.values
            .filter { peer ->
                val isDisplay = app.discoveryManager.isNonPhoneDisplayName(peer.name)
                val isOfflinePc = (peer.transport == PeerTransport.WEB_COMPANION || peer.deviceId.startsWith("web_")) &&
                    !peer.isOnline
                peer.transport != PeerTransport.BLUETOOTH && !isDisplay && !isOfflinePc
            }
            .sortedWith(
                compareByDescending<DiscoveredPeer> { it.isOnline }
                    .thenByDescending { it.transport != PeerTransport.WIFI_DIRECT }
                    .thenByDescending { it.isTrusted }
                    .thenBy { it.name.lowercase() }
            )

        // Collapse duplicate Wi-Fi Direct rows whose name matches (or is a substring of) an already-listed LAN/QR phone
        val deduped = mutableListOf<DiscoveredPeer>()
        filtered.forEach { candidate ->
            val candName = candidate.name.trim().lowercase()
            val isDuplicateP2p = candidate.transport == PeerTransport.WIFI_DIRECT &&
                candName.length >= 3 &&
                deduped.any { existing ->
                    val existingName = existing.name.trim().lowercase()
                    existing.transport != PeerTransport.WIFI_DIRECT &&
                        existing.transport != PeerTransport.WEB_COMPANION &&
                        (existingName == candName || existingName.contains(candName) || candName.contains(existingName))
                }
            if (!isDuplicateP2p) {
                deduped.add(candidate)
            }
        }
        deduped
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val transfers: StateFlow<List<TransferEntity>> = app.transferEngine.transfersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val throughputHistory: StateFlow<List<ThroughputPoint>> = app.transferEngine.throughputHistory

    val lastCompletedTimestampMs: StateFlow<Long> = app.transferEngine.lastCompletedTimestampMs

    val clipboardHistory: StateFlow<List<ClipboardEntity>> = app.clipboardSyncManager.historyFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val currentPhoneClip: StateFlow<String> = app.clipboardSyncManager.currentPhoneClip

    private val _wifiDirectPermissionGranted = MutableStateFlow(app.discoveryManager.hasWifiDirectPermission())
    val wifiDirectPermissionGranted: StateFlow<Boolean> = _wifiDirectPermissionGranted.asStateFlow()

    private val _bluetoothPermissionGranted = MutableStateFlow(app.discoveryManager.hasBluetoothConnectPermission())
    val bluetoothPermissionGranted: StateFlow<Boolean> = _bluetoothPermissionGranted.asStateFlow()

    private val _screenshotDetectedBanner = MutableStateFlow(false)
    val screenshotDetectedBanner: StateFlow<Boolean> = _screenshotDetectedBanner.asStateFlow()

    private val _pendingShareDraft = MutableStateFlow<PendingShareDraft?>(null)
    val pendingShareDraft: StateFlow<PendingShareDraft?> = _pendingShareDraft.asStateFlow()

    private val _showBrowserDropSheet = MutableStateFlow(false)
    val showBrowserDropSheet: StateFlow<Boolean> = _showBrowserDropSheet.asStateFlow()

    private val _preferInternetDropTab = MutableStateFlow(false)
    val preferInternetDropTab: StateFlow<Boolean> = _preferInternetDropTab.asStateFlow()

    private val _showRelaySetupSheet = MutableStateFlow(false)
    val showRelaySetupSheet: StateFlow<Boolean> = _showRelaySetupSheet.asStateFlow()

    private val _networkLinkState = MutableStateFlow(
        NetworkUtils.getNetworkLinkState(
            context = app,
            isLocalHotspotActive = app.localHotspotManager.state.value.isActive,
            isWifiDirectActive = app.discoveryManager.wifiDirectState.value.isGroupActive
        )
    )
    val networkLinkState: StateFlow<NetworkLinkState> = _networkLinkState.asStateFlow()

    private val _internetRelaySession = MutableStateFlow(InternetRelaySession())
    val internetRelaySession: StateFlow<InternetRelaySession> = _internetRelaySession.asStateFlow()
    private var internetRelayJob: Job? = null

    val sharedRelayLinks: StateFlow<List<SharedRelayLinkRecord>> = settings
        .map { parseSharedLinksJson(it.sharedRelayLinksJson) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _cacheReclaimableBytes = MutableStateFlow(0L)
    val cacheReclaimableBytes: StateFlow<Long> = _cacheReclaimableBytes.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private val _pendingLaunchAction = MutableStateFlow<PendingLaunchAction?>(null)
    val pendingLaunchAction: StateFlow<PendingLaunchAction?> = _pendingLaunchAction.asStateFlow()

    private val _receiveSheetMode = MutableStateFlow(ReceiveSheetMode.NONE)
    val receiveSheetMode: StateFlow<ReceiveSheetMode> = _receiveSheetMode.asStateFlow()

    private val _linkingWifiDirectPeerName = MutableStateFlow<String?>(null)
    val linkingWifiDirectPeerName: StateFlow<String?> = _linkingWifiDirectPeerName.asStateFlow()

    private val _wifiLinkAdvisor = MutableStateFlow(NetworkUtils.getWifiLinkAdvisor(app))
    val wifiLinkAdvisor: StateFlow<WifiLinkAdvisor> = _wifiLinkAdvisor.asStateFlow()

    private val _linkHealthMap = MutableStateFlow<Map<String, LinkHealthStatus>>(emptyMap())
    val linkHealthMap: StateFlow<Map<String, LinkHealthStatus>> = _linkHealthMap.asStateFlow()

    init {
        viewModelScope.launch {
            app.discoveryManager.purgeStaleAndDisplayPeers(serverState.value.connectedClientIps)
        }
        refreshNetworkLinkState()
        if (!_networkLinkState.value.isMobileDataOnly && _networkLinkState.value.canDirectLanConnect) {
            app.discoveryManager.startDiscovery(timeoutMs = 10_000L)
        }
        viewModelScope.launch {
            val initialSettings = app.settingsRepository.settingsFlow.first()
            if (initialSettings.customRelayUrl.isNotBlank() &&
                !ZeroLoginInternetRelay.isValidRelayBaseUrl(initialSettings.customRelayUrl)
            ) {
                app.settingsRepository.updateCustomRelayConfig("", initialSettings.customRelayToken)
            }
        }
        viewModelScope.launch {
            app.clipboardSyncManager.purgeExpiredEntries()
        }
        viewModelScope.launch {
            app.transferEngine.lastCompletedTimestampMs.drop(1).collect { ts ->
                if (ts > 0L) {
                    app.energyFeedback.playVictoryChime()
                }
            }
        }
    }

    fun openReceiveSheet(mode: ReceiveSheetMode = ReceiveSheetMode.NEARBY) {
        playTapTick()
        if (mode == ReceiveSheetMode.NEARBY) {
            ensureMobileReceiverRunning()
        }
        _receiveSheetMode.value = mode
    }

    fun dismissReceiveSheet() {
        _receiveSheetMode.value = ReceiveSheetMode.NONE
    }

    fun ensureMobileReceiverRunning() {
        if (!serverState.value.isRunning) {
            BeamBridgeForegroundService.startMobileReceiver(app)
        }
        app.bridgeServer.refreshLocalIp(preferHotspot = hotspotState.value.isActive || wifiDirectState.value.isGroupActive)
    }

    fun playTapTick() = app.energyFeedback.playTapTick()

    fun emitLaunchAction(action: PendingLaunchAction) {
        _pendingLaunchAction.value = action
    }

    fun consumeLaunchAction() {
        _pendingLaunchAction.value = null
    }

    fun syncClipboardOnFocus() {
        app.clipboardSyncManager.syncFromSystemClipboardOnFocus()
    }

    fun onScreenCapturedByUser() {
        _screenshotDetectedBanner.value = true
        emitMessage("Screenshot detected — tap 'Push Screenshot' in Clipboard to sync to PC!")
    }

    fun dismissScreenshotBanner() {
        _screenshotDetectedBanner.value = false
    }

    fun refreshPermissionStates() {
        val hasWifi = app.discoveryManager.hasWifiDirectPermission()
        val hasBt = app.discoveryManager.hasBluetoothConnectPermission()
        _wifiDirectPermissionGranted.value = hasWifi
        _bluetoothPermissionGranted.value = hasBt
        if (hasBt) app.discoveryManager.scanPairedBluetoothDevices()
        app.bridgeServer.refreshLocalIp(preferHotspot = app.localHotspotManager.state.value.isActive)
        app.ftpServer.refreshMetadata()
        refreshNetworkLinkState()
        if (_networkLinkState.value.isMobileDataOnly && isScanning.value) {
            app.discoveryManager.stopDiscovery()
        }
        refreshWifiLinkAdvisor()
        viewModelScope.launch { app.clipboardSyncManager.purgeExpiredEntries() }
    }

    fun refreshWifiLinkAdvisor() {
        _wifiLinkAdvisor.value = NetworkUtils.getWifiLinkAdvisor(app)
    }

    fun toggleScanning() {
        playTapTick()
        refreshNetworkLinkState()
        if (isScanning.value) {
            app.discoveryManager.stopDiscovery()
        } else if (_networkLinkState.value.isMobileDataOnly) {
            emitMessage("Paused on mobile data — turn on Wi-Fi or Hotspot to scan nearby")
        } else {
            app.discoveryManager.startDiscovery(timeoutMs = 10_000L)
        }
    }

    fun removePeer(peer: DiscoveredPeer) {
        playTapTick()
        viewModelScope.launch {
            app.discoveryManager.removePeer(peer.deviceId)
            emitMessage("Removed ${peer.name}")
        }
    }

    fun clearInactivePeers() {
        playTapTick()
        viewModelScope.launch {
            val activeIps = serverState.value.connectedClientIps
            val keptCount = app.discoveryManager.clearInactivePeers(activeIps)
            emitMessage(
                if (keptCount > 0) "Cleared nearby — kept $keptCount active connection(s)"
                else "Cleared nearby devices"
            )
        }
    }

    fun toggleBridgeServer(enable: Boolean) {
        playTapTick()
        if (enable) {
            BeamBridgeForegroundService.startPcBridge(app)
            refreshWifiLinkAdvisor()
            emitMessage("PC Bridge live — fresh secure Port & PIN active")
        } else {
            BeamBridgeForegroundService.stop(app)
            emitMessage("PC Bridge & local server stopped")
        }
    }

    fun refreshPcBridgeLink() {
        playTapTick()
        BeamBridgeForegroundService.rotatePcBridge(app)
        refreshWifiLinkAdvisor()
        emitMessage("PC Bridge link refreshed — new Port & PIN generated!")
    }

    fun disconnectAndLockPc(stopServer: Boolean = false) {
        playTapTick()
        if (stopServer) {
            app.bridgeServer.disconnectAllPcSessions()
            BeamBridgeForegroundService.stop(app)
            emitMessage("PC disconnected & Bridge turned off")
        } else {
            BeamBridgeForegroundService.rotatePcBridge(app)
            emitMessage("PC disconnected — Port & PIN rotated for safety")
        }
    }

    fun prepareShareForPcText(): String {
        if (!serverState.value.isPcBridgeActive) {
            BeamBridgeForegroundService.startPcBridge(app)
        }
        val s = serverState.value
        val oneClickUrl = app.bridgeServer.ensureFreshOnceToken()
        val directUrl = s.baseUrl
        val pin = settings.value.sessionPin
        return buildString {
            appendLine("ZapFox — Share for PC (1-Click Secure Link)")
            if (oneClickUrl.isNotBlank()) {
                appendLine("1-Click Auto-Connect (expires after 1 open): $oneClickUrl")
            }
            appendLine("Direct PC Link: $directUrl")
            append("Backup Session PIN: $pin")
        }
    }

    fun setPcIdleTimeoutMinutes(minutes: Int) {
        playTapTick()
        viewModelScope.launch {
            app.settingsRepository.setPcIdleTimeoutMinutes(minutes)
            val remSec = if (minutes <= 0) 0 else minutes * 60
            app.bridgeServer.recordPcActivity()
            app.bridgeServer.updatePcIdleRemainingSec(remSec)
            app.bridgeServer.broadcastEvent(
                "idle",
                """{"idleTimeoutMinutes":$minutes,"idleRemainingSec":$remSec}"""
            )
            val label = if (minutes <= 0) "PC Bridge Idle Auto-Lock turned Off"
            else "PC Bridge will auto-lock after $minutes min idle"
            emitMessage(label)
        }
    }

    fun setPcRotatePortOnSession(enabled: Boolean) {
        playTapTick()
        viewModelScope.launch {
            app.settingsRepository.setPcRotatePortOnSession(enabled)
            emitMessage(
                if (enabled) "Auto-rotate Port + PIN enabled for every PC session"
                else "Using fixed port ${settings.value.serverPort} (PIN still rotates)"
            )
        }
    }

    fun toggleWifiDirectGroup(enable: Boolean) {
        playTapTick()
        if (enable) {
            ensureMobileReceiverRunning()
            app.discoveryManager.createWifiDirectGroup { ok, msg ->
                emitMessage(msg)
                if (ok) {
                    viewModelScope.launch {
                        delay(700L)
                        refreshNetworkLinkState()
                    }
                }
            }
        } else {
            app.discoveryManager.removeWifiDirectGroup()
            refreshNetworkLinkState()
            emitMessage("Wi-Fi Direct Host stopped")
        }
    }

    fun cancelWifiDirectLinking() {
        playTapTick()
        _linkingWifiDirectPeerName.value = null
        app.discoveryManager.cancelWifiDirectConnect()
        emitMessage("Wi-Fi Direct linking cancelled")
    }

    fun respondToP2pOffer(offerId: String, accept: Boolean, trustSender: Boolean) {
        if (accept) app.energyFeedback.playBeamStart() else playTapTick()
        app.bridgeServer.respondToP2pOffer(offerId, accept, trustSender)
        emitMessage(
            if (accept) "Transfer accepted — receiving over local Wi-Fi"
            else "Incoming transfer declined"
        )
    }

    fun shareAppApkToFriend() {
        val ok = InviteHelper.shareApkViaSystemSheet(app)
        if (!ok) {
            emitMessage("Could not prepare ZapFox APK for sharing")
        }
    }

    fun ensureBridgeRunningForInvite() {
        ensureMobileReceiverRunning()
    }

    fun toggleLocalHotspot(enable: Boolean) {
        playTapTick()
        if (enable) {
            ensureMobileReceiverRunning()
            app.localHotspotManager.startLocalHotspot(
                onStarted = {
                    viewModelScope.launch {
                        delay(850L)
                        refreshNetworkLinkState()
                        app.ftpServer.refreshMetadata()
                        delay(1200L)
                        refreshNetworkLinkState()
                        app.ftpServer.refreshMetadata()
                    }
                    emitMessage("Offline Hotspot active — friends can scan Step 1 Wi-Fi QR, then Step 2 File QR!")
                },
                onFailed = { err ->
                    emitMessage(err)
                }
            )
        } else {
            app.localHotspotManager.stopLocalHotspot()
            viewModelScope.launch {
                delay(400L)
                refreshNetworkLinkState()
                app.ftpServer.refreshMetadata()
            }
            emitMessage("Offline Hotspot stopped")
        }
    }

    fun disconnectJoinedHotspot() {
        app.localHotspotManager.disconnectJoinedHotspot()
        app.bridgeServer.refreshLocalIp(preferHotspot = false)
        emitMessage("Disconnected from friend's Offline Hotspot")
    }

    fun connectFromScannedQr(
        payload: ScannedQrPayload,
        onPeerReadyForFilePicker: (DiscoveredPeer) -> Unit,
        onFtpScanned: (ScannedQrPayload.FtpServer) -> Unit = {}
    ) {
        when (payload) {
            is ScannedQrPayload.FtpServer -> {
                onFtpScanned(payload)
                connectFtpClient(
                    host = payload.host,
                    port = payload.port,
                    anonymous = payload.username.equals("anonymous", ignoreCase = true) && payload.password.isBlank(),
                    username = payload.username,
                    password = payload.password
                )
            }
            is ScannedQrPayload.BeamBridgePeer -> {
                viewModelScope.launch {
                    val subtitleSuffix = if (payload.hotspotSsid.isNotBlank()) "Hotspot QR" else "QR Paired"
                    val peer = app.discoveryManager.registerTrustedQrPeer(
                        host = payload.host,
                        port = payload.port,
                        pin = payload.pin,
                        deviceName = payload.deviceName,
                        subtitleSuffix = subtitleSuffix
                    )
                    val deliverOrPick: (DiscoveredPeer) -> Unit = { readyPeer ->
                        val draft = _pendingShareDraft.value
                        if (draft != null && draft.uris.isNotEmpty()) {
                            _pendingShareDraft.value = null
                            app.energyFeedback.playBeamStart()
                            enqueueFilesForTransfer(draft.uris, readyPeer, readyPeer.peerToken)
                        } else {
                            onPeerReadyForFilePicker(readyPeer)
                        }
                    }

                    if (payload.hotspotSsid.isNotBlank()) {
                        emitMessage("Joining ${payload.deviceName}'s Offline Hotspot…")
                        app.localHotspotManager.joinHotspot(
                            ssid = payload.hotspotSsid,
                            passphrase = payload.hotspotPassphrase
                        ) { connected, message ->
                            if (connected) {
                                emitMessage("Connected to ${peer.name}!")
                                deliverOrPick(peer)
                            } else {
                                emitMessage(message ?: "Could not join hotspot — connect to ${payload.hotspotSsid} manually")
                            }
                        }
                    } else {
                        emitMessage("Connected & trusted ${peer.name}!")
                        deliverOrPick(peer)
                    }
                }
            }
            is ScannedQrPayload.WifiHotspotOnly -> {
                emitMessage("Joining Wi-Fi hotspot \"${payload.ssid}\"…")
                app.localHotspotManager.joinHotspot(
                    ssid = payload.ssid,
                    passphrase = payload.passphrase
                ) { connected, message ->
                    emitMessage(
                        if (connected) "Joined \"${payload.ssid}\" — scan ZapFox Pair QR or pick friend on Home!"
                        else message ?: "Could not join \"${payload.ssid}\""
                    )
                }
            }
            is ScannedQrPayload.InternetRelayLink -> {
                downloadFromInternetRelayQr(payload.url, payload.displayLabel)
            }
            is ScannedQrPayload.Unsupported -> {
                emitMessage("Unrecognized QR code. Scan a ZapFox QR, FTP QR, Hotspot QR, or 4G/5G Link QR.")
            }
        }
    }

    fun rotateSessionPin() {
        viewModelScope.launch {
            val fresh = app.settingsRepository.rotateSessionPin()
            emitMessage("Session PIN rotated to $fresh")
        }
    }

    fun refreshNetworkLinkState() {
        val hotspotOn = hotspotState.value.isActive
        val p2pOn = wifiDirectState.value.isGroupActive
        _networkLinkState.value = NetworkUtils.getNetworkLinkState(
            context = app,
            isLocalHotspotActive = hotspotOn,
            isWifiDirectActive = p2pOn
        )
        app.bridgeServer.refreshLocalIp(preferHotspot = hotspotOn)
        refreshWifiLinkAdvisor()
    }

    // --- Friend Without App (Browser Drop + Mobile Data Auto-Hotspot + 4G/5G Internet Relay) ---

    fun openImageToQrForUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        createBrowserDropForUris(uris, preferInternetTab = true)
    }

    fun createBrowserDropForUris(
        uris: List<Uri>,
        stagedBatchZipPath: String = "",
        isBatchZip: Boolean = false,
        preferInternetTab: Boolean = false
    ) {
        if (uris.isEmpty()) return
        app.energyFeedback.playBeamStart()
        viewModelScope.launch {
            ensureMobileReceiverRunning()
            refreshNetworkLinkState()
            val files = withContext(Dispatchers.IO) {
                val stagedFile = stagedBatchZipPath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
                if (stagedFile != null) {
                    listOf(
                        BrowserDropFile(
                            uriString = Uri.fromFile(stagedFile).toString(),
                            fileName = stagedFile.name,
                            mimeType = "application/zip",
                            sizeBytes = stagedFile.length()
                        )
                    )
                } else {
                    uris.map { uri ->
                        runCatching {
                            app.contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                        val meta = CloudCryptoAndMedia.queryUriMeta(app, uri)
                        BrowserDropFile(
                            uriString = uri.toString(),
                            fileName = meta.fileName,
                            mimeType = meta.mimeType,
                            sizeBytes = meta.sizeBytes
                        )
                    }
                }
            }
            _preferInternetDropTab.value = preferInternetTab
            app.bridgeServer.registerBrowserDrop(files)
            _internetRelaySession.value = InternetRelaySession()
            _pendingShareDraft.value = null
            _showBrowserDropSheet.value = true
            val linkState = _networkLinkState.value
            if (preferInternetTab) {
                emitMessage("Tap Create Link & QR to turn your image into a scannable QR card")
            } else if (linkState.isMobileDataOnly) {
                emitMessage("On Mobile Data — tap Auto-Hotspot (0 MB) or 4G/5G Internet Link!")
            } else {
                emitMessage("No-App Browser QR ready — your friend can scan with their normal camera!")
            }
        }
    }

    fun openActiveBrowserDropSheet() {
        if (activeBrowserDrop.value != null || _internetRelaySession.value.phase != RelayUploadPhase.IDLE) {
            refreshNetworkLinkState()
            _showBrowserDropSheet.value = true
        }
    }

    fun dismissBrowserDropSheet() {
        _showBrowserDropSheet.value = false
    }

    fun stopBrowserDrop() {
        cancelInternetRelayUpload()
        _internetRelaySession.value = InternetRelaySession()
        _preferInternetDropTab.value = false
        app.bridgeServer.revokeBrowserDrop()
        _showBrowserDropSheet.value = false
        emitMessage("Drop link closed")
    }

    fun openRelaySetupSheet() {
        _showRelaySetupSheet.value = true
    }

    fun dismissRelaySetupSheet() {
        _showRelaySetupSheet.value = false
    }

    fun setBrowserDropPinEnabled(enabled: Boolean) {
        app.bridgeServer.setBrowserDropPinEnabled(enabled)
        emitMessage(if (enabled) "PIN lock enabled for this Drop link" else "PIN lock removed from Drop link")
    }

    fun regenerateBrowserDropPin() {
        app.bridgeServer.regenerateBrowserDropPin()
        emitMessage("Generated a fresh 4-digit Drop PIN")
    }

    fun startInternetRelayForActiveBrowserDrop(
        expiry: RelayExpiry = RelayExpiry.ONE_HOUR,
        burnAfterRead: Boolean = false,
        maxDownloads: Int = 0,
        senderNote: String = "",
        imageUploadSize: ImageUploadSize = ImageUploadSize.ORIGINAL
    ) {
        val drop = activeBrowserDrop.value ?: return
        val uris = drop.files.map { Uri.parse(it.uriString) }
        val singleLocalFile = if (drop.files.size == 1) {
            val u = Uri.parse(drop.files.first().uriString)
            if (u.scheme == "file" && !u.path.isNullOrBlank()) File(u.path!!).takeIf { it.exists() } else null
        } else null
        startInternetRelayForUris(
            uris = uris,
            expiry = expiry,
            stagedZipFile = singleLocalFile,
            isBatchZip = singleLocalFile != null && BatchFolderZipEngine.detectZapFoxBatchName(singleLocalFile) != null,
            pinCode = if (drop.pinEnabled) drop.pinCode else "",
            burnAfterRead = burnAfterRead || maxDownloads == 1,
            maxDownloads = maxDownloads,
            senderNote = senderNote,
            imageUploadSize = imageUploadSize
        )
    }

    fun startInternetRelayForUris(
        uris: List<Uri>,
        expiry: RelayExpiry = RelayExpiry.ONE_HOUR,
        stagedZipFile: File? = null,
        isBatchZip: Boolean = false,
        pinCode: String = "",
        burnAfterRead: Boolean = false,
        maxDownloads: Int = 0,
        senderNote: String = "",
        imageUploadSize: ImageUploadSize = ImageUploadSize.ORIGINAL
    ) {
        if (uris.isEmpty() && stagedZipFile == null) return
        internetRelayJob?.cancel()
        app.energyFeedback.playBeamStart()
        val originalSourceUriString = if (uris.size == 1) uris.first().toString() else ""
        internetRelayJob = viewModelScope.launch {
            var tempAutoZip: File? = null
            val tempResizedFiles = mutableListOf<File>()
            try {
                val uploadFile: File?
                val uploadUri: Uri?
                val displayName: String
                val totalBytes: Long
                val effectiveBatchZip: Boolean

                if (stagedZipFile != null && stagedZipFile.exists()) {
                    val maybeResized = if (imageUploadSize != ImageUploadSize.ORIGINAL &&
                        ImageResizeHelper.isImageFile(stagedZipFile.name)
                    ) {
                        withContext(Dispatchers.IO) {
                            ImageResizeHelper.resizeImageToTempFile(
                                context = app,
                                uri = Uri.fromFile(stagedZipFile),
                                originalName = stagedZipFile.name,
                                originalSizeBytes = stagedZipFile.length(),
                                preset = imageUploadSize
                            )
                        }
                    } else null
                    if (maybeResized != null) {
                        tempResizedFiles += maybeResized
                        uploadFile = maybeResized
                        uploadUri = null
                        displayName = stagedZipFile.name.substringBeforeLast('.') + ".jpg"
                        totalBytes = maybeResized.length()
                    } else {
                        uploadFile = stagedZipFile
                        uploadUri = null
                        displayName = stagedZipFile.name
                        totalBytes = stagedZipFile.length()
                    }
                    effectiveBatchZip = isBatchZip
                } else if (uris.size == 1) {
                    val uri = uris.first()
                    val meta = withContext(Dispatchers.IO) { CloudCryptoAndMedia.queryUriMeta(app, uri) }
                    val localFile = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) File(uri.path!!).takeIf { it.exists() } else null
                    val maybeResized = if (imageUploadSize != ImageUploadSize.ORIGINAL &&
                        ImageResizeHelper.isImageFile(meta.fileName, meta.mimeType)
                    ) {
                        _internetRelaySession.value = InternetRelaySession(
                            phase = RelayUploadPhase.PACKING,
                            fileName = "Resizing photo (${imageUploadSize.label})…",
                            expiry = expiry
                        )
                        withContext(Dispatchers.IO) {
                            ImageResizeHelper.resizeImageToTempFile(
                                context = app,
                                uri = uri,
                                originalName = meta.fileName,
                                originalSizeBytes = meta.sizeBytes,
                                preset = imageUploadSize
                            )
                        }
                    } else null
                    if (maybeResized != null) {
                        tempResizedFiles += maybeResized
                        uploadFile = maybeResized
                        uploadUri = null
                        displayName = meta.fileName.substringBeforeLast('.') + ".jpg"
                        totalBytes = maybeResized.length()
                    } else {
                        uploadFile = localFile
                        uploadUri = if (localFile == null) uri else null
                        displayName = meta.fileName
                        totalBytes = meta.sizeBytes
                    }
                    effectiveBatchZip = isBatchZip
                } else {
                    _internetRelaySession.value = InternetRelaySession(
                        phase = RelayUploadPhase.PACKING,
                        fileName = if (imageUploadSize != ImageUploadSize.ORIGINAL) {
                            "Optimizing & packing ${uris.size} files…"
                        } else {
                            "Packing ${uris.size} files into Smart ZIP…"
                        },
                        expiry = expiry
                    )
                    val batchItems = withContext(Dispatchers.IO) {
                        uris.map { uri ->
                            val (n, sz) = BatchFolderZipEngine.resolveFileMeta(app, uri)
                            if (imageUploadSize != ImageUploadSize.ORIGINAL && ImageResizeHelper.isImageFile(n)) {
                                val resized = ImageResizeHelper.resizeImageToTempFile(
                                    context = app,
                                    uri = uri,
                                    originalName = n,
                                    originalSizeBytes = sz,
                                    preset = imageUploadSize
                                )
                                if (resized != null) {
                                    tempResizedFiles += resized
                                    val cleanName = n.substringBeforeLast('.') + ".jpg"
                                    QueuedBatchItem.SingleFile(Uri.fromFile(resized), cleanName, resized.length())
                                } else {
                                    QueuedBatchItem.SingleFile(uri, n, sz)
                                }
                            } else {
                                QueuedBatchItem.SingleFile(uri, n, sz)
                            }
                        }
                    }
                    val zipRes = BatchFolderZipEngine.createSmartBatchZip(
                        context = app,
                        items = batchItems,
                        batchName = "ZapFox_${uris.size}_Files",
                        markAsFolderBatch = true
                    )
                    val zipped = zipRes.getOrElse { throw it }
                    tempAutoZip = zipped
                    uploadFile = zipped
                    uploadUri = null
                    displayName = zipped.name
                    totalBytes = zipped.length()
                    effectiveBatchZip = true
                }

                _internetRelaySession.value = InternetRelaySession(
                    phase = RelayUploadPhase.UPLOADING,
                    fileName = displayName,
                    totalBytes = totalBytes,
                    uploadedBytes = 0L,
                    expiry = expiry,
                    isBatchZip = effectiveBatchZip
                )

                val curSettings = settings.value
                val result = ZeroLoginInternetRelay.uploadFile(
                    context = app,
                    sourceFile = uploadFile,
                    sourceUri = uploadUri,
                    displayName = displayName,
                    totalBytes = totalBytes,
                    expiry = expiry,
                    isBatchZip = effectiveBatchZip,
                    customRelayUrl = curSettings.customRelayUrl,
                    customRelayToken = curSettings.customRelayToken,
                    senderName = curSettings.deviceName,
                    pinCode = pinCode,
                    burnAfterRead = burnAfterRead || maxDownloads == 1,
                    maxDownloads = maxDownloads,
                    senderNote = senderNote,
                    onStatus = { label ->
                        _internetRelaySession.value = _internetRelaySession.value.copy(
                            phase = RelayUploadPhase.UPLOADING,
                            statusLabel = label
                        )
                    },
                    onProgress = { uploaded, speed ->
                        _internetRelaySession.value = _internetRelaySession.value.copy(
                            phase = RelayUploadPhase.UPLOADING,
                            uploadedBytes = uploaded,
                            speedBytesPerSec = speed
                        )
                    }
                )

                result.fold(
                    onSuccess = { session ->
                        _internetRelaySession.value = session
                        saveSharedRelayLinkRecord(session, originalSourceUriString)
                        val label = if (session.isCustomBrandedPage) {
                            when {
                                session.maxDownloads == 1 || session.burnAfterRead -> "1-time ZapFox link ready!"
                                session.maxDownloads > 1 -> "ZapFox link ready (max ${session.maxDownloads}×)!"
                                else -> "Custom ad-free ZapFox page ready!"
                            }
                        } else {
                            "Ad-free direct link ready (${session.providerName})"
                        }
                        emitMessage(label)
                    },
                    onFailure = { err ->
                        _internetRelaySession.value = InternetRelaySession(
                            phase = RelayUploadPhase.FAILED,
                            fileName = displayName,
                            totalBytes = totalBytes,
                            expiry = expiry,
                            errorMessage = err.message ?: "Upload failed"
                        )
                        emitMessage(err.message ?: "4G/5G Internet upload failed")
                    }
                )
            } catch (ce: CancellationException) {
                _internetRelaySession.value = InternetRelaySession()
                throw ce
            } catch (e: Exception) {
                _internetRelaySession.value = InternetRelaySession(
                    phase = RelayUploadPhase.FAILED,
                    expiry = expiry,
                    errorMessage = e.message ?: "Could not prepare 4G/5G upload"
                )
                emitMessage(e.message ?: "Could not prepare 4G/5G upload")
            } finally {
                runCatching { tempAutoZip?.delete() }
                tempResizedFiles.forEach { runCatching { it.delete() } }
            }
        }
    }

    fun cancelInternetRelayUpload() {
        internetRelayJob?.cancel()
        internetRelayJob = null
        if (_internetRelaySession.value.phase == RelayUploadPhase.UPLOADING ||
            _internetRelaySession.value.phase == RelayUploadPhase.PACKING
        ) {
            _internetRelaySession.value = InternetRelaySession()
        }
    }

    fun resetInternetRelay() {
        cancelInternetRelayUpload()
        _internetRelaySession.value = InternetRelaySession()
    }

    fun downloadFromInternetRelayQr(url: String, displayLabel: String) {
        app.energyFeedback.playBeamStart()
        emitMessage("Downloading $displayLabel over 4G/5G Internet…")
        viewModelScope.launch {
            val res = ZeroLoginInternetRelay.downloadFromUrl(url, app.transferEngine)
            res.fold(
                onSuccess = { done ->
                    emitMessage("Saved ${done.fileName} to ${done.savedFolderLabel.ifBlank { "Downloads/ZapFox" }}")
                },
                onFailure = { err ->
                    emitMessage(err.message ?: "Download failed — link may have expired")
                }
            )
        }
    }

    fun updateCustomRelayConfig(url: String, token: String) {
        viewModelScope.launch {
            val trimmed = url.trim()
            if (trimmed.isNotBlank() && !ZeroLoginInternetRelay.isValidRelayBaseUrl(trimmed)) {
                emitMessage("Invalid Relay URL ignored — enter a valid https:// domain or leave blank")
                return@launch
            }
            val normalized = ZeroLoginInternetRelay.normalizeRelayBaseUrl(trimmed)
            app.settingsRepository.updateCustomRelayConfig(normalized, token)
            emitMessage(
                if (normalized.isBlank()) "Cleared custom relay (using direct ad-free fallbacks)"
                else "Saved custom ZapFox Relay URL"
            )
        }
    }

    fun testCustomRelay(rawUrl: String, onResult: (ok: Boolean, message: String) -> Unit) {
        testCustomRelayDetailed(rawUrl, onResult)
    }

    fun testCustomRelayDetailed(rawUrl: String, onResult: (ok: Boolean, message: String) -> Unit) {
        viewModelScope.launch {
            val res = ZeroLoginInternetRelay.testCustomRelayHealthDetails(rawUrl)
            res.fold(
                onSuccess = { info ->
                    val label = when {
                        info.supportsImagePreview -> "Connected • ${info.latencyMs} ms • Relay v${info.version.ifBlank { "4" }} (Image Preview ready)"
                        info.version.isNotBlank() -> "Connected • ${info.latencyMs} ms • Relay v${info.version} (Update script for image preview)"
                        else -> "Connected • ${info.latencyMs} ms"
                    }
                    onResult(true, label)
                },
                onFailure = { err ->
                    onResult(false, err.message ?: "Could not reach Relay")
                }
            )
        }
    }

    fun checkAllSharedLinksHealth(links: List<SharedRelayLinkRecord> = sharedRelayLinks.value) {
        if (links.isEmpty()) return
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            val initialMap = _linkHealthMap.value.toMutableMap()
            links.forEach { rec ->
                initialMap[rec.url] = if (rec.expiresAtMs in 1..now) {
                    LinkHealthStatus.EXPIRED
                } else {
                    LinkHealthStatus.CHECKING
                }
            }
            _linkHealthMap.value = initialMap.toMap()

            val results = links
                .filterNot { it.expiresAtMs in 1..now }
                .map { rec ->
                    async(Dispatchers.IO) {
                        rec.url to ZeroLoginInternetRelay.checkLinkStatus(rec.url)
                    }
                }
                .awaitAll()

            val updated = _linkHealthMap.value.toMutableMap()
            results.forEach { (url, status) -> updated[url] = status }
            _linkHealthMap.value = updated.toMap()
        }
    }

    fun reuploadSharedRelayLink(record: SharedRelayLinkRecord) {
        if (record.sourceUriString.isBlank()) {
            emitMessage("Original file link not available — share it again from Send")
            return
        }
        val uri = runCatching { Uri.parse(record.sourceUriString) }.getOrNull()
        if (uri == null) {
            emitMessage("Could not locate original file")
            return
        }
        viewModelScope.launch {
            val canRead = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { true } ?: false
                }.getOrDefault(false)
            }
            if (!canRead) {
                emitMessage("Original file was moved or deleted — pick it again from Send")
                return@launch
            }
            createBrowserDropForUris(listOf(uri))
            startInternetRelayForUris(
                uris = listOf(uri),
                burnAfterRead = record.burnAfterRead,
                maxDownloads = record.maxDownloads,
                senderNote = record.senderNote
            )
        }
    }

    private fun saveSharedRelayLinkRecord(session: InternetRelaySession, sourceUriString: String = "") {
        viewModelScope.launch {
            val current = parseSharedLinksJson(settings.value.sharedRelayLinksJson).toMutableList()
            val record = SharedRelayLinkRecord(
                id = session.remoteId.ifBlank { java.util.UUID.randomUUID().toString().take(10) },
                url = session.downloadUrl,
                fileName = session.fileName,
                sizeBytes = session.totalBytes,
                createdAtMs = System.currentTimeMillis(),
                expiresAtMs = session.expiresAtMs,
                providerName = session.providerName,
                isCustomBrandedPage = session.isCustomBrandedPage,
                pinCode = if (session.pinEnabled) session.pinCode else "",
                burnAfterRead = session.burnAfterRead,
                maxDownloads = session.maxDownloads,
                senderNote = session.senderNote,
                remoteId = session.remoteId,
                deleteToken = session.deleteToken,
                relayBaseUrl = session.relayBaseUrl,
                sourceUriString = sourceUriString
            )
            current.removeAll { it.url == record.url }
            current.add(0, record)
            app.settingsRepository.updateSharedLinksJson(serializeSharedLinks(current.take(50)))
            _linkHealthMap.value = _linkHealthMap.value + (record.url to LinkHealthStatus.LIVE)
        }
    }

    fun deleteSharedRelayLink(record: SharedRelayLinkRecord) {
        viewModelScope.launch {
            var remoteNote = ""
            if (record.canRemoteDelete) {
                val res = ZeroLoginInternetRelay.deleteRemoteRelayLink(
                    relayBaseUrl = record.relayBaseUrl,
                    remoteId = record.remoteId,
                    deleteToken = record.deleteToken,
                    uploadToken = settings.value.customRelayToken
                )
                remoteNote = if (res.isSuccess) " and deleted from server" else " locally (server delete failed)"
            }
            val updated = parseSharedLinksJson(settings.value.sharedRelayLinksJson)
                .filterNot { it.id == record.id && it.url == record.url }
            app.settingsRepository.updateSharedLinksJson(serializeSharedLinks(updated))
            if (_internetRelaySession.value.downloadUrl == record.url) {
                _internetRelaySession.value = InternetRelaySession()
            }
            emitMessage("Removed link$remoteNote")
        }
    }

    fun clearExpiredSharedLinks() {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val cur = parseSharedLinksJson(settings.value.sharedRelayLinksJson)
            val kept = cur.filter { it.expiresAtMs <= 0L || it.expiresAtMs > now }
            app.settingsRepository.updateSharedLinksJson(serializeSharedLinks(kept))
            emitMessage("Cleared ${cur.size - kept.size} expired link(s)")
        }
    }

    suspend fun exportSettingsBackupJson(): String = app.settingsRepository.exportSettingsBackupJson()

    fun importSettingsBackup(uri: Uri) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: throw IllegalStateException("Could not read selected backup file")
                    app.settingsRepository.importSettingsBackupJson(raw).getOrThrow()
                }
            }
            res.fold(
                onSuccess = { msg -> emitMessage(msg) },
                onFailure = { err -> emitMessage(err.message ?: "Import failed") }
            )
        }
    }

    fun exportSettingsBackup(uri: Uri) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val json = app.settingsRepository.exportSettingsBackupJson()
                    app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
                        ?: throw IllegalStateException("Could not write backup file")
                }
            }
            res.fold(
                onSuccess = { emitMessage("Exported ZapFox backup successfully") },
                onFailure = { err -> emitMessage(err.message ?: "Export failed") }
            )
        }
    }

    private fun parseSharedLinksJson(raw: String): List<SharedRelayLinkRecord> {
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url").trim()
                    if (url.isBlank()) continue
                    add(
                        SharedRelayLinkRecord(
                            id = o.optString("id"),
                            url = url,
                            fileName = o.optString("fileName").ifBlank { "Shared file" },
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            createdAtMs = o.optLong("createdAtMs", 0L),
                            expiresAtMs = o.optLong("expiresAtMs", 0L),
                            providerName = o.optString("providerName"),
                            isCustomBrandedPage = o.optBoolean("isCustomBrandedPage", false),
                            pinCode = o.optString("pinCode"),
                            burnAfterRead = o.optBoolean("burnAfterRead", false),
                            maxDownloads = o.optInt("maxDownloads", 0),
                            senderNote = o.optString("senderNote"),
                            remoteId = o.optString("remoteId"),
                            deleteToken = o.optString("deleteToken"),
                            relayBaseUrl = o.optString("relayBaseUrl"),
                            sourceUriString = o.optString("sourceUriString")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeSharedLinks(items: List<SharedRelayLinkRecord>): String {
        val arr = org.json.JSONArray()
        items.forEach { rec ->
            arr.put(
                org.json.JSONObject().apply {
                    put("id", rec.id)
                    put("url", rec.url)
                    put("fileName", rec.fileName)
                    put("sizeBytes", rec.sizeBytes)
                    put("createdAtMs", rec.createdAtMs)
                    put("expiresAtMs", rec.expiresAtMs)
                    put("providerName", rec.providerName)
                    put("isCustomBrandedPage", rec.isCustomBrandedPage)
                    put("pinCode", rec.pinCode)
                    put("burnAfterRead", rec.burnAfterRead)
                    put("maxDownloads", rec.maxDownloads)
                    put("senderNote", rec.senderNote)
                    put("remoteId", rec.remoteId)
                    put("deleteToken", rec.deleteToken)
                    put("relayBaseUrl", rec.relayBaseUrl)
                    put("sourceUriString", rec.sourceUriString)
                }
            )
        }
        return arr.toString()
    }

    private fun sendLocalBatchZipToMobilePeer(zipFile: File, peer: DiscoveredPeer, peerPin: String = "") {
        if (peer.httpBaseUrl.isBlank() && peer.transport == PeerTransport.WIFI_DIRECT) {
            _linkingWifiDirectPeerName.value = peer.name
            emitMessage("Linking Wi-Fi Direct with ${peer.name} for folder batch…")
            app.discoveryManager.connectWifiDirectPeer(
                peer = peer,
                onConnected = { resolvedPeer ->
                    _linkingWifiDirectPeerName.value = null
                    viewModelScope.launch {
                        app.transferEngine.enqueueOutboundLocalFile(
                            file = zipFile,
                            displayName = zipFile.name,
                            peerName = resolvedPeer.name,
                            peerAddress = resolvedPeer.httpBaseUrl,
                            peerToken = resolvedPeer.peerToken,
                            isBatchZip = true
                        )
                        emitMessage("Zapping folder batch ${zipFile.name} over Wi-Fi Direct!")
                    }
                },
                onFailed = { err ->
                    _linkingWifiDirectPeerName.value = null
                    emitMessage(err)
                }
            )
        } else if (peer.httpBaseUrl.isNotBlank()) {
            viewModelScope.launch {
                app.transferEngine.enqueueOutboundLocalFile(
                    file = zipFile,
                    displayName = zipFile.name,
                    peerName = peer.name,
                    peerAddress = peer.httpBaseUrl,
                    peerToken = peerPin.ifBlank { peer.peerToken },
                    isBatchZip = true
                )
                emitMessage("Zapping folder batch ${zipFile.name} to ${peer.name}!")
            }
        } else {
            emitMessage("${peer.name} has no active local link — use Auto-Hotspot QR or 4G/5G Internet Link.")
        }
    }

    // --- Direct Share & Draft Routing ---

    fun handleDirectShareFiles(uris: List<Uri>) {
        openShareDestinationForUris(uris, preferBrowserDropTab = false)
    }

    fun openShareDestinationForUris(uris: List<Uri>, preferBrowserDropTab: Boolean = false) {
        if (uris.isEmpty()) return
        refreshNetworkLinkState()
        viewModelScope.launch {
            val draft = withContext(Dispatchers.IO) {
                var totalBytes = 0L
                var hasImages = false
                var primaryName = "Selected File"
                uris.forEachIndexed { idx, uri ->
                    val meta = CloudCryptoAndMedia.queryUriMeta(app, uri)
                    if (idx == 0) primaryName = meta.fileName
                    totalBytes += meta.sizeBytes
                    if (meta.mimeType.startsWith("image/", ignoreCase = true)) {
                        hasImages = true
                    }
                }
                PendingShareDraft(
                    uris = uris,
                    primaryName = primaryName,
                    itemCount = uris.size,
                    totalBytes = totalBytes,
                    hasImages = hasImages,
                    preferBrowserDropTab = preferBrowserDropTab
                )
            }
            _pendingShareDraft.value = draft
        }
    }

    fun dismissPendingShareDraft() {
        _pendingShareDraft.value = null
    }

    fun sendPendingDraftToMobilePeer(peer: DiscoveredPeer, peerPin: String = "") {
        val draft = _pendingShareDraft.value ?: return
        _pendingShareDraft.value = null
        val stagedFile = draft.stagedBatchZipPath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
        if (stagedFile != null && draft.isBatchZip) {
            sendLocalBatchZipToMobilePeer(stagedFile, peer, peerPin)
        } else {
            sendUrisToMobilePeer(draft.uris, peer, peerPin)
        }
    }

    fun sendPendingDraftViaBrowserDrop() {
        val draft = _pendingShareDraft.value ?: return
        createBrowserDropForUris(
            uris = draft.uris,
            stagedBatchZipPath = draft.stagedBatchZipPath,
            isBatchZip = draft.isBatchZip
        )
    }

    fun sendPendingDraftViaInternetRelay(expiry: RelayExpiry = RelayExpiry.ONE_HOUR) {
        val draft = _pendingShareDraft.value ?: return
        val stagedFile = draft.stagedBatchZipPath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
        // Register local Browser Drop metadata too so BrowserDropSheet opens cleanly in 4G/5G Internet Relay view!
        createBrowserDropForUris(
            uris = draft.uris,
            stagedBatchZipPath = draft.stagedBatchZipPath,
            isBatchZip = draft.isBatchZip
        )
        startInternetRelayForUris(
            uris = draft.uris,
            expiry = expiry,
            stagedZipFile = stagedFile,
            isBatchZip = draft.isBatchZip
        )
    }

    fun sendUrisToMobilePeer(uris: List<Uri>, peer: DiscoveredPeer, peerPin: String = "") {
        if (uris.isEmpty()) return
        app.energyFeedback.playBeamStart()

        if (peer.httpBaseUrl.isBlank() && peer.transport == PeerTransport.WIFI_DIRECT) {
            _linkingWifiDirectPeerName.value = peer.name
            emitMessage("Linking Wi-Fi Direct with ${peer.name}…")
            app.discoveryManager.connectWifiDirectPeer(
                peer = peer,
                onConnected = { resolvedPeer ->
                    _linkingWifiDirectPeerName.value = null
                    emitMessage("Wi-Fi Direct linked — zapping ${uris.size} file(s) to ${resolvedPeer.name}!")
                    enqueueFilesForTransfer(uris, resolvedPeer, resolvedPeer.peerToken)
                },
                onFailed = { err ->
                    _linkingWifiDirectPeerName.value = null
                    emitMessage(err)
                }
            )
        } else {
            enqueueFilesForTransfer(uris, peer, peerPin)
        }
    }

    fun sendPendingDraftToPc() {
        val draft = _pendingShareDraft.value ?: return
        _pendingShareDraft.value = null
        app.energyFeedback.playBeamStart()
        viewModelScope.launch {
            if (!serverState.value.isPcBridgeActive) {
                BeamBridgeForegroundService.startPcBridge(app)
            }
            val stagedFile = draft.stagedBatchZipPath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
            if (stagedFile != null && draft.isBatchZip) {
                app.transferEngine.enqueueOutboundLocalFile(
                    file = stagedFile,
                    displayName = stagedFile.name,
                    peerName = "PC Companion (Auto-Download)",
                    peerAddress = "",
                    peerToken = "",
                    isBatchZip = true
                )
                emitMessage("PC Bridge started — folder ZIP ready for PC Companion")
            } else {
                val created = app.transferEngine.enqueueOutboundUris(
                    uris = draft.uris,
                    peerName = "PC Companion (Auto-Download)",
                    peerAddress = "",
                    peerToken = ""
                )
                emitMessage("PC Bridge started — zapping ${created.size} file(s) to PC Companion")
            }
        }
    }

    // --- Built-in Pure-Kotlin FTP Server & Client ---

    fun toggleFtpServer(enable: Boolean) {
        playTapTick()
        if (enable) {
            refreshNetworkLinkState()
            BeamBridgeForegroundService.startFtpServer(app)
            viewModelScope.launch {
                delay(380L)
                val st = ftpServerState.value
                if (st.isRunning) {
                    emitMessage("Browser File Manager & FTP live at ${st.webBrowserUrl}")
                } else if (!st.lastError.isNullOrBlank()) {
                    emitMessage("FTP failed to start: ${st.lastError}")
                }
            }
        } else {
            BeamBridgeForegroundService.stopFtpServer(app)
            emitMessage("FTP Server & Browser File Manager stopped")
        }
    }

    fun updateFtpServerSettings(
        port: Int? = null,
        anonymous: Boolean? = null,
        username: String? = null,
        password: String? = null,
        readOnly: Boolean? = null
    ) {
        viewModelScope.launch {
            app.settingsRepository.updateFtpConfig(
                port = port,
                anonymous = anonymous,
                username = username,
                password = password,
                readOnly = readOnly
            )
            if (anonymous != null || username != null || password != null) {
                app.bridgeServer.clearFtpWebSessions()
            }
            delay(80L)
            app.ftpServer.refreshMetadata()
            if (port != null && ftpServerState.value.isRunning && port != ftpServerState.value.port) {
                BeamBridgeForegroundService.startFtpServer(app)
            }
        }
    }

    fun setFtpCustomFolderTree(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrDefault("")
            val label = docId.substringAfter(':', docId).substringAfterLast('/').ifBlank { "Selected Phone Folder" }
            app.settingsRepository.updateFtpFolder(treeUri.toString(), label)
            delay(80L)
            app.ftpServer.refreshMetadata()
            emitMessage("FTP Server folder set to \"$label\"")
        }
    }

    fun resetFtpFolderToDefault() {
        viewModelScope.launch {
            app.settingsRepository.updateFtpFolder("", "ZapFox FTP Folder")
            delay(80L)
            app.ftpServer.refreshMetadata()
            emitMessage("Switched FTP Server back to ZapFox FTP Folder")
        }
    }

    fun addFilesToDefaultFtpFolder(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val added = app.ftpServer.addUrisToDefaultFolder(uris)
            emitMessage("Added $added file(s) to ZapFox FTP Folder")
        }
    }

    fun connectFtpClient(
        host: String,
        port: Int,
        anonymous: Boolean,
        username: String,
        password: String
    ) {
        viewModelScope.launch {
            val res = app.ftpClient.connect(
                host = host,
                port = port,
                username = if (anonymous) "anonymous" else username,
                password = if (anonymous) "" else password
            )
            res.fold(
                onSuccess = { emitMessage("Connected to FTP $host:$port") },
                onFailure = { err -> emitMessage(err.message ?: "FTP connection failed") }
            )
        }
    }

    fun disconnectFtpClient() {
        viewModelScope.launch {
            app.ftpClient.disconnect()
            emitMessage("Disconnected from FTP server")
        }
    }

    fun ftpNavigateTo(path: String) {
        viewModelScope.launch { app.ftpClient.navigateTo(path) }
    }

    fun ftpNavigateUp() {
        viewModelScope.launch { app.ftpClient.navigateUp() }
    }

    fun ftpRefreshDir() {
        viewModelScope.launch { app.ftpClient.refresh() }
    }

    fun ftpMakeDirectory(name: String) {
        viewModelScope.launch {
            val res = app.ftpClient.makeDirectory(name)
            res.fold(
                onSuccess = { emitMessage("Created folder \"$name\"") },
                onFailure = { err -> emitMessage(err.message ?: "Could not create folder") }
            )
        }
    }

    fun ftpDeleteItem(item: FtpRemoteItem) {
        viewModelScope.launch {
            val res = app.ftpClient.deleteItem(item)
            res.fold(
                onSuccess = { emitMessage("Deleted ${item.name}") },
                onFailure = { err -> emitMessage(err.message ?: "Could not delete ${item.name}") }
            )
        }
    }

    fun ftpRenameItem(item: FtpRemoteItem, newName: String) {
        viewModelScope.launch {
            val res = app.ftpClient.renameItem(item, newName)
            res.fold(
                onSuccess = { emitMessage("Renamed to $newName") },
                onFailure = { err -> emitMessage(err.message ?: "Could not rename ${item.name}") }
            )
        }
    }

    fun ftpDownloadItem(item: FtpRemoteItem) {
        app.energyFeedback.playBeamStart()
        viewModelScope.launch {
            val res = app.ftpClient.downloadFile(item)
            res.fold(
                onSuccess = { folder -> emitMessage("Downloaded ${item.name} to $folder") },
                onFailure = { err -> emitMessage(err.message ?: "FTP download failed") }
            )
        }
    }

    fun ftpUploadUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        app.energyFeedback.playBeamStart()
        viewModelScope.launch {
            val res = app.ftpClient.uploadUris(uris)
            res.fold(
                onSuccess = { count ->
                    app.energyFeedback.playVictoryChime()
                    emitMessage("Uploaded $count file(s) to FTP server")
                },
                onFailure = { err -> emitMessage(err.message ?: "FTP upload failed") }
            )
        }
    }

    fun saveFtpBookmark(label: String, host: String, port: Int, anonymous: Boolean, username: String, password: String) {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return
        viewModelScope.launch {
            val current = ftpBookmarks.value.toMutableList()
            val id = "${cleanHost}_$port"
            current.removeAll { it.id == id }
            current.add(
                0,
                FtpBookmark(
                    id = id,
                    label = label.trim().ifBlank { "$cleanHost:$port" },
                    host = cleanHost,
                    port = port.coerceIn(1, 65535),
                    anonymous = anonymous,
                    username = if (anonymous) "anonymous" else username,
                    password = if (anonymous) "" else password
                )
            )
            app.settingsRepository.updateFtpBookmarksJson(FtpBookmark.toJsonList(current.take(20)))
            emitMessage("Saved FTP bookmark for $cleanHost:$port")
        }
    }

    fun deleteFtpBookmark(id: String) {
        viewModelScope.launch {
            val updated = ftpBookmarks.value.filterNot { it.id == id }
            app.settingsRepository.updateFtpBookmarksJson(FtpBookmark.toJsonList(updated))
        }
    }

    fun handleDirectShareText(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            if (!serverState.value.isPcBridgeActive) {
                BeamBridgeForegroundService.startPcBridge(app)
            }
            app.clipboardSyncManager.pushTextToPc(clean)
            emitMessage("Shared text synced to clipboard")
        }
    }

    fun notifyUser(msg: String) {
        emitMessage(msg)
    }

    fun enqueueFilesForTransfer(
        uris: List<Uri>,
        peer: DiscoveredPeer? = null,
        peerPin: String = ""
    ) {
        if (uris.isEmpty()) return
        if (peer != null && peer.httpBaseUrl.isBlank()) {
            if (peer.transport == PeerTransport.WIFI_DIRECT) {
                sendUrisToMobilePeer(uris, peer, peerPin)
            } else {
                emitMessage("${peer.name} has no active local address — scan their QR or use No-App Browser Drop.")
            }
            return
        }
        app.energyFeedback.playBeamStart()
        viewModelScope.launch {
            val targetName = peer?.name ?: "PC Companion (Auto-Download)"
            val targetAddr = peer?.httpBaseUrl.orEmpty()
            val resolvedToken = peerPin.ifBlank { peer?.peerToken.orEmpty() }
            val created = app.transferEngine.enqueueOutboundUris(
                uris = uris,
                peerName = targetName,
                peerAddress = targetAddr,
                peerToken = resolvedToken
            )
            if (peer == null && !serverState.value.isPcBridgeActive) {
                BeamBridgeForegroundService.startPcBridge(app)
            }
            emitMessage("Zapping ${created.size} file(s) to $targetName")
        }
    }

    fun pauseTransfer(transferId: String) {
        viewModelScope.launch {
            app.transferEngine.pauseTransfer(transferId)
            emitMessage("Transfer paused — verified chunks saved")
        }
    }

    fun resumeTransfer(transferId: String, peerToken: String = "") {
        viewModelScope.launch {
            app.transferEngine.resumeTransfer(transferId, peerToken)
            emitMessage("Resuming from last verified chunk")
        }
    }

    fun cancelTransfer(transferId: String) {
        viewModelScope.launch {
            app.transferEngine.cancelAndRemove(transferId)
        }
    }

    fun clearCompletedTransfers() {
        viewModelScope.launch {
            app.transferEngine.clearCompleted()
            emitMessage("Cleared completed transfers")
        }
    }

    fun retryAllFailedTransfers() {
        val retryable = transfers.value.filter {
            it.status == com.example.data.db.TransferStatus.INTERRUPTED ||
                it.status == com.example.data.db.TransferStatus.PAUSED ||
                it.status == com.example.data.db.TransferStatus.FAILED
        }
        if (retryable.isEmpty()) {
            emitMessage("No paused or failed transfers to retry")
            return
        }
        viewModelScope.launch {
            retryable.forEach { entity ->
                app.transferEngine.resumeTransfer(entity.transferId, "")
            }
            emitMessage("Retrying ${retryable.size} transfer(s) from last verified chunk")
        }
    }

    fun togglePeerTrusted(peer: DiscoveredPeer) {
        viewModelScope.launch {
            app.discoveryManager.toggleTrusted(peer)
            emitMessage(if (peer.isTrusted) "Removed ${peer.name} from trusted peers" else "Trusted ${peer.name}")
        }
    }

    fun pushCurrentPhoneClipboard() {
        viewModelScope.launch {
            if (!serverState.value.isPcBridgeActive) {
                BeamBridgeForegroundService.startPcBridge(app)
            }
            val pushed = app.clipboardSyncManager.pushCurrentPhoneClipboardNow()
            emitMessage(if (pushed) "Phone clipboard synced to PC" else "System clipboard is empty")
        }
    }

    fun pushCustomClipboardText(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch {
            if (!serverState.value.isPcBridgeActive) {
                BeamBridgeForegroundService.startPcBridge(app)
            }
            app.clipboardSyncManager.pushTextToPc(text)
            emitMessage("Clip synced to PC")
        }
    }

    fun pushImageUriToClipboard(uri: Uri, label: String = "Screenshot / Image") {
        viewModelScope.launch {
            if (!serverState.value.isPcBridgeActive) {
                BeamBridgeForegroundService.startPcBridge(app)
            }
            _screenshotDetectedBanner.value = false
            val ok = app.clipboardSyncManager.pushImageUriToPc(uri, label)
            emitMessage(if (ok) "Image synced straight to PC clipboard!" else "Image too large (max 16 MB) or unreadable")
        }
    }

    fun copyClipLocally(content: String) {
        app.clipboardSyncManager.copyToSystemClipboard(content)
        emitMessage("Copied to phone clipboard")
    }

    fun copyClipEntry(entry: ClipboardEntity) {
        app.clipboardSyncManager.copyEntryToSystemClipboard(entry)
        emitMessage(
            if (entry.type == ClipboardType.IMAGE) "Image copied to phone clipboard — ready to paste"
            else "Copied to phone clipboard"
        )
    }

    fun pushClipEntryToPc(entry: ClipboardEntity) {
        viewModelScope.launch {
            if (!serverState.value.isPcBridgeActive) {
                BeamBridgeForegroundService.startPcBridge(app)
            }
            val ok = app.clipboardSyncManager.pushExistingEntryToPc(entry)
            emitMessage(if (ok) "Synced to PC clipboard" else "Could not push clip")
        }
    }

    fun saveClipImageToGallery(entry: ClipboardEntity) {
        viewModelScope.launch {
            val ok = app.clipboardSyncManager.saveImageEntryToGallery(entry)
            emitMessage(if (ok) "Saved to Pictures/ZapFox" else "Could not save image")
        }
    }

    fun togglePinClip(entry: ClipboardEntity) {
        viewModelScope.launch {
            app.clipboardSyncManager.togglePin(entry)
            app.bridgeServer.broadcastEvent("clipboard", """{"updated":true}""")
            emitMessage(if (!entry.isPinned) "Pinned — kept forever" else "Unpinned — follows validity timer")
        }
    }

    fun deleteClip(id: Long) {
        viewModelScope.launch {
            app.clipboardSyncManager.deleteEntry(id)
            app.bridgeServer.broadcastEvent("clipboard", """{"updated":true}""")
        }
    }

    fun clearUnpinnedClips() {
        viewModelScope.launch {
            app.clipboardSyncManager.clearUnpinned()
            app.bridgeServer.broadcastEvent("clipboard", """{"updated":true}""")
            emitMessage("Cleared unpinned clips (pinned kept safe)")
        }
    }

    fun clearAllClips() {
        viewModelScope.launch {
            app.clipboardSyncManager.clearAll()
            app.bridgeServer.broadcastEvent("clipboard", """{"updated":true}""")
            emitMessage("Cleared entire clipboard history")
        }
    }

    fun setClipboardValidityHours(hours: Int) {
        viewModelScope.launch {
            app.settingsRepository.setClipboardValidityHours(hours)
            app.clipboardSyncManager.applyValidityToUnpinned()
            app.bridgeServer.broadcastEvent("clipboard", """{"updated":true}""")
            emitMessage("Unpinned clipboard validity set to ${FormatUtils.validityLabel(hours)}")
        }
    }

    fun updateDeviceName(name: String) {
        viewModelScope.launch { app.settingsRepository.updateDeviceName(name) }
    }

    fun updateServerPort(port: Int) {
        viewModelScope.launch { app.settingsRepository.updateServerPort(port) }
    }

    fun setClipboardAutoSync(enabled: Boolean) {
        viewModelScope.launch { app.settingsRepository.setClipboardAutoSync(enabled) }
    }

    fun setAutoAcceptTrusted(enabled: Boolean) {
        viewModelScope.launch { app.settingsRepository.setAutoAcceptTrusted(enabled) }
    }

    fun setSoundHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.setSoundHapticsEnabled(enabled)
            if (enabled) app.energyFeedback.playTapTick()
        }
    }

    fun setFtpIdleTimeoutMinutes(minutes: Int) {
        viewModelScope.launch {
            app.settingsRepository.setFtpIdleTimeoutMinutes(minutes)
            app.ftpServer.recordActivity()
            emitMessage(
                if (minutes > 0) "FTP idle auto-stop set to ${minutes}m"
                else "FTP idle auto-stop turned off"
            )
        }
    }

    fun setAutoCleanupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.setAutoCleanupEnabled(enabled)
            emitMessage(if (enabled) "Auto-cleanup enabled for old temp cache" else "Auto-cleanup paused")
        }
    }

    fun refreshCacheReclaimableBytes() {
        viewModelScope.launch(Dispatchers.IO) {
            val protected = CacheCleanupManager.collectProtectedTargets(transfers.value)
            val bytes = CacheCleanupManager.calculateReclaimableBytes(
                context = app,
                protectedBatchPaths = protected.batchPaths,
                protectedPartialNames = protected.partialNames
            )
            _cacheReclaimableBytes.value = bytes
        }
    }

    fun cleanTempCacheNow() {
        viewModelScope.launch(Dispatchers.IO) {
            val protected = CacheCleanupManager.collectProtectedTargets(transfers.value)
            val report = CacheCleanupManager.runCleanup(
                context = app,
                protectedBatchPaths = protected.batchPaths,
                protectedPartialNames = protected.partialNames,
                maxBatchAgeMs = 0L,
                maxInviteAgeMs = 0L,
                maxPartialAgeMs = 0L
            )
            app.clipboardSyncManager.purgeExpiredEntries()
            val remaining = CacheCleanupManager.calculateReclaimableBytes(
                context = app,
                protectedBatchPaths = protected.batchPaths,
                protectedPartialNames = protected.partialNames
            )
            _cacheReclaimableBytes.value = remaining
            if (report.filesRemoved > 0) {
                emitMessage("Cleaned ${report.filesRemoved} temp file(s) • freed ${FormatUtils.formatBytes(report.bytesFreed)}")
            } else {
                emitMessage("Temp cache is already clean")
            }
        }
    }

    fun setActiveCompanion(companion: ShonenCompanion) {
        playTapTick()
        viewModelScope.launch {
            app.settingsRepository.setActiveCompanion(companion)
            val payload = JSONObject().apply {
                put("id", companion.id)
                put("heroName", companion.heroName)
                put("archetypeTitle", companion.archetypeTitle)
                put("primaryHex", companion.primaryHex)
                put("secondaryHex", companion.secondaryHex)
            }.toString()
            app.bridgeServer.broadcastEvent("companion", payload)
            emitMessage("Accent color set to ${companion.heroName}")
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        playTapTick()
        viewModelScope.launch { app.settingsRepository.setThemeMode(mode) }
    }

    fun setChunkSizeMb(mb: Int) {
        viewModelScope.launch {
            app.settingsRepository.setChunkSizeMb(mb)
            val msg = if (mb <= 0) {
                "Smart Auto zero-lag chunking enabled"
            } else {
                "Streaming slice size set to $mb MB (Keep-Alive)"
            }
            emitMessage(msg)
        }
    }

    fun setParallelStreams(lanes: Int) {
        viewModelScope.launch {
            app.settingsRepository.setParallelStreams(lanes)
            val label = when {
                lanes >= 12 -> "Ultra-Turbo 12-Lane LAN engine enabled!"
                lanes >= 6 -> "Gigabit Turbo enabled ($lanes lanes)"
                lanes > 1 -> "Parallel multi-stream enabled ($lanes lanes)"
                else -> "Single-stream mode enabled"
            }
            emitMessage(label)
        }
    }

    private fun emitMessage(msg: String) {
        _snackbarEvents.tryEmit(msg)
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return BeamBridgeViewModel(application) as T
        }
    }
}
