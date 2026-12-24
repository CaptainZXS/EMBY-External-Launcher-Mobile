package com.mediaremote.app.remote.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.mediaremote.app.remote.data.RemoteJson
import com.mediaremote.app.remote.domain.RemoteErrorMessages
import com.mediaremote.app.remote.domain.RemotePairingInfo
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel
import java.util.EnumMap

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing
private val R = EmbyDesign.radius

/**
 * Scans the structured /api/pairing-info QR code using Camera2 + ZXing core
 * (no Play Services dependency). Shows the pairing PIN and TLS fingerprint,
 * then hands the parsed [RemotePairingInfo] to the pairing flow.
 */
@Composable
internal fun RemoteQrScannerScreen(
    onBack: () -> Unit,
    onConnect: (RemotePairingInfo) -> Unit
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }
    var scanned by remember { mutableStateOf<RemotePairingInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    Box(modifier = Modifier.fillMaxSize().background(C.backgroundDeep)) {
        if (!hasPermission) {
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().padding(S.lg),
                verticalArrangement = Arrangement.spacedBy(S.md)
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = C.textPrimary)
                }
                RemoteInfoBanner("Camera permission is required to scan the desktop pairing QR code.", isError = true)
                RemoteActionButton(label = "Grant camera permission", onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) })
            }
        } else if (scanned == null) {
            Camera2QrPreview(
                context = context,
                onDecoded = { payload ->
                    val info = RemoteJson.parsePairingInfo(payload)
                    if (info != null) scanned = info
                    else error = "This QR code does not contain receiver pairing info."
                },
                onCameraError = { error = it }
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = S.lg),
                verticalArrangement = Arrangement.spacedBy(S.md)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = C.textPrimary)
                    }
                    Text("Scan pairing QR", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold, color = C.textPrimary)
                }
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    level = GlassLevel.CONTROL,
                    contentPadding = PaddingValues(S.md)
                ) {
                    Text(
                        "Point the camera at the QR code shown in desktop Settings → Remote Controls.",
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textPrimary
                    )
                }
                error?.let { RemoteInfoBanner(it, isError = true) }
            }
        } else {
            val info = scanned!!
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = S.lg),
                verticalArrangement = Arrangement.spacedBy(S.lg)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = C.textPrimary)
                    }
                    Text("Receiver found", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold, color = C.textPrimary)
                }
                RemoteSectionCard(title = info.name.ifBlank { "Desktop receiver" },
                    subtitle = "${info.effectiveHost}:${info.effectivePort} · ${info.effectiveScheme.uppercase()}") {
                    if (info.pairing.pin.isNotBlank()) {
                        Text("Manual pairing PIN: ${info.pairing.pin}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = C.accentBright)
                    }
                    if (info.tls && !info.certificateFingerprint.isNullOrBlank()) {
                        Text("TLS SHA-256 fingerprint:", style = MaterialTheme.typography.labelMedium, color = C.textSecondary)
                        Text(info.certificateFingerprint, style = MaterialTheme.typography.labelSmall, color = C.textPrimary)
                    }
                    Text(
                        "Auth modes: ${info.authModes.joinToString(", ").ifBlank { "pin, emby, token" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textMuted
                    )
                    RemoteActionButton(
                        label = if (info.tls) "Verify fingerprint & connect" else "Connect",
                        emphasized = true,
                        onClick = { onConnect(info) }
                    )
                    RemoteActionButton(label = "Scan another code", onClick = {
                        scanned = null
                        error = null
                    })
                }
            }
        }
    }
}

