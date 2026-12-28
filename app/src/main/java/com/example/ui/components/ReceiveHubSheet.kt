package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.prefs.AppSettings
import com.example.discovery.LocalHotspotState
import com.example.discovery.WifiDirectState
import com.example.server.BridgeServerState
import com.example.util.QrCodeEngine

private enum class PendingRadioAction { NONE, HOTSPOT, WIFI_DIRECT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiveHubSheet(
    settings: AppSettings,
    serverState: BridgeServerState,
    hotspotState: LocalHotspotState,
    wifiDirectState: WifiDirectState,
    onDismiss: () -> Unit,
    onEnsureMobileReceiver: () -> Unit,
    onToggleHotspot: (Boolean) -> Unit,
    onToggleWifiDirectHost: (Boolean) -> Unit,
    onOpenFtpServer: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    var pendingRadioAction by remember { mutableStateOf(PendingRadioAction.NONE) }
    var showHotspotWifiQr by rememberSaveable { mutableStateOf(false) }

    val requiredRadioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.NEARBY_WIFI_DEVICES
    } else {
        Manifest.permission.ACCESS_FINE_LOCATION
    }

    val radioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingRadioAction
        pendingRadioAction = PendingRadioAction.NONE
        if (granted) {
            when (action) {
                PendingRadioAction.HOTSPOT -> onToggleHotspot(true)
                PendingRadioAction.WIFI_DIRECT -> onToggleWifiDirectHost(true)
                PendingRadioAction.NONE -> Unit
            }
        }
    }

    fun requestOrRunRadio(action: PendingRadioAction) {
        val granted = ContextCompat.checkSelfPermission(context, requiredRadioPermission) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            when (action) {
                PendingRadioAction.HOTSPOT -> onToggleHotspot(true)
                PendingRadioAction.WIFI_DIRECT -> onToggleWifiDirectHost(true)
                PendingRadioAction.NONE -> Unit
            }
        } else {
            pendingRadioAction = action
            radioPermissionLauncher.launch(requiredRadioPermission)
        }
    }

    LaunchedEffect(Unit) {
        onEnsureMobileReceiver()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .navigationBarsPadding()
                .imePadding()
                .testTag("receive_hub_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Receive Files (Zero-Login)",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Have your friend scan this QR on the same Wi-Fi, or start Offline Hotspot / Wi-Fi Direct when there is no router.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Cross-Wi-Fi Radio Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (hotspotState.isActive) {
                            onToggleHotspot(false)
                        } else {
                            requestOrRunRadio(PendingRadioAction.HOTSPOT)
                        }
                    },
                    enabled = !hotspotState.isStarting,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("receive_hotspot_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (hotspotState.isStarting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Starting…")
                    } else {
                        Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (hotspotState.isActive) "Stop Hotspot" else "Offline Hotspot")
                    }
                }

                OutlinedButton(
                    onClick = {
                        if (wifiDirectState.isGroupActive) {
                            onToggleWifiDirectHost(false)
                        } else {
                            requestOrRunRadio(PendingRadioAction.WIFI_DIRECT)
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("receive_wifidirect_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (wifiDirectState.isGroupActive) "Stop P2P" else "Wi-Fi Direct")
                }
            }

            hotspotState.errorMessage?.let { err ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    )
                }
            }

            val isLoopback = serverState.localIp == "127.0.0.1" || serverState.localIp.isBlank()

            if (isLoopback && !hotspotState.isActive) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "Not on Wi-Fi Yet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Connect to Wi-Fi, or tap Offline Hotspot above to create a direct router-less QR for your friend.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        FilledTonalButton(
                            onClick = onEnsureMobileReceiver,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("receive_refresh_ip_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Refresh Network IP")
                        }
                    }
                }
            } else {
                val activeSsid = hotspotState.ssid.ifBlank { wifiDirectState.groupSsid }
                val activePass = hotspotState.passphrase.ifBlank { wifiDirectState.groupPassphrase }
                val pairQrPayload = QrCodeEngine.buildBeamBridgePairUri(
                    host = serverState.localIp,
                    port = serverState.port,
                    pin = settings.sessionPin,
                    deviceName = settings.deviceName,
                    companionId = settings.activeCompanion.id,
                    hotspotSsid = activeSsid,
                    hotspotPassphrase = activePass
                )
                val wifiQrPayload = if (activeSsid.isNotBlank()) {
                    QrCodeEngine.buildWifiHotspotQr(activeSsid, activePass)
                } else null

                if (wifiQrPayload != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { showHotspotWifiQr = false },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("receive_qr_mode_zapfox")
                        ) {
                            Text("ZapFox Pair QR")
                        }
                        OutlinedButton(
                            onClick = { showHotspotWifiQr = true },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("receive_qr_mode_wifi")
                        ) {
                            Text("Wi-Fi Join QR")
                        }
                    }
                }

                val displayPayload = if (showHotspotWifiQr && wifiQrPayload != null) wifiQrPayload else pairQrPayload
                val subtitle = if (showHotspotWifiQr && wifiQrPayload != null) {
                    "Friend scans with their phone camera to join \"$activeSsid\" without any router."
                } else if (activeSsid.isNotBlank()) {
                    "${serverState.localIp}:${serverState.port} • Hotspot \"$activeSsid\" ready for 1-scan ZapFox pairing."
                } else {
                    "${serverState.localIp}:${serverState.port} • Friend scans this in ZapFox to send files directly."
                }

                QrCodeCard(
                    payload = displayPayload,
                    title = settings.deviceName,
                    subtitle = subtitle,
                    badgeLabel = if (activeSsid.isNotBlank()) "HOTSPOT LIVE" else "RECEIVER READY",
                    qrSizeDp = 212.dp
                )
            }

            HorizontalDivider()

            OutlinedButton(
                onClick = onOpenFtpServer,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("receive_open_ftp_server_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.FolderShared, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Or Receive via Built-In FTP Server", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}
