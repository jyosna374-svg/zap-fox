package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.db.TransferDirection
import com.example.data.db.TransferEntity
import com.example.data.db.TransferStatus
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.KineticEnergyProgressBar
import com.example.ui.components.StatusPill
import com.example.ui.viewmodel.BeamBridgeViewModel
import com.example.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class TransferFilter { ALL, ACTIVE, INTERRUPTED, COMPLETED }
private enum class TransferDirectionFilter { ALL, SENT, RECEIVED }
private enum class TransferFileTypeFilter(val label: String) {
    ALL("All Types"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    DOCS("Docs"),
    OTHER("Other")
}

@Composable
fun TransfersScreen(
    viewModel: BeamBridgeViewModel,
    modifier: Modifier = Modifier
) {
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val throughputHistory by viewModel.throughputHistory.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var selectedFilter by remember { mutableStateOf(TransferFilter.ALL) }
    var selectedDirection by remember { mutableStateOf(TransferDirectionFilter.ALL) }
    var selectedFileType by remember { mutableStateOf(TransferFileTypeFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()

    val filtered = remember(transfers, selectedFilter, selectedDirection, selectedFileType, searchQuery) {
        val byStatus = when (selectedFilter) {
            TransferFilter.ALL -> transfers
            TransferFilter.ACTIVE -> transfers.filter { it.status == TransferStatus.ACTIVE || it.status == TransferStatus.QUEUED }
            TransferFilter.INTERRUPTED -> transfers.filter {
                it.status == TransferStatus.INTERRUPTED || it.status == TransferStatus.PAUSED || it.status == TransferStatus.FAILED
            }
            TransferFilter.COMPLETED -> transfers.filter { it.status == TransferStatus.COMPLETED }
        }
        val byDir = when (selectedDirection) {
            TransferDirectionFilter.ALL -> byStatus
            TransferDirectionFilter.SENT -> byStatus.filter { it.direction == TransferDirection.SEND }
            TransferDirectionFilter.RECEIVED -> byStatus.filter { it.direction == TransferDirection.RECEIVE }
        }
        val byType = when (selectedFileType) {
            TransferFileTypeFilter.ALL -> byDir
            else -> byDir.filter { matchesTransferFileType(it, selectedFileType) }
        }
        val q = searchQuery.trim()
        if (q.isEmpty()) byType
        else byType.filter {
            it.fileName.contains(q, ignoreCase = true) ||
                it.peerName.contains(q, ignoreCase = true) ||
                it.savedFolderLabel.contains(q, ignoreCase = true)
        }
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            val snapshot = filtered
            coroutineScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val csv = buildTransfersCsv(snapshot)
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                            it.write(csv)
                        } ?: error("Unable to open output stream")
                    }
                }
                result.onSuccess {
                    viewModel.notifyUser("Exported ${snapshot.size} transfer(s) to CSV")
                }.onFailure { err ->
                    viewModel.notifyUser(err.message ?: "CSV export failed")
                }
            }
        }
    }

    val latestTelemetry = throughputHistory.lastOrNull()
    val activeTransferSpeedMBps = transfers
        .filter { it.status == TransferStatus.ACTIVE }
        .sumOf { it.speedBytesPerSec } / 1_048_576f
    val liveMBps = maxOf(latestTelemetry?.totalMBps ?: 0f, activeTransferSpeedMBps)
    val activeLanes = latestTelemetry?.activeLanes ?: if (activeTransferSpeedMBps > 0.1f) settings.parallelStreams else 0
    val completedCount = remember(transfers) { transfers.count { it.status == TransferStatus.COMPLETED } }
    val totalBytesZapped = remember(transfers) {
        transfers.filter { it.status == TransferStatus.COMPLETED }.sumOf { it.totalBytes }
    }
    val retryableCount = remember(transfers) {
        transfers.count {
            it.status == TransferStatus.INTERRUPTED || it.status == TransferStatus.PAUSED || it.status == TransferStatus.FAILED
        }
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
            if (liveMBps > 0.1f) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            StatusPill(label = "ACTIVE", dotColor = MaterialTheme.colorScheme.secondary)
                            Text(
                                text = String.format(java.util.Locale.US, "%.1f MB/s • %d lanes", liveMBps, activeLanes.coerceAtLeast(1)),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Summary Stats Header
            if (transfers.isNotEmpty()) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("transfer_stats_header"),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TransferStatColumn(
                                value = completedCount.toString(),
                                label = "Completed",
                                valueColor = MaterialTheme.colorScheme.onSurface
                            )
                            TransferStatColumn(
                                value = FormatUtils.formatBytes(totalBytesZapped),
                                label = "Total Zapped",
                                valueColor = MaterialTheme.colorScheme.onSurface
                            )
                            TransferStatColumn(
                                value = retryableCount.toString(),
                                label = "Needs Retry",
                                valueColor = if (retryableCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Search Bar
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.testTag("transfer_search_clear_btn")
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    placeholder = { Text("Search files, peers, or folders…") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("transfer_search_input")
                )
            }

            // Filter Chips + File Type Chips + Retry All / Clear Completed
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val filters = listOf(
                            TransferFilter.ALL to R.string.filter_all,
                            TransferFilter.ACTIVE to R.string.filter_active,
                            TransferFilter.INTERRUPTED to R.string.filter_interrupted,
                            TransferFilter.COMPLETED to R.string.filter_completed
                        )
                        items(filters) { (filter, labelRes) ->
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter },
                                label = { Text(stringResource(labelRes)) },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("transfer_filter_${filter.name.lowercase()}")
                            )
                        }
                    }
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(TransferFileTypeFilter.entries) { fileType ->
                            FilterChip(
                                selected = selectedFileType == fileType,
                                onClick = { selectedFileType = fileType },
                                label = { Text(fileType.label, maxLines = 1) },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("transfer_type_filter_${fileType.name.lowercase()}")
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val dirs = listOf(
                            TransferDirectionFilter.ALL to "All",
                            TransferDirectionFilter.SENT to "Sent",
                            TransferDirectionFilter.RECEIVED to "Received"
                        )
                        LazyRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(dirs) { (dir, label) ->
                                FilterChip(
                                    selected = selectedDirection == dir,
                                    onClick = { selectedDirection = dir },
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("transfer_dir_filter_${dir.name.lowercase()}")
                                )
                            }
                        }
                        if (filtered.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { exportCsvLauncher.launch("zapfox_transfers.csv") },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("transfer_export_csv_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FileDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Export CSV", maxLines = 1)
                            }
                        }
                    }
                    if (retryableCount > 0 || completedCount > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (retryableCount > 0) {
                                FilledTonalButton(
                                    onClick = { viewModel.retryAllFailedTransfers() },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("retry_all_transfers_button")
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry All ($retryableCount)")
                                }
                            } else {
                                Spacer(Modifier.width(1.dp))
                            }
                            if (completedCount > 0) {
                                TextButton(
                                    onClick = { viewModel.clearCompletedTransfers() },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("clear_completed_transfers_button")
                                ) {
                                    Text(stringResource(R.string.action_clear_completed))
                                }
                            }
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = stringResource(R.string.transfers_empty_title),
                        subtitle = stringResource(R.string.transfers_empty_subtitle),
                        icon = Icons.Outlined.SwapVert
                    )
                }
            } else {
                items(filtered, key = { it.transferId }) { transfer ->
                    TransferItemCard(
                        transfer = transfer,
                        onPause = { viewModel.pauseTransfer(transfer.transferId) },
                        onResume = { viewModel.resumeTransfer(transfer.transferId) },
                        onCancel = { viewModel.cancelTransfer(transfer.transferId) },
                        onOpen = {
                            val uriStr = transfer.savedMediaUri.ifBlank { transfer.sourceUri }
                            if (uriStr.isNotBlank()) {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(Uri.parse(uriStr), transfer.mimeType)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(intent, transfer.fileName))
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TransferItemCard(
    transfer: TransferEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onOpen: () -> Unit
) {
    val statusColor = when (transfer.status) {
        TransferStatus.COMPLETED -> MaterialTheme.colorScheme.secondary
        TransferStatus.ACTIVE -> MaterialTheme.colorScheme.primary
        TransferStatus.PAUSED, TransferStatus.INTERRUPTED -> MaterialTheme.colorScheme.tertiary
        TransferStatus.FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.outline
    }

    val isSend = transfer.direction == TransferDirection.SEND
    val timestampSummary = remember(transfer.status, transfer.direction, transfer.createdAt, transfer.updatedAt) {
        val ts = if (transfer.status == TransferStatus.COMPLETED) transfer.updatedAt else transfer.createdAt
        val formatted = FormatUtils.formatTimestamp(ts)
        when (transfer.status) {
            TransferStatus.COMPLETED -> {
                val verb = if (isSend) "Sent" else "Received"
                val dur = FormatUtils.formatDuration(transfer.createdAt, transfer.updatedAt)
                "$verb $formatted • $dur"
            }
            TransferStatus.ACTIVE -> "Started $formatted"
            TransferStatus.QUEUED -> "Queued $formatted"
            TransferStatus.PAUSED -> "Paused $formatted"
            TransferStatus.INTERRUPTED -> "Interrupted $formatted"
            else -> "Updated $formatted"
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transfer_card_${transfer.transferId}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier.size(38.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isSend) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                            contentDescription = transfer.direction,
                            tint = statusColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = transfer.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${transfer.peerName} • Chunk ${transfer.verifiedChunks}/${transfer.totalChunks}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                StatusPill(label = transfer.status, dotColor = statusColor)
            }

            // Sent / Received Exact Timestamp + Smart Receive Folder Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = timestampSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (transfer.savedFolderLabel.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = transfer.savedFolderLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            KineticEnergyProgressBar(
                progress = transfer.progressFraction,
                isActive = transfer.status == TransferStatus.ACTIVE,
                accentColor = statusColor,
                secondaryColor = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val progressText = buildString {
                    append(FormatUtils.formatBytes(transfer.verifiedOffsetBytes))
                    append(" / ")
                    append(FormatUtils.formatBytes(transfer.totalBytes))
                    if (transfer.status == TransferStatus.ACTIVE && transfer.speedBytesPerSec > 0L) {
                        append(" • ")
                        append(FormatUtils.formatSpeed(transfer.speedBytesPerSec))
                        append(" • ETA ")
                        append(FormatUtils.formatEta(transfer.totalBytes - transfer.verifiedOffsetBytes, transfer.speedBytesPerSec))
                    }
                }
                Text(
                    text = progressText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (transfer.status) {
                        TransferStatus.ACTIVE -> {
                            IconButton(
                                onClick = onPause,
                                modifier = Modifier.testTag("pause_transfer_${transfer.transferId}")
                            ) {
                                Icon(Icons.Rounded.Pause, contentDescription = stringResource(R.string.action_pause))
                            }
                        }
                        TransferStatus.PAUSED, TransferStatus.INTERRUPTED, TransferStatus.FAILED -> {
                            val pctSaved = (transfer.progressFraction * 100f).toInt().coerceIn(0, 99)
                            androidx.compose.material3.FilledTonalButton(
                                onClick = onResume,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("resume_transfer_${transfer.transferId}")
                            ) {
                                Icon(
                                    imageVector = if (transfer.status == TransferStatus.FAILED) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (pctSaved > 0) "Resume $pctSaved%" else "Resume",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                        TransferStatus.COMPLETED -> {
                            IconButton(
                                onClick = onOpen,
                                modifier = Modifier.testTag("open_transfer_${transfer.transferId}")
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = stringResource(R.string.action_open_file),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("delete_transfer_${transfer.transferId}")
                    ) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.action_cancel),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (transfer.errorMessage.isNotBlank()) {
                Text(
                    text = transfer.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            } else if (transfer.status == TransferStatus.COMPLETED && transfer.sha256Digest.isNotBlank()) {
                val verificationText = if (transfer.sha256Digest.startsWith("VERIFIED:")) {
                    "Verified • ${FormatUtils.formatBytes(transfer.totalBytes)}"
                } else {
                    "SHA-256: ${transfer.sha256Digest.take(16)}…"
                }
                Text(
                    text = verificationText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}

@Composable
private fun TransferStatColumn(
    value: String,
    label: String,
    valueColor: androidx.compose.ui.graphics.Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun matchesTransferFileType(transfer: TransferEntity, filter: TransferFileTypeFilter): Boolean {
    val mime = transfer.mimeType.lowercase()
    val name = transfer.fileName.lowercase()
    val isPhoto = mime.startsWith("image/") ||
        name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") ||
        name.endsWith(".webp") || name.endsWith(".gif") || name.endsWith(".heic")
    val isVideo = mime.startsWith("video/") ||
        name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".mov") ||
        name.endsWith(".webm") || name.endsWith(".avi")
    val isDoc = mime.startsWith("application/pdf") || mime.startsWith("text/") ||
        mime.contains("document") || mime.contains("spreadsheet") || mime.contains("presentation") ||
        name.endsWith(".pdf") || name.endsWith(".doc") || name.endsWith(".docx") ||
        name.endsWith(".xls") || name.endsWith(".xlsx") || name.endsWith(".ppt") ||
        name.endsWith(".pptx") || name.endsWith(".txt") || name.endsWith(".csv") || name.endsWith(".md")
    return when (filter) {
        TransferFileTypeFilter.ALL -> true
        TransferFileTypeFilter.PHOTOS -> isPhoto
        TransferFileTypeFilter.VIDEOS -> isVideo
        TransferFileTypeFilter.DOCS -> isDoc
        TransferFileTypeFilter.OTHER -> !isPhoto && !isVideo && !isDoc
    }
}

private fun escapeCsvField(raw: String): String {
    val needsQuotes = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
    val escaped = raw.replace("\"", "\"\"")
    return if (needsQuotes) "\"$escaped\"" else escaped
}

private fun buildTransfersCsv(items: List<TransferEntity>): String {
    val sb = StringBuilder()
    sb.appendLine("Timestamp,Direction,Status,FileName,Bytes,Peer,Folder")
    items.forEach { t ->
        val ts = if (t.status == TransferStatus.COMPLETED) t.updatedAt else t.createdAt
        val formattedTs = FormatUtils.formatTimestamp(ts)
        val directionLabel = if (t.direction == TransferDirection.SEND) "Sent" else "Received"
        sb.appendLine(
            listOf(
                formattedTs,
                directionLabel,
                t.status,
                t.fileName,
                t.totalBytes.toString(),
                t.peerName,
                t.savedFolderLabel
            ).joinToString(",") { escapeCsvField(it) }
        )
    }
    return sb.toString()
}
