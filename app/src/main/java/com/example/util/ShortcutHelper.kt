package com.example.util

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R

object ShortcutHelper {

    const val ACTION_QUICK_SEND = "com.example.ACTION_QUICK_SEND"
    const val ACTION_OPEN_BRIDGE = "com.example.ACTION_OPEN_BRIDGE"
    const val CATEGORY_DIRECT_SHARE_MOBILE = "com.example.category.DIRECT_SHARE_MOBILE"
    const val CATEGORY_DIRECT_SHARE_PC = "com.example.category.DIRECT_SHARE_PC"

    private const val DIRECT_SHARE_MOBILE_ID = "zapfox_direct_share_mobile"
    private const val DIRECT_SHARE_PC_ID = "zapfox_direct_share_pc"
    private const val PIN_QUICK_SEND_ID = "zapfox_pin_quick_send"
    private const val PIN_PC_BRIDGE_ID = "zapfox_pin_pc_bridge"

    fun publishDirectShareShortcuts(context: Context) {
        runCatching {
            val mobileIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_QUICK_SEND
            }
            val mobileShortcut = ShortcutInfoCompat.Builder(context, DIRECT_SHARE_MOBILE_ID)
                .setShortLabel("Zap to Mobile")
                .setLongLabel("Zap to Nearby Phone or 6-Digit Key")
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(mobileIntent)
                .setLongLived(true)
                .setCategories(setOf(CATEGORY_DIRECT_SHARE_MOBILE))
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(context, mobileShortcut)

            val pcIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_BRIDGE
            }
            val pcShortcut = ShortcutInfoCompat.Builder(context, DIRECT_SHARE_PC_ID)
                .setShortLabel("Zap to PC")
                .setLongLabel("Send Files to ZapFox PC Companion")
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(pcIntent)
                .setLongLived(true)
                .setCategories(setOf(CATEGORY_DIRECT_SHARE_PC))
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(context, pcShortcut)
        }
    }

    fun requestPinHomeShortcut(context: Context, isQuickSend: Boolean): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            return false
        }
        val shortcutId = if (isQuickSend) PIN_QUICK_SEND_ID else PIN_PC_BRIDGE_ID
        val action = if (isQuickSend) ACTION_QUICK_SEND else ACTION_OPEN_BRIDGE
        val shortLabel = if (isQuickSend) "Quick Zap" else "PC Bridge"
        val longLabel = if (isQuickSend) "Quick Zap Files to Mobile or PC" else "Open ZapFox PC Bridge"

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            this.action = action
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val shortcut = ShortcutInfoCompat.Builder(context, shortcutId)
            .setShortLabel(shortLabel)
            .setLongLabel(longLabel)
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(launchIntent)
            .build()

        return runCatching {
            ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        }.getOrDefault(false)
    }
}
