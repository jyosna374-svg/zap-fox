package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ftp.FtpBookmark
import com.example.ftp.FtpClientState
import com.example.ftp.FtpRemoteItem
import com.example.ftp.FtpServerState
import com.example.ui.components.QrCodeCard
import com.example.ui.components.StatusPill
import com.example.ui.viewmodel.BeamBridgeViewModel
import com.example.util.FormatUtils
import com.example.util.NetworkLinkKind
import com.example.util.NetworkLinkState

@Composable
fun FtpScreen(
    viewModel: BeamBridgeViewModel,
    onOpenQrScanner: () -> Unit,
    initialModeTab: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val serverState by viewModel.ftpServerState.collectAsStateWithLifecycle()
    val clientState by viewModel.ftpClientState.collectAsStateWithLifecycle()
    val bookmarks by viewModel.ftpBookmarks.collectAsStateWithLifecycle()
    val networkLinkState by viewModel.networkLinkState.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(initialModeTab) }

    LaunchedEffect(initialModeTab) {
        if (initialModeTab in 0..1) selectedTab = initialModeTab
    }
    LaunchedEffect(clientState.isConnected, clientState.isConnecting) {
        if (clientState.isConnected || clientState.isConnecting) {
            selectedTab = 1
        }
    }

    val postNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.toggleFtpServer(true)
    }

    val pickFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.setFtpCustomFolderTree(treeUri)
        }
    }

    val addServerFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addFilesToDefaultFtpFolder(uris)
        }
    }

    val uploadClientFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.ftpUploadUris(uris)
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Segmented Header: FTP Server | FTP Client
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "FTP Server & Client",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Zero-login local Wi-Fi FTP — connect from FileZilla, Windows Explorer, macOS Finder, or another phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = selectedTab == 0,
                            onClick = {
                                viewModel.playTapTick()
                                selectedTab = 0
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ftp_tab_server")
                        ) {
                            Text("FTP Server", fontWeight = FontWeight.Bold)
                        }
                        SegmentedButton(
                            selected = selectedTab == 1,
                            onClick = {
                                viewModel.playTapTick()
                                selectedTab = 1
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ftp_tab_client")
                        ) {
                            Text(
                                text = if (clientState.isConnected) "FTP Client • Live" else "FTP Client",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (selectedTab == 0) {
                item {
                    FtpServerControlCard(
                        serverState = serverState,
                        networkLinkState = networkLinkState,
                        onToggleServer = { enable ->
                            if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.toggleFtpServer(enable)
                            }
                        },
                        onCopyBrowserUrl = { viewModel.copyClipLocally(serverState.webBrowserUrl) },
                        onCopyFtpUrl = { viewModel.copyClipLocally(serverState.ftpUrl) },
                        onShareBrowserUrl = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                val authNote = if (serverState.anonymousAllowed) {
                                    "Access: Zero-Login Anonymous (no password)"
                                } else {
                                    "Username: ${serverState.username}"
                                }
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "ZapFox Phone Folder Access\n" +
                                        "Open in Chrome / Brave / Edge: ${serverState.webBrowserUrl}\n" +
                                        "Windows File Explorer / FileZilla FTP: ${serverState.ftpUrl}\n" +
                                        authNote
                                )
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Share File Manager & FTP Link"))
                        }
                    )
                }

                item {
                    FtpServerFolderCard(
                        serverState = serverState,
                        onPickSafFolder = { pickFolderLauncher.launch(null) },
                        onAddFilesToDefault = { addServerFilesLauncher.launch(arrayOf("*/*")) },
                        onResetToDefault = { viewModel.resetFtpFolderToDefault() }
                    )
                }

                item {
                    FtpServerSecurityCard(
                        currentPort = settings.ftpPort,
                        anonymousAllowed = settings.ftpAnonymous,
                        currentUsername = settings.ftpUsername,
                        currentPassword = settings.ftpPassword,
                        readOnly = settings.ftpReadOnly,
                        idleTimeoutMinutes = settings.ftpIdleTimeoutMinutes,
                        onIdleTimeoutChange = { viewModel.setFtpIdleTimeoutMinutes(it) },
                        onUpdateSettings = { port, anon, user, pass, ro ->
                            viewModel.updateFtpServerSettings(
                                port = port,
                                anonymous = anon,
                                username = user,
                                password = pass,
                                readOnly = ro
                            )
                        },
                        onNotify = { viewModel.notifyUser(it) }
                    )
                }
            } else {
                if (!clientState.isConnected) {
                    item {
                        FtpClientConnectCard(
                            clientState = clientState,
                            onConnect = { host, port, anon, user, pass ->
                                viewModel.connectFtpClient(host, port, anon, user, pass)
                            },
                            onSaveBookmark = { label, host, port, anon, user, pass ->
                                viewModel.saveFtpBookmark(label, host, port, anon, user, pass)
                            },
                            onOpenQrScanner = onOpenQrScanner
                        )
                    }

                    if (bookmarks.isNotEmpty()) {
                        item {
                            Text(
                                text = "Saved FTP Bookmarks",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        items(bookmarks, key = { it.id }) { bm ->
                            FtpBookmarkRow(
                                bookmark = bm,
                                onConnect = {
                                    viewModel.connectFtpClient(
                                        host = bm.host,
                                        port = bm.port,
                                        anonymous = bm.anonymous,
                                        username = bm.username,
                                        password = bm.password
                                    )
                                },
                                onDelete = { viewModel.deleteFtpBookmark(bm.id) }
                            )
                        }
                    }
                } else {
                    item {
                        FtpClientConnectedPanel(
                            clientState = clientState,
                            onNavigateUp = { viewModel.ftpNavigateUp() },
                            onRefresh = { viewModel.ftpRefreshDir() },
                            onUploadFiles = { uploadClientFilesLauncher.launch(arrayOf("*/*")) },
                            onMakeDir = { viewModel.ftpMakeDirectory(it) },
                            onDisconnect = { viewModel.disconnectFtpClient() }
                        )
                    }

                    if (clientState.entries.isEmpty() && !clientState.isLoadingDir) {
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.FolderOpen,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(34.dp)
                                    )
                                    Text(
                                        text = "This remote folder is empty",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Tap Upload to push files from your phone into ${clientState.currentPath}.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        items(clientState.entries, key = { it.fullPath }) { item ->
                            FtpRemoteItemRow(
                                item = item,
                                onOpenOrDownload = {
                                    if (item.isDirectory) viewModel.ftpNavigateTo(item.fullPath)
                                    else viewModel.ftpDownloadItem(item)
                                },
                                onRename = { newName -> viewModel.ftpRenameItem(item, newName) },
                                onDelete = { viewModel.ftpDeleteItem(item) }
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun FtpServerControlCard(
    serverState: FtpServerState,
    networkLinkState: NetworkLinkState,
    onToggleServer: (Boolean) -> Unit,
    onCopyBrowserUrl: () -> Unit,
    onCopyFtpUrl: () -> Unit,
    onShareBrowserUrl: () -> Unit
) {
    var qrModeIndex by rememberSaveable { mutableIntStateOf(0) } // 0 = Browser QR, 1 = FTP App QR
    val isMobileDataOnly = networkLinkState.isMobileDataOnly || networkLinkState.reachableLanIp.isBlank()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (serverState.isRunning) 1.5.dp else 1.dp,
            color = if (serverState.isRunning) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            else MaterialTheme.colorScheme.outlineVariant
        )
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
                StatusPill(
                    label = if (serverState.isRunning) "File Manager + FTP Live" else "FTP Server Offline",
                    dotColor = if (serverState.isRunning) MaterialTheme.colorScheme.secondary else Color(0xFF94A3B8)
                )
                if (serverState.isRunning) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "${serverState.connectedClients} FTP client(s)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                        if (serverState.idleRemainingSec > 0) {
                            val mins = serverState.idleRemainingSec / 60
                            val secs = serverState.idleRemainingSec % 60
                            val label = if (mins > 0) "Auto-stop in ${mins}m ${secs}s" else "Auto-stop in ${secs}s"
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("ftp_idle_countdown_label")
                            )
                        }
                    }
                }
            }

            if (isMobileDataOnly) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Wi-Fi or Hotspot Needed for PC Access",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "Mobile Data blocks incoming PC connections. Connect both devices to the same Wi-Fi router or enable Mobile Hotspot first.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            Button(
                onClick = { onToggleServer(!serverState.isRunning) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("toggle_ftp_server_button"),
                shape = RoundedCornerShape(8.dp),
                colors = if (serverState.isRunning) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (serverState.isRunning) "Stop File Manager & FTP" else "Start Browser File Manager & FTP",
                    fontWeight = FontWeight.Bold
                )
            }

            serverState.lastError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            AnimatedVisibility(visible = serverState.isRunning && !isMobileDataOnly) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // 1. Primary Browser File Manager Card (Works in Chrome, Brave, Edge — zero Edge redirect!)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Language,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "OPEN IN CHROME / BRAVE / EDGE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = serverState.webBrowserUrl,
                                style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("ftp_browser_url_text")
                            )
                            Text(
                                text = "Opens directly in any browser with drag-and-drop upload, folder ZIP download, and a 1-click Windows Explorer (.bat) launcher.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = onCopyBrowserUrl,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("ftp_copy_browser_url_button"),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy Browser Link", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = onShareBrowserUrl,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("ftp_share_url_button"),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share", fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }
                            }
                        }
                    }

                    // 2. Secondary Native FTP Card (Windows File Explorer / FileZilla / Finder)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "NATIVE FTP (WINDOWS EXPLORER / FILEZILLA / FINDER)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = serverState.ftpUrl,
                                style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("ftp_server_url_text")
                            )
                            Text(
                                text = "Paste into Windows File Explorer's address bar (Win+E → Alt+D) or FileZilla — do NOT paste ftp:// into Chrome or Edge.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (serverState.anonymousAllowed) {
                                    "Access: Zero-Login Anonymous • ${if (serverState.readOnly) "Read-Only" else "Read & Write"}"
                                } else {
                                    "User: ${serverState.username} • Password protected • ${if (serverState.readOnly) "Read-Only" else "Read & Write"}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onCopyFtpUrl,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("ftp_copy_url_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Native FTP Path", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // 3. QR Switcher: Browser QR vs Native FTP QR
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = qrModeIndex == 0,
                            onClick = { qrModeIndex = 0 },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ftp_qr_mode_browser")
                        ) {
                            Text("Browser QR", fontWeight = FontWeight.Bold)
                        }
                        SegmentedButton(
                            selected = qrModeIndex == 1,
                            onClick = { qrModeIndex = 1 },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ftp_qr_mode_native")
                        ) {
                            Text("FTP App QR", fontWeight = FontWeight.Bold)
                        }
                    }

                    QrCodeCard(
                        payload = if (qrModeIndex == 0) serverState.browserQrUrl else serverState.qrUri,
                        title = if (qrModeIndex == 0) "Scan with Any Camera or ZapFox" else "Scan with ZapFox / FTP App",
                        subtitle = if (qrModeIndex == 0) {
                            "Opens the Browser File Manager on any phone or tablet without installing an app—and auto-connects in ZapFox."
                        } else {
                            "Direct RFC-959 FTP credentials QR for another ZapFox phone or native FTP client."
                        },
                        badgeLabel = if (qrModeIndex == 0) "BROWSER QR" else "FTP QR",
                        qrSizeDp = 188.dp
                    )
                }
            }
        }
    }
}

