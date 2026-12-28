package com.example.server

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.util.Base64
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.db.ClipboardDao
import com.example.data.db.ClipboardEntity
import com.example.data.db.ClipboardType
import com.example.data.prefs.AppSettings
import com.example.ftp.ZapFoxFtpServer
import com.example.transfer.ResumableTransferEngine
import com.example.ui.theme.ShonenCompanion
import com.example.util.FormatUtils
import com.example.util.InviteHelper
import com.example.util.NetworkUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

enum class ServerPurpose {
    OFF,
    MOBILE_RECEIVER,
    PC_BRIDGE
}

data class BridgeServerState(
    val isRunning: Boolean = false,
    val purpose: ServerPurpose = ServerPurpose.OFF,
    val localIp: String = "127.0.0.1",
    val port: Int = 8765,
    val connectedClientIps: List<String> = emptyList(),
    val lastError: String? = null,
    val onceToken: String = "",
    val pcIdleRemainingSec: Int = 0
) {
    val isPcBridgeActive: Boolean get() = isRunning && purpose == ServerPurpose.PC_BRIDGE
    val isMobileReceiverActive: Boolean get() = isRunning && purpose == ServerPurpose.MOBILE_RECEIVER
    val baseUrl: String get() = "http://$localIp:$port"
    val inviteUrl: String get() = "$baseUrl/invite"
    fun pairingUrl(pin: String): String = "$baseUrl/?token=$pin"
    fun oneClickShareUrl(): String = if (onceToken.isNotBlank()) "$baseUrl/?once=$onceToken" else baseUrl
}

data class PendingP2pOffer(
    val offerId: String,
    val senderName: String,
    val senderIp: String,
    val companionId: String,
    val fileName: String,
    val fileCount: Int,
    val totalBytes: Long
)

