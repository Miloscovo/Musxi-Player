package tech.musxi.player.ui.pairing

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.musxi.core.pairing.PcPairingParseException
import tech.musxi.core.pairing.PcPairingRequest
import tech.musxi.core.pairing.PcPairingUriParser
import tech.musxi.player.ui.nav.LocalNavPageExit
import tech.musxi.player.ui.nav.LocalNavPageOnTop
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.rememberHaptics
import java.util.concurrent.Executors

/**
 * Pure open-source QR scanner page (CameraX + ZXing Core, zero GMS/ML Kit) with gallery picker
 * fallback. The confirmation sheet is hosted in the shell overlay outside recorded glass content.
 */
@Composable
fun PcPairingScannerPage(
    pairingSheetOpen: Boolean,
    exiting: Boolean = false,
    onScannedRequest: (PcPairingRequest) -> Unit,
    onBack: () -> Unit,
    onNotice: (String) -> Unit,
    bottomInset: Dp = 0.dp,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val pageExit = LocalNavPageExit.current
    val onTop = LocalNavPageOnTop.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionRequested by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var localClosing by remember { mutableStateOf(false) }
    val hidePreview by remember(exiting, localClosing, onTop) {
        derivedStateOf { exiting || localClosing || !onTop || pageExit() > 0.002f }
    }

    var hintText by remember { mutableStateOf("将电脑端 Musxi 登录二维码放入框内") }
    var lastErrorAt by remember { mutableLongStateOf(0L) }
    val sheetOpenNow by rememberUpdatedState(pairingSheetOpen)

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        permissionRequested = true
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !permissionRequested) {
            permissionRequested = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(pairingSheetOpen) {
        if (!pairingSheetOpen) {
            hintText = "将电脑端 Musxi 登录二维码放入框内"
        }
    }

    val handleDecodedText: (String) -> Unit = { raw ->
        if (!sheetOpenNow) {
            try {
                val parsed = PcPairingUriParser.parse(raw)
                haptics(Haptic.CONFIRM)
                onScannedRequest(parsed)
            } catch (err: PcPairingParseException) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastErrorAt > 1800L) {
                    lastErrorAt = now
                    hintText = err.message ?: "未识别到有效的 Musxi 电脑配对二维码"
                }
            }
        }
    }
    val latestOnDecoded by rememberUpdatedState(handleDecodedText)

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    QrCodeDecoder.decodeGalleryBitmap(context.contentResolver, uri)?.let { bmp ->
                        try {
                            QrCodeDecoder.decodeBitmap(bmp)
                        } finally {
                            bmp.recycle()
                        }
                    }
                }.getOrNull()
            }
            if (text != null) {
                latestOnDecoded(text)
            } else {
                onNotice("图片中未识别到二维码，请换一张清晰截图")
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasCameraPermission) {
            val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
            DisposableEffect(Unit) {
                onDispose { analysisExecutor.shutdown() }
            }
            if (!hidePreview) {
                val binding = remember(lifecycleOwner) { ScannerCameraBinding() }
                DisposableEffect(binding) {
                    onDispose {
                        runCatching { binding.close() }
                        boundCamera = null
                        torchOn = false
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val previewView = PreviewView(ctx).apply {
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                        }
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                        cameraProviderFuture.addListener({
                            if (!binding.active || hidePreview) return@addListener
                            val provider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@addListener
                            val preview = Preview.Builder().build().also {
                                it.surfaceProvider = previewView.surfaceProvider
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                            analysis.setAnalyzer(analysisExecutor) { image ->
                                analyzeFrame(image) { decoded ->
                                    previewView.post { if (binding.active && !hidePreview) latestOnDecoded(decoded) }
                                }
                            }
                            runCatching {
                                binding.bind {
                                    boundCamera = provider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        analysis,
                                    )
                                    val detach = {
                                        analysis.clearAnalyzer()
                                        provider.unbind(preview, analysis)
                                    }
                                    detach
                                }
                            }.onFailure {
                                analysis.clearAnalyzer()
                                hintText = "相机启动失败，可使用下方相册选图识别"
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    },
                )
            }
            ScannerViewfinderOverlay(accent = cs.primary)
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = Space.page),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Filled.QrCodeScanner,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "需要相机权限来扫描电脑上的二维码",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "如果暂不开启相机，也可以从相册选择电脑二维码截图。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    )
                                )
                            }
                        },
                        shape = ContinuousRoundedShape(14.dp),
                    ) {
                        Text("去设置开启", color = Color.White)
                    }
                    Button(
                        onClick = {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        shape = ContinuousRoundedShape(14.dp),
                    ) {
                        Text("授权相机")
                    }
                }
            }
        }

        // Top controls bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = {
                    if (!localClosing) {
                        localClosing = true
                        scope.launch {
                            withFrameNanos { }
                            onBack()
                        }
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White,
                )
            }
            Text(
                text = "扫码登录电脑端",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
            if (boundCamera?.cameraInfo?.hasFlashUnit() == true) {
                IconButton(
                    onClick = {
                        haptics(Haptic.TICK)
                        val next = !torchOn
                        torchOn = next
                        boundCamera?.cameraControl?.enableTorch(next)
                    },
                ) {
                    Icon(
                        imageVector = if (torchOn) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
                        contentDescription = if (torchOn) "关闭闪光灯" else "打开闪光灯",
                        tint = Color.White,
                    )
                }
            } else {
                Spacer(Modifier.size(48.dp))
            }
        }

        // Bottom prompt and gallery fallback
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = Space.page, end = Space.page, bottom = 20.dp + bottomInset),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.56f),
                shape = ContinuousRoundedShape(14.dp),
            ) {
                Text(
                    text = hintText,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(14.dp))
            Surface(
                color = Color.White.copy(alpha = 0.16f),
                shape = ContinuousRoundedShape(16.dp),
                onClick = {
                    galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            ) {
                Row(
                    modifier = Modifier
                        .clip(ContinuousRoundedShape(16.dp))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.PhotoLibrary,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "从相册选择二维码",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

/** Camera futures and cleanup run on main. Each preview owns just its own use cases. */
internal class ScannerCameraBinding : AutoCloseable {
    var active = true
        private set
    private var release: (() -> Unit)? = null

    fun bind(attach: () -> (() -> Unit)) {
        if (active && release == null) release = attach()
    }

    override fun close() {
        active = false
        val detach = release
        release = null
        detach?.invoke()
    }
}

@Composable
private fun ScannerViewfinderOverlay(accent: Color) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val boxSide = minOf(size.width, size.height) * 0.64f
        val left = (size.width - boxSide) / 2f
        val top = (size.height - boxSide) * 0.44f
        val rect = Rect(left, top, left + boxSide, top + boxSide)
        val radius = CornerRadius(24.dp.toPx(), 24.dp.toPx())

        val cutout = Path().apply {
            addRoundRect(RoundRect(rect, radius))
        }
        clipPath(cutout, clipOp = ClipOp.Difference) {
            drawRect(Color.Black.copy(alpha = 0.52f))
        }

        val strokeWidth = 3.dp.toPx()
        val cornerLen = 24.dp.toPx()
        val r = 20.dp.toPx()

        // Four subtle corner brackets
        val corners = listOf(
            // Top-left
            Offset(left, top + cornerLen) to Offset(left, top + r),
            Offset(left + r, top) to Offset(left + cornerLen, top),
            // Top-right
            Offset(left + boxSide - cornerLen, top) to Offset(left + boxSide - r, top),
            Offset(left + boxSide, top + r) to Offset(left + boxSide, top + cornerLen),
            // Bottom-left
            Offset(left, top + boxSide - cornerLen) to Offset(left, top + boxSide - r),
            Offset(left + r, top + boxSide) to Offset(left + cornerLen, top + boxSide),
            // Bottom-right
            Offset(left + boxSide - cornerLen, top + boxSide) to Offset(left + boxSide - r, top + boxSide),
            Offset(left + boxSide, top + boxSide - r) to Offset(left + boxSide, top + boxSide - cornerLen),
        )
        corners.forEach { (start, end) ->
            drawLine(color = accent, start = start, end = end, strokeWidth = strokeWidth, cap = StrokeCap.Round)
        }
        drawRoundRect(
            color = Color.White.copy(alpha = 0.25f),
            topLeft = Offset(left, top),
            size = androidx.compose.ui.geometry.Size(boxSide, boxSide),
            cornerRadius = radius,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

private fun analyzeFrame(image: ImageProxy, onDecoded: (String) -> Unit) {
    try {
        val plane = image.planes.firstOrNull() ?: return
        val buffer = plane.buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val decoded = QrCodeDecoder.decodeYuvPlane(
            yBytes = bytes,
            width = image.width,
            height = image.height,
            rowStride = plane.rowStride,
        )
        if (decoded != null) onDecoded(decoded)
    } finally {
        image.close()
    }
}