@Composable
private fun Camera2QrPreview(
    context: Context,
    onDecoded: (String) -> Unit,
    onCameraError: (String) -> Unit
) {
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }

    DisposableEffect(context, textureViewRef) {
        val textureView = textureViewRef ?: return@DisposableEffect onDispose { }
        val thread = HandlerThread("remote-qr").apply { start() }
        val handler = Handler(thread.looper)
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        var camera: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var reader: ImageReader? = null
        var disposed = false
        val decoder = MultiFormatReader().apply {
            val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
            hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(BarcodeFormat.QR_CODE)
            hints[DecodeHintType.TRY_HARDER] = true
            setHints(hints)
        }
        var decodedOnce = false
        var surfaceTexture: SurfaceTexture? = null

        val readerListener = ImageReader.OnImageAvailableListener { imageReader ->
            if (decodedOnce || disposed) return@OnImageAvailableListener
            val image: Image = imageReader.acquireLatestImage() ?: return@OnImageAvailableListener
            try {
                val payload = decodeYuv(image, decoder)
                if (payload != null) {
                    decodedOnce = true
                    handler.post { onDecoded(payload) }
                }
            } catch (_: Exception) {
                // Non-QR frame or transient decode failure; keep scanning.
            } finally {
                try { image.close() } catch (_: Exception) { }
            }
        }

        val surfaceListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                surfaceTexture = st
                try {
                    val cameraId = manager.cameraIdList.firstOrNull { id ->
                        manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                            CameraCharacteristics.LENS_FACING_BACK
                    } ?: manager.cameraIdList.first()
                    val maxSize = manager.getCameraCharacteristics(cameraId)
                        .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                        ?.getOutputSizes(ImageFormat.YUV_420_888)
                        ?.maxByOrNull { it.width.toLong() * it.height.toLong() }
                        ?: android.util.Size(1280, 720)
                    reader = ImageReader.newInstance(maxSize.width, maxSize.height, ImageFormat.YUV_420_888, 2)
                        .apply { setOnImageAvailableListener(readerListener, handler) }
                    st.setDefaultBufferSize(maxSize.width, maxSize.height)
                    val previewSurface = Surface(st)
                    if (ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        handler.post { onCameraError("Camera permission is required to scan the QR code.") }
                        return
                    }
                    try {
                        manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                            override fun onOpened(device: CameraDevice) {
                                camera = device
                                try {
                                    val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        addTarget(previewSurface)
                                        addTarget(reader!!.surface)
                                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                    }.build()
                                    device.createCaptureSession(
                                        listOf(previewSurface, reader!!.surface),
                                        object : CameraCaptureSession.StateCallback() {
                                            override fun onConfigured(s: CameraCaptureSession) {
                                                session = s
                                                try { s.setRepeatingRequest(request, null, handler) }
                                                catch (e: Exception) { handler.post { onCameraError("Camera preview failed.") } }
                                            }
                                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                                handler.post { onCameraError("Camera could not be configured.") }
                                            }
                                        },
                                        handler
                                    )
                                } catch (_: Exception) {
                                    handler.post { onCameraError("Camera could not be started.") }
                                }
                            }

                            override fun onDisconnected(device: CameraDevice) { device.close() }
                            override fun onError(device: CameraDevice, error: Int) {
                                device.close()
                                handler.post { onCameraError("Camera error $error.") }
                            }
                        }, handler)
                    } catch (_: SecurityException) {
                        handler.post { onCameraError("Camera permission is required to scan the QR code.") }
                    } catch (_: Exception) {
                        handler.post { onCameraError("Camera is unavailable.") }
                    }
                } catch (_: Exception) {
                    handler.post { onCameraError("Camera is unavailable.") }
                }
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                try { session?.close() } catch (_: Exception) { }
                try { camera?.close() } catch (_: Exception) { }
                try { reader?.close() } catch (_: Exception) { }
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
        textureView.surfaceTextureListener = surfaceListener
        if (textureView.isAvailable && textureView.surfaceTexture != null) {
            surfaceListener.onSurfaceTextureAvailable(
                textureView.surfaceTexture!!, textureView.width, textureView.height
            )
        }

        onDispose {
            disposed = true
            try { session?.close() } catch (_: Exception) { }
            try { camera?.close() } catch (_: Exception) { }
            try { reader?.close() } catch (_: Exception) { }
            try { surfaceTexture?.release() } catch (_: Exception) { }
            thread.quitSafely()
        }
    }

    AndroidView(
        factory = { ctx -> TextureView(ctx).also { textureViewRef = it } },
        modifier = Modifier.fillMaxSize()
    )
}

private fun decodeYuv(image: Image, decoder: MultiFormatReader): String? {
    val width = image.width
    val height = image.height
    val yPlane = image.planes[0]
    val buffer = yPlane.buffer
    val rowStride = yPlane.rowStride
    val pixelStride = yPlane.pixelStride
    val luminance = ByteArray(width * height)
    buffer.rewind()
    for (row in 0 until height) {
        var src = row * rowStride
        var dst = row * width
        for (col in 0 until width) {
            luminance[dst++] = buffer.get(src)
            src += pixelStride
        }
    }
    val source = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
    return runCatching { decoder.decode(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull()
}