data class BrowserDropFile(
    val uriString: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

data class BrowserDropSession(
    val token: String,
    val senderName: String,
    val files: List<BrowserDropFile>,
    val createdAtMs: Long = System.currentTimeMillis(),
    val pinEnabled: Boolean = false,
    val pinCode: String = "",
    val visitorCount: Int = 0,
    val downloadCount: Int = 0,
    val uploadCount: Int = 0
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
    fun shareUrl(baseUrl: String): String = "${baseUrl.trimEnd('/')}/drop/$token"
}

class LocalBridgeServer(
    private val context: Context,
    private val transferEngine: ResumableTransferEngine,
    private val clipboardDao: ClipboardDao,
    private val settingsProvider: () -> AppSettings,
    private val onRemoteClipboardReceived: suspend (content: String) -> Unit,
    private val onRemoteClipboardImageReceived: suspend (bytes: ByteArray, mimeType: String, label: String) -> ClipboardEntity?,
    private val getClipboardImageFile: suspend (id: Long) -> Pair<File, String>?,
    private val onTogglePinClip: suspend (id: Long) -> Unit,
    private val onDeleteClip: suspend (id: Long) -> Unit,
    private val onClearClips: suspend (clearAll: Boolean) -> Unit,
    private val onUpdateClipValidity: suspend (hours: Int) -> Unit,
    private val isTrustedPeerIp: suspend (ip: String) -> Boolean,
    private val onTrustPeerIp: suspend (ip: String, name: String) -> Unit,
    private val onCompanionSelected: suspend (ShonenCompanion) -> Unit = {},
    private val onIncomingP2pOffer: (PendingP2pOffer) -> Unit = {},
    private val onPcDisconnectRequested: suspend () -> Unit = {},
    private val onUpdatePcIdleMinutes: suspend (minutes: Int) -> Unit = {},
    private val ftpServer: ZapFoxFtpServer? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    private data class SseClient(val ip: String, val socket: Socket, val out: OutputStream)
    private val sseClients = CopyOnWriteArrayList<SseClient>()
    @Volatile
    private var cachedIconPng: ByteArray? = null

    // SHAREit / Quick Share 1-Tap P2P Offer Queue & Temporary Session Tokens
    private val p2pTokens = ConcurrentHashMap<String, Long>()
    private val pcSessionTokens = ConcurrentHashMap<String, Long>()
    private val validOnceTokens = ConcurrentHashMap<String, Long>()
    private val ftpWebTokens = ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastPcActivityMs: Long = System.currentTimeMillis()
    private val offerWaiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val _pendingOffer = MutableStateFlow<PendingP2pOffer?>(null)
    val pendingOffer: StateFlow<PendingP2pOffer?> = _pendingOffer.asStateFlow()

    // Friend-Without-App Browser Drop sessions (zero login, zero app install needed!)
    private val browserDrops = ConcurrentHashMap<String, BrowserDropSession>()
    private val dropVisitorIps = ConcurrentHashMap<String, MutableSet<String>>()
    private val dropSecureRandom = SecureRandom()
    private val dropSecurity = BrowserDropSecurity()
    private val _activeBrowserDrop = MutableStateFlow<BrowserDropSession?>(null)
    val activeBrowserDrop: StateFlow<BrowserDropSession?> = _activeBrowserDrop.asStateFlow()

    private val _state = MutableStateFlow(BridgeServerState(localIp = NetworkUtils.getLocalIpv4Address()))
    val state: StateFlow<BridgeServerState> = _state.asStateFlow()

    fun start(port: Int, purpose: ServerPurpose = ServerPurpose.PC_BRIDGE, forceRestart: Boolean = false) {
        val current = _state.value
        if (!forceRestart && current.isRunning && current.port == port) {
            // Preserve PC_BRIDGE if already active; promote MOBILE_RECEIVER -> PC_BRIDGE only when explicitly requested
            val effectivePurpose = if (current.purpose == ServerPurpose.PC_BRIDGE || purpose == ServerPurpose.PC_BRIDGE) {
                ServerPurpose.PC_BRIDGE
            } else {
                purpose
            }
            if (effectivePurpose != current.purpose) {
                val once = if (effectivePurpose == ServerPurpose.PC_BRIDGE) mintFreshOnceTokenLocked() else ""
                if (effectivePurpose == ServerPurpose.PC_BRIDGE) recordPcActivity()
                _state.value = current.copy(
                    purpose = effectivePurpose,
                    onceToken = once,
                    pcIdleRemainingSec = if (effectivePurpose == ServerPurpose.PC_BRIDGE) settingsProvider().pcIdleTimeoutMinutes * 60 else 0
                )
            }
            return
        }
        stop()
        val ip = NetworkUtils.getLocalIpv4Address()
        try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            runCatching {
                // Must be set BEFORE bind() so Linux kernel negotiates full Gigabit TCP Window Scaling
                ss.receiveBufferSize = 4 * 1024 * 1024
            }
            ss.bind(InetSocketAddress(port))
            serverSocket = ss
            val once = if (purpose == ServerPurpose.PC_BRIDGE) mintFreshOnceTokenLocked() else ""
            if (purpose == ServerPurpose.PC_BRIDGE) recordPcActivity()
            _state.value = BridgeServerState(
                isRunning = true,
                purpose = purpose,
                localIp = ip,
                port = port,
                connectedClientIps = emptyList(),
                lastError = null,
                onceToken = once,
                pcIdleRemainingSec = if (purpose == ServerPurpose.PC_BRIDGE) settingsProvider().pcIdleTimeoutMinutes * 60 else 0
            )
            acceptJob = scope.launch {
                while (isActive && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        launch { handleClient(client) }
                    } catch (_: Exception) {
                        if (ss.isClosed) break
                    }
                }
            }
        } catch (e: Exception) {
            _state.value = BridgeServerState(
                isRunning = false,
                purpose = ServerPurpose.OFF,
                localIp = ip,
                port = port,
                lastError = e.message ?: "Failed to bind port $port"
            )
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        sseClients.forEach { runCatching { it.socket.close() } }
        sseClients.clear()
        pcSessionTokens.clear()
        validOnceTokens.clear()
        ftpWebTokens.clear()
        offerWaiters.values.forEach { it.complete(false) }
        offerWaiters.clear()
        _pendingOffer.value = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _state.value = _state.value.copy(
            isRunning = false,
            purpose = ServerPurpose.OFF,
            connectedClientIps = emptyList(),
            onceToken = "",
            pcIdleRemainingSec = 0
        )
    }

    private fun mintFreshOnceTokenLocked(): String {
        validOnceTokens.clear()
        val tok = UUID.randomUUID().toString().replace("-", "").take(16)
        validOnceTokens[tok] = System.currentTimeMillis() + 15 * 60_000L
        return tok
    }

    fun ensureFreshOnceToken(): String {
        val current = _state.value.onceToken
        val exp = if (current.isNotBlank()) validOnceTokens[current] else null
        if (current.isNotBlank() && exp != null && exp > System.currentTimeMillis()) {
            return current
        }
        val fresh = mintFreshOnceTokenLocked()
        _state.value = _state.value.copy(onceToken = fresh)
        return fresh
    }

    fun recordPcActivity() {
        lastPcActivityMs = System.currentTimeMillis()
        val timeoutSec = settingsProvider().pcIdleTimeoutMinutes * 60
        if (_state.value.isPcBridgeActive && timeoutSec > 0) {
            _state.value = _state.value.copy(pcIdleRemainingSec = timeoutSec)
        }
    }

    fun getLastPcActivityMs(): Long = lastPcActivityMs

    fun updatePcIdleRemainingSec(sec: Int) {
        if (_state.value.pcIdleRemainingSec != sec) {
            _state.value = _state.value.copy(pcIdleRemainingSec = sec)
        }
    }

    fun disconnectAllPcSessions(reason: String = "locked") {
        val frame = "event: disconnected\ndata: {\"reason\":\"$reason\"}\n\n".toByteArray(Charsets.UTF_8)
        sseClients.forEach { client ->
            runCatching {
                synchronized(client.out) {
                    client.out.write(frame)
                    client.out.flush()
                }
            }
            runCatching { client.socket.close() }
        }
        sseClients.clear()
        pcSessionTokens.clear()
        validOnceTokens.clear()
        _state.value = _state.value.copy(connectedClientIps = emptyList(), onceToken = "")
    }

    fun downgradePcBridgeToMobileReceiver() {
        disconnectAllPcSessions("idle_timeout")
        if (_state.value.isRunning) {
            _state.value = _state.value.copy(
                purpose = ServerPurpose.MOBILE_RECEIVER,
                pcIdleRemainingSec = 0
            )
        }
    }

    fun refreshLocalIp(preferHotspot: Boolean = false) {
        _state.value = _state.value.copy(localIp = NetworkUtils.getLocalIpv4Address(preferHotspot))
    }

    private fun generateDropPin(): String = (dropSecureRandom.nextInt(9000) + 1000).toString()

    fun registerBrowserDrop(files: List<BrowserDropFile>): BrowserDropSession {
        val token = UUID.randomUUID().toString().replace("-", "").take(10)
        val session = BrowserDropSession(
            token = token,
            senderName = settingsProvider().deviceName,
            files = files,
            pinEnabled = false,
            pinCode = generateDropPin()
        )
        browserDrops[token] = session
        dropVisitorIps[token] = ConcurrentHashMap.newKeySet()
        _activeBrowserDrop.value = session
        return session
    }

    private fun updateBrowserDropSession(token: String, transform: (BrowserDropSession) -> BrowserDropSession): BrowserDropSession? {
        val updated = browserDrops.computeIfPresent(token) { _, cur -> transform(cur) }
        if (updated != null && _activeBrowserDrop.value?.token == token) {
            _activeBrowserDrop.value = updated
        }
        return updated
    }

    fun setBrowserDropPinEnabled(enabled: Boolean) {
        val token = _activeBrowserDrop.value?.token ?: return
        dropSecurity.revokeDrop(token)
        updateBrowserDropSession(token) { cur ->
            val pin = if (cur.pinCode.length == 4) cur.pinCode else generateDropPin()
            cur.copy(pinEnabled = enabled, pinCode = pin)
        }
    }

    fun regenerateBrowserDropPin() {
        val token = _activeBrowserDrop.value?.token ?: return
        dropSecurity.revokeDrop(token)
        updateBrowserDropSession(token) { cur ->
            cur.copy(pinCode = generateDropPin())
        }
    }

    private fun recordDropVisitor(token: String, clientIp: String) {
        val ipSet = dropVisitorIps.computeIfAbsent(token) { ConcurrentHashMap.newKeySet() }
        if (ipSet.add(clientIp)) {
            updateBrowserDropSession(token) { cur -> cur.copy(visitorCount = ipSet.size) }
        }
    }

    private fun recordDropDownload(token: String) {
        updateBrowserDropSession(token) { cur -> cur.copy(downloadCount = cur.downloadCount + 1) }
    }

    private fun recordDropUpload(token: String) {
        updateBrowserDropSession(token) { cur -> cur.copy(uploadCount = cur.uploadCount + 1) }
    }

    private fun isDropAuthorized(
        session: BrowserDropSession,
        headers: Map<String, String>,
        queryParams: Map<String, String>,
        clientIp: String
    ): Boolean {
        if (!session.pinEnabled || session.pinCode.isBlank()) return true
        val cookieHeader = headers["cookie"].orEmpty()
        val expectedName = "zf_drop_${session.token}"
        cookieHeader.split(";").forEach { raw ->
            val idx = raw.indexOf('=')
            if (idx > 0) {
                val k = raw.substring(0, idx).trim()
                val v = raw.substring(idx + 1).trim()
                if (k == expectedName && dropSecurity.isValidUnlockToken(session.token, v)) return true
            }
        }
        val directPin = queryParams["pin"]?.takeIf { it.isNotBlank() }
            ?: headers["x-drop-pin"]?.takeIf { it.isNotBlank() }
            ?: return false
        if (dropSecurity.retryAfterSeconds(session.token, clientIp) > 0L) return false
        return if (dropSecurity.constantTimeEquals(directPin, session.pinCode)) {
            dropSecurity.clearFailures(session.token, clientIp)
            true
        } else {
            dropSecurity.recordFailure(session.token, clientIp)
            false
        }
    }

    private fun writeTooManyRequests(out: OutputStream, retryAfterSec: Long) {
        val respBody = """{"ok":false,"error":"Too many attempts. Try again in ${retryAfterSec}s."}"""
            .toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 429 Too Many Requests\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Retry-After: $retryAfterSec\r\n")
            append("Content-Length: ${respBody.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(respBody)
        out.flush()
    }

    fun revokeBrowserDrop(token: String? = null) {
        if (token.isNullOrBlank()) {
            browserDrops.clear()
            dropVisitorIps.clear()
            dropSecurity.clearAll()
            _activeBrowserDrop.value = null
        } else {
            browserDrops.remove(token)
            dropVisitorIps.remove(token)
            dropSecurity.revokeDrop(token)
            if (_activeBrowserDrop.value?.token == token) {
                _activeBrowserDrop.value = null
            }
        }
    }

    fun respondToP2pOffer(offerId: String, accept: Boolean, trustSender: Boolean = false) {
        val current = _pendingOffer.value
        if (current != null && current.offerId == offerId) {
            if (accept && trustSender) {
                scope.launch { onTrustPeerIp(current.senderIp, current.senderName) }
            }
            _pendingOffer.value = null
        }
        offerWaiters.remove(offerId)?.complete(accept)
    }

    private fun issueP2pToken(): String {
        val tok = "p2p_" + UUID.randomUUID().toString().replace("-", "").take(18)
        p2pTokens[tok] = System.currentTimeMillis() + 3_600_000L // valid 1 hour
        return tok
    }

    private fun issuePcSessionToken(): String {
        val tok = "pc_" + UUID.randomUUID().toString().replace("-", "").take(20)
        pcSessionTokens[tok] = System.currentTimeMillis() + 12 * 3_600_000L
        return tok
    }

    fun clearFtpWebSessions() {
        ftpWebTokens.clear()
    }

    private fun issueFtpWebToken(): String {
        val tok = "ftpw_" + UUID.randomUUID().toString().replace("-", "").take(20)
        ftpWebTokens[tok] = System.currentTimeMillis() + 6 * 3_600_000L
        return tok
    }

    private fun isFtpWebAuthorized(headers: Map<String, String>, queryParams: Map<String, String>): Boolean {
        if (settingsProvider().ftpAnonymous) return true
        val supplied = headers["x-ftp-token"]?.takeIf { it.isNotBlank() }
            ?: queryParams["ftok"]?.takeIf { it.isNotBlank() }
            ?: return false
        val exp = ftpWebTokens[supplied] ?: return false
        if (exp < System.currentTimeMillis()) {
            ftpWebTokens.remove(supplied)
            return false
        }
        return true
    }

    private fun isTokenAuthorized(supplied: String, expectedPin: String): Boolean {
        if (supplied.isBlank()) return false
        if (supplied == expectedPin) return true
        val pcExp = pcSessionTokens[supplied]
        if (pcExp != null) {
            if (pcExp < System.currentTimeMillis()) {
                pcSessionTokens.remove(supplied)
                return false
            }
            return true
        }
        val exp = p2pTokens[supplied] ?: return false
        if (exp < System.currentTimeMillis()) {
            p2pTokens.remove(supplied)
            return false
        }
        return true
    }

    fun broadcastEvent(eventName: String, jsonPayload: String = "{}") {
        if (sseClients.isEmpty()) return
        val frame = "event: $eventName\ndata: $jsonPayload\n\n".toByteArray(Charsets.UTF_8)
        scope.launch {
            val dead = mutableListOf<SseClient>()
            for (client in sseClients) {
                try {
                    synchronized(client.out) {
                        client.out.write(frame)
                        client.out.flush()
                    }
                } catch (_: Exception) {
                    dead += client
                }
            }
            if (dead.isNotEmpty()) {
                dead.forEach { runCatching { it.socket.close() } }
                sseClients.removeAll(dead.toSet())
                updateConnectedClients()
            }
        }
    }

    private fun updateConnectedClients() {
        val ips = sseClients.map { it.ip }.distinct()
        _state.value = _state.value.copy(connectedClientIps = ips)
    }

    private suspend fun handleClient(socket: Socket) {
        var keepOpenForSse = false
        try {
            socket.tcpNoDelay = true
            runCatching {
                socket.receiveBufferSize = 4 * 1024 * 1024
                socket.sendBufferSize = 4 * 1024 * 1024
            }
            val input = BufferedInputStream(socket.getInputStream(), 1_048_576)
            val output = socket.getOutputStream()
            val clientIp = socket.inetAddress?.hostAddress ?: "LAN Peer"

            var requestsHandled = 0
            while (!socket.isClosed && requestsHandled < 500) {
                socket.soTimeout = if (requestsHandled == 0) 60_000 else 30_000
                val requestLine = readAsciiLine(input) ?: break
                if (requestLine.isBlank()) continue
                requestsHandled++

                val parts = requestLine.split(" ")
                if (parts.size < 2) break
                val method = parts[0].uppercase()
                val fullTarget = parts[1]
                val qIdx = fullTarget.indexOf('?')
                val path = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
                val queryParams = if (qIdx >= 0) parseQuery(fullTarget.substring(qIdx + 1)) else emptyMap()

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                    }
                }

                val clientWantsClose = headers["connection"]?.lowercase()?.contains("close") == true
                val keepAlive = !clientWantsClose

                if (method == "OPTIONS") {
                    writeResponse(output, 204, "No Content", "text/plain", ByteArray(0), keepAlive)
                    if (!keepAlive) break
                    continue
                }

                val contentLengthLong = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

                // Unauthenticated Public Routes (PC Companion HTML, Browser File Manager, PWA Manifest/SW/Icon, Avatars, Offline Invite, P2P Offer)
                if (method == "GET" && (path == "/" || path == "/index.html")) {
                    val html = WebCompanionHtml.render(settingsProvider().deviceName)
                    writeResponse(output, 200, "OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8), keepAlive)
                    if (!keepAlive) break
                    continue
                }

                // ZapFox Browser File Manager & 1-Click Windows Explorer Launcher (replaces browser ftp:// redirect to Edge!)
                if (path == "/files" || path == "/files/" || path == "/files/explorer.bat" || path.startsWith("/api/v1/ftp/")) {
                    val shouldKeepAlive = handleWebFileManagerRoute(
                        method = method,
                        path = path,
                        queryParams = queryParams,
                        headers = headers,
                        contentLengthLong = contentLengthLong,
                        input = input,
                        output = output,
                        keepAlive = keepAlive
                    )
                    if (!shouldKeepAlive) break
                    continue
                }

                if (method == "GET" && path == "/invite") {
                    val html = renderOfflineInviteHtml(settingsProvider().deviceName)
                    writeResponse(output, 200, "OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8), keepAlive)
                    if (!keepAlive) break
                    continue
                }

                if (method == "GET" && path == "/invite/ZapFox.apk") {
                    val apk = InviteHelper.getSelfApkFile(context)
                    if (apk == null || !apk.exists()) {
                        writeJson(output, 404, """{"error":"APK unavailable on this device"}""", keepAlive = false)
                    } else {
                        streamFileAttachment(output, apk, "ZapFox.apk", "application/vnd.android.package-archive")
                    }
                    break
                }

                if (method == "POST" && path == "/api/v1/redeem-once") {
                    val bodyBytes = readExactBytes(input, contentLengthLong.coerceAtMost(8_192L).toInt())
                    val req = runCatching { JSONObject(bodyBytes.toString(Charsets.UTF_8)) }.getOrNull()
                    val suppliedOnce = req?.optString("once").orEmpty().trim()
                    val exp = if (suppliedOnce.isNotBlank()) validOnceTokens.remove(suppliedOnce) else null
                    if (exp != null && exp > System.currentTimeMillis() && _state.value.isPcBridgeActive) {
                        if (_state.value.onceToken == suppliedOnce) {
                            _state.value = _state.value.copy(onceToken = "")
                        }
                        val sessionTok = issuePcSessionToken()
                        recordPcActivity()
                        val resp = JSONObject().apply {
                            put("ok", true)
                            put("token", sessionTok)
                            put("burned", true)
                        }.toString()
                        writeJson(output, 200, resp, keepAlive)
                    } else {
                        writeJson(
                            output,
                            401,
                            """{"ok":false,"error":"This 1-click link has already been used or expired. Tap Share for PC on your phone for a fresh link, or enter the 6-digit PIN."}""",
                            keepAlive = false
                        )
                        break
                    }
                    if (!keepAlive) break
                    continue
                }

                if (method == "GET" && path == "/manifest.webmanifest") {
                    val s = settingsProvider()
                    val hero = s.activeCompanion
                    val startUrl = queryParams["token"]?.takeIf { it.isNotBlank() }?.let { "/?token=$it" } ?: "/"
                    val manifest = JSONObject().apply {
                        put("name", "ZapFox — ${s.deviceName}")
                        put("short_name", "ZapFox")
                        put("description", "Offline 1 Gbps LAN file sharing & 2-way text/image clipboard sync")
                        put("start_url", startUrl)
                        put("scope", "/")
                        put("display", "standalone")
                        put("background_color", "#090c13")
                        put("theme_color", hero.primaryHex)
                        put("icons", JSONArray().apply {
                            put(JSONObject().apply {
                                put("src", "/api/v1/icon.png")
                                put("sizes", "192x192")
                                put("type", "image/png")
                                put("purpose", "any maskable")
                            })
                            put(JSONObject().apply {
                                put("src", "/api/v1/icon.png")
                                put("sizes", "512x512")
                                put("type", "image/png")
                                put("purpose", "any maskable")
                            })
                        })
                    }.toString()
                    writeResponse(output, 200, "OK", "application/manifest+json; charset=utf-8", manifest.toByteArray(Charsets.UTF_8), keepAlive)
                    if (!keepAlive) break
                    continue
                }

                if (method == "GET" && path == "/sw.js") {
                    val swJs = """
                        self.addEventListener('install', () => self.skipWaiting());
                        self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));
                        self.addEventListener('fetch', (e) => {
                          if (e.request.method !== 'GET') return;
                        });
                    """.trimIndent()
                    writeResponse(output, 200, "OK", "application/javascript; charset=utf-8", swJs.toByteArray(Charsets.UTF_8), keepAlive)
                    if (!keepAlive) break
                    continue
                }

                if (method == "GET" && path == "/api/v1/icon.png") {
                    val png = getLauncherIconPng()
                    if (png.isNotEmpty()) {
                        writeResponse(output, 200, "OK", "image/png", png, keepAlive)
                    } else {
                        writeJson(output, 404, """{"error":"Icon unavailable"}""", keepAlive)
                    }
                    if (!keepAlive) break
                    continue
                }

                if (method == "GET" && path.startsWith("/api/v1/companion/avatar/")) {
                    val id = decodeSegment(path.removePrefix("/api/v1/companion/avatar/"))
                    val hero = ShonenCompanion.fromId(id)
                    val imgBytes = runCatching {
                        context.resources.openRawResource(hero.drawableRes).use { it.readBytes() }
                    }.getOrDefault(ByteArray(0))
                    if (imgBytes.isNotEmpty()) {
                        writeResponse(output, 200, "OK", "image/jpeg", imgBytes, keepAlive)
                    } else {
                        writeJson(output, 404, """{"error":"Avatar not found"}""", keepAlive)
                    }
                    if (!keepAlive) break
                    continue
                }

                // Friend-Without-App Browser Drop Routes (Zero login, works in Safari / Chrome on same Wi-Fi!)
                if (path.startsWith("/drop/")) {
                    val dropParts = path.removePrefix("/drop/").split("/").filter { it.isNotBlank() }
                    val token = dropParts.getOrNull(0).orEmpty()
                    val session = browserDrops[token]
                    if (session == null) {
                        val expiredHtml = """<!DOCTYPE html><html><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1"/><title>ZapFox Link Ended</title><style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:#FAFAFA;color:#18181B;font-family:-apple-system,sans-serif;padding:24px;text-align:center}.card{max-width:380px;width:100%;background:#FFFFFF;border:1px solid #E4E4E7;border-radius:12px;padding:28px}</style></head><body><div class="card"><h2 style="margin:0 0 8px;font-size:20px;font-weight:600">Link Ended</h2><p style="margin:0;color:#71717A;font-size:14px">This ZapFox Wi-Fi Drop link has been closed by the sender.</p></div></body></html>"""
                        writeResponse(output, 404, "Not Found", "text/html; charset=utf-8", expiredHtml.toByteArray(Charsets.UTF_8), keepAlive = false)
                        break
                    }
                    when {
                        method == "GET" && dropParts.size == 1 -> {
                            recordDropVisitor(token, clientIp)
                            val html = if (isDropAuthorized(session, headers, queryParams, clientIp)) {
                                renderBrowserDropHtml(session)
                            } else {
                                renderBrowserDropPinGateHtml(session)
                            }
                            writeResponse(output, 200, "OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8), keepAlive)
                            if (!keepAlive) break
                            continue
                        }
                        method == "POST" && dropParts.size == 2 && dropParts[1] == "unlock" -> {
                            val retryAfter = dropSecurity.retryAfterSeconds(token, clientIp)
                            if (session.pinEnabled && retryAfter > 0L) {
                                writeTooManyRequests(output, retryAfter)
                                break
                            }
                            val bodyBytes = readExactBytes(input, contentLengthLong.coerceAtMost(4_096L).toInt())
                            val bodyText = bodyBytes.toString(Charsets.UTF_8)
                            val submittedPin = runCatching { JSONObject(bodyText).optString("pin") }
                                .getOrElse {
                                    bodyText.split("&").firstOrNull { it.startsWith("pin=") }
                                        ?.substringAfter("=")
                                        ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                                        .orEmpty()
                                }.trim()
                            if (!session.pinEnabled || dropSecurity.constantTimeEquals(submittedPin, session.pinCode)) {
                                dropSecurity.clearFailures(token, clientIp)
                                val cookieToken = dropSecurity.issueUnlockToken(token)
                                val respBody = """{"ok":true}""".toByteArray(Charsets.UTF_8)
                                val head = buildString {
                                    append("HTTP/1.1 200 OK\r\n")
                                    append("Content-Type: application/json; charset=utf-8\r\n")
                                    append("Set-Cookie: zf_drop_${session.token}=$cookieToken; Path=/drop/${session.token}; HttpOnly; SameSite=Lax; Max-Age=43200\r\n")
                                    append("Content-Length: ${respBody.size}\r\n")
                                    append("Cache-Control: no-store\r\n")
                                    append("Connection: close\r\n\r\n")
                                }
                                output.write(head.toByteArray(Charsets.UTF_8))
                                output.write(respBody)
                                output.flush()
                            } else {
                                val lockoutSec = dropSecurity.recordFailure(token, clientIp)
                                if (lockoutSec > 0L) {
                                    writeTooManyRequests(output, lockoutSec)
                                } else {
                                    writeJson(output, 403, """{"ok":false,"error":"Wrong PIN code"}""", keepAlive = false)
                                }
                            }
                            break
                        }
                        method == "GET" && dropParts.size == 3 && dropParts[1] == "file" -> {
                            if (!isDropAuthorized(session, headers, queryParams, clientIp)) {
                                writeJson(output, 403, """{"error":"PIN required"}""", keepAlive = false)
                                break
                            }
                            val idx = dropParts[2].toIntOrNull()
                            val file = idx?.let { session.files.getOrNull(it) }
                            if (file == null) {
                                writeJson(output, 404, """{"error":"File not found"}""", keepAlive = false)
                            } else {
                                recordDropDownload(token)
                                streamBrowserDropUri(output, file)
                            }
                            break
                        }
                        method == "GET" && dropParts.size == 2 && dropParts[1] == "zip" -> {
                            if (!isDropAuthorized(session, headers, queryParams, clientIp)) {
                                writeJson(output, 403, """{"error":"PIN required"}""", keepAlive = false)
                                break
                            }
                            recordDropDownload(token)
                            streamBrowserDropZip(output, session)
                            break
                        }
                        method == "POST" && dropParts.size == 2 && dropParts[1] == "upload" -> {
                            if (!isDropAuthorized(session, headers, queryParams, clientIp)) {
                                writeJson(output, 403, """{"error":"PIN required"}""", keepAlive = false)
                                break
                            }
                            socket.soTimeout = 120_000
                            val upName = queryParams["name"]?.takeIf { it.isNotBlank() }
                                ?: headers["x-file-name"]?.let { decodeSegment(it) }
                                ?: "friend_upload_${System.currentTimeMillis()}"
                            val upMime = headers["content-type"]?.substringBefore(";")?.takeIf { it.isNotBlank() }
                                ?: "application/octet-stream"
                            val saved = transferEngine.saveDirectIncomingStream(
                                fileName = upName,
                                mimeType = upMime,
                                expectedBytes = contentLengthLong,
                                peerName = "Browser Friend ($clientIp)",
                                peerAddress = clientIp,
                                input = input
                            )
                            if (saved.isSuccess) {
                                recordDropUpload(token)
                                writeJson(output, 200, """{"ok":true,"fileName":"${FormatUtils.jsonEscape(upName)}"}""", keepAlive = false)
                            } else {
                                writeJson(output, 400, """{"error":"Upload failed"}""", keepAlive = false)
                            }
                            break
                        }
                        else -> {
                            writeJson(output, 404, """{"error":"Drop endpoint not found"}""", keepAlive = false)
                            break
                        }
                    }
                }

                // SHAREit / Quick Share 1-Tap Phone-to-Phone Offer Handshake (No PIN required)
                if (method == "POST" && path == "/api/v1/p2p/offer") {
                    socket.soTimeout = 75_000
                    val bodyLen = contentLengthLong.coerceAtMost(64_000L).toInt()
                    val req = JSONObject(readExactBytes(input, bodyLen).toString(Charsets.UTF_8))
                    val senderName = req.optString("senderName", clientIp).ifBlank { clientIp }
                    val companionId = req.optString("companionId", "shinobi")
                    val fileName = req.optString("fileName", "Shared File")
                    val fileCount = req.optInt("fileCount", 1).coerceAtLeast(1)
                    val totalBytes = req.optLong("totalBytes", 0L).coerceAtLeast(0L)

                    if (settingsProvider().autoAcceptTrusted && isTrustedPeerIp(clientIp)) {
                        val token = issueP2pToken()
                        writeJson(output, 200, JSONObject().put("accepted", true).put("token", token).toString(), keepAlive)
                        if (!keepAlive) break
                        continue
                    }

                    val offerId = UUID.randomUUID().toString()
                    val deferred = CompletableDeferred<Boolean>()
                    offerWaiters[offerId] = deferred
                    val offer = PendingP2pOffer(
                        offerId = offerId,
                        senderName = senderName,
                        senderIp = clientIp,
                        companionId = companionId,
                        fileName = fileName,
                        fileCount = fileCount,
                        totalBytes = totalBytes
                    )
                    _pendingOffer.value = offer
                    onIncomingP2pOffer(offer)

                    val accepted = withTimeoutOrNull(65_000L) { deferred.await() } == true
                    offerWaiters.remove(offerId)
                    if (_pendingOffer.value?.offerId == offerId) {
                        _pendingOffer.value = null
                    }

                    if (accepted) {
                        val token = issueP2pToken()
                        writeJson(output, 200, JSONObject().put("accepted", true).put("token", token).toString(), keepAlive)
                    } else {
                        writeJson(output, 403, JSONObject().put("accepted", false).put("error", "Transfer declined or timed out").toString(), keepAlive)
                    }
                    if (!keepAlive) break
                    continue
                }

                // Auth check for all protected /api/v1/* routes
                val expectedPin = settingsProvider().sessionPin
                val suppliedToken = headers["x-beam-token"] ?: queryParams["token"].orEmpty()
                if (!isTokenAuthorized(suppliedToken, expectedPin)) {
                    writeJson(output, 401, """{"error":"Unauthorized. Provide valid 6-digit PIN or open a fresh Share for PC link."}""", keepAlive = false)
                    break
                }

                // Reset PC Bridge idle auto-lock timer on any live activity (excluding SSE listen itself)
                if (_state.value.isPcBridgeActive && path != "/api/v1/events") {
                    recordPcActivity()
                }

            val contentLength = contentLengthLong.coerceAtMost(20L * 1024L * 1024L).toInt()

            when {
                method == "POST" && path == "/api/v1/disconnect" -> {
                    writeJson(output, 200, """{"ok":true,"disconnected":true}""", keepAlive = false)
                    scope.launch {
                        kotlinx.coroutines.delay(140L)
                        disconnectAllPcSessions("user_disconnect")
                        onPcDisconnectRequested()
                    }
                    break
                }

                method == "POST" && path == "/api/v1/keepalive" -> {
                    recordPcActivity()
                    writeJson(
                        output,
                        200,
                        JSONObject()
                            .put("ok", true)
                            .put("idleTimeoutMinutes", settingsProvider().pcIdleTimeoutMinutes)
                            .put("idleRemainingSec", _state.value.pcIdleRemainingSec)
                            .toString()
                    )
                }

                method == "POST" && path == "/api/v1/idle-config" -> {
                    val bodyBytes = readExactBytes(input, contentLength)
                    val req = runCatching { JSONObject(bodyBytes.toString(Charsets.UTF_8)) }.getOrNull()
                    val mins = req?.optInt("minutes", 15) ?: 15
                    val clamped = if (mins in listOf(0, 5, 15, 30)) mins else 15
                    onUpdatePcIdleMinutes(clamped)
                    val remSec = clamped * 60
                    lastPcActivityMs = System.currentTimeMillis()
                    updatePcIdleRemainingSec(remSec)
                    broadcastEvent("idle", """{"idleTimeoutMinutes":$clamped,"idleRemainingSec":$remSec}""")
                    writeJson(output, 200, """{"ok":true,"idleTimeoutMinutes":$clamped,"idleRemainingSec":$remSec}""")
                }

                method == "GET" && path == "/api/v1/info" -> {
                    val s = settingsProvider()
                    val hero = s.activeCompanion
                    val json = JSONObject().apply {
                        put("app", "ZapFox")
                        put("protocolVersion", 5)
                        put("deviceName", s.deviceName)
                        put("ip", _state.value.localIp)
                        put("port", _state.value.port)
                        put("battery", NetworkUtils.getBatteryPercent(context))
                        put("chunkSizeBytes", s.chunkSizeBytes)
                        put("chunkSizeMb", s.chunkSizeMb)
                        put("parallelStreams", s.parallelStreams)
                        put("clipboardValidityHours", s.clipboardValidityHours)
                        put("idleTimeoutMinutes", s.pcIdleTimeoutMinutes)
                        put("idleRemainingSec", _state.value.pcIdleRemainingSec)
                        put("rotatePortOnSession", s.pcRotatePortOnSession)
                        put("activeCompanion", JSONObject().apply {
                            put("id", hero.id)
                            put("heroName", hero.heroName)
                            put("archetypeTitle", hero.archetypeTitle)
                            put("auraStyleName", hero.auraStyleName)
                            put("primaryHex", hero.primaryHex)
                            put("secondaryHex", hero.secondaryHex)
                        })
                        put(
                            "capabilities",
                            JSONArray(
                                listOf(
                                    "ultra_turbo_12_lanes",
                                    "http_keep_alive",
                                    "zero_copy_mediastore",
                                    "smart_auto_chunks",
                                    "live_telemetry",
                                    "shonen_aura",
                                    "http_range",
                                    "clipboard_text_and_images",
                                    "clipboard_validity",
                                    "p2p_one_tap_accept",
                                    "offline_invite_apk",
                                    "single_use_pc_link",
                                    "pc_disconnect_rotate",
                                    "idle_auto_lock"
                                )
                            )
                        )
                    }
                    writeJson(output, 200, json.toString())
                }

                method == "POST" && path == "/api/v1/companion" -> {
                    val bodyBytes = readExactBytes(input, contentLength)
                    val req = JSONObject(bodyBytes.toString(Charsets.UTF_8))
                    val hero = ShonenCompanion.fromId(req.optString("companionId"))
                    onCompanionSelected(hero)
                    val payload = JSONObject().apply {
                        put("id", hero.id)
                        put("heroName", hero.heroName)
                        put("archetypeTitle", hero.archetypeTitle)
                        put("primaryHex", hero.primaryHex)
                        put("secondaryHex", hero.secondaryHex)
                    }.toString()
                    broadcastEvent("companion", payload)
                    writeJson(output, 200, payload)
                }

                method == "GET" && path == "/api/v1/events" -> {
                    keepOpenForSse = true
                    socket.soTimeout = 0
                    val sseHeader = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: text/event-stream; charset=utf-8\r\n")
                        append("Cache-Control: no-cache\r\n")
                        append("Connection: keep-alive\r\n")
                        append("Access-Control-Allow-Origin: *\r\n\r\n")
                        append("event: connected\ndata: {\"ok\":true}\n\n")
                    }
                    output.write(sseHeader.toByteArray(Charsets.UTF_8))
                    output.flush()
                    val sseClient = SseClient(clientIp, socket, output)
                    sseClients.add(sseClient)
                    updateConnectedClients()
                    try {
                        while (!socket.isClosed) {
                            val b = input.read()
                            if (b == -1) break
                        }
                    } finally {
                        sseClients.remove(sseClient)
                        updateConnectedClients()
                        runCatching { socket.close() }
                    }
                }

                method == "GET" && path == "/api/v1/transfers" -> {
                    val list = transferEngine.getAllRecentTransfers()
                    val arr = JSONArray()
                    list.forEach { t ->
                        arr.put(JSONObject().apply {
                            put("transferId", t.transferId)
                            put("fileName", t.fileName)
                            put("mimeType", t.mimeType)
                            put("totalBytes", t.totalBytes)
                            put("verifiedOffsetBytes", t.verifiedOffsetBytes)
                            put("speedBytesPerSec", t.speedBytesPerSec)
                            put("peerName", t.peerName)
                            put("direction", t.direction)
                            put("status", t.status)
                            put("savedFolderLabel", t.savedFolderLabel)
                            put("createdAt", t.createdAt)
                            put("updatedAt", t.updatedAt)
                        })
                    }
                    writeJson(output, 200, JSONObject().put("transfers", arr).toString())
                }

                method == "GET" && path == "/api/v1/helper/windows.bat" -> {
                    val s = settingsProvider()
                    val script = PcHelperScripts.windowsBatchHelper(_state.value.baseUrl, s.sessionPin, s.deviceName)
                    writeAttachment(output, "ZapFox-PC-Sync.bat", "text/plain; charset=utf-8", script.toByteArray(Charsets.UTF_8))
                    break
                }

                method == "GET" && path == "/api/v1/helper/python.py" -> {
                    val s = settingsProvider()
                    val script = PcHelperScripts.pythonCrossPlatformHelper(_state.value.baseUrl, s.sessionPin, s.deviceName)
                    writeAttachment(output, "zapfox_pc_sync.py", "text/x-python; charset=utf-8", script.toByteArray(Charsets.UTF_8))
                    break
                }

                method == "GET" && path == "/api/v1/shortcut/windows.bat" -> {
                    val s = settingsProvider()
                    val script = PcHelperScripts.windowsDesktopShortcutInstaller(_state.value.baseUrl, s.sessionPin, s.deviceName)
                    writeAttachment(output, "ZapFox-Desktop-Shortcut.bat", "text/plain; charset=utf-8", script.toByteArray(Charsets.UTF_8))
                    break
                }

                method == "GET" && path == "/api/v1/shortcut/linux.desktop" -> {
                    val s = settingsProvider()
                    val desktop = PcHelperScripts.unixDesktopEntry(_state.value.baseUrl, s.sessionPin, s.deviceName)
                    writeAttachment(output, "ZapFox.desktop", "text/plain; charset=utf-8", desktop.toByteArray(Charsets.UTF_8))
                    break
                }

                method == "POST" && path == "/api/v1/transfers/init" -> {
                    val bodyBytes = readExactBytes(input, contentLength)
                    val req = JSONObject(bodyBytes.toString(Charsets.UTF_8))
                    val defaultChunk = settingsProvider().chunkSizeBytes
                    val entity = transferEngine.initIncomingTransfer(
                        transferId = req.optString("transferId").takeIf { it.isNotBlank() },
                        fileName = req.optString("fileName", "received_file"),
                        mimeType = req.optString("mimeType", "application/octet-stream"),
                        totalBytes = req.optLong("totalBytes", 0L),
                        chunkSizeBytes = req.optInt("chunkSizeBytes", defaultChunk),
                        peerName = req.optString("peerName", clientIp),
                        peerAddress = clientIp,
                        isBatchZip = req.optBoolean("isBatchZip", false)
                    )
                    val completedArr = JSONArray().apply {
                        transferEngine.getCompletedOffsets(entity.transferId).forEach { put(it) }
                    }
                    val resp = JSONObject().apply {
                        put("transferId", entity.transferId)
                        put("verifiedOffsetBytes", entity.verifiedOffsetBytes)
                        put("chunkSizeBytes", entity.chunkSizeBytes)
                        put("completedOffsets", completedArr)
                        put("status", entity.status)
                    }
                    writeJson(output, 200, resp.toString())
                }

                method == "GET" && path.startsWith("/api/v1/transfers/") && path.endsWith("/status") -> {
                    val id = decodeSegment(path.removePrefix("/api/v1/transfers/").removeSuffix("/status"))
                    val entity = transferEngine.getTransferById(id)
                    if (entity == null) {
                        writeJson(output, 404, """{"error":"Transfer not found"}""")
                    } else {
                        val completedArr = JSONArray().apply {
                            transferEngine.getCompletedOffsets(entity.transferId).forEach { put(it) }
                        }
                        val resp = JSONObject().apply {
                            put("transferId", entity.transferId)
                            put("verifiedOffsetBytes", entity.verifiedOffsetBytes)
                            put("totalBytes", entity.totalBytes)
                            put("chunkSizeBytes", entity.chunkSizeBytes)
                            put("completedOffsets", completedArr)
                            put("status", entity.status)
                        }
                        writeJson(output, 200, resp.toString())
                    }
                }

                method == "PUT" && path.startsWith("/api/v1/transfers/") && path.endsWith("/chunk") -> {
                    socket.soTimeout = 120_000
                    val id = decodeSegment(path.removePrefix("/api/v1/transfers/").removeSuffix("/chunk"))
                    val offset = queryParams["offset"]?.toLongOrNull() ?: 0L
                    val res = transferEngine.streamIncomingChunk(id, offset, contentLengthLong, input)
                    val verifiedBytes = res.getOrNull()
                    if (verifiedBytes != null) {
                        val resp = JSONObject().apply {
                            put("ok", true)
                            put("verifiedOffsetBytes", verifiedBytes)
                        }
                        writeJson(output, 200, resp.toString(), keepAlive)
                    } else {
                        val errMsg = res.exceptionOrNull()?.message ?: "Chunk error"
                        // Close socket on chunk failure so unread body bytes never corrupt keep-alive framing
                        writeJson(output, 400, JSONObject().put("error", errMsg).toString(), keepAlive = false)
                        break
                    }
                }

                method == "POST" && path.startsWith("/api/v1/transfers/") && path.endsWith("/complete") -> {
                    val id = decodeSegment(path.removePrefix("/api/v1/transfers/").removeSuffix("/complete"))
                    val res = transferEngine.finalizeIncomingTransfer(id)
                    res.fold(
                        onSuccess = { done ->
                            val resp = JSONObject().apply {
                                put("ok", true)
                                put("transferId", done.transferId)
                                put("sha256", done.sha256Digest)
                                put("savedFolderLabel", done.savedFolderLabel)
                                put("status", done.status)
                            }
                            writeJson(output, 200, resp.toString(), keepAlive)
                        },
                        onFailure = { err ->
                            writeJson(output, 400, JSONObject().put("error", err.message ?: "Finalize failed").toString(), keepAlive)
                        }
                    )
                }

                method == "GET" && path.startsWith("/api/v1/transfers/") && path.endsWith("/download") -> {
                    socket.soTimeout = 120_000
                    val id = decodeSegment(path.removePrefix("/api/v1/transfers/").removeSuffix("/download"))
                    val canKeepAlive = handleRangeDownload(id, headers["range"], output, keepAlive)
                    if (!canKeepAlive) break
                }

                method == "GET" && path == "/api/v1/clipboard" -> {
                    val entries = clipboardDao.getRecentSnapshot()
                    val arr = JSONArray()
                    entries.forEach { c ->
                        arr.put(JSONObject().apply {
                            put("id", c.id)
                            put("type", c.type)
                            put("content", c.content)
                            put("origin", c.origin)
                            put("mimeType", c.mimeType)
                            if (c.type == ClipboardType.IMAGE) {
                                put("imageUrl", "/api/v1/clipboard/image/${c.id}?token=$suppliedToken")
                            }
                            put("isPinned", c.isPinned)
                            put("createdAt", c.createdAt)
                            put("expiresAt", c.expiresAt)
                        })
                    }
                    val resp = JSONObject().apply {
                        put("entries", arr)
                        put("validityHours", settingsProvider().clipboardValidityHours)
                    }
                    writeJson(output, 200, resp.toString())
                }

                method == "POST" && path == "/api/v1/clipboard" -> {
                    val bodyStr = readExactBytes(input, contentLength).toString(Charsets.UTF_8)
                    val content = runCatching { JSONObject(bodyStr).optString("content", "") }.getOrDefault("")
                    if (content.isBlank()) {
                        writeJson(output, 400, """{"error":"Empty clipboard content"}""")
                    } else {
                        onRemoteClipboardReceived(content)
                        writeJson(output, 200, """{"ok":true}""")
                    }
                }

                method == "POST" && path == "/api/v1/clipboard/image" -> {
                    val rawBody = readExactBytes(input, contentLength)
                    val ctype = headers["content-type"].orEmpty().lowercase()
                    val (imgBytes, mime, label) = if (ctype.contains("application/json")) {
                        val req = JSONObject(rawBody.toString(Charsets.UTF_8))
                        val b64 = req.optString("imageBase64", "").substringAfter("base64,", req.optString("imageBase64", ""))
                        val decoded = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrDefault(ByteArray(0))
                        Triple(
                            decoded,
                            req.optString("mimeType", "image/png").ifBlank { "image/png" },
                            req.optString("label", "PC Screenshot").ifBlank { "PC Screenshot" }
                        )
                    } else {
                        val safeMime = ctype.substringBefore(";").takeIf { it.startsWith("image/") } ?: "image/png"
                        val lbl = headers["x-clip-label"]?.takeIf { it.isNotBlank() } ?: "PC Screenshot"
                        Triple(rawBody, safeMime, lbl)
                    }

                    if (imgBytes.isEmpty()) {
                        writeJson(output, 400, """{"error":"Empty clipboard image"}""")
                    } else {
                        val saved = onRemoteClipboardImageReceived(imgBytes, mime, label)
                        if (saved != null) {
                            writeJson(output, 200, JSONObject().put("ok", true).put("id", saved.id).toString())
                        } else {
                            writeJson(output, 400, """{"error":"Image rejected or too large (max 16 MB)"}""")
                        }
                    }
                }

                method == "GET" && path.startsWith("/api/v1/clipboard/image/") -> {
                    val id = decodeSegment(path.removePrefix("/api/v1/clipboard/image/")).toLongOrNull()
                    val pair = if (id != null) getClipboardImageFile(id) else null
                    if (pair == null) {
                        writeJson(output, 404, """{"error":"Clipboard image not found"}""")
                    } else {
                        val (file, mime) = pair
                        writeResponse(output, 200, "OK", mime, file.readBytes())
                    }
                }

                method == "POST" && path.startsWith("/api/v1/clipboard/") && path.endsWith("/pin") -> {
                    val id = decodeSegment(path.removePrefix("/api/v1/clipboard/").removeSuffix("/pin")).toLongOrNull()
                    if (id != null) {
                        onTogglePinClip(id)
                        broadcastEvent("clipboard", """{"updated":true}""")
                        writeJson(output, 200, """{"ok":true}""")
                    } else {
                        writeJson(output, 400, """{"error":"Invalid clipboard id"}""")
                    }
                }

                method == "POST" && path == "/api/v1/clipboard/clear" -> {
                    val bodyStr = readExactBytes(input, contentLength).toString(Charsets.UTF_8)
                    val clearAll = runCatching { JSONObject(bodyStr).optBoolean("all", false) }.getOrDefault(false)
                    onClearClips(clearAll)
                    broadcastEvent("clipboard", """{"updated":true}""")
                    writeJson(output, 200, """{"ok":true}""")
                }

                method == "POST" && path == "/api/v1/clipboard/validity" -> {
                    val bodyStr = readExactBytes(input, contentLength).toString(Charsets.UTF_8)
                    val hours = runCatching { JSONObject(bodyStr).optInt("hours", 24) }.getOrDefault(24)
                    onUpdateClipValidity(hours)
                    broadcastEvent("clipboard", """{"updated":true}""")
                    writeJson(output, 200, JSONObject().put("ok", true).put("validityHours", hours).toString())
                }

                method == "DELETE" && path.startsWith("/api/v1/clipboard/") -> {
                    val id = decodeSegment(path.removePrefix("/api/v1/clipboard/")).toLongOrNull()
                    if (id != null) {
                        onDeleteClip(id)
                        broadcastEvent("clipboard", """{"updated":true}""")
                        writeJson(output, 200, """{"ok":true}""")
                    } else {
                        writeJson(output, 400, """{"error":"Invalid clipboard id"}""")
                    }
                }

                else -> writeJson(output, 404, """{"error":"Endpoint not found"}""", keepAlive)
            }

            if (keepOpenForSse || !keepAlive) break
            } // end keep-alive request loop
        } catch (_: Exception) {
            // Client disconnected or malformed request
        } finally {
            if (!keepOpenForSse) {
                runCatching { socket.close() }
            }
        }
    }

    private fun escapeHtml(raw: String): String =
        raw.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    private fun renderBrowserDropPinGateHtml(session: BrowserDropSession): String {
        val safeSender = escapeHtml(session.senderName)
        val totalSizeLabel = FormatUtils.formatBytes(session.totalBytes)
        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Enter PIN — ZapFox Drop</title>
<style>
  :root { --bg:#FAFAFA; --card:#FFFFFF; --sub:#F4F4F5; --border:#E4E4E7; --text:#18181B; --muted:#71717A; --accent:#F97316; --accent-hover:#EA580C; --accent-fg:#FFFFFF; --ok:#10B981; --err:#DC2626; }
  @media (prefers-color-scheme: dark) {
    :root { --bg:#09090B; --card:#111113; --sub:#18181B; --border:#27272A; --text:#FAFAFA; --muted:#A1A1AA; --accent:#F97316; --accent-hover:#FB923C; --accent-fg:#18181B; --ok:#34D399; --err:#F87171; }
  }
  * { box-sizing:border-box; }
  body { margin:0; min-height:100vh; display:grid; place-items:center; background:var(--bg); color:var(--text); font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif; padding:24px 16px; }
  .card { max-width:400px; width:100%; background:var(--card); border:1px solid var(--border); border-radius:12px; padding:28px 24px; animation:cardRise 320ms cubic-bezier(0.22,1,0.36,1) both; }
  @keyframes cardRise { from { opacity:0; transform:translateY(14px); } to { opacity:1; transform:translateY(0); } }
  @keyframes pulseDot { 0%,100% { opacity:1; transform:scale(1); } 50% { opacity:0.45; transform:scale(0.86); } }
  @keyframes shake { 0%,100% { transform:translateX(0); } 20%,60% { transform:translateX(-6px); } 40%,80% { transform:translateX(6px); } }
  .shake { animation:shake 320ms ease; }
  .brand { display:flex; align-items:center; justify-content:space-between; margin-bottom:20px; }
  .brand-l { display:flex; align-items:center; gap:10px; font-weight:700; font-size:15px; letter-spacing:-0.02em; }
  .logo { width:32px; height:32px; border-radius:8px; background:var(--sub); border:1px solid var(--border); display:grid; place-items:center; color:var(--accent); }
  .pill { display:inline-flex; align-items:center; gap:6px; padding:4px 10px; border-radius:6px; background:var(--sub); border:1px solid var(--border); font-size:11px; font-weight:600; color:var(--muted); }
  .dot { width:7px; height:7px; border-radius:50%; background:var(--ok); animation:pulseDot 2s ease-in-out infinite; }
  h1 { margin:0 0 6px; font-size:19px; font-weight:600; letter-spacing:-0.02em; }
  p { margin:0 0 16px; font-size:13px; color:var(--muted); line-height:1.5; }
  .meta { display:grid; grid-template-columns:1fr 1fr; gap:8px; margin-bottom:16px; }
  .stat { background:var(--sub); border:1px solid var(--border); border-radius:8px; padding:10px 12px; }
  .stat-l { font-size:10px; text-transform:uppercase; letter-spacing:0.06em; color:var(--muted); font-weight:600; margin-bottom:3px; }
  .stat-v { font-size:13px; font-weight:600; font-family:ui-monospace,Menlo,monospace; font-variant-numeric:tabular-nums; }
  .pin { width:100%; font-size:26px; font-weight:700; letter-spacing:12px; text-align:center; padding:12px; background:var(--sub); border:1px solid var(--border); border-radius:8px; color:var(--text); font-family:ui-monospace,Menlo,monospace; outline:none; }
  .pin:focus { border-color:var(--accent); }
  .btn { margin-top:14px; width:100%; height:48px; border:0; border-radius:8px; background:var(--accent); color:var(--accent-fg); font-size:14px; font-weight:700; cursor:pointer; transition:background 140ms ease,transform 100ms ease; }
  .btn:hover { background:var(--accent-hover); }
  .btn:active { transform:scale(0.99); }
  .btn:disabled { opacity:0.65; cursor:not-allowed; }
  .err { margin-top:10px; font-size:12px; color:var(--err); min-height:16px; font-weight:500; text-align:center; }
  .foot { margin-top:18px; padding-top:14px; border-top:1px solid var(--border); text-align:center; font-size:11px; color:var(--muted); }
  @media (prefers-reduced-motion: reduce) { .card, .dot, .shake { animation:none !important; transition:none !important; } }
</style>
</head>
<body>
  <div class="card" id="pinCard">
    <div class="brand">
      <div class="brand-l">
        <div class="logo"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><polygon points="13 2 3 14 12 14 11 22 21 10 12 10 13 2"/></svg></div>
        <span>ZapFox</span>
      </div>
      <span class="pill"><span class="dot"></span>PIN Locked</span>
    </div>
    <h1>Protected Wi-Fi Drop</h1>
    <p>Ask <strong>$safeSender</strong> for the 4-digit PIN shown on their ZapFox screen to unlock these files.</p>
    <div class="meta">
      <div class="stat"><div class="stat-l">Files</div><div class="stat-v">${session.files.size}</div></div>
      <div class="stat"><div class="stat-l">Total Size</div><div class="stat-v">$totalSizeLabel</div></div>
    </div>
    <input id="pinInput" class="pin" type="tel" inputmode="numeric" maxlength="4" placeholder="••••" autocomplete="one-time-code" autofocus />
    <button id="unlockBtn" class="btn">Unlock Files</button>
    <div id="err" class="err"></div>
    <div class="foot">Zero ads &bull; Direct local Wi-Fi transfer</div>
  </div>
<script>
const card = document.getElementById('pinCard');
const input = document.getElementById('pinInput');
const btn = document.getElementById('unlockBtn');
const err = document.getElementById('err');
function showErr(msg) {
  err.textContent = msg;
  card.classList.remove('shake');
  void card.offsetWidth;
  card.classList.add('shake');
}
async function submitPin() {
  const pin = input.value.trim();
  if (pin.length < 4) { showErr('Enter all 4 digits'); return; }
  err.textContent = '';
  btn.disabled = true;
  btn.textContent = 'Checking...';
  try {
    const res = await fetch('/drop/${session.token}/unlock', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ pin })
    });
    if (res.ok) { location.reload(); return; }
    const d = await res.json().catch(() => ({}));
    showErr(d.error || 'Incorrect PIN');
  } catch (e) {
    showErr('Connection error — try again');
  } finally {
    btn.disabled = false;
    btn.textContent = 'Unlock Files';
  }
}
btn.onclick = submitPin;
input.addEventListener('keydown', (e) => { if (e.key === 'Enter') submitPin(); });
</script>
</body>
</html>"""
    }

    private fun renderBrowserDropHtml(session: BrowserDropSession): String {
        val safeSender = escapeHtml(session.senderName)
        val totalSizeLabel = FormatUtils.formatBytes(session.totalBytes)
        val itemsHtml = buildString {
            session.files.forEachIndexed { idx, f ->
                val safeName = escapeHtml(f.fileName)
                val sizeLabel = if (f.sizeBytes > 0L) FormatUtils.formatBytes(f.sizeBytes) else "File"
                val dlUrl = "/drop/${session.token}/file/$idx"
                append(
                    """
                    <div class="file-row">
                      <div class="file-meta">
                        <div class="file-name">$safeName</div>
                        <div class="file-sub">$sizeLabel</div>
                      </div>
                      <button class="dl-btn" type="button" onclick="startDl(this, '$dlUrl', '${safeName.replace("'", "")}', ${f.sizeBytes})">Download</button>
                    </div>
                    """.trimIndent()
                )
            }
        }
        val zipBanner = if (session.files.size > 1) {
            """<a class="zip-btn" href="/drop/${session.token}/zip">Download All ${session.files.size} Files (.zip)</a>"""
        } else ""

        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>ZapFox Drop from $safeSender</title>
<style>
  :root { --bg:#FAFAFA; --card:#FFFFFF; --sub:#F4F4F5; --border:#E4E4E7; --text:#18181B; --muted:#71717A; --accent:#F97316; --accent-hover:#EA580C; --accent-fg:#FFFFFF; --ok:#10B981; }
  @media (prefers-color-scheme: dark) {
    :root { --bg:#09090B; --card:#111113; --sub:#18181B; --border:#27272A; --text:#FAFAFA; --muted:#A1A1AA; --accent:#F97316; --accent-hover:#FB923C; --accent-fg:#18181B; --ok:#34D399; }
  }
  * { box-sizing:border-box; }
  body { margin:0; min-height:100vh; background:var(--bg); color:var(--text); font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif; padding:24px 16px 40px; }
  .wrap { max-width:440px; margin:0 auto; }
  .card { background:var(--card); border:1px solid var(--border); border-radius:12px; padding:22px; margin-bottom:14px; animation:cardRise 320ms cubic-bezier(0.22,1,0.36,1) both; }
  .card:nth-child(2) { animation-delay:60ms; }
  @keyframes cardRise { from { opacity:0; transform:translateY(14px); } to { opacity:1; transform:translateY(0); } }
  @keyframes pulseDot { 0%,100% { opacity:1; transform:scale(1); } 50% { opacity:0.45; transform:scale(0.86); } }
  @keyframes shimmer { from { background-position:-200% 0; } to { background-position:200% 0; } }
  .brand { display:flex; align-items:center; justify-content:space-between; margin-bottom:16px; }
  .brand-l { display:flex; align-items:center; gap:10px; font-weight:700; font-size:15px; letter-spacing:-0.02em; }
  .logo { width:34px; height:34px; border-radius:8px; background:var(--sub); border:1px solid var(--border); display:grid; place-items:center; color:var(--accent); }
  .pill { display:inline-flex; align-items:center; gap:6px; padding:4px 10px; border-radius:6px; background:var(--sub); border:1px solid var(--border); font-size:11px; font-weight:600; color:var(--muted); }
  .dot { width:7px; height:7px; border-radius:50%; background:var(--ok); animation:pulseDot 2s ease-in-out infinite; }
  h1 { margin:0 0 4px; font-size:19px; font-weight:600; letter-spacing:-0.02em; }
  .sub { margin:0 0 14px; color:var(--muted); font-size:13px; }
  .meta { display:grid; grid-template-columns:1fr 1fr; gap:8px; margin-bottom:14px; }
  .stat { background:var(--sub); border:1px solid var(--border); border-radius:8px; padding:10px 12px; }
  .stat-l { font-size:10px; text-transform:uppercase; letter-spacing:0.06em; color:var(--muted); font-weight:600; margin-bottom:3px; }
  .stat-v { font-size:13px; font-weight:600; font-family:ui-monospace,Menlo,monospace; font-variant-numeric:tabular-nums; }
  .zip-btn { display:block; width:100%; text-align:center; padding:13px; border-radius:8px; background:var(--accent); color:var(--accent-fg); font-weight:700; font-size:14px; text-decoration:none; margin-bottom:12px; transition:background 140ms ease; }
  .zip-btn:hover { background:var(--accent-hover); }
  .file-row { display:flex; align-items:center; justify-content:space-between; gap:10px; padding:12px 14px; background:var(--sub); border:1px solid var(--border); border-radius:8px; margin-bottom:8px; }
  .file-meta { min-width:0; flex:1; }
  .file-name { font-weight:600; font-size:13px; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
  .file-sub { font-size:12px; color:var(--muted); margin-top:2px; font-family:ui-monospace,Menlo,monospace; font-variant-numeric:tabular-nums; }
  .dl-btn { flex-shrink:0; min-height:36px; padding:8px 14px; border:0; border-radius:6px; background:var(--accent); color:var(--accent-fg); font-weight:700; font-size:12px; cursor:pointer; transition:background 140ms ease,transform 100ms ease; }
  .dl-btn:hover { background:var(--accent-hover); }
  .dl-btn:active { transform:scale(0.98); }
  .dl-btn:disabled { opacity:0.7; cursor:default; }
  .prog { display:none; margin-top:12px; }
  .prog.show { display:block; }
  .track { width:100%; height:7px; border-radius:4px; background:var(--sub); border:1px solid var(--border); overflow:hidden; }
  .fill { height:100%; width:0%; background:var(--accent); transition:width 120ms linear; }
  .fill.ind { width:100%; background:linear-gradient(90deg,var(--sub),var(--accent),var(--sub)); background-size:200% 100%; animation:shimmer 1.2s linear infinite; }
  .prog-txt { display:flex; justify-content:space-between; margin-top:5px; font-size:11px; color:var(--muted); font-family:ui-monospace,Menlo,monospace; font-variant-numeric:tabular-nums; }
  .up-title { font-weight:600; font-size:15px; margin:0 0 6px; }
  .up-sub { font-size:13px; color:var(--muted); margin:0 0 12px; }
  .up-label { display:block; width:100%; text-align:center; padding:13px; border-radius:8px; border:1px dashed var(--muted); background:var(--sub); font-weight:600; font-size:13px; color:var(--text); cursor:pointer; }
  input[type=file] { display:none; }
  #upStatus { margin-top:10px; font-size:12px; font-weight:600; color:var(--ok); }
  .foot { text-align:center; font-size:12px; color:var(--muted); margin-top:10px; }
  .foot a { color:var(--accent); font-weight:600; text-decoration:none; }
  @media (prefers-reduced-motion: reduce) { .card, .dot, .fill.ind { animation:none !important; transition:none !important; } }
</style>
</head>
<body>
  <div class="wrap">
    <div class="card">
      <div class="brand">
        <div class="brand-l">
          <div class="logo"><svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><polygon points="13 2 3 14 12 14 11 22 21 10 12 10 13 2"/></svg></div>
          <span>ZapFox</span>
        </div>
        <span class="pill"><span class="dot"></span>Live &bull; No Ads</span>
      </div>
      <h1>Wi-Fi Drop</h1>
      <p class="sub">From <strong>$safeSender</strong> &bull; No app install required.</p>
      <div class="meta">
        <div class="stat"><div class="stat-l">Total Size</div><div class="stat-v">$totalSizeLabel</div></div>
        <div class="stat"><div class="stat-l">Session Live</div><div class="stat-v" id="elapsed">00:00</div></div>
      </div>
      $zipBanner
      $itemsHtml
      <div class="prog" id="prog">
        <div class="track"><div class="fill" id="fill"></div></div>
        <div class="prog-txt"><span id="progL">Preparing...</span><span id="progR">0%</span></div>
      </div>
    </div>
    <div class="card">
      <p class="up-title">Send Files Back to $safeSender</p>
      <p class="up-sub">Pick photos or files from this device to send directly over Wi-Fi.</p>
      <label class="up-label" for="filePick">+ Choose Files to Send Back</label>
      <input id="filePick" type="file" multiple />
      <div id="upStatus"></div>
    </div>
    <div class="foot">Zero ads &bull; Direct Wi-Fi &bull; <a href="/invite">Install ZapFox (.apk)</a></div>
  </div>
<script>
const startedAt = ${session.createdAtMs};
const elapsedEl = document.getElementById('elapsed');
function tick() {
  const s = Math.max(0, Math.floor((Date.now() - startedAt) / 1000));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
  elapsedEl.textContent = (h > 0 ? String(h).padStart(2,'0') + ':' : '') + String(m).padStart(2,'0') + ':' + String(sec).padStart(2,'0');
}
tick();
setInterval(tick, 1000);

function fmt(b) {
  if (!b || b <= 0) return '0 B';
  const u = ['B','KB','MB','GB'], i = Math.min(Math.floor(Math.log(b) / Math.log(1024)), 3);
  return (b / Math.pow(1024, i)).toFixed(i === 0 ? 0 : 1) + ' ' + u[i];
}
async function startDl(btn, url, name, totalHint) {
  const prog = document.getElementById('prog'), fill = document.getElementById('fill'), pL = document.getElementById('progL'), pR = document.getElementById('progR');
  btn.disabled = true; btn.textContent = 'Saving...';
  prog.classList.add('show'); fill.classList.add('ind'); pL.textContent = 'Connecting...'; pR.textContent = '';
  const fallback = () => { const a = document.createElement('a'); a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove(); };
  try {
    const res = await fetch(url);
    if (!res.ok) throw new Error('HTTP ' + res.status);
    const total = parseInt(res.headers.get('Content-Length') || '0', 10) || totalHint;
    if (!res.body || !res.body.getReader || total > 350 * 1024 * 1024) {
      fallback(); fill.classList.remove('ind'); fill.style.width = '100%'; pL.textContent = 'Started ' + name; pR.textContent = 'Done'; btn.textContent = 'Started'; btn.disabled = false; return;
    }
    fill.classList.remove('ind');
    const reader = res.body.getReader(), chunks = [];
    let loaded = 0;
    while (true) {
      const step = await reader.read();
      if (step.done) break;
      chunks.push(step.value); loaded += step.value.length;
      if (total > 0) {
        const pct = Math.min(100, Math.round(loaded * 100 / total));
        fill.style.width = pct + '%'; pL.textContent = fmt(loaded) + ' / ' + fmt(total); pR.textContent = pct + '%';
      } else { pL.textContent = fmt(loaded); pR.textContent = '...'; }
    }
    const blob = new Blob(chunks), bUrl = URL.createObjectURL(blob), a = document.createElement('a');
    a.href = bUrl; a.download = name; document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(bUrl), 4000);
    fill.style.width = '100%'; pL.textContent = 'Saved ' + name; pR.textContent = '100%';
    btn.textContent = 'Saved'; btn.disabled = false;
  } catch (e) {
    fill.classList.remove('ind'); fallback();
    pL.textContent = 'Started browser download'; pR.textContent = ''; btn.textContent = 'Download'; btn.disabled = false;
  }
}

const input = document.getElementById('filePick');
const statusEl = document.getElementById('upStatus');
input.addEventListener('change', async () => {
  const files = Array.from(input.files || []);
  if (!files.length) return;
  for (let i = 0; i < files.length; i++) {
    const f = files[i];
    statusEl.textContent = 'Sending ' + f.name + ' (' + (i + 1) + '/' + files.length + ')...';
    try {
      const res = await fetch('/drop/${session.token}/upload?name=' + encodeURIComponent(f.name), {
        method: 'POST',
        headers: { 'Content-Type': f.type || 'application/octet-stream' },
        body: f
      });
      if (!res.ok) throw new Error('HTTP ' + res.status);
    } catch (e) {
      statusEl.textContent = 'Failed sending ' + f.name + ': ' + e.message;
      return;
    }
  }
  statusEl.textContent = 'Sent ' + files.length + ' file(s) to $safeSender!';
  input.value = '';
});
</script>
</body>
</html>"""
    }

    private fun openUriInputStream(uri: Uri): java.io.InputStream? {
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val f = File(uri.path!!)
            if (f.exists()) return FileInputStream(f)
        }
        return runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
    }

    private fun streamBrowserDropUri(out: OutputStream, file: BrowserDropFile) {
        val uri = Uri.parse(file.uriString)
        val safeName = file.fileName.replace("\"", "_")
        val stream = openUriInputStream(uri)
        if (stream == null) {
            writeJson(out, 404, """{"error":"Unable to open shared file"}""", keepAlive = false)
            return
        }
        stream.use { input ->
            val head = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${file.mimeType.ifBlank { "application/octet-stream" }}\r\n")
                append("Content-Disposition: attachment; filename=\"$safeName\"\r\n")
                if (file.sizeBytes > 0L) append("Content-Length: ${file.sizeBytes}\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(head.toByteArray(Charsets.UTF_8))
            val buf = ByteArray(262_144)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                out.write(buf, 0, r)
            }
            out.flush()
        }
    }

    private fun streamBrowserDropZip(out: OutputStream, session: BrowserDropSession) {
        val zipName = "ZapFox_Drop_${session.token}.zip"
        val head = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/zip\r\n")
            append("Content-Disposition: attachment; filename=\"$zipName\"\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.UTF_8))
        val used = HashSet<String>()
        java.util.zip.ZipOutputStream(out).use { zos ->
            val buf = ByteArray(131_072)
            for (f in session.files) {
                var name = f.fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }
                var dup = 1
                while (!used.add(name)) {
                    val stem = name.substringBeforeLast('.')
                    val ext = name.substringAfterLast('.', "")
                    name = if (ext.isNotBlank()) "${stem}_$dup.$ext" else "${stem}_$dup"
                    dup++
                }
                val input = openUriInputStream(Uri.parse(f.uriString)) ?: continue
                input.use { stream ->
                    zos.putNextEntry(java.util.zip.ZipEntry(name))
                    while (true) {
                        val r = stream.read(buf)
                        if (r <= 0) break
                        zos.write(buf, 0, r)
                    }
                    zos.closeEntry()
                }
            }
            zos.finish()
        }
    }

    private fun renderOfflineInviteHtml(deviceName: String): String {
        val safeName = FormatUtils.jsonEscape(deviceName)
        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Install ZapFox — Offline Share</title>
<style>
  body { margin:0; min-height:100vh; display:grid; place-items:center; background:#09090B; color:#FAFAFA; font-family:Inter,-apple-system,sans-serif; padding:24px; }
  .box { max-width:420px; width:100%; background:#111113; border:1px solid #27272A; border-radius:12px; padding:26px; text-align:center; }
  img { width:56px; height:56px; border-radius:10px; border:1px solid #27272A; margin-bottom:14px; }
  h1 { margin:0 0 8px; font-size:20px; font-weight:600; letter-spacing:-0.02em; }
  p { margin:0 0 20px; color:#A1A1AA; font-size:14px; line-height:1.5; }
  .btn { display:inline-block; width:100%; padding:13px 18px; border-radius:8px; background:#F97316; color:#18181B; font-weight:600; font-size:14px; text-decoration:none; }
  .steps { margin-top:18px; text-align:left; font-size:12px; color:#A1A1AA; background:#18181B; border:1px solid #27272A; border-radius:8px; padding:12px 14px; line-height:1.6; }
</style>
</head>
<body>
  <div class="box">
    <img src="/api/v1/icon.png" alt="ZapFox" />
    <h1>ZapFox Offline Share</h1>
    <p><strong>$safeName</strong> invited you to install ZapFox for 1 Gbps offline Wi-Fi file sharing, FTP, &amp; 2-way clipboard sync.</p>
    <a class="btn" href="/invite/ZapFox.apk">Download ZapFox (.apk)</a>
    <div class="steps">
      <strong>Quick Setup (Zero Internet Needed):</strong><br/>
      1. Tap Download above.<br/>
      2. Open the downloaded file &amp; tap Install.<br/>
      3. Open ZapFox and tap <strong>Receive</strong> to pair instantly!
    </div>
  </div>
</body>
</html>"""
    }

    private fun streamFileAttachment(out: OutputStream, file: File, fileName: String, contentType: String) {
        val head = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Disposition: attachment; filename=\"$fileName\"\r\n")
            append("Content-Length: ${file.length()}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.UTF_8))
        FileInputStream(file).use { input ->
            val buf = ByteArray(262_144)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                out.write(buf, 0, r)
            }
        }
        out.flush()
    }

    private suspend fun handleRangeDownload(
        transferId: String,
        rangeHeader: String?,
        output: OutputStream,
        keepAlive: Boolean
    ): Boolean {
        val entity = transferEngine.getTransferById(transferId)
        if (entity == null || entity.sourceUri.isBlank()) {
            writeJson(output, 404, """{"error":"File not available"}""", keepAlive)
            return keepAlive
        }
        val uri = Uri.parse(entity.sourceUri)
        val total = entity.totalBytes.coerceAtLeast(0L)
        var start = 0L
        var end = if (total > 0L) total - 1L else 0L
        var isPartial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").split("-")
            val s = spec.getOrNull(0)?.toLongOrNull()
            val e = spec.getOrNull(1)?.toLongOrNull()
            if (s != null && s in 0L until total) {
                start = s
                end = (e ?: (total - 1L)).coerceIn(start, total - 1L)
                isPartial = true
            }
        }
        val length = if (total > 0L) (end - start + 1L) else 0L
        val safeName = entity.fileName.replace("\"", "_")
        val reuseConn = keepAlive && total > 0L

        val header = buildString {
            append(if (isPartial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: ${entity.mimeType}\r\n")
            append("Content-Disposition: attachment; filename=\"$safeName\"\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (total > 0L) {
                append("Content-Length: $length\r\n")
                if (isPartial) append("Content-Range: bytes $start-$end/$total\r\n")
            }
            append("Access-Control-Allow-Origin: *\r\n")
            if (reuseConn) {
                append("Connection: keep-alive\r\n")
                append("Keep-Alive: timeout=30, max=500\r\n\r\n")
            } else {
                append("Connection: close\r\n\r\n")
            }
        }

        // Fast O(1) random-access FileChannel seek via ParcelFileDescriptor (supports both content:// and file:// batch ZIPs)
        val pfd = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val f = File(uri.path!!)
            if (f.exists()) runCatching { android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull() else null
        } else {
            runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        }
        if (pfd != null) {
            pfd.use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).channel.use { channel ->
                    output.write(header.toByteArray(Charsets.UTF_8))
                    val buffer = ByteArray(1_048_576) // 1 MB Gigabit streaming buffer
                    val byteBuf = java.nio.ByteBuffer.wrap(buffer)
                    var pos = start
                    var remaining = length
                    var sentTotal = start
                    var windowBytes = 0L
                    var lastReportNs = System.nanoTime()

                    while (remaining > 0L || total == 0L) {
                        byteBuf.clear()
                        val toRead = if (total == 0L) buffer.size else minOf(remaining, buffer.size.toLong()).toInt()
                        byteBuf.limit(toRead)
                        val read = channel.read(byteBuf, pos)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        pos += read
                        sentTotal += read
                        windowBytes += read
                        if (total > 0L) remaining -= read

                        val nowNs = System.nanoTime()
                        val elapsedMs = (nowNs - lastReportNs) / 1_000_000L
                        if (elapsedMs >= 250L) {
                            val speed = ((windowBytes * 1000L) / elapsedMs.coerceAtLeast(1L))
                            transferEngine.reportDownloadProgressAsync(transferId, sentTotal, total, speed, deltaBytes = windowBytes)
                            windowBytes = 0L
                            lastReportNs = nowNs
                        }
                    }
                    output.flush()
                    if (windowBytes > 0L) {
                        transferEngine.reportDownloadProgressAsync(transferId, sentTotal, total, 0L, deltaBytes = windowBytes)
                    }
                    if (total == 0L || (!isPartial && sentTotal >= total) || (isPartial && end >= total - 1L && remaining == 0L)) {
                        transferEngine.markDownloadCompleted(transferId, maxOf(total, sentTotal))
                    }
                    return reuseConn && (total == 0L || remaining == 0L)
                }
            }
        }

        context.contentResolver.openInputStream(uri)?.use { input ->
            if (start > 0L) {
                var remainingSkip = start
                val skipBuf = ByteArray(65_536)
                while (remainingSkip > 0L) {
                    val skipped = input.skip(remainingSkip)
                    if (skipped <= 0L) {
                        val dropped = input.read(skipBuf, 0, minOf(remainingSkip, skipBuf.size.toLong()).toInt())
                        if (dropped <= 0) break
                        remainingSkip -= dropped
                    } else {
                        remainingSkip -= skipped
                    }
                }
            }
            output.write(header.toByteArray(Charsets.UTF_8))

            val buffer = ByteArray(1_048_576)
            var remaining = length
            var sentTotal = start
            var windowBytes = 0L
            var lastReportNs = System.nanoTime()

            while (remaining > 0L || total == 0L) {
                val toRead = if (total == 0L) buffer.size else minOf(remaining, buffer.size.toLong()).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read <= 0) break
                output.write(buffer, 0, read)
                sentTotal += read
                windowBytes += read
                if (total > 0L) remaining -= read

                val nowNs = System.nanoTime()
                val elapsedMs = (nowNs - lastReportNs) / 1_000_000L
                if (elapsedMs >= 250L) {
                    val speed = ((windowBytes * 1000L) / elapsedMs.coerceAtLeast(1L))
                    transferEngine.reportDownloadProgressAsync(transferId, sentTotal, total, speed, deltaBytes = windowBytes)
                    windowBytes = 0L
                    lastReportNs = nowNs
                }
            }
            output.flush()
            if (total == 0L || sentTotal >= total) {
                transferEngine.markDownloadCompleted(transferId, maxOf(total, sentTotal))
            }
            return reuseConn && (total == 0L || remaining == 0L)
        } ?: run {
            writeJson(output, 404, """{"error":"Unable to open file stream"}""", keepAlive)
            return keepAlive
        }
    }

    private fun writeAttachment(out: OutputStream, fileName: String, contentType: String, body: ByteArray) {
        val head = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Disposition: attachment; filename=\"$fileName\"\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(body)
        out.flush()
    }

    private fun writeJson(out: OutputStream, status: Int, json: String, keepAlive: Boolean = true) {
        val reason = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            else -> "Error"
        }
        writeResponse(out, status, reason, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8), keepAlive)
    }

    private fun writeResponse(
        out: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        keepAlive: Boolean = true
    ) {
        val head = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Content-Type, X-Beam-Token, X-Clip-Label, X-Ftp-Token\r\n")
            append("Access-Control-Allow-Methods: GET, POST, PUT, DELETE, OPTIONS\r\n")
            if (keepAlive) {
                append("Connection: keep-alive\r\n")
                append("Keep-Alive: timeout=30, max=500\r\n\r\n")
            } else {
                append("Connection: close\r\n\r\n")
            }
        }
        out.write(head.toByteArray(Charsets.UTF_8))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private fun handleWebFileManagerRoute(
        method: String,
        path: String,
        queryParams: Map<String, String>,
        headers: Map<String, String>,
        contentLengthLong: Long,
        input: BufferedInputStream,
        output: OutputStream,
        keepAlive: Boolean
    ): Boolean {
        val ftp = ftpServer
        val ftpState = ftp?.state?.value
        val settings = settingsProvider()

        if (method == "GET" && (path == "/files" || path == "/files/")) {
            val html = if (ftpState != null && ftpState.isRunning) {
                WebFileManagerHtml.render(
                    deviceName = settings.deviceName,
                    folderLabel = ftpState.folderLabel,
                    ftpUrl = ftpState.ftpUrl,
                    anonymousAllowed = ftpState.anonymousAllowed,
                    readOnly = ftpState.readOnly
                )
            } else {
                WebFileManagerHtml.renderOffline(settings.deviceName)
            }
            writeResponse(output, 200, "OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8), keepAlive)
            return keepAlive
        }

        if (ftp == null || ftpState == null || !ftpState.isRunning) {
            writeJson(output, 503, """{"ok":false,"error":"ZapFox FTP Server is currently stopped"}""", keepAlive = false)
            return false
        }

        if (method == "GET" && path == "/files/explorer.bat") {
            val targetUrl = if (ftpState.anonymousAllowed || ftpState.username.isBlank()) {
                "ftp://${ftpState.localIp}:${ftpState.port}/"
            } else {
                "ftp://${Uri.encode(ftpState.username)}@${ftpState.localIp}:${ftpState.port}/"
            }
            val bat = buildString {
                append("@echo off\r\n")
                append("title ZapFox Windows Explorer FTP Launcher\r\n")
                append("echo Opening ZapFox folder in Windows File Explorer ($targetUrl)...\r\n")
                append("start \"\" explorer.exe \"$targetUrl\"\r\n")
                append("exit /b 0\r\n")
            }.toByteArray(Charsets.UTF_8)
            val head = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Content-Disposition: attachment; filename=\"Open_ZapFox_FTP_Explorer.bat\"\r\n")
                append("Content-Length: ${bat.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(head.toByteArray(Charsets.UTF_8))
            output.write(bat)
            output.flush()
            return false
        }

        if (method == "POST" && path == "/api/v1/ftp/auth") {
            val bodyBytes = readExactBytes(input, contentLengthLong.coerceAtMost(8_192L).toInt())
            val req = runCatching { JSONObject(bodyBytes.toString(Charsets.UTF_8)) }.getOrNull()
            val suppliedUser = req?.optString("username").orEmpty()
            val suppliedPass = req?.optString("password").orEmpty()
            if (settings.ftpAnonymous || (suppliedUser == settings.ftpUsername && suppliedPass == settings.ftpPassword)) {
                val tok = issueFtpWebToken()
                val resp = JSONObject().apply {
                    put("ok", true)
                    put("token", tok)
                }.toString()
                writeJson(output, 200, resp, keepAlive)
            } else {
                writeJson(output, 401, """{"ok":false,"error":"Invalid FTP username or password"}""", keepAlive = false)
                return false
            }
            return keepAlive
        }

        if (method == "POST" && path == "/api/v1/ftp/batch-zip") {
            val bodyBytes = readExactBytes(input, contentLengthLong.coerceAtMost(262_144L).toInt())
            val bodyText = bodyBytes.toString(Charsets.UTF_8)
            var formTok = ""
            val rawPaths = mutableListOf<String>()
            val ctype = headers["content-type"].orEmpty().lowercase()
            if (ctype.contains("application/json")) {
                val obj = runCatching { JSONObject(bodyText) }.getOrNull()
                val arr = obj?.optJSONArray("paths")
                if (arr != null) {
                    for (i in 0 until arr.length()) rawPaths.add(arr.optString(i))
                }
            } else {
                bodyText.split("&").forEach { pair ->
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        val k = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault("")
                        val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault("")
                        when (k) {
                            "ftok" -> formTok = v
                            "paths" -> {
                                val arr = runCatching { JSONArray(v) }.getOrNull()
                                if (arr != null) {
                                    for (i in 0 until arr.length()) rawPaths.add(arr.optString(i))
                                }
                            }
                        }
                    }
                }
            }
            val effectiveQuery = if (formTok.isNotBlank() && !queryParams.containsKey("ftok")) {
                queryParams + ("ftok" to formTok)
            } else queryParams
            if (!isFtpWebAuthorized(headers, effectiveQuery)) {
                writeJson(output, 401, """{"ok":false,"error":"Authentication required"}""", keepAlive = false)
                return false
            }
            val cleaned = rawPaths.filter { it.isNotBlank() }
            if (cleaned.isEmpty()) {
                writeJson(output, 400, """{"ok":false,"error":"No files selected"}""", keepAlive = false)
                return false
            }
            val safeZipName = "ZapFox_Selected_${cleaned.size}_Items.zip"
            val head = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/zip\r\n")
                append("Content-Disposition: attachment; filename=\"$safeZipName\"\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(head.toByteArray(Charsets.UTF_8))
            ftp.streamSelectedAsZipPublic(cleaned, output)
            output.flush()
            return false
        }

        if (!isFtpWebAuthorized(headers, queryParams)) {
            writeJson(output, 401, """{"ok":false,"error":"Authentication required"}""", keepAlive = false)
            return false
        }

        if (method == "GET" && path == "/api/v1/ftp/list") {
            val reqPath = queryParams["path"].orEmpty().ifBlank { "/" }
            val items = ftp.listPublic(reqPath)
            if (items == null) {
                writeJson(output, 404, """{"ok":false,"error":"Folder not found"}""", keepAlive)
                return keepAlive
            }
            val arr = JSONArray()
            for (item in items) {
                arr.put(
                    JSONObject().apply {
                        put("name", item.name)
                        put("isDir", item.isDir)
                        put("sizeBytes", item.sizeBytes)
                        put("lastModifiedMs", item.lastModifiedMs)
                    }
                )
            }
            val resp = JSONObject().apply {
                put("ok", true)
                put("path", reqPath)
                put("readOnly", settings.ftpReadOnly)
                put("items", arr)
            }.toString()
            writeJson(output, 200, resp, keepAlive)
            return keepAlive
        }

        if (method == "GET" && path == "/api/v1/ftp/thumb") {
            val reqPath = queryParams["path"].orEmpty()
            val bytes = if (reqPath.isNotBlank()) ftp.generateThumbnailPublic(reqPath, 280) else null
            if (bytes == null || bytes.isEmpty()) {
                writeJson(output, 404, """{"ok":false,"error":"No thumbnail available"}""", keepAlive)
                return keepAlive
            }
            val head = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: image/jpeg\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Cache-Control: private, max-age=300\r\n")
                if (keepAlive) append("Connection: keep-alive\r\n\r\n")
                else append("Connection: close\r\n\r\n")
            }
            output.write(head.toByteArray(Charsets.UTF_8))
            output.write(bytes)
            output.flush()
            return keepAlive
        }

        if (method == "GET" && path == "/api/v1/ftp/get") {
            val reqPath = queryParams["path"].orEmpty()
            val isInline = queryParams["inline"] == "1"
            val stat = ftp.statPublic(reqPath)
            val stream = if (stat != null && !stat.isDir) ftp.openInputPublic(reqPath) else null
            if (stat == null || stat.isDir || stream == null) {
                writeJson(output, 404, """{"ok":false,"error":"File not found"}""", keepAlive = false)
                return false
            }
            val safeName = stat.name.replace("\"", "_").replace("\r", "").replace("\n", "")
            val ext = stat.name.substringAfterLast('.', "").lowercase()
            val contentType = if (isInline) {
                when (ext) {
                    "jpg", "jpeg" -> "image/jpeg"
                    "png" -> "image/png"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    "bmp" -> "image/bmp"
                    "mp4", "m4v" -> "video/mp4"
                    "webm" -> "video/webm"
                    "mov" -> "video/quicktime"
                    "mkv" -> "video/x-matroska"
                    "pdf" -> "application/pdf"
                    else -> "application/octet-stream"
                }
            } else {
                "application/octet-stream"
            }
            val disposition = if (isInline) "inline" else "attachment"
            val head = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Disposition: $disposition; filename=\"$safeName\"\r\n")
                if (stat.sizeBytes >= 0L) append("Content-Length: ${stat.sizeBytes}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(head.toByteArray(Charsets.UTF_8))
            stream.use { src ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val r = src.read(buf)
                    if (r <= 0) break
                    output.write(buf, 0, r)
                }
            }
            output.flush()
            return false
        }

        if (method == "GET" && path == "/api/v1/ftp/zip") {
            val reqPath = queryParams["path"].orEmpty().ifBlank { "/" }
            val stat = ftp.statPublic(reqPath)
            if (stat == null || !stat.isDir) {
                writeJson(output, 404, """{"ok":false,"error":"Folder not found"}""", keepAlive = false)
                return false
            }
            val rawFolderName = if (reqPath == "/") ftpState.folderLabel else stat.name
            val safeZipName = rawFolderName
                .replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_")
                .ifBlank { "ZapFox_Folder" } + ".zip"
            val head = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/zip\r\n")
                append("Content-Disposition: attachment; filename=\"$safeZipName\"\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(head.toByteArray(Charsets.UTF_8))
            ftp.streamFolderAsZipPublic(reqPath, output)
            output.flush()
            return false
        }

        if (method == "POST" && path == "/api/v1/ftp/upload") {
            if (settings.ftpReadOnly) {
                writeJson(output, 403, """{"ok":false,"error":"Server is in Read-Only mode"}""", keepAlive = false)
                return false
            }
            val dirPath = queryParams["path"].orEmpty().ifBlank { "/" }
            val fileName = queryParams["name"].orEmpty()
                .replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_")
                .ifBlank { "upload_${System.currentTimeMillis()}.bin" }
            val targetPath = if (dirPath == "/") "/$fileName" else "${dirPath.trimEnd('/')}/$fileName"
            val outStream = ftp.openOutputPublic(targetPath)
            if (outStream == null) {
                writeJson(output, 500, """{"ok":false,"error":"Cannot write file to destination folder"}""", keepAlive = false)
                return false
            }
            var remaining = contentLengthLong
            var streamOk = true
            try {
                outStream.use { dst ->
                    val buf = ByteArray(128 * 1024)
                    while (remaining > 0L) {
                        val toRead = minOf(remaining, buf.size.toLong()).toInt()
                        val r = input.read(buf, 0, toRead)
                        if (r <= 0) {
                            streamOk = false
                            break
                        }
                        dst.write(buf, 0, r)
                        remaining -= r
                    }
                    dst.flush()
                }
            } catch (_: Exception) {
                streamOk = false
            }
            if (!streamOk) {
                writeJson(output, 400, """{"ok":false,"error":"Upload interrupted before completion"}""", keepAlive = false)
                return false
            }
            ftp.refreshMetadata()
            writeJson(output, 200, """{"ok":true}""", keepAlive)
            return keepAlive
        }

        if (method == "POST" && path == "/api/v1/ftp/mkdir") {
            if (settings.ftpReadOnly) {
                writeJson(output, 403, """{"ok":false,"error":"Server is in Read-Only mode"}""", keepAlive)
                return keepAlive
            }
            val bodyBytes = readExactBytes(input, contentLengthLong.coerceAtMost(8_192L).toInt())
            val req = runCatching { JSONObject(bodyBytes.toString(Charsets.UTF_8)) }.getOrNull()
            val target = req?.optString("path").orEmpty()
            val ok = target.isNotBlank() && ftp.mkdirPublic(target)
            writeJson(output, if (ok) 200 else 400, if (ok) """{"ok":true}""" else """{"ok":false,"error":"Create folder failed"}""", keepAlive)
            return keepAlive
        }

        if (method == "POST" && path == "/api/v1/ftp/rename") {
            if (settings.ftpReadOnly) {
                writeJson(output, 403, """{"ok":false,"error":"Server is in Read-Only mode"}""", keepAlive)
                return keepAlive
            }
            val bodyBytes = readExactBytes(input, contentLengthLong.coerceAtMost(8_192L).toInt())
            val req = runCatching { JSONObject(bodyBytes.toString(Charsets.UTF_8)) }.getOrNull()
            val from = req?.optString("from").orEmpty()
            val to = req?.optString("to").orEmpty()
            val ok = from.isNotBlank() && to.isNotBlank() && ftp.renamePublic(from, to)
            writeJson(output, if (ok) 200 else 400, if (ok) """{"ok":true}""" else """{"ok":false,"error":"Rename failed"}""", keepAlive)
            return keepAlive
        }

        if (method == "POST" && path == "/api/v1/ftp/delete") {
            if (settings.ftpReadOnly) {
                writeJson(output, 403, """{"ok":false,"error":"Server is in Read-Only mode"}""", keepAlive)
                return keepAlive
            }
            val bodyBytes = readExactBytes(input, contentLengthLong.coerceAtMost(8_192L).toInt())
            val req = runCatching { JSONObject(bodyBytes.toString(Charsets.UTF_8)) }.getOrNull()
            val target = req?.optString("path").orEmpty()
            val ok = target.isNotBlank() && ftp.deletePublic(target)
            writeJson(output, if (ok) 200 else 400, if (ok) """{"ok":true}""" else """{"ok":false,"error":"Delete failed"}""", keepAlive)
            return keepAlive
        }

        if (method == "POST" && path == "/api/v1/ftp/batch-delete") {
            if (settings.ftpReadOnly) {
                writeJson(output, 403, """{"ok":false,"error":"Server is in Read-Only mode"}""", keepAlive)
                return keepAlive
            }
            val bodyBytes = readExactBytes(input, contentLengthLong.coerceAtMost(262_144L).toInt())
            val req = runCatching { JSONObject(bodyBytes.toString(Charsets.UTF_8)) }.getOrNull()
            val arr = req?.optJSONArray("paths")
            val paths = mutableListOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i)
                    if (p.isNotBlank()) paths.add(p)
                }
            }
            if (paths.isEmpty()) {
                writeJson(output, 400, """{"ok":false,"error":"No items selected"}""", keepAlive)
                return keepAlive
            }
            val deleted = ftp.deleteBatchPublic(paths)
            writeJson(output, 200, """{"ok":true,"deleted":$deleted}""", keepAlive)
            return keepAlive
        }

        writeJson(output, 404, """{"ok":false,"error":"Unknown file manager route"}""", keepAlive)
        return keepAlive
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toString("UTF-8")
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            out.write(b)
            prev = b
        }
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val clamped = length.coerceAtMost(20 * 1024 * 1024)
        val buf = ByteArray(clamped)
        var readTotal = 0
        while (readTotal < clamped) {
            val r = input.read(buf, readTotal, clamped - readTotal)
            if (r <= 0) break
            readTotal += r
        }
        return if (readTotal == clamped) buf else buf.copyOf(readTotal)
    }

    private fun parseQuery(query: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        query.split("&").forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = decodeSegment(pair.substring(0, eq))
                val v = decodeSegment(pair.substring(eq + 1))
                map[k] = v
            }
        }
        return map
    }

    private fun decodeSegment(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    private fun getLauncherIconPng(): ByteArray {
        cachedIconPng?.let { return it }
        return runCatching {
            val drawable = ContextCompat.getDrawable(context, R.mipmap.ic_launcher) ?: return ByteArray(0)
            val size = 192
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            bmp.recycle()
            baos.toByteArray().also { cachedIconPng = it }
        }.getOrDefault(ByteArray(0))
    }
}
