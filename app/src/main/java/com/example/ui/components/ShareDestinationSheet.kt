package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.PeerTransport
import com.example.discovery.DiscoveredPeer
import com.example.transfer.RelayExpiry
import com.example.ui.viewmodel.PendingShareDraft
import com.example.util.FormatUtils
import com.example.util.NetworkLinkState

private enum class ShareLane { NEARBY_MOBILE, INTERNET_4G_5G, PC_COMPANION }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareDestinationSheet(
    draft: PendingShareDraft,
    peers: List<DiscoveredPeer>,
    networkLinkState: NetworkLinkState,
    onDismiss: () -> Unit,
    onRefreshNearby: () -> Unit,
    onScanFriendQr: () -> Unit,
    onSendToMobilePeer: (DiscoveredPeer) -> Unit,
    onSendViaInternetRelay: (RelayExpiry) -> Unit,
    onSendToPc: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedLane by rememberSaveable(draft.draftId) {
        mutableStateOf(
            if (draft.preferInternetRelayTab) ShareLane.INTERNET_4G_5G else ShareLane.NEARBY_MOBILE
        )
    }
    var selectedExpiry by rememberSaveable(draft.draftId) { mutableStateOf(RelayExpiry.ONE_HOUR) }

    val mobilePeers = remember(peers) {
        peers.filter { it.isOnline && it.transport != PeerTransport.WEB_COMPANION }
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
                .testTag("share_destination_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Selected Payload Summary Header
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (draft.itemCount > 1) {
                                "${draft.itemCount} files ready to zap"
                            } else {
                                draft.primaryName
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(FormatUtils.formatBytes(draft.totalBytes))
                                if (draft.isBatchZip) {
                                    append(" • Smart Auto Folder ZIP (auto-extracts on ZapFox)")
                                } else {
                                    append(" • ${networkLinkState.label}")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    StatusPill(
                        label = if (draft.isBatchZip) "ZIP BATCH" else "READY",
                        dotColor = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // 2. Destination Lane Selector (clean single 3-up row)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    ShareLane.NEARBY_MOBILE to ("Phone" to Icons.Rounded.PhoneAndroid),
                    ShareLane.INTERNET_4G_5G to ("4G/5G" to Icons.Rounded.CellTower),
                    ShareLane.PC_COMPANION to ("PC" to Icons.Rounded.Computer)
                ).forEach { (lane, pair) ->
                    val (label, icon) = pair
                    FilterChip(
                        selected = selectedLane == lane,
                        onClick = { selectedLane = lane },
                        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("share_lane_${lane.name.lowercase()}")
                    )
                }
            }

            when (selectedLane) {
                ShareLane.NEARBY_MOBILE -> {
                    Text(
                        text = if (draft.isBatchZip) {
                            "Beam this multi-folder ZIP directly over Wi-Fi Direct or LAN — receiving ZapFox phone will auto-extract all folders intact!"
                        } else {
                            "Beam directly to another phone on the same Wi-Fi OR different networks via Wi-Fi Direct / Offline Hotspot QR."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onScanFriendQr,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("share_sheet_scan_qr_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan Friend QR")
                        }
                        OutlinedButton(
                            onClick = onRefreshNearby,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("share_sheet_refresh_nearby_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh nearby phones")
                        }
                    }

                    if (mobilePeers.isEmpty()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "No nearby phones detected yet",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (networkLinkState.isMobileDataOnly) {
                                        "You're on Mobile Data — tap '4G/5G' to share a direct link over mobile data."
                                    } else {
                                        "Tip: Tap '4G/5G' to share over mobile data or 'PC' to send to your computer."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            mobilePeers.forEach { peer ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { onSendToMobilePeer(peer) }
                                        .testTag("share_sheet_peer_${peer.deviceId}"),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Rounded.PhoneAndroid,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = peer.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (peer.transport == PeerTransport.WIFI_DIRECT) {
                                                    "Wi-Fi Direct (Works across different Wi-Fi / Mobile Data)"
                                                } else {
                                                    peer.subtitle
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        FilledTonalButton(
                                            onClick = { onSendToMobilePeer(peer) },
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Text("Zap")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ShareLane.INTERNET_4G_5G -> {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Zero-Login 4G/5G Internet Transfer",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Send to anyone on 4G/5G Mobile Data or another Wi-Fi anywhere in the world. Uploads over HTTPS with auto-delete expiry—no account or Google Sign-In required.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RelayExpiry.entries.forEach { exp ->
                                    FilterChip(
                                        selected = selectedExpiry == exp,
                                        onClick = { selectedExpiry = exp },
                                        label = { Text(exp.label) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 42.dp)
                                    )
                                }
                            }
                        }
                    }
                    Button(
                        onClick = { onSendViaInternetRelay(selectedExpiry) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("share_sheet_internet_relay_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.CellTower, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Upload & Get 4G/5G QR Link", fontWeight = FontWeight.Bold)
                    }
                }

                ShareLane.PC_COMPANION -> {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Share for PC (Local Wi-Fi)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Starts PC Bridge with a fresh secure Port & PIN and queues your files for full-speed 12-lane LAN auto-download.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Button(
                        onClick = onSendToPc,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("share_sheet_send_to_pc_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Computer, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Start PC Bridge & Share for PC", fontWeight = FontWeight.Bold)
                    }
                }
            }

            HorizontalDivider()
            Spacer(Modifier.height(10.dp))
        }
    }
}
