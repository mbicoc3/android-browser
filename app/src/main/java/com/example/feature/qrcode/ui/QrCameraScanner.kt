package com.example.feature.qrcode.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.qrcode.engine.QrCodeEngine
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal class QrScannerSessionGuard {
    private val disposed = AtomicBoolean(false)

    val isDisposed: Boolean
        get() = disposed.get()

    fun shouldBind(isExecutorShutdown: Boolean): Boolean =
        !disposed.get() && !isExecutorShutdown

    fun shouldDispatchFrame(paused: Boolean): Boolean =
        !disposed.get() && !paused

    fun dispose(onCleanup: () -> Unit): Boolean {
        if (!disposed.compareAndSet(false, true)) return false
        onCleanup()
        return true
    }
}

@Composable
internal fun QrCameraScannerCard(
    paused: Boolean,
    onCodeDecoded: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionRequested by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var torchEnabled by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    val latestOnDecoded by rememberUpdatedState(onCodeDecoded)
    val latestPaused by rememberUpdatedState(paused)

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        permissionRequested = true
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !permissionRequested) {
            permissionRequested = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(OrbitShapeTokens.Card)
            .testTag("qr_camera_card"),
        shape = OrbitShapeTokens.Card,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        when {
            !hasCameraPermission -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(OrbitSpacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm, Alignment.CenterVertically)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CameraAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = stringResource(R.string.qr_camera_permission_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.qr_camera_permission_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    OrbitPrimaryButton(
                        text = stringResource(R.string.qr_camera_allow_button),
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        modifier = Modifier.testTag("qr_camera_permission_button")
                    )
                }
            }
            cameraError != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(OrbitSpacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs, Alignment.CenterVertically)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CameraAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        text = stringResource(R.string.qr_camera_unavailable_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = cameraError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
            else -> {
                val previewView = remember(context) {
                    PreviewView(context).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                }
                val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
                val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
                val decodeInFlight = remember { AtomicBoolean(false) }

                DisposableEffect(lifecycleOwner, previewView) {
                    val sessionGuard = QrScannerSessionGuard()
                    var cameraProvider: ProcessCameraProvider? = null
                    var localBoundCamera: Camera? = null
                    var localPreview: Preview? = null
                    var localAnalysis: ImageAnalysis? = null
                    val future = ProcessCameraProvider.getInstance(context)
                    future.addListener({
                        if (!sessionGuard.shouldBind(analyzerExecutor.isShutdown)) return@addListener
                        runCatching {
                            val provider = future.get()
                            if (!sessionGuard.shouldBind(analyzerExecutor.isShutdown)) return@addListener
                            cameraProvider = provider
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                            analysis.setAnalyzer(analyzerExecutor) { imageProxy ->
                                if (!sessionGuard.shouldDispatchFrame(latestPaused) ||
                                    !decodeInFlight.compareAndSet(false, true)
                                ) {
                                    imageProxy.close()
                                    return@setAnalyzer
                                }
                                try {
                                    val yBytes = extractCompactYPlane(imageProxy)
                                    val decoded = if (yBytes != null) {
                                        QrCodeEngine.decodeQrFromLuminance(
                                            data = yBytes,
                                            width = imageProxy.width,
                                            height = imageProxy.height
                                        )
                                    } else {
                                        null
                                    }
                                    if (!decoded.isNullOrBlank() && sessionGuard.shouldDispatchFrame(latestPaused)) {
                                        mainExecutor.execute {
                                            if (sessionGuard.shouldDispatchFrame(latestPaused)) {
                                                latestOnDecoded(decoded)
                                            }
                                        }
                                    }
                                } finally {
                                    decodeInFlight.set(false)
                                    imageProxy.close()
                                }
                            }
                            if (!sessionGuard.shouldBind(analyzerExecutor.isShutdown)) {
                                analysis.clearAnalyzer()
                                return@addListener
                            }
                            localPreview = preview
                            localAnalysis = analysis
                            provider.unbind(preview, analysis)
                            val bound = provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis
                            )
                            if (sessionGuard.isDisposed) {
                                runCatching { bound.cameraControl.enableTorch(false) }
                                runCatching { analysis.clearAnalyzer() }
                                runCatching { provider.unbind(preview, analysis) }
                                return@addListener
                            }
                            localBoundCamera = bound
                            boundCamera = bound
                        }.onFailure { err ->
                            if (!sessionGuard.isDisposed) {
                                cameraError = err.localizedMessage
                                    ?: context.getString(R.string.qr_camera_unavailable_title)
                            }
                        }
                    }, mainExecutor)

                    onDispose {
                        sessionGuard.dispose {
                            runCatching { localBoundCamera?.cameraControl?.enableTorch(false) }
                            runCatching { localAnalysis?.clearAnalyzer() }
                            val provider = cameraProvider
                            val preview = localPreview
                            val analysis = localAnalysis
                            if (provider != null && preview != null && analysis != null) {
                                runCatching { provider.unbind(preview, analysis) }
                            }
                            localBoundCamera = null
                            localPreview = null
                            localAnalysis = null
                            boundCamera = null
                            torchEnabled = false
                            analyzerExecutor.shutdown()
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize()
                    )

                    QrViewfinderOverlay(
                        frameColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.fillMaxSize()
                    )

                    if (boundCamera?.cameraInfo?.hasFlashUnit() == true) {
                        IconButton(
                            onClick = {
                                val next = !torchEnabled
                                torchEnabled = next
                                runCatching { boundCamera?.cameraControl?.enableTorch(next) }
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(OrbitSpacing.xs)
                                .size(48.dp)
                                .background(
                                    Color.Black.copy(alpha = 0.45f),
                                    shape = OrbitShapeTokens.Pill
                                )
                                .testTag("qr_torch_toggle")
                        ) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                                contentDescription = stringResource(R.string.qr_torch_desc),
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QrViewfinderOverlay(
    frameColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
        }
    ) {
        val side = minOf(size.width, size.height) * 0.64f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val radius = CornerRadius(20.dp.toPx(), 20.dp.toPx())

        drawRect(color = Color.Black.copy(alpha = 0.36f))
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = Size(side, side),
            cornerRadius = radius,
            blendMode = BlendMode.Clear
        )
        drawRoundRect(
            color = frameColor.copy(alpha = 0.9f),
            topLeft = Offset(left, top),
            size = Size(side, side),
            cornerRadius = radius,
            style = Stroke(width = 2.5.dp.toPx())
        )
    }
}

private fun extractCompactYPlane(imageProxy: ImageProxy): ByteArray? {
    val plane = imageProxy.planes.firstOrNull() ?: return null
    val width = imageProxy.width
    val height = imageProxy.height
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val buffer = plane.buffer.duplicate()
    buffer.rewind()
    val output = ByteArray(width * height)
    if (pixelStride == 1 && rowStride == width) {
        buffer.get(output, 0, minOf(buffer.remaining(), output.size))
        return output
    }
    var outIdx = 0
    for (row in 0 until height) {
        val rowStart = row * rowStride
        if (rowStart >= buffer.limit()) break
        for (col in 0 until width) {
            val pos = rowStart + col * pixelStride
            if (pos >= buffer.limit()) break
            output[outIdx++] = buffer.get(pos)
        }
    }
    return output
}
