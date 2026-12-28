package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.BeamBridgeApplication
import com.example.MainActivity
import com.example.R
import com.example.server.ServerPurpose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BeamBridgeForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "zapfox_local_server"
        const val NOTIFICATION_ID = 8765
        const val ACTION_START = "com.example.action.START_BRIDGE"
        const val ACTION_ROTATE_PC = "com.example.action.ROTATE_PC"
        const val ACTION_REFRESH_NOTIF = "com.example.action.REFRESH_NOTIF"
        const val ACTION_STOP = "com.example.action.STOP_BRIDGE"
        const val ACTION_START_FTP = "com.example.action.START_FTP"
        const val ACTION_STOP_FTP = "com.example.action.STOP_FTP"
        const val ACTION_STOP_ALL = "com.example.action.STOP_ALL"
        const val EXTRA_PURPOSE = "extra_server_purpose"

        fun startMobileReceiver(context: Context) {
            start(context, ServerPurpose.MOBILE_RECEIVER)
        }

        fun startPcBridge(context: Context) {
            start(context, ServerPurpose.PC_BRIDGE)
        }

        fun rotatePcBridge(context: Context) {
            val intent = Intent(context, BeamBridgeForegroundService::class.java).apply {
                action = ACTION_ROTATE_PC
            }
            launchService(context, intent)
        }

        fun refreshNotification(context: Context) {
            runCatching {
                val intent = Intent(context, BeamBridgeForegroundService::class.java).apply {
                    action = ACTION_REFRESH_NOTIF
                }
                context.startService(intent)
            }
        }

        fun start(context: Context, purpose: ServerPurpose = ServerPurpose.PC_BRIDGE) {
            val intent = Intent(context, BeamBridgeForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PURPOSE, purpose.name)
            }
            launchService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, BeamBridgeForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }

        fun startFtpServer(context: Context) {
            val intent = Intent(context, BeamBridgeForegroundService::class.java).apply {
                action = ACTION_START_FTP
            }
            launchService(context, intent)
        }

        fun stopFtpServer(context: Context) {
            runCatching {
                val intent = Intent(context, BeamBridgeForegroundService::class.java).apply {
                    action = ACTION_STOP_FTP
                }
                context.startService(intent)
            }
        }

        private fun launchService(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as BeamBridgeApplication
        when (intent?.action) {
            ACTION_STOP_ALL -> {
                app.stopBridgeInternals()
                app.stopFtpInternals()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                app.stopBridgeInternals()
                if (!app.ftpServer.state.value.isRunning) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                refreshLiveNotification(app)
                return START_STICKY
            }
            ACTION_STOP_FTP -> {
                app.stopFtpInternals()
                if (!app.bridgeServer.state.value.isRunning) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                refreshLiveNotification(app)
                return START_STICKY
            }
            ACTION_REFRESH_NOTIF -> {
                if (app.bridgeServer.state.value.isRunning || app.ftpServer.state.value.isRunning) {
                    refreshLiveNotification(app)
                }
                return START_STICKY
            }
            ACTION_ROTATE_PC -> {
                promoteForeground(
                    title = "ZapFox PC Bridge Active",
                    statusText = "Rotating fresh secure port & PIN…",
                    stopActionLabel = "Stop"
                )
                serviceScope.launch {
                    val settings = app.settingsRepository.settingsFlow.first()
                    app.startBridgeInternals(
                        deviceName = settings.deviceName,
                        configuredPort = settings.serverPort,
                        purpose = ServerPurpose.PC_BRIDGE,
                        forceRotatePortAndPin = true
                    )
                    refreshLiveNotification(app)
                }
                return START_STICKY
            }
            ACTION_START_FTP -> {
                promoteForeground(
                    title = "ZapFox FTP Server Active",
                    statusText = "Starting local Wi-Fi FTP server…",
                    stopActionLabel = "Stop All"
                )
                serviceScope.launch {
                    app.startFtpInternals()
                    refreshLiveNotification(app)
                }
                return START_STICKY
            }
        }

        val requestedPurpose = intent?.getStringExtra(EXTRA_PURPOSE)
            ?.let { raw -> runCatching { ServerPurpose.valueOf(raw) }.getOrNull() }
            ?: ServerPurpose.MOBILE_RECEIVER

        promoteForeground(
            title = if (requestedPurpose == ServerPurpose.PC_BRIDGE) "ZapFox PC Bridge Active" else "ZapFox Receiver Ready",
            statusText = if (requestedPurpose == ServerPurpose.PC_BRIDGE) "Starting secure Wi-Fi PC bridge…" else "Ready for Wi-Fi transfers…",
            stopActionLabel = "Stop"
        )

        serviceScope.launch {
            val settings = app.settingsRepository.settingsFlow.first()
            app.startBridgeInternals(
                deviceName = settings.deviceName,
                configuredPort = settings.serverPort,
                purpose = requestedPurpose,
                forceRotatePortAndPin = false
            )
            refreshLiveNotification(app)
        }
        return START_STICKY
    }

    private fun promoteForeground(title: String, statusText: String, stopActionLabel: String) {
        createNotificationChannel()
        val notif = buildNotification(title, statusText, stopActionLabel)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    private fun refreshLiveNotification(app: BeamBridgeApplication) {
        val bridge = app.bridgeServer.state.value
        val ftp = app.ftpServer.state.value
        val pin = app.currentSettings.value.sessionPin
        val (title, text) = when {
            bridge.isPcBridgeActive && ftp.isRunning ->
                "ZapFox PC Bridge + FTP Live" to "PC ${bridge.baseUrl} • FTP ${ftp.ftpUrl}"
            bridge.isPcBridgeActive ->
                "ZapFox PC Bridge Active" to "Live at ${bridge.baseUrl} • PIN $pin"
            ftp.isRunning && bridge.isRunning ->
                "ZapFox File Manager + FTP Active" to "Browser ${ftp.webBrowserUrl} • FTP ${ftp.ftpUrl}"
            ftp.isRunning ->
                "ZapFox FTP Server Active" to "Live at ${ftp.ftpUrl} (${ftp.folderLabel})"
            else ->
                "ZapFox Receiver Ready" to "Listening for nearby phones on ${bridge.baseUrl}"
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(title, text, "Stop"))
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.fgs_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.fgs_channel_desc)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, statusText: String, stopActionLabel: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BeamBridgeForegroundService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_zapfox)
            .setContentTitle(title)
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, stopActionLabel, stopIntent)
            .build()
    }
}
