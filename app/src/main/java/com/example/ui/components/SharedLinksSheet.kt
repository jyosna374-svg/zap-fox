package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.transfer.LinkHealthStatus
import com.example.transfer.SharedRelayLinkRecord
import com.example.util.FormatUtils
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedLinksSheet(
    links: List<SharedRelayLinkRecord>,
    healthMap: Map<String, LinkHealthStatus> = emptyMap(),
    onCheckAllLinks: () -> Unit = {},
    onReuploadLink: (SharedRelayLinkRecord) -> Unit = {},
    onDeleteLink: (SharedRelayLinkRecord) -> Unit,
    onClearExpired: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var qrPreviewLink by remember { mutableStateOf<SharedRelayLinkRecord?>(null) }
    var pendingDeleteLink by remember { mutableStateOf<SharedRelayLinkRecord?>(null) }

    LaunchedEffect(links.size) {
        if (links.isNotEmpty()) {
            onCheckAllLinks()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val expiredCount = remember(links, nowMs) {
        links.count { it.expiresAtMs in 1..nowMs }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 20.dp)
                .testTag("shared_links_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "My Shared Links",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${(links.size - expiredCount).coerceAtLeast(0)} active • Health & timers",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (links.isNotEmpty()) {
                    IconButton(
                        onClick = onCheckAllLinks,
                        modifier = Modifier.testTag("shared_links_check_all_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Check all link statuses"
                        )
                    }
                }
            }

            if (expiredCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onClearExpired,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("shared_links_clear_expired_btn")
                    ) {
                        Text("Clear Expired ($expiredCount)")
                    }
                }
            }

            if (links.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "No shared 4G/5G links yet",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Create a link from Send → No-App QR → 4G/5G Internet to check health, copy QR, or re-upload here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(links, key = { "${it.id}_${it.url}" }) { rec ->
                        val isExpired = rec.expiresAtMs in 1..nowMs
                        val health = if (isExpired) LinkHealthStatus.EXPIRED else (healthMap[rec.url] ?: LinkHealthStatus.UNKNOWN)
                        val timerLabel = formatRemainingCountdown(rec.expiresAtMs, nowMs)
                        val needsReupload = isExpired || health == LinkHealthStatus.EXPIRED || health == LinkHealthStatus.UNREACHABLE

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shared_link_card_${rec.id}")
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = rec.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    HealthDotBadge(status = health)
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${FormatUtils.formatBytes(rec.sizeBytes)} • ${rec.providerName.ifBlank { "Ad-Free Relay" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = timerLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = if (isExpired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (rec.maxDownloads == 1 || rec.burnAfterRead || rec.maxDownloads > 1 || rec.pinCode.isNotBlank()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (rec.maxDownloads == 1 || rec.burnAfterRead) {
                                            LinkBadge("1-Time")
                                        } else if (rec.maxDownloads > 1) {
                                            LinkBadge("Max ${rec.maxDownloads}×")
                                        }
                                        if (rec.pinCode.isNotBlank()) {
                                            LinkBadge("PIN ${rec.pinCode}")
                                        }
                                    }
                                }

                                if (rec.senderNote.isNotBlank()) {
                                    Text(
                                        text = rec.senderNote,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (needsReupload && rec.sourceUriString.isNotBlank()) {
                                    FilledTonalButton(
                                        onClick = {
                                            onReuploadLink(rec)
                                            onDismiss()
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("shared_link_reupload_${rec.id}")
                                    ) {
                                        Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Re-Upload Fresh Link", fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val clip = if (rec.pinCode.isNotBlank()) {
                                                "${rec.url}\nPIN: ${rec.pinCode}"
                                            } else rec.url
                                            clipboard.setText(AnnotatedString(clip))
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("shared_link_copy_${rec.id}")
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            if (rec.pinCode.isNotBlank()) "Copy + PIN" else "Copy",
                                            maxLines = 1
                                        )
                                    }
                                    if (!needsReupload && rec.sourceUriString.isNotBlank()) {
                                        IconButton(
                                            onClick = {
                                                onReuploadLink(rec)
                                                onDismiss()
                                            },
                                            modifier = Modifier.testTag("shared_link_reupload_icon_${rec.id}")
                                        ) {
                                            Icon(Icons.Rounded.Replay, contentDescription = "Re-upload fresh link")
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rec.url)))
                                            }
                                        },
                                        modifier = Modifier.testTag("shared_link_open_${rec.id}")
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open link in browser")
                                    }
                                    IconButton(
                                        onClick = { qrPreviewLink = rec },
                                        modifier = Modifier.testTag("shared_link_qr_${rec.id}")
                                    ) {
                                        Icon(Icons.Rounded.QrCode2, contentDescription = "Show QR code")
                                    }
                                    IconButton(
                                        onClick = {
                                            val body = buildString {
                                                append("ZapFox file link: ${rec.url}")
                                                if (rec.pinCode.isNotBlank()) append("\nPIN: ${rec.pinCode}")
                                            }
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, body)
                                            }
                                            context.startActivity(Intent.createChooser(intent, "Share ZapFox Link"))
                                        },
                                        modifier = Modifier.testTag("shared_link_share_${rec.id}")
                                    ) {
                                        Icon(Icons.Rounded.Share, contentDescription = "Share link")
                                    }
                                    IconButton(
                                        onClick = { pendingDeleteLink = rec },
                                        modifier = Modifier.testTag("shared_link_delete_${rec.id}")
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = if (rec.canRemoteDelete) "Delete from server and history" else "Remove from list",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }

    qrPreviewLink?.let { rec ->
        AlertDialog(
            onDismissRequest = { qrPreviewLink = null },
            title = {
                Text(
                    text = rec.fileName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                QrCodeCard(
                    payload = rec.url,
                    title = "Scan to Download",
                    subtitle = if (rec.pinCode.isNotBlank()) "PIN: ${rec.pinCode}" else "Direct link",
                    badgeLabel = if (rec.burnAfterRead) "1-TIME LINK" else "4G/5G LINK",
                    qrSizeDp = 200.dp
                )
            },
            confirmButton = {
                TextButton(onClick = { qrPreviewLink = null }) {
                    Text("Close")
                }
            }
        )
    }

    pendingDeleteLink?.let { rec ->
        AlertDialog(
            onDismissRequest = { pendingDeleteLink = null },
            icon = {
                Icon(
                    imageVector = if (rec.canRemoteDelete) Icons.Rounded.DeleteOutline else Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = {
                Text(if (rec.canRemoteDelete) "Delete Hosted Link Now?" else "Remove Saved Link?")
            },
            text = {
                Text(
                    if (rec.canRemoteDelete) {
                        "This will immediately delete \"${rec.fileName}\" from your ZapFox Relay server so nobody can download it anymore."
                    } else {
                        "This removes \"${rec.fileName}\" from your list on this phone."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = rec
                        pendingDeleteLink = null
                        onDeleteLink(target)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("confirm_delete_shared_link_btn")
                ) {
                    Text(if (rec.canRemoteDelete) "Delete Remotely" else "Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteLink = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun HealthDotBadge(status: LinkHealthStatus) {
    val (label, dotColor, textColor) = when (status) {
        LinkHealthStatus.LIVE -> Triple("Live", MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSurface)
        LinkHealthStatus.CHECKING -> Triple("Checking", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        LinkHealthStatus.EXPIRED -> Triple("Expired", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.error)
        LinkHealthStatus.UNREACHABLE -> Triple("Offline", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.error)
        LinkHealthStatus.UNKNOWN -> Triple("Saved", MaterialTheme.colorScheme.outline, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = textColor,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun LinkBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun formatRemainingCountdown(expiresAtMs: Long, nowMs: Long): String {
    if (expiresAtMs <= 0L) return "Active"
    val leftSec = ((expiresAtMs - nowMs) / 1000L)
    if (leftSec <= 0L) return "Expired"
    val h = leftSec / 3600L
    val m = (leftSec % 3600L) / 60L
    val s = leftSec % 60L
    return if (h > 0L) String.format("%dh %02dm", h, m) else String.format("%02d:%02d", m, s)
}
