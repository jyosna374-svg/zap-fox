package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class TransferNotificationManager(
    private val context: Context,
    private val isSoundEnabled: () -> Boolean = { true }
) {
    companion object {
        const val CHANNEL_PROGRESS = "zapfox_transfer_progress"
        const val CHANNEL_ALERTS = "zapfox_transfer_alerts"
        private const val PROGRESS_ID_BASE = 21000
        private const val ALERT_ID_BASE = 31000
        private const val OFFER_ID_BASE = 41000
    }

    private val lastProgressPostMs = ConcurrentHashMap<String, Long>()

    init {
        ensureChannels()
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS,
            "Live File Transfers",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Live progress bar and transfer speed while sending or receiving files"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }

        val defaultSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val alertChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "Transfer Alerts & Sounds",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Audible alerts when a transfer finishes or a nearby phone sends a file"
            setSound(defaultSound, audioAttrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 120, 80, 160)
        }

        nm.createNotificationChannel(progressChannel)
        nm.createNotificationChannel(alertChannel)
    }

    fun showTransferProgress(
        transferId: String,
        fileName: String,
        isSending: Boolean,
        percent: Int,
        speedBytesPerSec: Long,
        force: Boolean = false
    ) {
        if (!hasNotificationPermission()) return
        val now = System.currentTimeMillis()
        val last = lastProgressPostMs[transferId] ?: 0L
        if (!force && now - last < 850L) return
        lastProgressPostMs[transferId] = now

        val clampedPct = percent.coerceIn(0, 100)
        val title = if (isSending) "Sending $fileName" else "Receiving $fileName"
        val speedText = if (speedBytesPerSec > 0L) FormatUtils.formatSpeed(speedBytesPerSec) else "Starting…"
        val subText = "$clampedPct% • $speedText"

        val openAppIntent = PendingIntent.getActivity(
            context,
            progressIdFor(transferId),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_zapfox)
            .setContentTitle(title)
            .setContentText(subText)
            .setProgress(100, clampedPct, clampedPct == 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(progressIdFor(transferId), notif)
        }
    }

    fun dismissTransferProgress(transferId: String) {
        lastProgressPostMs.remove(transferId)
        runCatching {
            NotificationManagerCompat.from(context).cancel(progressIdFor(transferId))
        }
    }

    fun notifyTransferCompleted(
        transferId: String,
        fileName: String,
        isSending: Boolean,
        savedUri: String = "",
        mimeType: String = "*/*",
        folderLabel: String = ""
    ) {
        dismissTransferProgress(transferId)
        if (!hasNotificationPermission()) return

        val title = if (isSending) "Sent $fileName" else "Received $fileName"
        val body = when {
            isSending && folderLabel.isNotBlank() -> "$folderLabel • Done"
            !isSending && folderLabel.isNotBlank() -> "Saved to $folderLabel"
            else -> "Transfer complete"
        }

        val appIntent = PendingIntent.getActivity(
            context,
            alertIdFor(transferId),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_zapfox)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(appIntent)

        if (!isSoundEnabled()) {
            builder.setSilent(true)
        } else {
            builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
        }

        if (!isSending && savedUri.startsWith("content://")) {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(savedUri), mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val openFilePi = PendingIntent.getActivity(
                context,
                alertIdFor(transferId) + 1,
                viewIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, "Open File", openFilePi)
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(alertIdFor(transferId), builder.build())
        }
    }

    fun notifyIncomingOffer(
        offerId: String,
        senderName: String,
        fileName: String,
        totalBytes: Long
    ) {
        if (!hasNotificationPermission()) return
        val sizeText = if (totalBytes > 0L) FormatUtils.formatBytes(totalBytes) else "File"
        val openAppIntent = PendingIntent.getActivity(
            context,
            offerIdFor(offerId),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_zapfox)
            .setContentTitle("$senderName wants to send a file")
            .setContentText("$fileName ($sizeText) • Tap to accept")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openAppIntent)

        if (!isSoundEnabled()) {
            builder.setSilent(true)
        } else {
            builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(offerIdFor(offerId), builder.build())
        }
    }

    private fun progressIdFor(key: String): Int = PROGRESS_ID_BASE + (abs(key.hashCode()) % 5000)
    private fun alertIdFor(key: String): Int = ALERT_ID_BASE + (abs(key.hashCode()) % 5000)
    private fun offerIdFor(key: String): Int = OFFER_ID_BASE + (abs(key.hashCode()) % 5000)
}
