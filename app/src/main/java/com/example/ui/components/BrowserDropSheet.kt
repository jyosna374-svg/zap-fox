package com.example.ui.components

import android.content.Intent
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
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.discovery.LocalHotspotState
import com.example.server.BridgeServerState
import com.example.server.BrowserDropSession
import com.example.transfer.InternetRelaySession
import com.example.transfer.RelayExpiry
import com.example.transfer.RelayUploadPhase
import com.example.transfer.ZeroLoginInternetRelay
import com.example.util.FormatUtils
import com.example.util.ImageResizeHelper
import com.example.util.ImageUploadSize
import com.example.util.NetworkLinkState
import com.example.util.QrCodeEngine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserDropSheet(
    session: BrowserDropSession,
    serverState: BridgeServerState,
    networkLinkState: NetworkLinkState,
    hotspotState: LocalHotspotState,
    internetRelaySession: InternetRelaySession,
    customRelayUrl: String = "",
    initialTabInternet: Boolean = false,
    sharedLinksCount: Int = 0,
    onOpenSharedLinks: () -> Unit = {},
    onOpenRelaySettings: () -> Unit = {},
    onStopSharing: () -> Unit,
    onStartHotspot: () -> Unit,
    onStopHotspot: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onStartInternetRelay: (RelayExpiry, Boolean, Int, String, ImageUploadSize) -> Unit,
    onCancelInternetRelay: () -> Unit,
    onTogglePinLock: (Boolean) -> Unit = {},
    onRegeneratePin: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    var selectedExpiry by rememberSaveable(session.token) { mutableStateOf(RelayExpiry.ONE_HOUR) }
    var selectedImageSize by rememberSaveable(session.token) { mutableStateOf(ImageUploadSize.ORIGINAL) }
    var maxDownloads by rememberSaveable(session.token) { mutableIntStateOf(0) }
    var senderNote by rememberSaveable(session.token) { mutableStateOf("") }
    val hasImageFiles = session.files.any { ImageResizeHelper.isImageFile(it.fileName, it.mimeType) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 24.dp)
                .testTag("browser_drop_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        Icons.Rounded.CellTower,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .padding(10.dp)
                            .size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "4G/5G Direct Link",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "${session.files.size} file(s) • ${FormatUtils.formatBytes(session.totalBytes)} • ${networkLinkState.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRefreshNetwork,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh network status")
                }
            }

            // 4G/5G Direct Link Content
            run {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "4G/5G Internet Link",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Text(
                                    text = "tmpfiles.org",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Text(
                            text = "Creates a temporary link anyone can open from a browser over 4G/5G.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (internetRelaySession.phase == RelayUploadPhase.IDLE ||
                            internetRelaySession.phase == RelayUploadPhase.FAILED
                        ) {
                            Text(
                                text = "Auto-Delete Expiry",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RelayExpiry.entries.forEach { exp ->
                                    FilterChip(
                                        selected = selectedExpiry == exp,
                                        onClick = { selectedExpiry = exp },
                                        label = { Text(exp.label, maxLines = 1) },
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("relay_expiry_${exp.code}")
                                    )
                                }
                            }
                            if (hasImageFiles) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "Image Size",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ImageUploadSize.entries.forEach { preset ->
                                        FilterChip(
                                            selected = selectedImageSize == preset,
                                            onClick = { selectedImageSize = preset },
                                            label = { Text(preset.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("relay_image_size_${preset.name.lowercase()}")
                                        )
                                    }
                                }
                                Text(
                                    text = if (selectedImageSize == ImageUploadSize.ORIGINAL) {
                                        "Uploads full-resolution photo unchanged."
                                    } else {
                                        "Resizes photos to ${selectedImageSize.label} before upload to save 4G/5G data."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }


                if (sharedLinksCount > 0) {
                    TextButton(
                        onClick = onOpenSharedLinks,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("drop_open_shared_links_btn")
                    ) {
                        Text("Manage My Shared Links ($sharedLinksCount) →")
                    }
                }

                when (internetRelaySession.phase) {
                    RelayUploadPhase.IDLE -> {
                        Button(
                            onClick = {
                                onStartInternetRelay(
                                    selectedExpiry,
                                    maxDownloads == 1,
                                    maxDownloads,
                                    senderNote.trim(),
                                    selectedImageSize
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("relay_create_link_btn"),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Rounded.CellTower, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Create 4G/5G Link & QR",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    RelayUploadPhase.PACKING, RelayUploadPhase.UPLOADING -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val pct = (internetRelaySession.progressFraction * 100).toInt()
                                    val isWaitingServer = internetRelaySession.phase == RelayUploadPhase.UPLOADING &&
                                        internetRelaySession.totalBytes > 0L &&
                                        internetRelaySession.uploadedBytes >= internetRelaySession.totalBytes
                                    Text(
                                        text = when {
                                            internetRelaySession.phase == RelayUploadPhase.PACKING -> "Packing Smart ZIP…"
                                            internetRelaySession.statusLabel.isNotBlank() && isWaitingServer -> internetRelaySession.statusLabel
                                            internetRelaySession.statusLabel.isNotBlank() -> "${internetRelaySession.statusLabel} ($pct%)"
                                            isWaitingServer -> "Finalizing link…"
                                            else -> "Uploading over HTTPS ($pct%)"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = onCancelInternetRelay) {
                                        Text("Cancel", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                                val indeterminate = internetRelaySession.phase == RelayUploadPhase.PACKING ||
                                    internetRelaySession.totalBytes <= 0L ||
                                    internetRelaySession.uploadedBytes >= internetRelaySession.totalBytes
                                if (indeterminate) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(
                                        progress = { internetRelaySession.progressFraction },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Text(
                                    text = buildString {
                                        append(internetRelaySession.fileName)
                                        if (internetRelaySession.totalBytes > 0L) {
                                            append(" • ")
                                            append(FormatUtils.formatBytes(internetRelaySession.uploadedBytes))
                                            append(" / ")
                                            append(FormatUtils.formatBytes(internetRelaySession.totalBytes))
                                        }
                                        if (internetRelaySession.speedBytesPerSec > 0L) {
                                            append(" • ")
                                            append(FormatUtils.formatSpeed(internetRelaySession.speedBytesPerSec))
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    RelayUploadPhase.FAILED -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                        ) {
                            Text(
                                text = internetRelaySession.errorMessage ?: "Upload failed — check Mobile Data/Internet connection.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                        Button(
                            onClick = {
                                onStartInternetRelay(
                                    selectedExpiry,
                                    maxDownloads == 1,
                                    maxDownloads,
                                    senderNote.trim(),
                                    selectedImageSize
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("relay_retry_btn"),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Retry 4G/5G Upload", fontWeight = FontWeight.Bold)
                        }
                    }

                    RelayUploadPhase.READY -> {
                        val relayUrl = internetRelaySession.downloadUrl
                        val hasRelayPin = internetRelaySession.pinEnabled && internetRelaySession.pinCode.isNotBlank()
                        QrCodeCard(
                            payload = relayUrl,
                            title = if (internetRelaySession.isCustomBrandedPage) {
                                "Scan for Animated ZapFox Page"
                            } else {
                                "Scan to Download"
                            },
                            subtitle = buildString {
                                append("Expires in ${internetRelaySession.expiry.label}")
                                when {
                                    internetRelaySession.maxDownloads == 1 || internetRelaySession.burnAfterRead -> append(" • 1-Time Link")
                                    internetRelaySession.maxDownloads > 1 -> append(" • Max ${internetRelaySession.maxDownloads}×")
                                }
                                if (internetRelaySession.providerName.isNotBlank()) {
                                    append(" • ${internetRelaySession.providerName}")
                                }
                            },
                            badgeLabel = when {
                                internetRelaySession.maxDownloads == 1 || internetRelaySession.burnAfterRead -> "1-TIME LINK"
                                internetRelaySession.maxDownloads > 1 -> "MAX ${internetRelaySession.maxDownloads}×"
                                internetRelaySession.isCustomBrandedPage -> "ZAPFOX PAGE"
                                else -> "4G/5G LINK"
                            },
                            qrSizeDp = 216.dp
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = relayUrl,
                                style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { clipboard.setText(AnnotatedString(relayUrl)) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("relay_copy_link_btn"),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Link", fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = {
                                    val shareBody = buildString {
                                        append("Download my ZapFox file (no ads, expires in ${internetRelaySession.expiry.label}): ")
                                        append(relayUrl)
                                        if (hasRelayPin) {
                                            append("\nPIN: ")
                                            append(internetRelaySession.pinCode)
                                        }
                                    }
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, shareBody)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Share 4G/5G Link"))
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("relay_share_link_btn"),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share Link", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (hasRelayPin) {
                            FilledTonalButton(
                                onClick = {
                                    clipboard.setText(
                                        AnnotatedString("$relayUrl\nPIN: ${internetRelaySession.pinCode}")
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("relay_copy_link_pin_btn"),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Copy Link + PIN (${internetRelaySession.pinCode})",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Footer Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("browser_drop_keep_background")
                ) {
                    Text("Keep Live in Background")
                }
                TextButton(
                    onClick = {
                        onStopSharing()
                        onDismiss()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("browser_drop_stop_btn")
                ) {
                    Icon(Icons.Rounded.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stop Sharing", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
