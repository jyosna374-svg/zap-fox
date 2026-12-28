package com.example.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

object TransferDirection {
    const val SEND = "SEND"
    const val RECEIVE = "RECEIVE"
}

object TransferStatus {
    const val QUEUED = "QUEUED"
    const val ACTIVE = "ACTIVE"
    const val PAUSED = "PAUSED"
    const val INTERRUPTED = "INTERRUPTED"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
}

object PeerTransport {
    const val LAN_NSD = "LAN_NSD"
    const val WIFI_DIRECT = "WIFI_DIRECT"
    const val BLUETOOTH = "BLUETOOTH"
    const val WEB_COMPANION = "WEB_COMPANION"
}

object ClipboardOrigin {
    const val PHONE = "PHONE"
    const val PC = "PC"
}

object ClipboardType {
    const val TEXT = "TEXT"
    const val IMAGE = "IMAGE"
}

@Entity(tableName = "transfers")
data class TransferEntity(
    @PrimaryKey val transferId: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val verifiedOffsetBytes: Long = 0L,
    val chunkSizeBytes: Int = 262_144_000, // 250 MB default high-speed streaming chunk size
    val sha256Digest: String = "",
    val direction: String,
    val status: String,
    val peerName: String,
    val peerAddress: String = "",
    val sourceUri: String = "",
    val partialFilePath: String = "",
    val savedMediaUri: String = "",
    val savedFolderLabel: String = "",
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (totalBytes <= 0L) 0f else (verifiedOffsetBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)

    val totalChunks: Int
        get() = if (totalBytes <= 0L) 1 else ((totalBytes + chunkSizeBytes - 1L) / chunkSizeBytes).toInt()

    val verifiedChunks: Int
        get() = if (totalBytes <= 0L) 0 else (verifiedOffsetBytes / chunkSizeBytes).toInt().coerceAtMost(totalChunks)
}

@Entity(tableName = "peers")
data class PeerEntity(
    @PrimaryKey val deviceId: String,
    val name: String,
    val transport: String,
    val ipAddress: String = "",
    val port: Int = 8765,
    val peerToken: String = "",
    val isTrusted: Boolean = false,
    val lastSeenAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "clipboard_entries")
data class ClipboardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val content: String,
    val contentHash: String,
    val origin: String,
    val type: String = ClipboardType.TEXT,
    val imagePath: String = "",
    val mimeType: String = "text/plain",
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long = 0L
)
