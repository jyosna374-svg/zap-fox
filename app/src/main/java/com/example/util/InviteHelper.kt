package com.example.util

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object InviteHelper {

    fun isSplitApkInstall(context: Context): Boolean {
        return runCatching {
            val splits = context.applicationInfo?.splitSourceDirs
            splits != null && splits.isNotEmpty()
        }.getOrDefault(false)
    }

    /**
     * Returns a clean cached copy of ZapFox's own installed APK so friends on the same
     * Wi-Fi/Hotspot or nearby Bluetooth can receive and install it offline with zero internet.
     */
    fun getSelfApkFile(context: Context): File? {
        return runCatching {
            val sourcePath = context.applicationInfo?.sourceDir ?: return null
            val sourceFile = File(sourcePath)
            if (!sourceFile.exists() || !sourceFile.canRead()) return null
            val inviteDir = File(context.cacheDir, "invite").apply { mkdirs() }
            val destFile = File(inviteDir, "ZapFox.apk")
            if (!destFile.exists() || destFile.length() != sourceFile.length()) {
                sourceFile.copyTo(destFile, overwrite = true, bufferSize = 262_144)
            }
            destFile
        }.getOrNull()
    }

    fun shareApkViaSystemSheet(context: Context): Boolean {
        val apkFile = getSelfApkFile(context) ?: return false
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Install ZapFox — Zero-Login Fast File Share")
                putExtra(Intent.EXTRA_TEXT, "Install ZapFox to zap files over local Wi-Fi, Offline Hotspot QR, No-App Browser, or FTP — zero login needed!")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, "Share ZapFox App to Friend").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}
