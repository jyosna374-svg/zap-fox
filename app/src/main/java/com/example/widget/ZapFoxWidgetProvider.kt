package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.BeamBridgeApplication
import com.example.MainActivity
import com.example.R

class ZapFoxWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_WIDGET_SEND = "com.example.action.WIDGET_SEND"
        const val ACTION_WIDGET_RECEIVE = "com.example.action.WIDGET_RECEIVE"
        const val ACTION_WIDGET_PC = "com.example.action.WIDGET_PC"
        const val ACTION_WIDGET_FTP = "com.example.action.WIDGET_FTP"

        fun refreshAll(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val component = ComponentName(context, ZapFoxWidgetProvider::class.java)
                val ids = manager.getAppWidgetIds(component)
                if (ids.isEmpty()) return
                val views = buildViews(context)
                ids.forEach { manager.updateAppWidget(it, views) }
            }
        }

        private fun buildViews(context: Context): RemoteViews {
            val app = context.applicationContext as? BeamBridgeApplication
            val bridge = app?.bridgeServer?.state?.value
            val ftp = app?.ftpServer?.state?.value
            val pcActive = bridge?.isPcBridgeActive == true
            val ftpActive = ftp?.isRunning == true
            val anyLive = pcActive || ftpActive || bridge?.isRunning == true

            val statusLabel = when {
                pcActive && ftpActive -> "PC + FTP Live"
                pcActive -> "PC Bridge Live"
                ftpActive -> "FTP Live • ${ftp?.port ?: 2121}"
                bridge?.isRunning == true -> "Receiver Ready"
                else -> context.getString(R.string.widget_status_ready)
            }

            return RemoteViews(context.packageName, R.layout.widget_zapfox).apply {
                setTextViewText(R.id.widget_status_text, statusLabel)
                setImageViewResource(
                    R.id.widget_status_dot,
                    if (anyLive) R.drawable.widget_status_dot_active else R.drawable.widget_status_dot_idle
                )
                setOnClickPendingIntent(R.id.widget_root, launchPendingIntent(context, null, 100))
                setOnClickPendingIntent(R.id.widget_btn_send, launchPendingIntent(context, ACTION_WIDGET_SEND, 101))
                setOnClickPendingIntent(R.id.widget_btn_receive, launchPendingIntent(context, ACTION_WIDGET_RECEIVE, 102))
                setOnClickPendingIntent(R.id.widget_btn_pc, launchPendingIntent(context, ACTION_WIDGET_PC, 103))
                setOnClickPendingIntent(R.id.widget_btn_ftp, launchPendingIntent(context, ACTION_WIDGET_FTP, 104))
            }
        }

        private fun launchPendingIntent(context: Context, actionName: String?, requestCode: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (actionName != null) {
                    action = actionName
                }
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = buildViews(context)
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, views)
        }
    }
}
