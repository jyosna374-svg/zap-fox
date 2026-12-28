package com.example.ftp

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class FtpStorageEntry(
    val name: String,
    val isDir: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

data class FtpServerState(
    val isRunning: Boolean = false,
    val localIp: String = "127.0.0.1",
    val port: Int = 2121,
    val webPort: Int = 8765,
    val isWebFileManagerActive: Boolean = false,
    val anonymousAllowed: Boolean = true,
    val username: String = "zapfox",
    val password: String = "",
    val readOnly: Boolean = false,
    val folderLabel: String = "ZapFox FTP Folder",
    val usingCustomFolder: Boolean = false,
    val sharedFileCount: Int = 0,
    val connectedClients: Int = 0,
    val idleRemainingSec: Int = 0,
    val lastError: String? = null
) {
    val ftpUrl: String
        get() = "ftp://$localIp:$port/"

    val webBrowserUrl: String
        get() = "http://$localIp:$webPort/files"

    val browserQrUrl: String
        get() = "http://$localIp:$webPort/files?ftpPort=$port"

    val qrUri: String
        get() = if (anonymousAllowed) {
            "ftp://$localIp:$port/"
        } else {
            val encodedUser = Uri.encode(username)
            val encodedPass = Uri.encode(password)
            val auth = if (password.isNotBlank()) "$encodedUser:$encodedPass@" else "$encodedUser@"
            "ftp://$auth$localIp:$port/"
        }
}

data class FtpRemoteItem(
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val modifiedLabel: String = ""
)

data class FtpTransferStatus(
    val fileName: String,
    val isUpload: Boolean,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class FtpClientState(
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val host: String = "",
    val port: Int = 2121,
    val username: String = "anonymous",
    val currentPath: String = "/",
    val entries: List<FtpRemoteItem> = emptyList(),
    val isLoadingDir: Boolean = false,
    val activeTransfer: FtpTransferStatus? = null,
    val errorMessage: String? = null
)

data class FtpBookmark(
    val id: String,
    val label: String,
    val host: String,
    val port: Int = 2121,
    val anonymous: Boolean = true,
    val username: String = "anonymous",
    val password: String = ""
) {
    companion object {
        fun fromJsonList(raw: String): List<FtpBookmark> {
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val host = obj.optString("host").trim()
                        if (host.isBlank()) continue
                        add(
                            FtpBookmark(
                                id = obj.optString("id").ifBlank { "${host}_${obj.optInt("port", 2121)}" },
                                label = obj.optString("label").ifBlank { host },
                                host = host,
                                port = obj.optInt("port", 2121).coerceIn(1, 65535),
                                anonymous = obj.optBoolean("anonymous", true),
                                username = obj.optString("username", "anonymous"),
                                password = obj.optString("password", "")
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun toJsonList(list: List<FtpBookmark>): String {
            val arr = JSONArray()
            list.forEach { b ->
                arr.put(
                    JSONObject().apply {
                        put("id", b.id)
                        put("label", b.label)
                        put("host", b.host)
                        put("port", b.port)
                        put("anonymous", b.anonymous)
                        put("username", b.username)
                        put("password", b.password)
                    }
                )
            }
            return arr.toString()
        }
    }
}
