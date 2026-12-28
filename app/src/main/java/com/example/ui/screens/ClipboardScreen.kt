package com.example.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.db.ClipboardEntity
import com.example.data.db.ClipboardOrigin
import com.example.data.db.ClipboardType
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.QrCodeCard
import com.example.ui.components.StatusPill
import com.example.sync.ClipboardSyncManager
import com.example.ui.viewmodel.BeamBridgeViewModel
import com.example.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class ClipFilter { ALL, PINNED, TEXT, IMAGES }

@Composable
fun ClipboardScreen(
    viewModel: BeamBridgeViewModel,
    modifier: Modifier = Modifier
) {
    val entries by viewModel.clipboardHistory.collectAsStateWithLifecycle()
    val currentClip by viewModel.currentPhoneClip.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val serverState by viewModel.serverState.collectAsStateWithLifecycle()
    val screenshotDetected by viewModel.screenshotDetectedBanner.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    var quickPushText by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(ClipFilter.ALL) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var qrClipForDialog by remember { mutableStateOf<ClipboardEntity?>(null) }
    var customQrText by remember { mutableStateOf<String?>(null) }

    // Zero-permission Android Photo Picker for Screenshots & Images
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.pushImageUriToClipboard(uri, label = "Phone Screenshot / Image")
        }
    }

    val filtered = remember(entries, searchQuery, selectedFilter) {
        val byFilter = when (selectedFilter) {
            ClipFilter.ALL -> entries
            ClipFilter.PINNED -> entries.filter { it.isPinned }
            ClipFilter.TEXT -> entries.filter { it.type != ClipboardType.IMAGE }
            ClipFilter.IMAGES -> entries.filter { it.type == ClipboardType.IMAGE }
        }
        if (searchQuery.isBlank()) byFilter
        else byFilter.filter { it.content.contains(searchQuery.trim(), ignoreCase = true) }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Android 14+ Auto-Detected Screenshot 1-Tap PC Sync Banner
            item {
                AnimatedVisibility(visible = screenshotDetected) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Screenshot,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Screenshot Detected",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Tap Push to send your screenshot straight to your PC clipboard.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    imagePicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("push_detected_screenshot_button")
                            ) {
                                Text("Push")
                            }
                            IconButton(onClick = { viewModel.dismissScreenshotBanner() }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Dismiss screenshot banner")
                            }
                        }
                    }
                }
            }

            // Active 2-Way Text & Image Clipboard Sync Control Card
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.clipboard_auto_sync),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = if (serverState.isRunning) {
                                        "Live 2-way text & screenshot sync (${serverState.connectedClientIps.size} PC connected)"
                                    } else {
                                        "Start PC Bridge for instant 2-way PC ⇄ Phone text & screenshot sync"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.clipboardAutoSync,
                                onCheckedChange = { viewModel.setClipboardAutoSync(it) },
                                modifier = Modifier.testTag("clipboard_auto_sync_switch")
                            )
                        }

                        if (currentClip.isNotBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Text(
                                    text = currentClip,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { viewModel.pushCurrentPhoneClipboard() },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("push_phone_clipboard_button")
                            ) {
                                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Push Clipboard", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(
                                onClick = {
                                    imagePicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("sync_clipboard_image_button")
                            ) {
                                Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sync Image", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = quickPushText,
                                onValueChange = { quickPushText = it },
                                placeholder = { Text("Send snippet or link straight to PC…") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("quick_clipboard_input")
                            )
                            FilledTonalButton(
                                onClick = { customQrText = quickPushText.trim() },
                                enabled = quickPushText.isNotBlank(),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 52.dp)
                                    .testTag("quick_clipboard_qr_button")
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = "Generate QR from text", modifier = Modifier.size(18.dp))
                            }
                            FilledTonalButton(
                                onClick = {
                                    viewModel.pushCustomClipboardText(quickPushText)
                                    quickPushText = ""
                                },
                                enabled = quickPushText.isNotBlank(),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 52.dp)
                                    .testTag("send_quick_clipboard_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send snippet to PC", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // Clipboard Validity Selector Card (1h / 24h / 7d / Forever)
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Keep Unpinned Clips",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                            Text(
                                text = "Pinned = Forever",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                1 to "1h",
                                24 to "24h",
                                168 to "7d",
                                0 to "Forever"
                            ).forEach { (hours, label) ->
                                FilterChip(
                                    selected = settings.clipboardValidityHours == hours,
                                    onClick = { viewModel.setClipboardValidityHours(hours) },
                                    label = { Text(label) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("clipboard_validity_chip_$hours")
                                )
                            }
                        }
                    }
                }
            }

            // Filter Chips + Clear Unpinned / Clear All Controls
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        LazyRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val chips = listOf(
                                ClipFilter.ALL to "All",
                                ClipFilter.PINNED to "Pinned",
                                ClipFilter.TEXT to "Text",
                                ClipFilter.IMAGES to "Images"
                            )
                            items(chips) { (filter, label) ->
                                FilterChip(
                                    selected = selectedFilter == filter,
                                    onClick = { selectedFilter = filter },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("clip_filter_${filter.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                            placeholder = { Text(stringResource(R.string.clipboard_search_hint)) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("clipboard_search_input")
                        )
                        if (entries.any { !it.isPinned }) {
                            TextButton(
                                onClick = { viewModel.clearUnpinnedClips() },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("clear_unpinned_clips_button")
                            ) {
                                Text("Clear Unpinned")
                            }
                        }
                        if (entries.isNotEmpty()) {
                            IconButton(
                                onClick = { showClearAllConfirm = true },
                                modifier = Modifier.testTag("clear_all_clips_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteSweep,
                                    contentDescription = "Clear all clipboard history",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = stringResource(R.string.clipboard_empty_title),
                        subtitle = stringResource(R.string.clipboard_empty_subtitle),
                        icon = Icons.Outlined.ContentPaste
                    )
                }
            } else {
                items(filtered, key = { it.id }) { entry ->
                    ClipboardEntryCard(
                        entry = entry,
                        onCopy = { viewModel.copyClipEntry(entry) },
                        onShowQr = { qrClipForDialog = entry },
                        onPushToPc = { viewModel.pushClipEntryToPc(entry) },
                        onSaveToGallery = { viewModel.saveClipImageToGallery(entry) },
                        onTogglePin = { viewModel.togglePinClip(entry) },
                        onDelete = { viewModel.deleteClip(entry.id) },
                        onOpenUrl = { url ->
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }.onFailure {
                                viewModel.notifyUser("No app available to open link")
                            }
                        },
                        onSendEmail = { email ->
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email")))
                            }.onFailure {
                                viewModel.notifyUser("No email app found")
                            }
                        },
                        onCopyOtp = { otp ->
                            clipboardManager.setText(AnnotatedString(otp))
                            viewModel.notifyUser("Copied code $otp")
                        }
                    )
                }
            }
        }
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("Clear Entire Clipboard History?") },
            text = {
                Text("This will delete all saved text clips, screenshots, and pinned items. Use 'Clear Unpinned' if you want to keep pinned items safe.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearAllClips()
                        showClearAllConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_clear_all_clips_button")
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showClearAllConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val activeQrText = qrClipForDialog?.content ?: customQrText
    activeQrText?.let { qrPayload ->
        val clipRef = qrClipForDialog
        AlertDialog(
            onDismissRequest = {
                qrClipForDialog = null
                customQrText = null
            },
            title = { Text("Scan Clip QR", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    QrCodeCard(
                        payload = qrPayload.take(1200),
                        title = "Point Any Phone Camera",
                        subtitle = if (qrPayload.length > 1200) "Showing first 1,200 characters for reliable scanning." else "Scan to copy this text or link instantly.",
                        badgeLabel = "CLIP QR",
                        qrSizeDp = 196.dp
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Text(
                            text = qrPayload,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (clipRef != null) {
                            viewModel.copyClipEntry(clipRef)
                        } else {
                            clipboardManager.setText(AnnotatedString(qrPayload))
                            viewModel.notifyUser("Copied text to clipboard")
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("clip_qr_copy_btn")
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, qrPayload)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Share Clip"))
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("clip_qr_share_btn")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share")
                    }
                    TextButton(
                        onClick = {
                            qrClipForDialog = null
                            customQrText = null
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Close")
                    }
                }
            }
        )
    }
}

private data class SmartClipActions(
    val url: String? = null,
    val email: String? = null,
    val otpCode: String? = null
) {
    val hasAny: Boolean get() = url != null || email != null || otpCode != null
}

private val SmartUrlRegex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
private val SmartEmailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
private val SmartOtpKeywordRegex = Regex("""\b(otp|code|pin|verify|verification|passcode|2fa|token)\b""", RegexOption.IGNORE_CASE)
private val SmartPureOtpRegex = Regex("""^\d{4,8}$""")
private val SmartOtpDigitsRegex = Regex("""\b(\d{4,8})\b""")

private fun extractSmartClipActions(text: String): SmartClipActions {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return SmartClipActions()
    val url = SmartUrlRegex.find(trimmed)?.value?.trimEnd('.', ',', ')', ';', ']')
    val email = SmartEmailRegex.find(trimmed)?.value
    val otp = when {
        SmartPureOtpRegex.matches(trimmed) -> trimmed
        SmartOtpKeywordRegex.containsMatchIn(trimmed) -> SmartOtpDigitsRegex.find(trimmed)?.groupValues?.getOrNull(1)
        else -> null
    }
    return SmartClipActions(url = url, email = email, otpCode = otp)
}

@Composable
private fun ClipboardEntryCard(
    entry: ClipboardEntity,
    onCopy: () -> Unit,
    onShowQr: () -> Unit,
    onPushToPc: () -> Unit,
    onSaveToGallery: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onSendEmail: (String) -> Unit,
    onCopyOtp: (String) -> Unit
) {
    val isPc = entry.origin == ClipboardOrigin.PC
    val isImage = entry.type == ClipboardType.IMAGE && entry.imagePath.isNotBlank()
    val badgeColor = if (isPc) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    val expiryLabel = remember(entry.expiresAt, entry.isPinned) {
        FormatUtils.formatExpiryRemaining(entry.expiresAt, entry.isPinned)
    }
    val smartActions = remember(entry.content, isImage) {
        if (isImage) SmartClipActions() else extractSmartClipActions(entry.content)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("clipboard_card_${entry.id}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (entry.isPinned) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
        )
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    StatusPill(
                        label = buildString {
                            append(if (isPc) stringResource(R.string.clipboard_origin_pc) else stringResource(R.string.clipboard_origin_phone))
                            if (isImage) append(" • IMG")
                        },
                        dotColor = badgeColor
                    )
                    Text(
                        text = FormatUtils.formatTimestamp(entry.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row {
                    IconButton(onClick = onCopy) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy to phone", modifier = Modifier.size(18.dp))
                    }
                    if (!isImage && entry.content.isNotBlank()) {
                        IconButton(
                            onClick = onShowQr,
                            modifier = Modifier.testTag("clip_qr_button_${entry.id}")
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = "Show QR code", modifier = Modifier.size(19.dp))
                        }
                    }
                    IconButton(onClick = onPushToPc) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Push to PC", modifier = Modifier.size(18.dp))
                    }
                    if (isImage) {
                        IconButton(onClick = onSaveToGallery) {
                            Icon(Icons.Outlined.Download, contentDescription = "Save image to Gallery", modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(onClick = onTogglePin) {
                        Icon(
                            imageVector = if (entry.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                            contentDescription = if (entry.isPinned) "Unpin clip" else "Pin clip",
                            tint = if (entry.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete clip",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (isImage) {
                ClipboardImageThumbnail(
                    imagePath = entry.imagePath,
                    contentDescription = entry.content.ifBlank { "Synced clipboard image" }
                )
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Text(
                    text = entry.content,
                    style = if (isImage) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
                    maxLines = if (isImage) 2 else 5,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp)
                )
            }

            if (smartActions.hasAny) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    smartActions.otpCode?.let { otp ->
                        item(key = "otp") {
                            AssistChip(
                                onClick = { onCopyOtp(otp) },
                                label = { Text("Copy Code $otp") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Key,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("clip_action_otp_${entry.id}")
                            )
                        }
                    }
                    smartActions.url?.let { url ->
                        item(key = "url") {
                            AssistChip(
                                onClick = { onOpenUrl(url) },
                                label = { Text("Open Link") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("clip_action_url_${entry.id}")
                            )
                        }
                    }
                    smartActions.email?.let { email ->
                        item(key = "email") {
                            AssistChip(
                                onClick = { onSendEmail(email) },
                                label = { Text("Email") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Email,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("clip_action_email_${entry.id}")
                            )
                        }
                    }
                }
            }

            // Expiry / Pin status footer
            val isShortOtpExpiry = !entry.isPinned &&
                smartActions.otpCode != null &&
                entry.expiresAt > 0L &&
                (entry.expiresAt - entry.createdAt) <= ClipboardSyncManager.OTP_EXPIRY_MS + 5_000L
            Text(
                text = if (isShortOtpExpiry) "OTP • $expiryLabel" else expiryLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (entry.isPinned || isShortOtpExpiry) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ClipboardImageThumbnail(
    imagePath: String,
    contentDescription: String
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = imagePath) {
        value = withContext(Dispatchers.IO) {
            decodeSampledBitmap(imagePath, reqWidth = 720, reqHeight = 420)
        }
    }

    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clip(RoundedCornerShape(10.dp))
        )
    } else {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Image,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

private fun decodeSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
    val file = File(path)
    if (!file.exists()) return null
    return runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        var inSampleSize = 1
        if (opts.outHeight > reqHeight || opts.outWidth > reqWidth) {
            val halfH = opts.outHeight / 2
            val halfW = opts.outWidth / 2
            while (halfH / inSampleSize >= reqHeight && halfW / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeFile(path, decodeOpts)
    }.getOrNull()
}
