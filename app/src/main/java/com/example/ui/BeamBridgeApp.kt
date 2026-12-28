package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FolderShared
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.data.db.TransferStatus
import com.example.discovery.DiscoveredPeer
import com.example.server.PendingP2pOffer
import com.example.ui.components.AuroraBackgroundBox
import com.example.ui.components.BeamBridgeDrawerContent
import com.example.ui.components.BrowserDropSheet
import com.example.ui.components.QrScannerModal
import com.example.ui.components.ReceiveHubSheet
import com.example.ui.components.ShareDestinationSheet
import com.example.ui.components.SharedLinksSheet
import com.example.ui.components.ToolsSheet
import com.example.ui.screens.ClipboardScreen
import com.example.ui.screens.FtpScreen
import com.example.ui.screens.LaunchpadScreen
import com.example.ui.screens.PcBridgeScreen
import com.example.ui.screens.SettingsBottomSheet
import com.example.ui.screens.TransfersScreen
import com.example.ui.theme.ShonenCompanion
import com.example.ui.viewmodel.BeamBridgeViewModel
import com.example.ui.viewmodel.PendingLaunchAction
import com.example.ui.viewmodel.ReceiveSheetMode
import com.example.util.FormatUtils
import com.example.util.QrCodeEngine
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.launch

object BeamRoutes {
    const val ROUTE_LAUNCHPAD = "launchpad"
    const val ROUTE_FTP = "ftp"
    const val ROUTE_TRANSFERS = "transfers"
    const val ROUTE_BRIDGE = "pc_bridge"
    const val ROUTE_CLIPBOARD = "clipboard"
}

private data class NavTab(
    val route: String,
    val labelRes: Int,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector
)

