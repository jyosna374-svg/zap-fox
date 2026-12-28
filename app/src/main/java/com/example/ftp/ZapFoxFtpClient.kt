package com.example.ftp

import android.content.Context
import android.net.Uri
import com.example.cloud.CloudCryptoAndMedia
import com.example.transfer.ResumableTransferEngine
import com.example.util.TransferNotificationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.UUID

/**
 * Pure-Kotlin Passive-Mode FTP Client for ZapFox.
 * Connects to any FTP server (another ZapFox phone, Windows/Mac/Linux PC, NAS, router USB drive)
 * with live upload/download progress, status bar alerts, and Transfer History integration.
 */
class ZapFoxFtpClient(
    private val context: Context,
    private val transferEngine: ResumableTransferEngine,
    private val notificationManager: TransferNotificationManager
) {
    private val mutex = Mutex()
    private var controlSocket: Socket? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null

    private val _state = MutableStateFlow(FtpClientState())
    val state: StateFlow<FtpClientState> = _state.asStateFlow()

    private data class FtpReply(val code: Int, val text: String)

    suspend fun connect(
        host: String,
        port: Int = 2121,
        username: String = "anonymous",
        password: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val rawInput = host.trim()
        var cleanHost = rawInput
        var safePort = port.coerceIn(1, 65535)
        var effectiveUser = username.trim().ifBlank { "anonymous" }
        var effectivePass = password

        if (rawInput.contains("://") || rawInput.contains("@") || rawInput.contains("/")) {
            val candidate = if (rawInput.contains("://")) rawInput else "ftp://$rawInput"
            val parsed = runCatching { Uri.parse(candidate) }.getOrNull()
            if (parsed != null && !parsed.host.isNullOrBlank()) {
                cleanHost = parsed.host!!.trim()
                if (parsed.port in 1..65535) safePort = parsed.port
                val userInfo = parsed.userInfo.orEmpty()
                if (userInfo.isNotBlank() && effectiveUser == "anonymous" && effectivePass.isEmpty()) {
                    if (userInfo.contains(":")) {
                        val idx = userInfo.indexOf(':')
                        effectiveUser = Uri.decode(userInfo.substring(0, idx)).ifBlank { "anonymous" }
                        effectivePass = Uri.decode(userInfo.substring(idx + 1))
                    } else {
                        effectiveUser = Uri.decode(userInfo).ifBlank { "anonymous" }
                    }
                }
            } else {
                cleanHost = rawInput.removePrefix("ftp://").substringAfterLast("@").substringBefore("/").substringBefore(":")
            }
        } else if (rawInput.contains(":") && rawInput.count { it == ':' } == 1) {
            val hostPart = rawInput.substringBefore(":").trim()
            val portPart = rawInput.substringAfter(":").trim().toIntOrNull()
            cleanHost = hostPart
            if (portPart != null && portPart in 1..65535) safePort = portPart
        }

        if (cleanHost.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter an FTP host or IP address."))
        }

        disconnectInternal()
        _state.value = FtpClientState(
            isConnecting = true,
            host = cleanHost,
            port = safePort,
            username = effectiveUser
        )

        mutex.withLock {
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(cleanHost, safePort), 10_000)
                sock.soTimeout = 30_000
                val br = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                val bw = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                controlSocket = sock
                reader = br
                writer = bw

                val greeting = readReplyLocked()
                if (greeting.code !in 200..299) {
                    throw IllegalStateException("FTP server rejected connection (${greeting.text})")
                }

                val userReply = sendCommandLocked("USER $effectiveUser")
                if (userReply.code == 331) {
                    val passReply = sendCommandLocked("PASS $effectivePass")
                    if (passReply.code !in 200..299) {
                        throw IllegalStateException("Login failed: ${passReply.text}")
                    }
                } else if (userReply.code !in 200..299) {
                    throw IllegalStateException("Login failed: ${userReply.text}")
                }

                // Request UTF-8 & Binary transfer mode
                runCatching { sendCommandLocked("OPTS UTF8 ON") }
                sendCommandLocked("TYPE I")

                val pwd = runCatching {
                    val r = sendCommandLocked("PWD")
                    val start = r.text.indexOf('"')
                    val end = r.text.lastIndexOf('"')
                    if (start >= 0 && end > start) r.text.substring(start + 1, end) else "/"
                }.getOrDefault("/")

                val entries = listDirectoryLocked(pwd)
                _state.value = FtpClientState(
                    isConnecting = false,
                    isConnected = true,
                    host = cleanHost,
                    port = safePort,
                    username = effectiveUser,
                    currentPath = pwd,
                    entries = entries,
                    errorMessage = null
                )
                Result.success(Unit)
            } catch (e: Exception) {
                disconnectInternal()
                val msg = e.message ?: "Could not connect to $cleanHost:$safePort"
                _state.value = _state.value.copy(
                    isConnecting = false,
                    isConnected = false,
                    errorMessage = msg
                )
                Result.failure(IllegalStateException(msg))
            }
        }
    }

    suspend fun navigateTo(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (controlSocket == null || controlSocket?.isClosed == true) {
                return@withContext Result.failure(IllegalStateException("Not connected"))
            }
            _state.value = _state.value.copy(isLoadingDir = true, errorMessage = null)
            try {
                val clean = if (path.isBlank()) "/" else path
                val cwd = sendCommandLocked("CWD $clean")
                if (cwd.code !in 200..299) {
                    throw IllegalStateException("Cannot open folder: ${cwd.text}")
                }
                val entries = listDirectoryLocked(clean)
                _state.value = _state.value.copy(
                    currentPath = clean,
                    entries = entries,
                    isLoadingDir = false
                )
                Result.success(Unit)
            } catch (e: Exception) {
                _state.value = _state.value.copy(isLoadingDir = false, errorMessage = e.message)
                Result.failure(e)
            }
        }
    }

    suspend fun navigateUp(): Result<Unit> {
        val cur = _state.value.currentPath
        val parts = cur.split('/').filter { it.isNotBlank() }
        val parent = if (parts.size <= 1) "/" else "/" + parts.dropLast(1).joinToString("/")
        return navigateTo(parent)
    }

    suspend fun refresh(): Result<Unit> = navigateTo(_state.value.currentPath)

    suspend fun makeDirectory(folderName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val clean = folderName.trim().replace("/", "_")
        if (clean.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a folder name"))
        mutex.withLock {
            try {
                val res = sendCommandLocked("MKD $clean")
                if (res.code !in 200..299) throw IllegalStateException(res.text)
                val entries = listDirectoryLocked(_state.value.currentPath)
                _state.value = _state.value.copy(entries = entries, errorMessage = null)
                Result.success(Unit)
            } catch (e: Exception) {
                _state.value = _state.value.copy(errorMessage = e.message)
                Result.failure(e)
            }
        }
    }

    suspend fun deleteItem(item: FtpRemoteItem): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val cmd = if (item.isDirectory) "RMD ${item.fullPath}" else "DELE ${item.fullPath}"
                val res = sendCommandLocked(cmd)
                if (res.code !in 200..299) throw IllegalStateException(res.text)
                val entries = listDirectoryLocked(_state.value.currentPath)
                _state.value = _state.value.copy(entries = entries, errorMessage = null)
                Result.success(Unit)
            } catch (e: Exception) {
                _state.value = _state.value.copy(errorMessage = e.message)
                Result.failure(e)
            }
        }
    }

    suspend fun renameItem(item: FtpRemoteItem, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val clean = newName.trim().replace("/", "_")
        if (clean.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a new name"))
        mutex.withLock {
            try {
                val r1 = sendCommandLocked("RNFR ${item.fullPath}")
                if (r1.code !in 300..399) throw IllegalStateException(r1.text)
                val dstPath = joinRemotePath(_state.value.currentPath, clean)
                val r2 = sendCommandLocked("RNTO $dstPath")
                if (r2.code !in 200..299) throw IllegalStateException(r2.text)
                val entries = listDirectoryLocked(_state.value.currentPath)
                _state.value = _state.value.copy(entries = entries, errorMessage = null)
                Result.success(Unit)
            } catch (e: Exception) {
                _state.value = _state.value.copy(errorMessage = e.message)
                Result.failure(e)
            }
        }
    }

    suspend fun downloadFile(item: FtpRemoteItem): Result<String> = withContext(Dispatchers.IO) {
        if (item.isDirectory) return@withContext Result.failure(IllegalArgumentException("Open folder to download files inside."))
        mutex.withLock {
            try {
                sendCommandLocked("TYPE I")
                val dataSock = openPassiveDataSocketLocked()
                val retrReply = sendCommandLocked("RETR ${item.fullPath}")
                if (retrReply.code !in 100..199) {
                    runCatching { dataSock.close() }
                    throw IllegalStateException("Download failed: ${retrReply.text}")
                }

                val mime = guessMime(item.name)
                val hostLabel = _state.value.host
                val savedResult = dataSock.use { ds ->
                    transferEngine.saveDirectIncomingStream(
                        fileName = item.name,
                        mimeType = mime,
                        expectedBytes = item.sizeBytes,
                        peerName = "FTP ($hostLabel)",
                        peerAddress = "ftp://$hostLabel:${_state.value.port}",
                        input = ds.getInputStream(),
                        onProgress = { bytesRead, speedBps ->
                            _state.value = _state.value.copy(
                                activeTransfer = FtpTransferStatus(
                                    fileName = item.name,
                                    isUpload = false,
                                    bytesTransferred = bytesRead,
                                    totalBytes = item.sizeBytes,
                                    speedBytesPerSec = speedBps
                                )
                            )
                        }
                    )
                }
                // Consume 226 Transfer Complete
                runCatching { readReplyLocked() }
                _state.value = _state.value.copy(activeTransfer = null)
                savedResult.fold(
                    onSuccess = { done -> Result.success(done.savedFolderLabel.ifBlank { "Downloads/ZapFox" }) },
                    onFailure = { err -> Result.failure(err) }
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(activeTransfer = null, errorMessage = e.message)
                Result.failure(e)
            }
        }
    }

    suspend fun uploadUris(uris: List<Uri>): Result<Int> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext Result.success(0)
        mutex.withLock {
            var uploaded = 0
            try {
                sendCommandLocked("TYPE I")
                for (uri in uris) {
                    val meta = CloudCryptoAndMedia.queryUriMeta(context, uri)
                    val safeName = meta.fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "upload_${System.currentTimeMillis()}" }
                    val remoteTarget = joinRemotePath(_state.value.currentPath, safeName)
                    val transferId = "ftp_up_${UUID.randomUUID()}"

                    val dataSock = openPassiveDataSocketLocked()
                    val storReply = sendCommandLocked("STOR $remoteTarget")
                    if (storReply.code !in 100..199) {
                        runCatching { dataSock.close() }
                        throw IllegalStateException("Upload rejected: ${storReply.text}")
                    }

                    notificationManager.showTransferProgress(transferId, safeName, isSending = true, percent = 0, speedBytesPerSec = 0L, force = true)
                    var sentTotal = 0L
                    var winBytes = 0L
                    var lastTickNs = System.nanoTime()

                    dataSock.use { ds ->
                        val out = ds.getOutputStream()
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val buf = ByteArray(512 * 1024)
                            while (true) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                                sentTotal += r
                                winBytes += r
                                val nowNs = System.nanoTime()
                                val elapsedMs = (nowNs - lastTickNs) / 1_000_000L
                                if (elapsedMs >= 300L) {
                                    val speed = (winBytes * 1000L) / elapsedMs.coerceAtLeast(1L)
                                    winBytes = 0L
                                    lastTickNs = nowNs
                                    val pct = if (meta.sizeBytes > 0L) ((sentTotal * 100L) / meta.sizeBytes).toInt().coerceIn(0, 100) else 0
                                    notificationManager.showTransferProgress(transferId, safeName, isSending = true, percent = pct, speedBytesPerSec = speed)
                                    _state.value = _state.value.copy(
                                        activeTransfer = FtpTransferStatus(
                                            fileName = safeName,
                                            isUpload = true,
                                            bytesTransferred = sentTotal,
                                            totalBytes = meta.sizeBytes,
                                            speedBytesPerSec = speed
                                        )
                                    )
                                }
                            }
                            out.flush()
                        } ?: throw IllegalStateException("Unable to read selected file")
                    }

                    runCatching { readReplyLocked() }
                    notificationManager.notifyTransferCompleted(
                        transferId = transferId,
                        fileName = safeName,
                        isSending = true,
                        folderLabel = "Uploaded to FTP (${_state.value.host})"
                    )
                    uploaded++
                }
                val entries = listDirectoryLocked(_state.value.currentPath)
                _state.value = _state.value.copy(entries = entries, activeTransfer = null, errorMessage = null)
                Result.success(uploaded)
            } catch (e: Exception) {
                _state.value = _state.value.copy(activeTransfer = null, errorMessage = e.message)
                Result.failure(e)
            }
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { sendCommandLocked("QUIT") }
            disconnectInternal()
            _state.value = FtpClientState()
        }
    }

    private fun disconnectInternal() {
        runCatching { reader?.close() }
        runCatching { writer?.close() }
        runCatching { controlSocket?.close() }
        reader = null
        writer = null
        controlSocket = null
    }

    private fun sendCommandLocked(command: String): FtpReply {
        val bw = writer ?: throw IllegalStateException("FTP connection closed")
        bw.write("$command\r\n")
        bw.flush()
        return readReplyLocked()
    }

    private fun readReplyLocked(): FtpReply {
        val br = reader ?: throw IllegalStateException("FTP connection closed")
        val firstLine = br.readLine() ?: throw IllegalStateException("FTP server disconnected")
        val code = firstLine.take(3).toIntOrNull() ?: 500
        if (firstLine.length >= 4 && firstLine[3] == '-') {
            val sb = StringBuilder(firstLine).append('\n')
            val endPrefix = "$code "
            while (true) {
                val next = br.readLine() ?: break
                sb.append(next).append('\n')
                if (next.startsWith(endPrefix)) break
            }
            return FtpReply(code, sb.toString().trim())
        }
        return FtpReply(code, firstLine.drop(4).trim())
    }

    private fun openPassiveDataSocketLocked(): Socket {
        val pasv = sendCommandLocked("PASV")
        if (pasv.code != 227) throw IllegalStateException("PASV failed: ${pasv.text}")
        val start = pasv.text.indexOf('(')
        val end = pasv.text.indexOf(')', startIndex = maxOf(0, start))
        if (start < 0 || end <= start) throw IllegalStateException("Invalid PASV reply")
        val nums = pasv.text.substring(start + 1, end).split(',').mapNotNull { it.trim().toIntOrNull() }
        if (nums.size != 6) throw IllegalStateException("Malformed PASV address")
        val dataPort = nums[4] * 256 + nums[5]
        val advertisedHost = "${nums[0]}.${nums[1]}.${nums[2]}.${nums[3]}"
        // Prefer connected server host when server advertises 0.0.0.0 or loopback
        val targetHost = if (advertisedHost == "0.0.0.0" || advertisedHost.startsWith("127.")) {
            _state.value.host
        } else {
            advertisedHost
        }
        return Socket().apply {
            runCatching { tcpNoDelay = true }
            runCatching { sendBufferSize = 2 * 1024 * 1024 }
            runCatching { receiveBufferSize = 2 * 1024 * 1024 }
            connect(InetSocketAddress(targetHost, dataPort), 10_000)
            soTimeout = 60_000
        }
    }

    private fun listDirectoryLocked(currentPath: String): List<FtpRemoteItem> {
        val dataSock = openPassiveDataSocketLocked()
        val listReply = sendCommandLocked("LIST")
        if (listReply.code !in 100..199) {
            runCatching { dataSock.close() }
            return emptyList()
        }
        val rawLines = dataSock.use { ds ->
            BufferedReader(InputStreamReader(ds.getInputStream(), Charsets.UTF_8)).readLines()
        }
        runCatching { readReplyLocked() } // 226 Transfer Complete
        return rawLines.mapNotNull { parseListLine(it, currentPath) }
            .sortedWith(compareByDescending<FtpRemoteItem> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
    }

    private fun parseListLine(line: String, currentPath: String): FtpRemoteItem? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("total ")) return null

        // Unix style: drwxr-xr-x 1 user group 4096 Dec 13 15:36 Folder Name
        if (trimmed.length > 10 && (trimmed[0] == 'd' || trimmed[0] == '-' || trimmed[0] == 'l')) {
            val parts = trimmed.split(Regex("\\s+"), limit = 9)
            if (parts.size >= 9) {
                val name = parts[8].trim()
                if (name == "." || name == "..") return null
                val isDir = trimmed[0] == 'd'
                val size = parts[4].toLongOrNull() ?: 0L
                val dateLabel = "${parts[5]} ${parts[6]} ${parts[7]}"
                return FtpRemoteItem(
                    name = name,
                    fullPath = joinRemotePath(currentPath, name),
                    isDirectory = isDir,
                    sizeBytes = if (isDir) 0L else size,
                    modifiedLabel = dateLabel
                )
            }
        }

        // Windows IIS style: 12-13-26  03:36PM  <DIR>  FolderName
        val winParts = trimmed.split(Regex("\\s+"), limit = 4)
        if (winParts.size == 4) {
            val isDir = winParts[2].equals("<DIR>", ignoreCase = true)
            val size = if (isDir) 0L else (winParts[2].toLongOrNull() ?: 0L)
            val name = winParts[3].trim()
            if (name.isBlank() || name == "." || name == "..") return null
            return FtpRemoteItem(
                name = name,
                fullPath = joinRemotePath(currentPath, name),
                isDirectory = isDir,
                sizeBytes = size,
                modifiedLabel = "${winParts[0]} ${winParts[1]}"
            )
        }
        return null
    }

    private fun joinRemotePath(base: String, child: String): String {
        val cleanBase = base.trimEnd('/')
        return if (cleanBase.isEmpty()) "/$child" else "$cleanBase/$child"
    }

    private fun guessMime(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "mp4", "mkv", "mov" -> "video/mp4"
            "mp3", "m4a", "wav" -> "audio/mpeg"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            "txt", "md", "json" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
