package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.BeamBridgeApp
import com.example.ui.theme.BeamBridgeTheme
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.BeamBridgeViewModel
import com.example.ui.viewmodel.PendingLaunchAction
import com.example.util.ShortcutHelper
import com.example.widget.ZapFoxWidgetProvider

class MainActivity : ComponentActivity() {

    private val vm: BeamBridgeViewModel by viewModels {
        BeamBridgeViewModel.Factory(application)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ShortcutHelper.publishDirectShareShortcuts(this)

        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val isDark = when (settings.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            LaunchedEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }
            BeamBridgeTheme(
                themeMode = settings.themeMode,
                companion = settings.activeCompanion
            ) {
                BeamBridgeApp(viewModel = vm)
            }
        }
    }

    private val screenCaptureCallback: Any? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            android.app.Activity.ScreenCaptureCallback {
                vm.onScreenCapturedByUser()
            }
        } else {
            null
        }
    }

    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val cb = screenCaptureCallback as? android.app.Activity.ScreenCaptureCallback
            if (cb != null) {
                runCatching { registerScreenCaptureCallback(mainExecutor, cb) }
            }
        }
    }

    override fun onStop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val cb = screenCaptureCallback as? android.app.Activity.ScreenCaptureCallback
            if (cb != null) {
                runCatching { unregisterScreenCaptureCallback(cb) }
            }
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            vm.syncClipboardOnFocus()
        }
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        when (incoming.action) {
            Intent.ACTION_SEND -> {
                val uris = extractSharedUris(incoming)
                if (uris.isNotEmpty()) {
                    vm.emitLaunchAction(PendingLaunchAction.DirectShareFiles(uris))
                } else {
                    val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)?.trim()
                    if (!sharedText.isNullOrBlank()) {
                        vm.emitLaunchAction(PendingLaunchAction.DirectShareText(sharedText))
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = extractSharedUris(incoming)
                if (uris.isNotEmpty()) {
                    vm.emitLaunchAction(PendingLaunchAction.DirectShareFiles(uris))
                }
            }
            ShortcutHelper.ACTION_QUICK_SEND, ZapFoxWidgetProvider.ACTION_WIDGET_SEND -> {
                vm.emitLaunchAction(PendingLaunchAction.OpenQuickSendPicker)
            }
            ShortcutHelper.ACTION_OPEN_BRIDGE, ZapFoxWidgetProvider.ACTION_WIDGET_PC -> {
                vm.emitLaunchAction(PendingLaunchAction.OpenPcBridge)
            }
            ZapFoxWidgetProvider.ACTION_WIDGET_RECEIVE -> {
                vm.emitLaunchAction(PendingLaunchAction.OpenReceiveHub)
            }
            ZapFoxWidgetProvider.ACTION_WIDGET_FTP -> {
                vm.emitLaunchAction(PendingLaunchAction.OpenFtpScreen)
            }
        }
    }

    private fun extractSharedUris(incoming: Intent): List<Uri> {
        val result = LinkedHashSet<Uri>()

        if (incoming.action == Intent.ACTION_SEND) {
            val single: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                incoming.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (single != null) result.add(single)
        } else if (incoming.action == Intent.ACTION_SEND_MULTIPLE) {
            val list: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            list?.forEach { result.add(it) }
        }

        val clip = incoming.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { result.add(it) }
            }
        }

        return result.toList()
    }
}
