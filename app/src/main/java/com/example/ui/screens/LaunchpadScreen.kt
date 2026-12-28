package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.db.PeerTransport
import com.example.data.db.TransferDirection
import com.example.data.db.TransferEntity
import com.example.data.db.TransferStatus
import com.example.discovery.DiscoveredPeer
import com.example.ui.components.KineticEnergyProgressBar
import com.example.ui.components.StatusPill
import com.example.ui.viewmodel.BeamBridgeViewModel
import com.example.ui.viewmodel.ReceiveSheetMode
import com.example.util.FormatUtils

@Composable
fun LaunchpadScreen(
    viewModel: BeamBridgeViewModel,
    onOpenHistory: () -> Unit,
    onOpenPcBridge: () -> Unit,
    onOpenQrScanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val serverState by viewModel.serverState.collectAsStateWithLifecycle()
    val hotspotState by viewModel.hotspotState.collectAsStateWithLifecycle()
    val wifiDirectState by viewModel.wifiDirectState.collectAsStateWithLifecycle()
    val activeBrowserDrop by viewModel.activeBrowserDrop.collectAsStateWithLifecycle()
    val networkLinkState by viewModel.networkLinkState.collectAsStateWithLifecycle()
    val linkingPeerName by viewModel.linkingWifiDirectPeerName.collectAsStateWithLifecycle()

    var showSendTypeChooser by remember { mutableStateOf(false) }
    var pendingDirectPeer by remember { mutableStateOf<DiscoveredPeer?>(null) }

    val sendAnyFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val peer = pendingDirectPeer
        pendingDirectPeer = null
        if (uris.isNotEmpty()) {
            if (peer != null) {
                viewModel.sendUrisToMobilePeer(uris, peer, peer.peerToken)
            } else {
                viewModel.openShareDestinationForUris(uris, preferBrowserDropTab = false)
            }
        }
    }

    val sendMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 30)
    ) { uris ->
        val peer = pendingDirectPeer
        pendingDirectPeer = null
        if (uris.isNotEmpty()) {
            if (peer != null) {
                viewModel.sendUrisToMobilePeer(uris, peer, peer.peerToken)
            } else {
                viewModel.openShareDestinationForUris(uris, preferBrowserDropTab = false)
            }
        }
    }

    val liveTransfers = remember(transfers) {
        val activeOrPaused = transfers.filter {
            it.status == TransferStatus.ACTIVE ||
                it.status == TransferStatus.QUEUED ||
                it.status == TransferStatus.PAUSED ||
                it.status == TransferStatus.INTERRUPTED
        }
        if (activeOrPaused.isNotEmpty()) {
            activeOrPaused.take(3)
        } else {
            val now = System.currentTimeMillis()
            transfers.filter { (now - it.updatedAt) < 15L * 60L * 1000L }.take(2)
        }
    }

    val nearbyPhones = remember(peers) {
        peers.filter {
            it.transport == PeerTransport.LAN_NSD ||
                it.transport == PeerTransport.WIFI_DIRECT ||
                it.transport == PeerTransport.WEB_COMPANION
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .testTag("zapfox_home_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Live Wi-Fi Direct Handshake Banner with instant Cancel button
            if (!linkingPeerName.isNullOrBlank()) {
                item(key = "p2p_linking_banner") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Linking Wi-Fi Direct with $linkingPeerName…",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Auto-times out in 15s, or tap × to cancel now.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                )
                            }
                            IconButton(
                                onClick = { viewModel.cancelWifiDirectLinking() },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("cancel_p2p_linking_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel Wi-Fi Direct linking",
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }
            }

            // 1b. Active Friend-Without-App Browser Drop Banner
            activeBrowserDrop?.let { drop ->
                item(key = "active_browser_drop_banner") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .clickable { viewModel.openActiveBrowserDropSheet() }
                            .testTag("home_active_browser_drop_banner"),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Browser QR live • ${drop.files.size} file(s)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Tap to open QR or 4G/5G link",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { viewModel.stopBrowserDrop() },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Close Browser Drop",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 2. Inline Live Transfers Strip
            if (liveTransfers.isNotEmpty()) {
                item(key = "live_transfers_strip") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val anyActive = liveTransfers.any { it.status == TransferStatus.ACTIVE || it.status == TransferStatus.QUEUED }
                                    StatusPill(
                                        label = if (anyActive) "LIVE" else "RECENT",
                                        dotColor = if (anyActive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Transfers",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                                TextButton(
                                    onClick = onOpenHistory,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("home_open_history_inline")
                                ) {
                                    Text("Full History")
                                }
                            }

                            liveTransfers.forEach { transfer ->
                                InlineLiveTransferRow(
                                    transfer = transfer,
                                    onPause = { viewModel.pauseTransfer(transfer.transferId) },
                                    onResume = { viewModel.resumeTransfer(transfer.transferId) },
                                    onCancel = { viewModel.cancelTransfer(transfer.transferId) },
                                    onOpen = {
                                        val targetUri = transfer.savedMediaUri.ifBlank { transfer.sourceUri }
                                        if (targetUri.isNotBlank()) {
                                            runCatching {
                                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                                    setDataAndType(
                                                        Uri.parse(targetUri),
                                                        transfer.mimeType.ifBlank { "*/*" }
                                                    )
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(intent, "Open with"))
                                            }.onFailure {
                                                viewModel.notifyUser("Saved in ${transfer.savedFolderLabel.ifBlank { "Downloads/ZapFox" }}")
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 3. Minimal Hero Deck (directly on matte canvas — zero nested card borders)
            item(key = "hero_action_deck") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (hotspotState.isActive || serverState.isMobileReceiverActive) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        }
                                    )
                            )
                            Text(
                                text = when {
                                    hotspotState.isActive -> "Hotspot \"${hotspotState.ssid}\" • 0 MB"
                                    wifiDirectState.isGroupActive -> "Wi-Fi Direct active"
                                    networkLinkState.isMobileDataOnly -> "4G/5G ready"
                                    serverState.isPcBridgeActive -> "PC Bridge • ${serverState.localIp}:${serverState.port}"
                                    serverState.isMobileReceiverActive && networkLinkState.canDirectLanConnect ->
                                        "Ready • ${networkLinkState.reachableLanIp}"
                                    else -> "Ready to share"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Twin Spacious Minimal Actions: Send & Receive
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.playTapTick()
                                pendingDirectPeer = null
                                showSendTypeChooser = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 22.dp, horizontal = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("home_send_button")
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Upload,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = stringResource(R.string.mode_send),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Surface(
                            onClick = { viewModel.openReceiveSheet(ReceiveSheetMode.NEARBY) },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("home_receive_button")
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 22.dp, horizontal = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = stringResource(R.string.mode_receive),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Clean 2-Up Shortcut Strip (wide PC and History buttons)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MinimalShortcutTile(
                            icon = Icons.Rounded.Computer,
                            label = "PC",
                            onClick = {
                                viewModel.playTapTick()
                                onOpenPcBridge()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("home_share_pc_button")
                        )
                        MinimalShortcutTile(
                            icon = Icons.Outlined.History,
                            label = "History",
                            onClick = onOpenHistory,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("home_history_button")
                        )
                    }

                    // Zero-Permission Quick-Send Pill Row
                    val latestPhoto = remember(transfers) {
                        transfers.firstOrNull {
                            it.status == TransferStatus.COMPLETED &&
                                it.mimeType.startsWith("image/") &&
                                it.savedMediaUri.ifBlank { it.sourceUri }.isNotBlank()
                        }
                    }
                    val latestVideo = remember(transfers) {
                        transfers.firstOrNull {
                            it.status == TransferStatus.COMPLETED &&
                                it.mimeType.startsWith("video/") &&
                                it.savedMediaUri.ifBlank { it.sourceUri }.isNotBlank()
                        }
                    }
                    val latestDoc = remember(transfers) {
                        transfers.firstOrNull {
                            it.status == TransferStatus.COMPLETED &&
                                !it.mimeType.startsWith("image/") &&
                                !it.mimeType.startsWith("video/") &&
                                it.savedMediaUri.ifBlank { it.sourceUri }.isNotBlank()
                        }
                    }

                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "quick_recent_photo") {
                            MinimalQuickPill(
                                icon = Icons.Rounded.Image,
                                label = if (latestPhoto != null) "Recent Photo" else "Photo",
                                onClick = {
                                    viewModel.playTapTick()
                                    val uriStr = latestPhoto?.let { it.savedMediaUri.ifBlank { it.sourceUri } }
                                    if (!uriStr.isNullOrBlank()) {
                                        viewModel.openShareDestinationForUris(listOf(Uri.parse(uriStr)))
                                    } else {
                                        pendingDirectPeer = null
                                        sendMediaLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("home_quick_recent_photo")
                            )
                        }
                        item(key = "quick_recent_video") {
                            MinimalQuickPill(
                                icon = Icons.Rounded.Movie,
                                label = if (latestVideo != null) "Recent Video" else "Video",
                                onClick = {
                                    viewModel.playTapTick()
                                    val uriStr = latestVideo?.let { it.savedMediaUri.ifBlank { it.sourceUri } }
                                    if (!uriStr.isNullOrBlank()) {
                                        viewModel.openShareDestinationForUris(listOf(Uri.parse(uriStr)))
                                    } else {
                                        pendingDirectPeer = null
                                        sendMediaLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("home_quick_recent_video")
                            )
                        }
                        item(key = "quick_recent_doc") {
                            MinimalQuickPill(
                                icon = Icons.Rounded.Description,
                                label = if (latestDoc != null) "Latest File" else "File",
                                onClick = {
                                    viewModel.playTapTick()
                                    val uriStr = latestDoc?.let { it.savedMediaUri.ifBlank { it.sourceUri } }
                                    if (!uriStr.isNullOrBlank()) {
                                        viewModel.openShareDestinationForUris(listOf(Uri.parse(uriStr)))
                                    } else {
                                        pendingDirectPeer = null
                                        sendAnyFilesLauncher.launch(arrayOf("*/*"))
                                    }
                                },
                                modifier = Modifier.testTag("home_quick_recent_doc")
                            )
                        }
                        item(key = "quick_clipboard_text") {
                            MinimalQuickPill(
                                icon = Icons.Rounded.ContentPaste,
                                label = "Clipboard",
                                onClick = {
                                    viewModel.playTapTick()
                                    val clipText = clipboardManager.getText()?.text?.trim().orEmpty()
                                    if (clipText.isNotBlank()) {
                                        runCatching {
                                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, clipText)
                                            }
                                            context.startActivity(Intent.createChooser(sendIntent, "Share Clipboard Text"))
                                        }.onFailure {
                                            viewModel.notifyUser("Unable to open share sheet")
                                        }
                                    } else {
                                        viewModel.notifyUser("Copy some text first to quick-share it")
                                    }
                                },
                                modifier = Modifier.testTag("home_quick_clipboard_text")
                            )
                        }
                    }
                }
            }

            // 4. Nearby & Cross-Wi-Fi Phones Deck
            item(key = "nearby_header") {
                val nearbyHeaderText = when {
                    isScanning -> "Scanning Wi-Fi..."
                    networkLinkState.isMobileDataOnly -> "Paused on mobile data"
                    else -> "Nearby"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = nearbyHeaderText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (nearbyPhones.isNotEmpty()) {
                            TextButton(
                                onClick = { viewModel.clearInactivePeers() },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("home_clear_nearby_button")
                            ) {
                                Text("Clear")
                            }
                        }
                        TextButton(
                            onClick = { viewModel.toggleScanning() },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("home_scan_nearby_button")
                        ) {
                            Icon(
                                imageVector = if (isScanning) Icons.Rounded.Radar else Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isScanning) "Scanning" else "Scan")
                        }
                    }
                }
            }

            if (nearbyPhones.isEmpty()) {
                item(key = "nearby_empty_card") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WifiTethering,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp)
                            )
                            Text(
                                text = if (networkLinkState.isMobileDataOnly) {
                                    "Nearby scan paused on mobile data"
                                } else {
                                    stringResource(R.string.radar_empty_title)
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (networkLinkState.isMobileDataOnly) {
                                    "Turn on Wi-Fi or Hotspot for local phones, or tap Send → 4G/5G Link."
                                } else {
                                    "Tap Send → 4G/5G Link to share over mobile data."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onOpenQrScanner,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("empty_scan_friend_qr_button")
                                ) {
                                    Text("Scan QR")
                                }
                                FilledTonalButton(
                                    onClick = { viewModel.openReceiveSheet(ReceiveSheetMode.NEARBY) },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("empty_open_hotspot_button")
                                ) {
                                    Text("Hotspot QR")
                                }
                            }
                        }
                    }
                }
            } else {
                items(nearbyPhones, key = { it.deviceId }) { peer ->
                    NearbyPeerActionCard(
                        peer = peer,
                        onTapZap = {
                            pendingDirectPeer = peer
                            showSendTypeChooser = true
                        },
                        onRemove = {
                            viewModel.removePeer(peer)
                        }
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    // Crisp 2-Option File Type Chooser
    if (showSendTypeChooser) {
        val targetPeer = pendingDirectPeer
        AlertDialog(
            onDismissRequest = {
                showSendTypeChooser = false
                pendingDirectPeer = null
            },
            title = {
                Text(
                    text = if (targetPeer != null) "Zap to ${targetPeer.name}" else "What would you like to send?",
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            showSendTypeChooser = false
                            sendMediaLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("chooser_pick_media_button")
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_send_media))
                    }
                    OutlinedButton(
                        onClick = {
                            showSendTypeChooser = false
                            sendAnyFilesLauncher.launch(arrayOf("*/*"))
                        },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("chooser_pick_files_button")
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_send_files))
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = {
                        showSendTypeChooser = false
                        pendingDirectPeer = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun InlineLiveTransferRow(
    transfer: TransferEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onOpen: () -> Unit
) {
    val isActive = transfer.status == TransferStatus.ACTIVE
    val isQueued = transfer.status == TransferStatus.QUEUED
    val isPausedOrFailed = transfer.status == TransferStatus.PAUSED ||
        transfer.status == TransferStatus.INTERRUPTED ||
        transfer.status == TransferStatus.FAILED
    val isCompleted = transfer.status == TransferStatus.COMPLETED
    val progress = if (transfer.totalBytes > 0L) {
        (transfer.verifiedOffsetBytes.toFloat() / transfer.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (transfer.direction == TransferDirection.SEND) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (transfer.direction == TransferDirection.SEND) {
                            Icons.Rounded.ArrowUpward
                        } else {
                            Icons.Rounded.ArrowDownward
                        },
                        contentDescription = null,
                        tint = if (transfer.direction == TransferDirection.SEND) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.secondary
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = transfer.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaText = buildString {
                        append(transfer.peerName)
                        append(" • ")
                        append(FormatUtils.formatBytes(transfer.totalBytes))
                        if (isActive && transfer.speedBytesPerSec > 0L) {
                            append(" • ")
                            append(FormatUtils.formatSpeed(transfer.speedBytesPerSec))
                        } else if (isCompleted) {
                            append(" • Done")
                        } else if (isQueued) {
                            append(" • Waiting")
                        }
                    }
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (isActive) {
                    IconButton(onClick = onPause, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Pause, contentDescription = stringResource(R.string.action_pause), modifier = Modifier.size(20.dp))
                    }
                } else if (isPausedOrFailed) {
                    val pctSaved = (progress * 100).toInt().coerceIn(0, 99)
                    FilledTonalButton(
                        onClick = onResume,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 42.dp)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (pctSaved > 0) "Resume $pctSaved%" else "Resume",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else if (isCompleted) {
                    FilledTonalButton(
                        onClick = onOpen,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 42.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_open_file), style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (!isCompleted) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.action_cancel), modifier = Modifier.size(20.dp))
                    }
                }
            }

            AnimatedVisibility(visible = !isCompleted) {
                KineticEnergyProgressBar(
                    progress = if (isQueued) 0.08f else progress,
                    isActive = isActive || isQueued,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                )
            }

            if (!transfer.errorMessage.isNullOrBlank() && !isCompleted) {
                Text(
                    text = transfer.errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun NearbyPeerActionCard(
    peer: DiscoveredPeer,
    onTapZap: () -> Unit,
    onRemove: () -> Unit
) {
    val isWifiDirect = peer.transport == PeerTransport.WIFI_DIRECT
    val isPc = peer.transport == PeerTransport.WEB_COMPANION

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onTapZap)
            .testTag("home_peer_card_${peer.deviceId}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (peer.isOnline) MaterialTheme.colorScheme.outline
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        isPc -> Icons.Rounded.Computer
                        isWifiDirect -> Icons.Rounded.Wifi
                        else -> Icons.Rounded.PhoneAndroid
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        isWifiDirect -> "Wi-Fi Direct"
                        isPc -> "Active PC Browser"
                        else -> peer.subtitle
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FilledTonalButton(
                onClick = onTapZap,
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("home_peer_zap_${peer.deviceId}")
            ) {
                Text(if (isWifiDirect) "P2P" else "Zap")
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("home_peer_remove_${peer.deviceId}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Remove ${peer.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun MinimalShortcutTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 60.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MinimalQuickPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
