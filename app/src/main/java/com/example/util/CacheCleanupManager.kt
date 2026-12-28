package com.example.util

import android.content.Context
import android.net.Uri
import com.example.data.db.TransferEntity
import com.example.data.db.TransferStatus
import com.example.transfer.BatchFolderZipEngine
import java.io.File

data class CleanupReport(
    val filesRemoved: Int,
    val bytesFreed: Long
)

data class ProtectedCacheTargets(
    val batchPaths: Set<String> = emptySet(),
    val partialNames: Set<String> = emptySet()
)

object CacheCleanupManager {

    const val DEFAULT_MAX_BATCH_AGE_MS: Long = 24L * 60L * 60L * 1000L
    const val DEFAULT_MAX_INVITE_AGE_MS: Long = 24L * 60L * 60L * 1000L
    const val DEFAULT_MAX_PARTIAL_AGE_MS: Long = 7L * 24L * 60L * 60L * 1000L

    fun collectProtectedTargets(transfers: List<TransferEntity>): ProtectedCacheTargets {
        val protectedStatuses = setOf(
            TransferStatus.QUEUED,
            TransferStatus.ACTIVE,
            TransferStatus.PAUSED,
            TransferStatus.INTERRUPTED
        )
        val batchPaths = mutableSetOf<String>()
        val partialNames = mutableSetOf<String>()
        transfers.forEach { entity ->
            if (entity.status in protectedStatuses) {
                if (entity.partialFilePath.isNotBlank()) {
                    partialNames.add(File(entity.partialFilePath).name)
                }
                if (entity.sourceUri.isNotBlank()) {
                    runCatching {
                        val parsed = Uri.parse(entity.sourceUri)
                        if (parsed.scheme == "file" && !parsed.path.isNullOrBlank()) {
                            batchPaths.add(File(parsed.path!!).absolutePath)
                        }
                    }
                }
            }
        }
        return ProtectedCacheTargets(batchPaths = batchPaths, partialNames = partialNames)
    }

    private fun getInviteDir(context: Context): File = File(context.cacheDir, "invite")
    private fun getPartialDir(context: Context): File = File(context.cacheDir, "partial")

    fun calculateReclaimableBytes(
        context: Context,
        protectedBatchPaths: Set<String> = emptySet(),
        protectedPartialNames: Set<String> = emptySet()
    ): Long {
        var total = 0L

        BatchFolderZipEngine.getBatchZipDir(context).listFiles()?.forEach { file ->
            if (file.isFile && file.absolutePath !in protectedBatchPaths) {
                total += file.length()
            }
        }

        getInviteDir(context).listFiles()?.forEach { file ->
            if (file.isFile) {
                total += file.length()
            }
        }

        getPartialDir(context).listFiles()?.forEach { file ->
            if (file.isFile && file.name !in protectedPartialNames) {
                total += file.length()
            }
        }

        return total
    }

    fun runCleanup(
        context: Context,
        protectedBatchPaths: Set<String> = emptySet(),
        protectedPartialNames: Set<String> = emptySet(),
        maxBatchAgeMs: Long = DEFAULT_MAX_BATCH_AGE_MS,
        maxInviteAgeMs: Long = DEFAULT_MAX_INVITE_AGE_MS,
        maxPartialAgeMs: Long = DEFAULT_MAX_PARTIAL_AGE_MS
    ): CleanupReport {
        val now = System.currentTimeMillis()
        var removed = 0
        var freed = 0L

        val batchDir = BatchFolderZipEngine.getBatchZipDir(context)
        val batchSnapshot = batchDir.listFiles()?.filter { it.isFile }?.associateBy { it.absolutePath }.orEmpty()
        val batchSizes = batchSnapshot.mapValues { it.value.length() }

        BatchFolderZipEngine.cleanupOldBatchZips(
            context = context,
            protectedPaths = protectedBatchPaths,
            maxAgeMs = maxBatchAgeMs
        )
        batchSnapshot.forEach { (path, file) ->
            if (!file.exists()) {
                removed++
                freed += batchSizes[path] ?: 0L
            }
        }

        getInviteDir(context).listFiles()?.forEach { file ->
            if (file.isFile && (now - file.lastModified()) >= maxInviteAgeMs) {
                val len = file.length()
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    removed++
                    freed += len
                }
            }
        }

        getPartialDir(context).listFiles()?.forEach { file ->
            if (file.isFile && file.name !in protectedPartialNames && (now - file.lastModified()) >= maxPartialAgeMs) {
                val len = file.length()
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    removed++
                    freed += len
                }
            }
        }

        return CleanupReport(filesRemoved = removed, bytesFreed = freed)
    }
}
