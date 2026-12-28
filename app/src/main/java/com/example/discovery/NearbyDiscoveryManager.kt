package com.example.discovery

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.data.db.PeerDao
import com.example.data.db.PeerEntity
import com.example.data.db.PeerTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class DiscoveredPeer(
    val deviceId: String,
    val name: String,
    val transport: String,
    val ipAddress: String = "",
    val port: Int = 8765,
    val peerToken: String = "",
    val p2pDeviceAddress: String = "",
    val isTrusted: Boolean = false,
    val isOnline: Boolean = true,
    val subtitle: String = ""
) {
    val httpBaseUrl: String
        get() = if (ipAddress.isNotBlank()) "http://$ipAddress:$port" else ""
}

data class WifiDirectState(
    val isGroupActive: Boolean = false,
    val isGroupOwner: Boolean = false,
    val isConnecting: Boolean = false,
    val groupOwnerIp: String = "",
    val groupSsid: String = "",
    val groupPassphrase: String = "",
    val connectedPeerName: String = "",
    val statusMessage: String = ""
)

class NearbyDiscoveryManager(
    private val context: Context,
    private val peerDao: PeerDao
) {
    companion object {
        const val NSD_SERVICE_TYPE = "_zapfox._tcp."
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiP2pManager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _livePeers = MutableStateFlow<Map<String, DiscoveredPeer>>(emptyMap())
    val livePeers: StateFlow<Map<String, DiscoveredPeer>> = _livePeers.asStateFlow()

    private val _wifiDirectState = MutableStateFlow(WifiDirectState())
    val wifiDirectState: StateFlow<WifiDirectState> = _wifiDirectState.asStateFlow()

    val savedPeersFlow = peerDao.observeAll()

    private var nsdDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var nsdRegistrationListener: NsdManager.RegistrationListener? = null
    private var registeredServiceName: String? = null
    private var p2pChannel: WifiP2pManager.Channel? = null
    private var p2pReceiverRegistered = false
    private var pendingP2pConnectTarget: DiscoveredPeer? = null
    private var pendingP2pOnConnected: ((DiscoveredPeer) -> Unit)? = null
    private var pendingP2pOnFailed: ((String) -> Unit)? = null
    private var p2pConnectTimeoutJob: kotlinx.coroutines.Job? = null
    private var discoveryTimeoutJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var suppressBluetoothUntilScan = false

    fun isNonPhoneDisplayName(name: String, primaryDeviceType: String = ""): Boolean {
        // WPS Primary Device Type categories: 7 = Displays (TVs/Monitors), 8 = Multimedia/STB, 3 = Printers
        if (primaryDeviceType.startsWith("7-") ||
            primaryDeviceType.startsWith("8-") ||
            primaryDeviceType.startsWith("3-")
        ) return true
        val lower = name.trim().lowercase()
        val blockedKeywords = listOf(
            "webos", "smart tv", " tv", "tv ", "tv]", "[lg]", "bravia", "chromecast",
            "firetv", "fire tv", "roku", "android tv", "tizen", "samsung tv", "lg tv",
            "sony tv", "oled", "projector", "printer", "epson", "hp laser", "deskjet",
            "officejet", "canon", "brother"
        )
        return blockedKeywords.any { lower.contains(it) } || lower == "tv"
    }

    private fun isNonPhoneDisplayDevice(dev: WifiP2pDevice): Boolean {
        return isNonPhoneDisplayName(dev.deviceName.orEmpty(), dev.primaryDeviceType.orEmpty())
    }

    private val p2pReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val mgr = wifiP2pManager ?: return
            val ch = p2pChannel ?: return
            if (!hasWifiDirectPermission()) return

            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    runCatching {
                        mgr.requestPeers(ch) { peerList ->
                            for (dev: WifiP2pDevice in peerList.deviceList) {
                                if (isNonPhoneDisplayDevice(dev)) continue
                                val id = "p2p_${dev.deviceAddress}"
                                addOrUpdatePeer(
                                    DiscoveredPeer(
                                        deviceId = id,
                                        name = dev.deviceName.ifBlank { "Wi-Fi Direct Phone" },
                                        transport = PeerTransport.WIFI_DIRECT,
                                        p2pDeviceAddress = dev.deviceAddress,
                                        isOnline = true,
                                        subtitle = "Wi-Fi Direct • Works across different Wi-Fi"
                                    )
                                )
                            }
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    runCatching {
                        mgr.requestConnectionInfo(ch) { info ->
                            if (info != null && info.groupFormed) {
                                val ownerIp = info.groupOwnerAddress?.hostAddress.orEmpty()
                                val target = pendingP2pConnectTarget
                                val callback = pendingP2pOnConnected
                                _wifiDirectState.value = _wifiDirectState.value.copy(
                                    isGroupActive = true,
                                    isGroupOwner = info.isGroupOwner,
                                    isConnecting = false,
                                    groupOwnerIp = ownerIp,
                                    connectedPeerName = target?.name ?: _wifiDirectState.value.connectedPeerName,
                                    statusMessage = if (info.isGroupOwner) {
                                        "Wi-Fi Direct Host active ($ownerIp)"
                                    } else {
                                        "Connected via Wi-Fi Direct ($ownerIp)"
                                    }
                                )
                                if (ownerIp.isNotBlank() && !info.isGroupOwner) {
                                    val resolvedPeer = DiscoveredPeer(
                                        deviceId = target?.deviceId ?: "p2p_host_$ownerIp",
                                        name = target?.name ?: "Wi-Fi Direct Peer",
                                        transport = PeerTransport.WIFI_DIRECT,
                                        ipAddress = ownerIp,
                                        port = target?.port ?: 8765,
                                        p2pDeviceAddress = target?.p2pDeviceAddress.orEmpty(),
                                        isOnline = true,
                                        subtitle = "Wi-Fi Direct Linked • $ownerIp"
                                    )
                                    addOrUpdatePeer(resolvedPeer)
                                    p2pConnectTimeoutJob?.cancel()
                                    p2pConnectTimeoutJob = null
                                    pendingP2pConnectTarget = null
                                    pendingP2pOnConnected = null
                                    pendingP2pOnFailed = null
                                    callback?.invoke(resolvedPeer)
                                }
                                mgr.requestGroupInfo(ch) { group ->
                                    if (group != null) {
                                        _wifiDirectState.value = _wifiDirectState.value.copy(
                                            groupSsid = group.networkName.orEmpty(),
                                            groupPassphrase = group.passphrase.orEmpty(),
                                            connectedPeerName = group.clientList?.firstOrNull()?.deviceName
                                                ?: _wifiDirectState.value.connectedPeerName
                                        )
                                    }
                                }
                            } else {
                                _wifiDirectState.value = _wifiDirectState.value.copy(
                                    isGroupActive = false,
                                    isGroupOwner = false,
                                    isConnecting = false,
                                    groupOwnerIp = "",
                                    groupSsid = "",
                                    groupPassphrase = "",
                                    connectedPeerName = "",
                                    statusMessage = ""
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun hasWifiDirectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun createWifiDirectGroup(onResult: (Boolean, String) -> Unit) {
        val mgr = wifiP2pManager
        if (mgr == null) {
            onResult(false, "Wi-Fi Direct hardware is unavailable on this device.")
            return
        }
        if (!hasWifiDirectPermission()) {
            onResult(false, "Grant Nearby Wi-Fi permission to host a Wi-Fi Direct group.")
            return
        }
        ensureP2pInitialized()
        val ch = p2pChannel ?: run {
            onResult(false, "Could not initialize Wi-Fi Direct channel.")
            return
        }
        _wifiDirectState.value = _wifiDirectState.value.copy(
            isConnecting = true,
            statusMessage = "Starting Wi-Fi Direct Cross-Wi-Fi Host…"
        )
        runCatching {
            mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    mgr.requestGroupInfo(ch) { group ->
                        _wifiDirectState.value = _wifiDirectState.value.copy(
                            isGroupActive = true,
                            isGroupOwner = true,
                            isConnecting = false,
                            groupOwnerIp = "192.168.49.1",
                            groupSsid = group?.networkName.orEmpty(),
                            groupPassphrase = group?.passphrase.orEmpty(),
                            statusMessage = "Wi-Fi Direct Host active — friends on different Wi-Fi can connect!"
                        )
                    }
                    onResult(true, "Wi-Fi Direct Host active! Friends on any Wi-Fi can now connect directly.")
                }

                override fun onFailure(reason: Int) {
                    _wifiDirectState.value = _wifiDirectState.value.copy(
                        isConnecting = false,
                        statusMessage = "Wi-Fi Direct busy (code $reason) — try Offline Hotspot QR fallback."
                    )
                    onResult(false, "Wi-Fi Direct unavailable right now — use Offline Hotspot QR fallback!")
                }
            })
        }.onFailure { err ->
            _wifiDirectState.value = _wifiDirectState.value.copy(isConnecting = false)
            onResult(false, err.message ?: "Wi-Fi Direct failed — use Offline Hotspot fallback.")
        }
    }

    @SuppressLint("MissingPermission")
    fun removeWifiDirectGroup() {
        val mgr = wifiP2pManager ?: return
        val ch = p2pChannel ?: return
        runCatching {
            mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _wifiDirectState.value = WifiDirectState()
                }
                override fun onFailure(reason: Int) {
                    _wifiDirectState.value = WifiDirectState()
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    fun cancelWifiDirectConnect(reasonMessage: String = "") {
        p2pConnectTimeoutJob?.cancel()
        p2pConnectTimeoutJob = null
        val failedCb = pendingP2pOnFailed
        pendingP2pConnectTarget = null
        pendingP2pOnConnected = null
        pendingP2pOnFailed = null
        val mgr = wifiP2pManager
        val ch = p2pChannel
        if (mgr != null && ch != null) {
            runCatching { mgr.cancelConnect(ch, null) }
        }
        _wifiDirectState.value = _wifiDirectState.value.copy(
            isConnecting = false,
            statusMessage = reasonMessage
        )
        if (reasonMessage.isNotBlank()) {
            failedCb?.invoke(reasonMessage)
        }
    }

    @SuppressLint("MissingPermission")
    fun connectWifiDirectPeer(
        peer: DiscoveredPeer,
        onConnected: (DiscoveredPeer) -> Unit,
        onFailed: (String) -> Unit
    ) {
        if (peer.httpBaseUrl.isNotBlank()) {
            onConnected(peer)
            return
        }
        val mgr = wifiP2pManager
        if (mgr == null || !hasWifiDirectPermission() || peer.p2pDeviceAddress.isBlank()) {
            onFailed("Wi-Fi Direct address unavailable — try scanning your friend's QR or Browser Drop.")
            return
        }
        ensureP2pInitialized()
        val ch = p2pChannel ?: run {
            onFailed("Wi-Fi Direct channel unavailable.")
            return
        }

        // Cancel any previous stalled attempt
        p2pConnectTimeoutJob?.cancel()
        p2pConnectTimeoutJob = null

        pendingP2pConnectTarget = peer
        pendingP2pOnConnected = onConnected
        pendingP2pOnFailed = onFailed
        _wifiDirectState.value = _wifiDirectState.value.copy(
            isConnecting = true,
            connectedPeerName = peer.name,
            statusMessage = "Connecting Wi-Fi Direct to ${peer.name}…"
        )

        val initiateConnect: () -> Unit = {
            val config = WifiP2pConfig().apply {
                deviceAddress = peer.p2pDeviceAddress
                wps.setup = WpsInfo.PBC
                groupOwnerIntent = 0 // Prefer friend's Receive phone as Group Owner (192.168.49.1)
            }
            runCatching {
                mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        // Start 15-second auto-timeout so the linking banner never stalls forever
                        p2pConnectTimeoutJob?.cancel()
                        p2pConnectTimeoutJob = scope.launch {
                            kotlinx.coroutines.delay(15_000L)
                            if (pendingP2pConnectTarget?.deviceId == peer.deviceId) {
                                cancelWifiDirectConnect("Wi-Fi Direct timed out — tap Scan QR or No-App Browser QR instead!")
                            }
                        }
                    }
                    override fun onFailure(reason: Int) {
                        p2pConnectTimeoutJob?.cancel()
                        p2pConnectTimeoutJob = null
                        pendingP2pConnectTarget = null
                        pendingP2pOnConnected = null
                        pendingP2pOnFailed = null
                        _wifiDirectState.value = _wifiDirectState.value.copy(
                            isConnecting = false,
                            statusMessage = ""
                        )
                        onFailed("Could not connect via Wi-Fi Direct (code $reason). Try Scan QR or No-App Browser QR!")
                    }
                })
            }.onFailure { err ->
                p2pConnectTimeoutJob?.cancel()
                p2pConnectTimeoutJob = null
                pendingP2pConnectTarget = null
                pendingP2pOnConnected = null
                pendingP2pOnFailed = null
                _wifiDirectState.value = _wifiDirectState.value.copy(isConnecting = false, statusMessage = "")
                onFailed(err.message ?: "Wi-Fi Direct connection failed.")
            }
        }

        // If this phone is currently hosting its own Wi-Fi Direct group, tear it down first so P2P client handshake doesn't deadlock
        if (_wifiDirectState.value.isGroupActive) {
            runCatching {
                mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        scope.launch {
                            kotlinx.coroutines.delay(350L)
                            initiateConnect()
                        }
                    }
                    override fun onFailure(reason: Int) {
                        initiateConnect()
                    }
                })
            }.onFailure { initiateConnect() }
        } else {
            initiateConnect()
        }
    }

    fun registerNsdService(deviceName: String, port: Int) {
        unregisterNsdService()
        val mgr = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "ZapFox-$deviceName"
            serviceType = NSD_SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = serviceInfo.serviceName
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        nsdRegistrationListener = listener
        runCatching {
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun unregisterNsdService() {
        val mgr = nsdManager ?: return
        nsdRegistrationListener?.let { listener ->
            runCatching { mgr.unregisterService(listener) }
        }
        nsdRegistrationListener = null
        registeredServiceName = null
    }

    fun startDiscovery(includePairedBluetooth: Boolean = true, timeoutMs: Long = 10_000L) {
        stopDiscovery()
        if (includePairedBluetooth) suppressBluetoothUntilScan = false
        _isScanning.value = true
        startNsdDiscovery()
        startWifiDirectDiscovery()
        if (!suppressBluetoothUntilScan) {
            scanPairedBluetoothDevices()
        }
        if (timeoutMs > 0L) {
            discoveryTimeoutJob = scope.launch {
                kotlinx.coroutines.delay(timeoutMs)
                stopDiscovery()
            }
        }
    }

    fun stopRadarSweepAnimationOnly() {
        stopDiscovery()
    }

    fun stopDiscovery() {
        discoveryTimeoutJob?.cancel()
        discoveryTimeoutJob = null
        _isScanning.value = false
        nsdDiscoveryListener?.let { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        nsdDiscoveryListener = null
        p2pChannel?.let { ch ->
            runCatching { wifiP2pManager?.stopPeerDiscovery(ch, null) }
        }
    }

    fun syncConnectedWebClients(connectedIps: List<String>) {
        val activeIds = connectedIps.filter { it.isNotBlank() }.map { "web_$it" }.toSet()
        val updated = _livePeers.value.filterKeys { key ->
            !key.startsWith("web_") || key in activeIds
        }.toMutableMap()
        // Keep active PC Companion browser clients in memory only so stale 10.x.x.x carrier/hotspot IPs never pile up in DB
        connectedIps.filter { it.isNotBlank() }.forEach { ip ->
            val id = "web_$ip"
            if (!updated.containsKey(id)) {
                updated[id] = DiscoveredPeer(
                    deviceId = id,
                    name = "PC Companion ($ip)",
                    transport = PeerTransport.WEB_COMPANION,
                    ipAddress = ip,
                    port = 8765,
                    isOnline = true,
                    subtitle = "Active PC Connection"
                )
            }
        }
        _livePeers.value = updated
    }

    suspend fun purgeStaleAndDisplayPeers(activeWebIps: List<String>) {
        val activeWebIds = activeWebIps.filter { it.isNotBlank() }.map { "web_$it" }.toSet()
        val saved = savedPeersFlow.first()
        val staleIds = saved.filter { peer ->
            val isDisplay = isNonPhoneDisplayName(peer.name)
            val isStalePc = (peer.transport == PeerTransport.WEB_COMPANION || peer.deviceId.startsWith("web_")) &&
                peer.deviceId !in activeWebIds
            isDisplay || isStalePc
        }.map { it.deviceId }

        staleIds.forEach { id -> peerDao.deleteById(id) }

        _livePeers.value = _livePeers.value.filterValues { peer ->
            val isDisplay = isNonPhoneDisplayName(peer.name)
            val isStalePc = (peer.transport == PeerTransport.WEB_COMPANION || peer.deviceId.startsWith("web_")) &&
                peer.deviceId !in activeWebIds
            !isDisplay && !isStalePc
        }
    }

    suspend fun removePeer(deviceId: String) {
        _livePeers.value = _livePeers.value - deviceId
        peerDao.deleteById(deviceId)
    }

    suspend fun clearInactivePeers(activeWebIps: List<String>): Int {
        suppressBluetoothUntilScan = true
        stopDiscovery()
        val activeWebIds = activeWebIps.filter { it.isNotBlank() }.map { "web_$it" }.toSet()
        val kept = _livePeers.value.filterValues { peer ->
            peer.isOnline && peer.deviceId in activeWebIds
        }
        _livePeers.value = kept
        val keepIds = kept.keys.toList()
        if (keepIds.isEmpty()) {
            peerDao.deleteAll()
        } else {
            peerDao.deleteExcept(keepIds)
        }
        return keepIds.size
    }

    fun registerWebCompanionClient(ip: String) {
        if (ip.isBlank()) return
        val id = "web_$ip"
        val peer = DiscoveredPeer(
            deviceId = id,
            name = "PC Companion ($ip)",
            transport = PeerTransport.WEB_COMPANION,
            ipAddress = ip,
            port = 8765,
            isOnline = true,
            subtitle = "Active PC Connection"
        )
        _livePeers.value = _livePeers.value + (id to peer)
    }

    suspend fun toggleTrusted(peer: DiscoveredPeer) {
        val existing = peerDao.getById(peer.deviceId)
        val nextTrusted = !(existing?.isTrusted ?: peer.isTrusted)
        peerDao.upsert(
            PeerEntity(
                deviceId = peer.deviceId,
                name = peer.name,
                transport = peer.transport,
                ipAddress = peer.ipAddress,
                port = peer.port,
                peerToken = peer.peerToken.ifBlank { existing?.peerToken.orEmpty() },
                isTrusted = nextTrusted,
                lastSeenAt = System.currentTimeMillis()
            )
        )
        val cur = _livePeers.value[peer.deviceId]
        if (cur != null) {
            _livePeers.value = _livePeers.value + (peer.deviceId to cur.copy(isTrusted = nextTrusted))
        }
    }

    suspend fun registerTrustedQrPeer(
        host: String,
        port: Int,
        pin: String,
        deviceName: String,
        subtitleSuffix: String = "QR Paired"
    ): DiscoveredPeer {
        val id = "qr_${host}_$port"
        val peer = DiscoveredPeer(
            deviceId = id,
            name = deviceName.ifBlank { "ZapFox ($host)" },
            transport = PeerTransport.LAN_NSD,
            ipAddress = host,
            port = port,
            peerToken = pin,
            isTrusted = true,
            isOnline = true,
            subtitle = "$host:$port • $subtitleSuffix"
        )
        _livePeers.value = _livePeers.value + (id to peer)
        peerDao.upsert(
            PeerEntity(
                deviceId = peer.deviceId,
                name = peer.name,
                transport = peer.transport,
                ipAddress = peer.ipAddress,
                port = peer.port,
                peerToken = peer.peerToken,
                isTrusted = true,
                lastSeenAt = System.currentTimeMillis()
            )
        )
        return peer
    }

    private fun startNsdDiscovery() {
        val mgr = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("zapfox", ignoreCase = true)) return
                if (serviceInfo.serviceName == registeredServiceName) return
                resolveNsdService(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val id = "nsd_${serviceInfo.serviceName}"
                _livePeers.value = _livePeers.value - id
            }
        }
        nsdDiscoveryListener = listener
        runCatching {
            mgr.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNsdService(serviceInfo: NsdServiceInfo) {
        val mgr = nsdManager ?: return
        runCatching {
            mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress ?: return
                    val cleanName = info.serviceName.removePrefix("ZapFox-").ifBlank { info.serviceName }
                    val peer = DiscoveredPeer(
                        deviceId = "nsd_${info.serviceName}",
                        name = cleanName,
                        transport = PeerTransport.LAN_NSD,
                        ipAddress = host,
                        port = info.port,
                        subtitle = "$host:${info.port}"
                    )
                    addOrUpdatePeer(peer)
                }
            })
        }
    }

    private fun ensureP2pInitialized() {
        val mgr = wifiP2pManager ?: return
        if (p2pChannel == null) {
            p2pChannel = mgr.initialize(context, Looper.getMainLooper(), null)
        }
        if (!p2pReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            }
            ContextCompat.registerReceiver(context, p2pReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            p2pReceiverRegistered = true
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWifiDirectDiscovery() {
        val mgr = wifiP2pManager ?: return
        if (!hasWifiDirectPermission()) return
        runCatching {
            ensureP2pInitialized()
            p2pChannel?.let { ch ->
                mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = Unit
                    override fun onFailure(reason: Int) = Unit
                })
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun scanPairedBluetoothDevices() {
        if (!hasBluetoothConnectPermission()) return
        val adapter = bluetoothManager?.adapter ?: return
        if (!adapter.isEnabled) return
        runCatching {
            val bonded: Set<BluetoothDevice> = adapter.bondedDevices ?: emptySet()
            for (device in bonded) {
                val major = device.bluetoothClass?.majorDeviceClass
                val isComputerOrPhone = major == BluetoothClass.Device.Major.COMPUTER ||
                    major == BluetoothClass.Device.Major.PHONE ||
                    major == BluetoothClass.Device.Major.UNCATEGORIZED
                if (!isComputerOrPhone) continue
                val label = device.name?.takeIf { it.isNotBlank() } ?: "Bluetooth PC"
                addOrUpdatePeer(
                    DiscoveredPeer(
                        deviceId = "bt_${device.address}",
                        name = label,
                        transport = PeerTransport.BLUETOOTH,
                        isOnline = false,
                        subtitle = "Paired Bluetooth • ${device.address}"
                    )
                )
            }
        }
    }

    private fun addOrUpdatePeer(peer: DiscoveredPeer) {
        scope.launch {
            val existing = peerDao.getById(peer.deviceId)
            val merged = peer.copy(
                isTrusted = existing?.isTrusted ?: peer.isTrusted,
                peerToken = peer.peerToken.ifBlank { existing?.peerToken.orEmpty() }
            )
            _livePeers.value = _livePeers.value + (peer.deviceId to merged)
            peerDao.upsert(
                PeerEntity(
                    deviceId = merged.deviceId,
                    name = merged.name,
                    transport = merged.transport,
                    ipAddress = merged.ipAddress,
                    port = merged.port,
                    peerToken = merged.peerToken,
                    isTrusted = merged.isTrusted,
                    lastSeenAt = System.currentTimeMillis()
                )
            )
        }
    }
}