// Clean 4-Tab Zero-Login Navigation: Home | FTP | PC Bridge | Clipboard
private val ZapFoxNavTabs = listOf(
    NavTab(BeamRoutes.ROUTE_LAUNCHPAD, R.string.nav_launchpad, Icons.Rounded.Bolt, Icons.Outlined.Bolt),
    NavTab(BeamRoutes.ROUTE_FTP, R.string.nav_ftp, Icons.Rounded.FolderShared, Icons.Outlined.FolderShared),
    NavTab(BeamRoutes.ROUTE_BRIDGE, R.string.nav_bridge, Icons.Rounded.Computer, Icons.Outlined.Computer),
    NavTab(BeamRoutes.ROUTE_CLIPBOARD, R.string.nav_clipboard, Icons.Rounded.ContentPaste, Icons.Outlined.ContentPaste)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BeamBridgeApp(viewModel: BeamBridgeViewModel) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: BeamRoutes.ROUTE_LAUNCHPAD
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val serverState by viewModel.serverState.collectAsStateWithLifecycle()
    val ftpServerState by viewModel.ftpServerState.collectAsStateWithLifecycle()
    val hotspotState by viewModel.hotspotState.collectAsStateWithLifecycle()
    val wifiDirectState by viewModel.wifiDirectState.collectAsStateWithLifecycle()
    val pendingLaunchAction by viewModel.pendingLaunchAction.collectAsStateWithLifecycle()
    val pendingP2pOffer by viewModel.pendingP2pOffer.collectAsStateWithLifecycle()
    val pendingShareDraft by viewModel.pendingShareDraft.collectAsStateWithLifecycle()
    val activeBrowserDrop by viewModel.activeBrowserDrop.collectAsStateWithLifecycle()
    val showBrowserDropSheet by viewModel.showBrowserDropSheet.collectAsStateWithLifecycle()
    val preferInternetDropTab by viewModel.preferInternetDropTab.collectAsStateWithLifecycle()
    val networkLinkState by viewModel.networkLinkState.collectAsStateWithLifecycle()
    val internetRelaySession by viewModel.internetRelaySession.collectAsStateWithLifecycle()
    val cacheReclaimableBytes by viewModel.cacheReclaimableBytes.collectAsStateWithLifecycle()
    val receiveSheetMode by viewModel.receiveSheetMode.collectAsStateWithLifecycle()
    val sharedRelayLinks by viewModel.sharedRelayLinks.collectAsStateWithLifecycle()
    val linkHealthMap by viewModel.linkHealthMap.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showSettings by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showSharedLinksSheet by remember { mutableStateOf(false) }
    var showQrScannerModal by remember { mutableStateOf(false) }
    var pendingQrPeerForPicker by remember { mutableStateOf<DiscoveredPeer?>(null) }
    var ftpInitialTab by remember { mutableIntStateOf(0) }

    val activeTransferCount = transfers.count {
        it.status == TransferStatus.ACTIVE || it.status == TransferStatus.INTERRUPTED || it.status == TransferStatus.PAUSED
    }

    fun navigateToRoute(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Request Android 13+ notification permission once gracefully so status bar transfer progress & sounds work
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* handled gracefully regardless of grant/deny */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val quickSendFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.openShareDestinationForUris(uris)
        }
    }

    val quickSendMediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 30)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.openShareDestinationForUris(uris)
        }
    }

    val qrPeerFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val peer = pendingQrPeerForPicker
        pendingQrPeerForPicker = null
        if (uris.isNotEmpty() && peer != null) {
            viewModel.enqueueFilesForTransfer(uris, peer, peer.peerToken)
            navigateToRoute(BeamRoutes.ROUTE_LAUNCHPAD)
        }
    }

    LaunchedEffect(pendingLaunchAction) {
        when (val action = pendingLaunchAction) {
            is PendingLaunchAction.DirectShareFiles -> {
                viewModel.handleDirectShareFiles(action.uris)
                viewModel.consumeLaunchAction()
            }
            is PendingLaunchAction.DirectShareText -> {
                viewModel.handleDirectShareText(action.text)
                navigateToRoute(BeamRoutes.ROUTE_CLIPBOARD)
                viewModel.consumeLaunchAction()
            }
            PendingLaunchAction.OpenQuickSendPicker -> {
                viewModel.consumeLaunchAction()
                quickSendFilePicker.launch(arrayOf("*/*"))
            }
            PendingLaunchAction.OpenPcBridge -> {
                navigateToRoute(BeamRoutes.ROUTE_BRIDGE)
                viewModel.consumeLaunchAction()
            }
            PendingLaunchAction.OpenReceiveHub -> {
                navigateToRoute(BeamRoutes.ROUTE_LAUNCHPAD)
                viewModel.openReceiveSheet(ReceiveSheetMode.NEARBY)
                viewModel.consumeLaunchAction()
            }
            PendingLaunchAction.OpenFtpScreen -> {
                ftpInitialTab = 0
                navigateToRoute(BeamRoutes.ROUTE_FTP)
                viewModel.consumeLaunchAction()
            }
            null -> Unit
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionStates()
                viewModel.refreshNetworkLinkState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    AuroraBackgroundBox {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                BeamBridgeDrawerContent(
                    currentRoute = currentRoute,
                    settings = settings,
                    serverState = serverState,
                    ftpServerRunning = ftpServerState.isRunning,
                    activeTransferCount = activeTransferCount,
                    onNavigate = { route ->
                        coroutineScope.launch { drawerState.close() }
                        navigateToRoute(route)
                    },
                    onSelectCompanion = { viewModel.setActiveCompanion(it) },
                    onSelectThemeMode = { viewModel.setThemeMode(it) },
                    onOpenTools = {
                        coroutineScope.launch { drawerState.close() }
                        viewModel.refreshCacheReclaimableBytes()
                        showToolsSheet = true
                    },
                    onOpenSettings = {
                        coroutineScope.launch { drawerState.close() }
                        showSettings = true
                    }
                )
            }
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavigationRail = maxWidth >= 600.dp

                Scaffold(
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        CenterAlignedTopAppBar(
                            navigationIcon = {
                                if (currentRoute == BeamRoutes.ROUTE_TRANSFERS) {
                                    IconButton(
                                        onClick = { navigateToRoute(BeamRoutes.ROUTE_LAUNCHPAD) },
                                        modifier = Modifier.testTag("topbar_back_home_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "Back to Home"
                                        )
                                    }
                                } else {
                                    IconButton(
                                        onClick = {
                                            viewModel.playTapTick()
                                            coroutineScope.launch { drawerState.open() }
                                        },
                                        modifier = Modifier.testTag("topbar_open_drawer_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Menu,
                                            contentDescription = stringResource(R.string.cd_open_drawer)
                                        )
                                    }
                                }
                            },
                            title = {
                                val titleRes = when (currentRoute) {
                                    BeamRoutes.ROUTE_FTP -> R.string.ftp_title
                                    BeamRoutes.ROUTE_TRANSFERS -> R.string.transfers_title
                                    BeamRoutes.ROUTE_BRIDGE -> R.string.bridge_title
                                    BeamRoutes.ROUTE_CLIPBOARD -> R.string.clipboard_title
                                    else -> R.string.app_name
                                }
                                Text(
                                    text = stringResource(titleRes),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            actions = {
                                IconButton(
                                    onClick = { showQrScannerModal = true },
                                    modifier = Modifier.testTag("topbar_scan_qr_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.QrCodeScanner,
                                        contentDescription = stringResource(R.string.cd_scan_qr)
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background
                            )
                        )
                    },
                    bottomBar = {
                        if (!useNavigationRail) {
                            Column {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                                NavigationBar(
                                    windowInsets = WindowInsets.navigationBars,
                                    containerColor = MaterialTheme.colorScheme.background,
                                    tonalElevation = 0.dp
                                ) {
                                val navColors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onSurface,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = MaterialTheme.colorScheme.surfaceContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                ZapFoxNavTabs.forEach { tab ->
                                    val selected = currentRoute == tab.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateToRoute(tab.route) },
                                        colors = navColors,
                                        icon = {
                                            NavTabIcon(
                                                tab = tab,
                                                selected = selected,
                                                activeTransferCount = activeTransferCount,
                                                ftpServerActive = ftpServerState.isRunning,
                                                pcBridgeActive = serverState.isPcBridgeActive
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(tab.labelRes),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier.testTag("nav_tab_${tab.route}")
                                    )
                                }
                            }
                            }
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (useNavigationRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.background
                            ) {
                                val railColors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onSurface,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = MaterialTheme.colorScheme.surfaceContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                ZapFoxNavTabs.forEach { tab ->
                                    val selected = currentRoute == tab.route
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { navigateToRoute(tab.route) },
                                        colors = railColors,
                                        icon = {
                                            NavTabIcon(
                                                tab = tab,
                                                selected = selected,
                                                activeTransferCount = activeTransferCount,
                                                ftpServerActive = ftpServerState.isRunning,
                                                pcBridgeActive = serverState.isPcBridgeActive
                                            )
                                        },
                                        label = { Text(stringResource(tab.labelRes)) },
                                        modifier = Modifier.testTag("nav_rail_${tab.route}")
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            NavHost(
                                navController = navController,
                                startDestination = BeamRoutes.ROUTE_LAUNCHPAD
                            ) {
                                composable(BeamRoutes.ROUTE_LAUNCHPAD) {
                                    LaunchpadScreen(
                                        viewModel = viewModel,
                                        onOpenHistory = { navigateToRoute(BeamRoutes.ROUTE_TRANSFERS) },
                                        onOpenPcBridge = { navigateToRoute(BeamRoutes.ROUTE_BRIDGE) },
                                        onOpenQrScanner = { showQrScannerModal = true }
                                    )
                                }
                                composable(BeamRoutes.ROUTE_FTP) {
                                    FtpScreen(
                                        viewModel = viewModel,
                                        onOpenQrScanner = { showQrScannerModal = true },
                                        initialModeTab = ftpInitialTab
                                    )
                                }
                                composable(BeamRoutes.ROUTE_TRANSFERS) {
                                    TransfersScreen(viewModel = viewModel)
                                }
                                composable(BeamRoutes.ROUTE_BRIDGE) {
                                    PcBridgeScreen(viewModel = viewModel)
                                }
                                composable(BeamRoutes.ROUTE_CLIPBOARD) {
                                    ClipboardScreen(viewModel = viewModel)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Zero-Login Receive Hub Sheet (Nearby Wi-Fi / Offline Hotspot QR / Wi-Fi Direct / FTP jump)
    if (receiveSheetMode != ReceiveSheetMode.NONE) {
        ReceiveHubSheet(
            settings = settings,
            serverState = serverState,
            hotspotState = hotspotState,
            wifiDirectState = wifiDirectState,
            onDismiss = { viewModel.dismissReceiveSheet() },
            onEnsureMobileReceiver = { viewModel.ensureMobileReceiverRunning() },
            onToggleHotspot = { viewModel.toggleLocalHotspot(it) },
            onToggleWifiDirectHost = { viewModel.toggleWifiDirectGroup(it) },
            onOpenFtpServer = {
                viewModel.dismissReceiveSheet()
                ftpInitialTab = 0
                navigateToRoute(BeamRoutes.ROUTE_FTP)
            }
        )
    }

    // Active Friend-Without-App Universal Drop Sheet (Wi-Fi / 2-Step Auto-Hotspot / 4G-5G Internet Relay)
    if (showBrowserDropSheet && activeBrowserDrop != null) {
        BrowserDropSheet(
            session = activeBrowserDrop!!,
            serverState = serverState,
            networkLinkState = networkLinkState,
            hotspotState = hotspotState,
            internetRelaySession = internetRelaySession,
            customRelayUrl = "",
            initialTabInternet = preferInternetDropTab,
            onStopSharing = { viewModel.stopBrowserDrop() },
            onStartHotspot = { viewModel.toggleLocalHotspot(true) },
            onStopHotspot = { viewModel.toggleLocalHotspot(false) },
            onRefreshNetwork = { viewModel.refreshNetworkLinkState() },
            onStartInternetRelay = { expiry, burn, maxDl, note, imgSize ->
                viewModel.startInternetRelayForActiveBrowserDrop(expiry, burn, maxDl, note, imgSize)
            },
            onCancelInternetRelay = { viewModel.cancelInternetRelayUpload() },
            onTogglePinLock = { viewModel.setBrowserDropPinEnabled(it) },
            onRegeneratePin = { viewModel.regenerateBrowserDropPin() },
            sharedLinksCount = sharedRelayLinks.size,
            onOpenSharedLinks = {
                viewModel.dismissBrowserDropSheet()
                showSharedLinksSheet = true
            },
            onDismiss = { viewModel.dismissBrowserDropSheet() }
        )
    }

    // Tools Sheet (Shared Links, Cleanup, Chimes, Invite APK)
    if (showToolsSheet) {
        ToolsSheet(
            settings = settings,
            cacheReclaimableBytes = cacheReclaimableBytes,
            onDismiss = { showToolsSheet = false },
            onToggleAutoCleanup = { viewModel.setAutoCleanupEnabled(it) },
            onCleanCacheNow = { viewModel.cleanTempCacheNow() },
            onToggleSoundHaptics = { viewModel.setSoundHapticsEnabled(it) },
            onInviteFriendApk = { viewModel.shareAppApkToFriend() },
            onOpenSettings = { showSettings = true },
            sharedLinksCount = sharedRelayLinks.size,
            onOpenSharedLinks = { showSharedLinksSheet = true }
        )
    }

    // Zero-Login Share Destination Picker Sheet (Phone / 4G-5G Link / PC)
    pendingShareDraft?.let { draft ->
        ShareDestinationSheet(
            draft = draft,
            peers = peers,
            networkLinkState = networkLinkState,
            onDismiss = { viewModel.dismissPendingShareDraft() },
            onRefreshNearby = { viewModel.toggleScanning() },
            onScanFriendQr = { showQrScannerModal = true },
            onSendToMobilePeer = { peer ->
                viewModel.sendPendingDraftToMobilePeer(peer)
                navigateToRoute(BeamRoutes.ROUTE_LAUNCHPAD)
            },
            onSendViaInternetRelay = { expiry ->
                viewModel.sendPendingDraftViaInternetRelay(expiry)
            },
            onSendToPc = {
                viewModel.sendPendingDraftToPc()
                navigateToRoute(BeamRoutes.ROUTE_BRIDGE)
            }
        )
    }

    // Global 1-Tap Accept Popup for incoming phone-to-phone transfers
    pendingP2pOffer?.let { offer ->
        IncomingP2pOfferDialog(
            offer = offer,
            onAccept = { trustFriend ->
                viewModel.respondToP2pOffer(offer.offerId, accept = true, trustSender = trustFriend)
                navigateToRoute(BeamRoutes.ROUTE_LAUNCHPAD)
            },
            onDecline = {
                viewModel.respondToP2pOffer(offer.offerId, accept = false, trustSender = false)
            }
        )
    }

    if (showSettings) {
        SettingsBottomSheet(
            settings = settings,
            onDismiss = { showSettings = false },
            onSaveDeviceName = { viewModel.updateDeviceName(it) },
            onSavePort = { viewModel.updateServerPort(it) },
            onAutoAcceptChange = { viewModel.setAutoAcceptTrusted(it) },
            onSoundHapticsChange = { viewModel.setSoundHapticsEnabled(it) },
            onPcRotatePortChange = { viewModel.setPcRotatePortOnSession(it) },
            onPcIdleTimeoutChange = { viewModel.setPcIdleTimeoutMinutes(it) },
            onChunkSizeMbChange = { viewModel.setChunkSizeMb(it) },
            onParallelStreamsChange = { viewModel.setParallelStreams(it) },
            onClipboardValidityChange = { viewModel.setClipboardValidityHours(it) },
            onCompanionChange = { viewModel.setActiveCompanion(it) },
            onThemeModeChange = { viewModel.setThemeMode(it) },
            onFtpIdleTimeoutChange = { viewModel.setFtpIdleTimeoutMinutes(it) },
            onExportBackup = { viewModel.exportSettingsBackup(it) },
            onImportBackup = { viewModel.importSettingsBackup(it) }
        )
    }

    if (showSharedLinksSheet) {
        SharedLinksSheet(
            links = sharedRelayLinks,
            healthMap = linkHealthMap,
            onCheckAllLinks = { viewModel.checkAllSharedLinksHealth(sharedRelayLinks) },
            onReuploadLink = { viewModel.reuploadSharedRelayLink(it) },
            onDeleteLink = { viewModel.deleteSharedRelayLink(it) },
            onClearExpired = { viewModel.clearExpiredSharedLinks() },
            onDismiss = { showSharedLinksSheet = false }
        )
    }

    if (showQrScannerModal) {
        val myPairQrPayload = remember(
            serverState.localIp,
            serverState.port,
            settings.sessionPin,
            settings.deviceName,
            settings.activeCompanion.id,
            hotspotState.isActive,
            hotspotState.ssid,
            hotspotState.passphrase
        ) {
            QrCodeEngine.buildBeamBridgePairUri(
                host = serverState.localIp,
                port = serverState.port,
                pin = settings.sessionPin,
                deviceName = settings.deviceName,
                companionId = settings.activeCompanion.id,
                hotspotSsid = if (hotspotState.isActive) hotspotState.ssid else "",
                hotspotPassphrase = if (hotspotState.isActive) hotspotState.passphrase else ""
            )
        }
        val myWifiQrPayload = remember(hotspotState.isActive, hotspotState.ssid, hotspotState.passphrase) {
            if (hotspotState.isActive && hotspotState.ssid.isNotBlank()) {
                QrCodeEngine.buildWifiHotspotQr(hotspotState.ssid, hotspotState.passphrase)
            } else {
                null
            }
        }
        QrScannerModal(
            myPairQrPayload = myPairQrPayload,
            myWifiQrPayload = myWifiQrPayload,
            deviceName = settings.deviceName,
            localAddressLabel = "${serverState.localIp}:${serverState.port}",
            hotspotSsid = if (hotspotState.isActive) hotspotState.ssid else "",
            onShowMyQr = { viewModel.ensureMobileReceiverRunning() },
            onQrScanned = { parsed ->
                showQrScannerModal = false
                viewModel.connectFromScannedQr(
                    payload = parsed,
                    onPeerReadyForFilePicker = { peer ->
                        pendingQrPeerForPicker = peer
                        qrPeerFilePicker.launch(arrayOf("*/*"))
                    },
                    onFtpScanned = {
                        ftpInitialTab = 1
                        navigateToRoute(BeamRoutes.ROUTE_FTP)
                    }
                )
            },
            onDismiss = { showQrScannerModal = false }
        )
    }
}

@Composable
private fun IncomingP2pOfferDialog(
    offer: PendingP2pOffer,
    onAccept: (trustFriend: Boolean) -> Unit,
    onDecline: () -> Unit
) {
    val senderHero = remember(offer.companionId) { ShonenCompanion.fromId(offer.companionId) }
    var trustFriend by remember(offer.offerId) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDecline,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(10.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhoneAndroid,
                    contentDescription = "${offer.senderName} device",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        title = {
            Text(
                text = stringResource(R.string.p2p_offer_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${offer.senderName} wants to zap files to your phone:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = offer.fileName,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val countStr = if (offer.fileCount > 1) "${offer.fileCount} files • " else ""
                        Text(
                            text = "$countStr${FormatUtils.formatBytes(offer.totalBytes)} • ${offer.senderIp}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { trustFriend = !trustFriend },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = trustFriend,
                        onCheckedChange = { trustFriend = it },
                        modifier = Modifier.testTag("p2p_offer_trust_checkbox")
                    )
                    Text(
                        text = "Trust ${offer.senderName} for future auto-accept",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAccept(trustFriend) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("p2p_offer_accept_button")
            ) {
                Text(stringResource(R.string.action_accept))
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDecline,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("p2p_offer_decline_button")
            ) {
                Text(stringResource(R.string.action_decline))
            }
        }
    )
}

@Composable
private fun NavTabIcon(
    tab: NavTab,
    selected: Boolean,
    activeTransferCount: Int,
    ftpServerActive: Boolean,
    pcBridgeActive: Boolean
) {
    val icon = if (selected) tab.activeIcon else tab.inactiveIcon
    when {
        tab.route == BeamRoutes.ROUTE_LAUNCHPAD && activeTransferCount > 0 -> {
            BadgedBox(badge = { Badge { Text(activeTransferCount.toString()) } }) {
                Icon(icon, contentDescription = stringResource(tab.labelRes))
            }
        }
        tab.route == BeamRoutes.ROUTE_FTP && ftpServerActive -> {
            BadgedBox(badge = { Badge(containerColor = MaterialTheme.colorScheme.secondary) }) {
                Icon(icon, contentDescription = stringResource(tab.labelRes))
            }
        }
        tab.route == BeamRoutes.ROUTE_BRIDGE && pcBridgeActive -> {
            BadgedBox(badge = { Badge(containerColor = MaterialTheme.colorScheme.secondary) }) {
                Icon(icon, contentDescription = stringResource(tab.labelRes))
            }
        }
        else -> {
            Icon(icon, contentDescription = stringResource(tab.labelRes))
        }
    }
}
