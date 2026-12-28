package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransferDao {
    @Query("SELECT * FROM transfers ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<TransferEntity>>

    @Query("SELECT * FROM transfers WHERE transferId = :transferId LIMIT 1")
    suspend fun getById(transferId: String): TransferEntity?

    @Query("SELECT * FROM transfers WHERE direction = 'SEND' AND status IN ('QUEUED', 'ACTIVE', 'PAUSED', 'INTERRUPTED', 'COMPLETED') ORDER BY createdAt DESC LIMIT 50")
    suspend fun getSharedOutboundList(): List<TransferEntity>

    @Query("SELECT * FROM transfers ORDER BY updatedAt DESC LIMIT 60")
    suspend fun getAllRecentTransfers(): List<TransferEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(transfer: TransferEntity)

    @Query(
        "UPDATE transfers SET verifiedOffsetBytes = :offset, speedBytesPerSec = :speed, status = :status, errorMessage = :errorMessage, updatedAt = :updatedAt WHERE transferId = :transferId"
    )
    suspend fun updateProgress(
        transferId: String,
        offset: Long,
        speed: Long,
        status: String,
        errorMessage: String = "",
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        "UPDATE transfers SET status = 'COMPLETED', verifiedOffsetBytes = :offset, savedMediaUri = :savedUri, savedFolderLabel = :folderLabel, sha256Digest = :sha256, speedBytesPerSec = 0, errorMessage = '', updatedAt = :updatedAt WHERE transferId = :transferId"
    )
    suspend fun markCompleted(
        transferId: String,
        offset: Long,
        savedUri: String,
        folderLabel: String,
        sha256: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM transfers WHERE transferId = :transferId")
    suspend fun deleteById(transferId: String)

    @Query("DELETE FROM transfers WHERE status = 'COMPLETED'")
    suspend fun clearCompleted()

    @Query("UPDATE transfers SET status = 'INTERRUPTED', speedBytesPerSec = 0, updatedAt = :now WHERE status = 'ACTIVE'")
    suspend fun markActiveAsInterrupted(now: Long = System.currentTimeMillis())
}

@Dao
interface PeerDao {
    @Query("SELECT * FROM peers ORDER BY isTrusted DESC, lastSeenAt DESC")
    fun observeAll(): Flow<List<PeerEntity>>

    @Query("SELECT * FROM peers WHERE deviceId = :deviceId LIMIT 1")
    suspend fun getById(deviceId: String): PeerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(peer: PeerEntity)

    @Query("UPDATE peers SET isTrusted = :trusted WHERE deviceId = :deviceId")
    suspend fun setTrusted(deviceId: String, trusted: Boolean)

    @Query("DELETE FROM peers WHERE deviceId = :deviceId")
    suspend fun deleteById(deviceId: String)

    @Query("DELETE FROM peers WHERE deviceId NOT IN (:keepIds)")
    suspend fun deleteExcept(keepIds: List<String>)

    @Query("DELETE FROM peers")
    suspend fun deleteAll()
}

@Dao
interface ClipboardDao {
    @Query("SELECT * FROM clipboard_entries ORDER BY isPinned DESC, createdAt DESC LIMIT 120")
    fun observeAll(): Flow<List<ClipboardEntity>>

    @Query("SELECT * FROM clipboard_entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ClipboardEntity?

    @Query("SELECT * FROM clipboard_entries ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatest(): ClipboardEntity?

    @Query("SELECT * FROM clipboard_entries ORDER BY isPinned DESC, createdAt DESC LIMIT 40")
    suspend fun getRecentSnapshot(): List<ClipboardEntity>

    @Query("SELECT * FROM clipboard_entries WHERE isPinned = 0 AND expiresAt > 0 AND expiresAt <= :now")
    suspend fun getExpiredEntries(now: Long): List<ClipboardEntity>

    @Query("SELECT * FROM clipboard_entries WHERE isPinned = 0")
    suspend fun getUnpinnedSnapshot(): List<ClipboardEntity>

    @Query("SELECT * FROM clipboard_entries")
    suspend fun getAllSnapshot(): List<ClipboardEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ClipboardEntity): Long

    @Query("UPDATE clipboard_entries SET isPinned = :pinned, expiresAt = :expiresAt WHERE id = :id")
    suspend fun setPinnedAndExpiry(id: Long, pinned: Boolean, expiresAt: Long)

    @Query("UPDATE clipboard_entries SET expiresAt = :expiresAt WHERE isPinned = 0")
    suspend fun updateUnpinnedExpiry(expiresAt: Long)

    @Query("DELETE FROM clipboard_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM clipboard_entries WHERE isPinned = 0")
    suspend fun clearUnpinned()

    @Query("DELETE FROM clipboard_entries")
    suspend fun clearAll()

    @Query("DELETE FROM clipboard_entries WHERE isPinned = 0 AND expiresAt > 0 AND expiresAt <= :now")
    suspend fun deleteExpired(now: Long)
}