@Composable
private fun FtpServerFolderCard(
    serverState: FtpServerState,
    onPickSafFolder: () -> Unit,
    onAddFilesToDefault: () -> Unit,
    onResetToDefault: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    Icons.Rounded.Storage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Shared FTP Folder",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${serverState.folderLabel} • ${serverState.sharedFileCount} item(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onPickSafFolder,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("ftp_pick_folder_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pick Folder", fontWeight = FontWeight.SemiBold)
                }
                if (!serverState.usingCustomFolder) {
                    OutlinedButton(
                        onClick = onAddFilesToDefault,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("ftp_add_files_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Files", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    OutlinedButton(
                        onClick = onResetToDefault,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("ftp_reset_folder_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Default Folder", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun FtpServerSecurityCard(
    currentPort: Int,
    anonymousAllowed: Boolean,
    currentUsername: String,
    currentPassword: String,
    readOnly: Boolean,
    idleTimeoutMinutes: Int,
    onIdleTimeoutChange: (Int) -> Unit,
    onUpdateSettings: (port: Int?, anonymous: Boolean?, username: String?, password: String?, readOnly: Boolean?) -> Unit,
    onNotify: (String) -> Unit
) {
    var portText by remember(currentPort) { mutableStateOf(currentPort.toString()) }
    var userText by remember(currentUsername) { mutableStateOf(currentUsername) }
    var passText by remember(currentPassword) { mutableStateOf(currentPassword) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                Text(
                    text = "Access & Port Settings",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("Zero-Login Anonymous Access", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Anyone on your local Wi-Fi can connect without a password",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = anonymousAllowed,
                    onCheckedChange = { onUpdateSettings(null, it, null, null, null) },
                    modifier = Modifier.testTag("ftp_anonymous_switch")
                )
            }

            AnimatedVisibility(visible = !anonymousAllowed) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = userText,
                        onValueChange = { userText = it },
                        label = { Text("FTP Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = passText,
                        onValueChange = { passText = it },
                        label = { Text("FTP Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    FilledTonalButton(
                        onClick = {
                            onUpdateSettings(null, false, userText.trim().ifBlank { "zapfox" }, passText, null)
                            onNotify("FTP username & password saved")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("ftp_save_credentials_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Save FTP Credentials", fontWeight = FontWeight.Bold)
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("Read-Only Mode", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Allow downloading files only — block remote edits or deletes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = readOnly,
                    onCheckedChange = { onUpdateSettings(null, null, null, null, it) },
                    modifier = Modifier.testTag("ftp_readonly_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("FTP Port (1024–65535)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = {
                        val parsed = portText.toIntOrNull()
                        if (parsed != null && parsed in 1024..65535) {
                            onUpdateSettings(parsed, null, null, null, null)
                            onNotify("FTP port updated to $parsed")
                        } else {
                            onNotify("Choose a valid port between 1024 and 65535")
                        }
                    },
                    modifier = Modifier
                        .heightIn(min = 52.dp)
                        .testTag("ftp_apply_port_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Apply", fontWeight = FontWeight.Bold)
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Idle Auto-Stop (Battery Saver)",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Stops FTP server when idle to save battery — never interrupts active transfers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5 to "5m", 15 to "15m", 30 to "30m", 0 to "Off").forEach { (mins, label) ->
                        FilterChip(
                            selected = idleTimeoutMinutes == mins,
                            onClick = { onIdleTimeoutChange(mins) },
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("ftp_idle_chip_$mins")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FtpClientConnectCard(
    clientState: FtpClientState,
    onConnect: (host: String, port: Int, anonymous: Boolean, user: String, pass: String) -> Unit,
    onSaveBookmark: (label: String, host: String, port: Int, anonymous: Boolean, user: String, pass: String) -> Unit,
    onOpenQrScanner: () -> Unit
) {
    var host by rememberSaveable { mutableStateOf(clientState.host) }
    var portText by rememberSaveable { mutableStateOf(clientState.port.toString()) }
    var anonymous by rememberSaveable { mutableStateOf(true) }
    var username by rememberSaveable { mutableStateOf("zapfox") }
    var password by rememberSaveable { mutableStateOf("") }
    var bookmarkLabel by rememberSaveable { mutableStateOf("") }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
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
                Text(
                    text = "Connect to Remote FTP Server",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                FilledTonalButton(
                    onClick = onOpenQrScanner,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("ftp_client_scan_qr_button"),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scan QR", fontWeight = FontWeight.Bold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Host / IP (e.g. 192.168.1.5)") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1.7f)
                        .testTag("ftp_client_host_input")
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(0.9f)
                        .testTag("ftp_client_port_input")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Anonymous Login", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Switch(
                    checked = anonymous,
                    onCheckedChange = { anonymous = it },
                    modifier = Modifier.testTag("ftp_client_anon_switch")
                )
            }

            AnimatedVisibility(visible = !anonymous) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            OutlinedTextField(
                value = bookmarkLabel,
                onValueChange = { bookmarkLabel = it },
                label = { Text("Bookmark Name (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            clientState.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        val p = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 2121
                        onConnect(host, p, anonymous, username, password)
                    },
                    enabled = !clientState.isConnecting && host.isNotBlank(),
                    modifier = Modifier
                        .weight(1.3f)
                        .heightIn(min = 48.dp)
                        .testTag("ftp_client_connect_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (clientState.isConnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Connecting…")
                    } else {
                        Icon(Icons.Rounded.CloudDone, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Connect", fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedButton(
                    onClick = {
                        val p = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 2121
                        onSaveBookmark(bookmarkLabel, host, p, anonymous, username, password)
                    },
                    enabled = host.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("ftp_client_save_bookmark_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun FtpBookmarkRow(
    bookmark: FtpBookmark,
    onConnect: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onConnect)
            .testTag("ftp_bookmark_${bookmark.id}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                Icons.Rounded.Storage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bookmark.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "ftp://${bookmark.host}:${bookmark.port} • ${if (bookmark.anonymous) "Anonymous" else bookmark.username}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete bookmark ${bookmark.label}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun FtpClientConnectedPanel(
    clientState: FtpClientState,
    onNavigateUp: () -> Unit,
    onRefresh: () -> Unit,
    onUploadFiles: () -> Unit,
    onMakeDir: (String) -> Unit,
    onDisconnect: () -> Unit
) {
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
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
                        text = "Connected: ${clientState.host}:${clientState.port}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Path: ${clientState.currentPath}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("ftp_client_disconnect_button"),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Disconnect", fontWeight = FontWeight.Bold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (clientState.currentPath != "/") {
                    OutlinedButton(
                        onClick = onNavigateUp,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("ftp_client_up_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Parent folder", modifier = Modifier.size(18.dp))
                    }
                }
                Button(
                    onClick = onUploadFiles,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("ftp_client_upload_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Upload Files", fontWeight = FontWeight.Bold)
                }
                FilledTonalButton(
                    onClick = { showNewFolderDialog = true },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("ftp_client_mkdir_button"),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder", modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh remote directory")
                }
            }

            if (clientState.isLoadingDir) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            clientState.activeTransfer?.let { active ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${if (active.isUpload) "Uploading" else "Downloading"} ${active.fileName}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = FormatUtils.formatSpeed(active.speedBytesPerSec),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { active.progressFraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            clientState.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Remote Folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newFolderName.isNotBlank()) {
                            onMakeDir(newFolderName.trim())
                            newFolderName = ""
                            showNewFolderDialog = false
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun FtpRemoteItemRow(
    item: FtpRemoteItem,
    onOpenOrDownload: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit
) {
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameValue by remember(item.name) { mutableStateOf(item.name) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenOrDownload)
            .testTag("ftp_remote_item_${item.name}"),
        shape = RoundedCornerShape(12.dp),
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
                imageVector = if (item.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                contentDescription = null,
                tint = if (item.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(26.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (item.isDirectory) {
                        "Folder • Tap to open"
                    } else {
                        "${FormatUtils.formatBytes(item.sizeBytes)} • Tap to download"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!item.isDirectory) {
                IconButton(onClick = onOpenOrDownload, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = "Download ${item.name}",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            } else {
                IconButton(onClick = onOpenOrDownload, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.DriveFileMove,
                        contentDescription = "Open folder ${item.name}",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            IconButton(onClick = { showRenameDialog = true }, modifier = Modifier.size(48.dp)) {
                Icon(
                    Icons.Rounded.DriveFileRenameOutline,
                    contentDescription = "Rename ${item.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { showDeleteConfirm = true }, modifier = Modifier.size(48.dp)) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete ${item.name}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Item") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (renameValue.isNotBlank() && renameValue.trim() != item.name) {
                            onRename(renameValue.trim())
                        }
                        showRenameDialog = false
                    }
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete ${if (item.isDirectory) "Folder" else "File"}?") },
            text = { Text("Remove \"${item.name}\" from the remote FTP server?") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}
