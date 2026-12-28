package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.util.QrCodeEngine
import com.example.util.ScannedQrPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun QrCodeCard(
    payload: String,
    title: String,
    subtitle: String,
    badgeLabel: String? = null,
    qrSizeDp: Dp = 208.dp,
    modifier: Modifier = Modifier
) {
    val qrBitmap by produceState<Bitmap?>(initialValue = null, key1 = payload) {
        value = withContext(Dispatchers.Default) {
            QrCodeEngine.encodeQrBitmap(payload, sizePx = 640)
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (!badgeLabel.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    StatusPill(
                        label = badgeLabel,
                        dotColor = secondaryColor
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(qrSizeDp + 24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = qrBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_qr_code, title),
                        modifier = Modifier.size(qrSizeDp)
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp),
                        color = primaryColor
                    )
                }
            }

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

private enum class ScannerModalTab { SCAN, MY_QR }

@Composable
fun QrScannerModal(
    myPairQrPayload: String,
    myWifiQrPayload: String?,
    deviceName: String,
    localAddressLabel: String,
    hotspotSsid: String,
    onShowMyQr: () -> Unit = {},
    onQrScanned: (ScannedQrPayload) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(ScannerModalTab.SCAN) }
    var showWifiQrInMyTab by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = if (activeTab == ScannerModalTab.SCAN) Color(0xFF070B14) else MaterialTheme.colorScheme.background
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (activeTab == ScannerModalTab.SCAN) {
                    if (hasCameraPermission) {
                        CameraQrPreview(
                            onCameraBound = { camera ->
                                boundCamera = camera
                                cameraError = null
                            },
                            onCameraError = { msg -> cameraError = msg },
                            onQrDetected = { raw ->
                                val parsed = QrCodeEngine.parseQrPayload(raw)
                                onQrScanned(parsed)
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        ScannerViewfinderOverlay(
                            modifier = Modifier.fillMaxSize()
                        )
                        if (cameraError != null) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(horizontal = 24.dp),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.errorContainer
                            ) {
                                Text(
                                    text = cameraError.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    } else {
                        CameraPermissionPrompt(
                            onRequestPermission = {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            },
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 24.dp)
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 76.dp, bottom = 104.dp, start = 20.dp, end = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val isLoopback = localAddressLabel.startsWith("127.0.0.1") && hotspotSsid.isBlank()
                        if (isLoopback) {
                            Surface(
                                modifier = Modifier.widthIn(max = 420.dp),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "No Wi-Fi or Hotspot Active",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Connect to Wi-Fi or tap Receive → Offline Hotspot on Home to generate a scannable ZapFox local QR code.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = onShowMyQr,
                                        modifier = Modifier.testTag("modal_refresh_my_qr_button")
                                    ) {
                                        Text("Refresh Local IP")
                                    }
                                }
                            }
                        } else {
                            if (!myWifiQrPayload.isNullOrBlank()) {
                                SingleChoiceSegmentedButtonRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 420.dp)
                                ) {
                                    SegmentedButton(
                                        selected = !showWifiQrInMyTab,
                                        onClick = { showWifiQrInMyTab = false },
                                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                                        modifier = Modifier.testTag("modal_qr_type_pair")
                                    ) {
                                        Text("ZapFox QR")
                                    }
                                    SegmentedButton(
                                        selected = showWifiQrInMyTab,
                                        onClick = { showWifiQrInMyTab = true },
                                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                                        modifier = Modifier.testTag("modal_qr_type_wifi")
                                    ) {
                                        Text("Hotspot Wi-Fi QR")
                                    }
                                }
                            }

                            val activePayload = if (showWifiQrInMyTab && !myWifiQrPayload.isNullOrBlank()) {
                                myWifiQrPayload
                            } else {
                                myPairQrPayload
                            }
                            val cardTitle = if (showWifiQrInMyTab && !myWifiQrPayload.isNullOrBlank()) {
                                "Offline Hotspot: $hotspotSsid"
                            } else {
                                deviceName
                            }
                            val cardSubtitle = if (showWifiQrInMyTab && !myWifiQrPayload.isNullOrBlank()) {
                                "Scan with any phone's stock camera to join your offline Wi-Fi hotspot without a router."
                            } else if (hotspotSsid.isNotBlank()) {
                                "$localAddressLabel • Includes Offline Hotspot ($hotspotSsid) for 1-scan router-less pairing!"
                            } else {
                                "$localAddressLabel • Friend scans this in ZapFox to connect, trust, and zap files instantly."
                            }

                            QrCodeCard(
                                payload = activePayload,
                                title = cardTitle,
                                subtitle = cardSubtitle,
                                badgeLabel = if (hotspotSsid.isNotBlank()) "HOTSPOT QR" else "RECEIVER LIVE",
                                qrSizeDp = 232.dp,
                                modifier = Modifier.widthIn(max = 420.dp)
                            )
                        }
                    }
                }

                // Floating Top Action Bar
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.58f)
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("close_qr_scanner_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_close_qr_scanner),
                                tint = Color.White
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.58f)
                    ) {
                        Text(
                            text = if (activeTab == ScannerModalTab.SCAN) {
                                stringResource(R.string.qr_scanner_title)
                            } else {
                                stringResource(R.string.qr_my_code_title)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                        )
                    }

                    if (activeTab == ScannerModalTab.SCAN && hasCameraPermission) {
                        Surface(
                            shape = CircleShape,
                            color = if (torchEnabled) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.58f)
                        ) {
                            IconButton(
                                onClick = {
                                    val next = !torchEnabled
                                    torchEnabled = next
                                    runCatching { boundCamera?.cameraControl?.enableTorch(next) }
                                },
                                modifier = Modifier.testTag("toggle_torch_button")
                            ) {
                                Icon(
                                    imageVector = if (torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                    contentDescription = stringResource(R.string.cd_toggle_flashlight),
                                    tint = if (torchEnabled) MaterialTheme.colorScheme.onPrimary else Color.White
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.size(48.dp))
                    }
                }

                // Floating Bottom Guidance + Mode Switcher
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (activeTab == ScannerModalTab.SCAN && hasCameraPermission) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.Black.copy(alpha = 0.62f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WifiTethering,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.qr_scanner_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 380.dp)
                    ) {
                        SegmentedButton(
                            selected = activeTab == ScannerModalTab.SCAN,
                            onClick = { activeTab = ScannerModalTab.SCAN },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                            icon = {
                                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            modifier = Modifier.testTag("scanner_tab_scan")
                        ) {
                            Text(stringResource(R.string.qr_tab_scan))
                        }
                        SegmentedButton(
                            selected = activeTab == ScannerModalTab.MY_QR,
                            onClick = {
                                torchEnabled = false
                                runCatching { boundCamera?.cameraControl?.enableTorch(false) }
                                onShowMyQr()
                                activeTab = ScannerModalTab.MY_QR
                            },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                            icon = {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            modifier = Modifier.testTag("scanner_tab_my_qr")
                        ) {
                            Text(stringResource(R.string.qr_tab_my_qr))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraQrPreview(
    onCameraBound: (Camera) -> Unit,
    onCameraError: (String) -> Unit,
    onQrDetected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val scanConsumed = remember { AtomicBoolean(false) }
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        var providerRef: ProcessCameraProvider? = null

        cameraProviderFuture.addListener(
            {
                try {
                    val provider = cameraProviderFuture.get()
                    providerRef = provider

                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        if (scanConsumed.get()) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        val decoded = QrCodeEngine.decodeQrFromImageProxy(imageProxy)
                        if (!decoded.isNullOrBlank() && scanConsumed.compareAndSet(false, true)) {
                            mainExecutor.execute { onQrDetected(decoded) }
                        }
                    }

                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageAnalysis
                    )
                    onCameraBound(camera)
                } catch (e: Exception) {
                    onCameraError(e.message ?: "Camera unavailable on this device.")
                }
            },
            mainExecutor
        )

        onDispose {
            runCatching { providerRef?.unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier
    )
}

@Composable
private fun ScannerViewfinderOverlay(modifier: Modifier = Modifier) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val infiniteTransition = rememberInfiniteTransition(label = "qr_scan_beam")
    val sweepProgress by infiniteTransition.animateFloat(
        initialValue = 0.06f,
        targetValue = 0.94f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "qr_beam_y"
    )

    Canvas(modifier = modifier) {
        val boxSide = minOf(size.width, size.height) * 0.66f
        val left = (size.width - boxSide) / 2f
        val top = (size.height - boxSide) / 2f
        val cornerRad = 22.dp.toPx()

        // Dim outer camera area with a clean transparent viewfinder cutout
        with(drawContext.canvas.nativeCanvas) {
            val checkPoint = saveLayer(null, null)
            drawRect(color = Color.Black.copy(alpha = 0.56f))
            drawRoundRect(
                color = Color.Transparent,
                topLeft = Offset(left, top),
                size = Size(boxSide, boxSide),
                cornerRadius = CornerRadius(cornerRad, cornerRad),
                blendMode = BlendMode.Clear
            )
            restoreToCount(checkPoint)
        }

        // Subtle frame outline
        drawRoundRect(
            color = Color.White.copy(alpha = 0.28f),
            topLeft = Offset(left, top),
            size = Size(boxSide, boxSide),
            cornerRadius = CornerRadius(cornerRad, cornerRad),
            style = Stroke(width = 1.5.dp.toPx())
        )

        // Minimal corner brackets
        val bracketLen = 28.dp.toPx()
        val strokeW = 3.dp.toPx()

        // Top-Left
        drawLine(primaryColor, Offset(left, top + bracketLen), Offset(left, top + cornerRad / 2f), strokeW, StrokeCap.Round)
        drawLine(primaryColor, Offset(left + cornerRad / 2f, top), Offset(left + bracketLen, top), strokeW, StrokeCap.Round)

        // Top-Right
        drawLine(primaryColor, Offset(left + boxSide - bracketLen, top), Offset(left + boxSide - cornerRad / 2f, top), strokeW, StrokeCap.Round)
        drawLine(primaryColor, Offset(left + boxSide, top + cornerRad / 2f), Offset(left + boxSide, top + bracketLen), strokeW, StrokeCap.Round)

        // Bottom-Left
        drawLine(primaryColor, Offset(left, top + boxSide - bracketLen), Offset(left, top + boxSide - cornerRad / 2f), strokeW, StrokeCap.Round)
        drawLine(primaryColor, Offset(left + cornerRad / 2f, top + boxSide), Offset(left + bracketLen, top + boxSide), strokeW, StrokeCap.Round)

        // Bottom-Right
        drawLine(primaryColor, Offset(left + boxSide - bracketLen, top + boxSide), Offset(left + boxSide - cornerRad / 2f, top + boxSide), strokeW, StrokeCap.Round)
        drawLine(primaryColor, Offset(left + boxSide, top + boxSide - bracketLen), Offset(left + boxSide, top + boxSide - cornerRad / 2f), strokeW, StrokeCap.Round)

        // Minimal scan line
        val beamY = top + boxSide * sweepProgress
        drawLine(
            color = primaryColor,
            start = Offset(left + 12.dp.toPx(), beamY),
            end = Offset(left + boxSide - 12.dp.toPx(), beamY),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun CameraPermissionPrompt(
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.widthIn(max = 380.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(56.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = stringResource(R.string.qr_camera_permission_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.qr_camera_permission_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onRequestPermission,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("grant_camera_permission_button")
            ) {
                Text(stringResource(R.string.qr_camera_permission_action))
            }
        }
    }
}
