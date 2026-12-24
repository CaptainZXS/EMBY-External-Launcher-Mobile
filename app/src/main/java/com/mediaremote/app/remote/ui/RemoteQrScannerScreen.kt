package com.mediaremote.app.remote.ui

import android.Manifest
import android.content.Context
import android.content.Intent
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
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import com.mediaremote.app.remote.data.RemoteJson
import com.mediaremote.app.remote.data.RemoteQrDecoder
import com.mediaremote.app.remote.domain.RemotePairingInfo
import com.mediaremote.app.ui.OnLifecycleResume
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing

/**
 * Scans the real desktop pairing QR code (the structured /api/pairing-info
 * JSON, including its formatted PascalCase payload). Uses Camera2 + ZXing core
 * with a bounded scan resolution, main-thread state updates and continuous
 * re-scanning after invalid/incomplete codes. Shows the pairing PIN and TLS
 * fingerprint before handing the parsed [RemotePairingInfo] to the flow.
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
    var cameraAttempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    OnLifecycleResume {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted != hasPermission) hasPermission = granted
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
                RemoteActionButton(
                    label = "Grant camera permission",
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                )
                RemoteActionButton(
                    label = "Open app settings",
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        } catch (_: Exception) { }
                    }
                )
            }
        } else if (scanned == null) {
            key(cameraAttempt) {
                Camera2QrPreview(
                    context = context,
                    onScanned = { info ->
                        scanned = info
                        error = null
                    },
                    onInvalid = { message -> error = message },
                    onCameraError = { message -> error = message }
                )
            }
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
                        "Point the camera at the QR code shown in desktop Settings → Remote Controls. " +
                            "The QR must contain EMBY receiver pairing info (not a plain URL).",
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textPrimary
                    )
                }
                error?.let { message ->
                    RemoteInfoBanner(message, isError = true)
                    RemoteActionButton(
                        label = "Retry camera",
                        onClick = {
                            error = null
                            cameraAttempt++
                        }
                    )
                }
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
                RemoteSectionCard(
                    title = info.name.ifBlank { "Desktop receiver" },
                    subtitle = "${info.effectiveHost}:${info.effectivePort} · ${info.effectiveScheme.uppercase()}"
                ) {
                    if (info.url.isNotBlank()) {
                        Text(
                            info.url,
                            style = MaterialTheme.typography.bodySmall,
                            color = C.textMuted
                        )
                    }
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
                    val supportsPin = info.authModes.isEmpty() || info.authModes.any { it.equals("pin", true) }
                    val supportsEmby = info.authModes.isEmpty() || info.authModes.any { it.equals("emby", true) }
                    if (!supportsPin && !supportsEmby) {
                        RemoteInfoBanner(
                            "This PC accepts neither PIN nor Emby account pairing. Check the desktop Remote Control settings.",
                            isError = true
                        )
                    }
                    RemoteActionButton(
                        label = if (info.tls) "Verify fingerprint & connect" else "Connect",
                        emphasized = true,
                        enabled = supportsPin || supportsEmby,
                        onClick = { onConnect(info) }
                    )
                    RemoteActionButton(label = "Scan another code", onClick = {
                        scanned = null
                        error = null
                        cameraAttempt++
                    })
                }
            }
        }
    }
}

@Composable
private fun Camera2QrPreview(
    context: Context,
    onScanned: (RemotePairingInfo) -> Unit,
    onInvalid: (String) -> Unit,
    onCameraError: (String) -> Unit
) {
    val textureView = remember(context) { TextureView(context) }

    DisposableEffect(context, textureView) {
        val thread = HandlerThread("remote-qr").apply { start() }
        val handler = Handler(thread.looper)
        val mainHandler = Handler(Looper.getMainLooper())
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        var camera: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var reader: ImageReader? = null
        var previewSurface: Surface? = null
        var disposed = false
        var decodedOnce = false
        var surfaceTexture: SurfaceTexture? = null
        var lastDecodeAt = 0L
        var lastInvalidPayload = ""
        var lastInvalidAt = 0L
        var rotationDegrees = 0

        fun postError(message: String) {
            if (disposed) return
            mainHandler.post { if (!disposed) onCameraError(message) }
        }

        val readerListener = ImageReader.OnImageAvailableListener { imageReader ->
            if (decodedOnce || disposed) return@OnImageAvailableListener
            val image: Image = try {
                imageReader.acquireLatestImage()
            } catch (_: Exception) {
                null
            } ?: return@OnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                if (now - lastDecodeAt < DECODE_INTERVAL_MS) return@OnImageAvailableListener
                lastDecodeAt = now
                val yPlane = image.planes.firstOrNull() ?: return@OnImageAvailableListener
                val luminance = RemoteQrDecoder.luminanceFromYPlane(
                    yPlane.buffer,
                    image.width,
                    image.height,
                    yPlane.rowStride,
                    yPlane.pixelStride
                ) ?: return@OnImageAvailableListener
                val payload = RemoteQrDecoder.decodeLuminance(
                    luminance,
                    image.width,
                    image.height,
                    rotationDegrees
                )
                if (payload != null) {
                    val info = RemoteJson.parsePairingInfo(payload)
                    val validation = info?.validationError(requirePin = true)
                    if (info != null && validation == null) {
                        if (!decodedOnce && !disposed) {
                            decodedOnce = true
                            mainHandler.post { if (!disposed) onScanned(info) }
                        }
                    } else {
                        val message = validation
                            ?: "This QR code does not contain EMBY receiver pairing info."
                        val rejectedAt = SystemClock.elapsedRealtime()
                        if (payload != lastInvalidPayload || rejectedAt - lastInvalidAt >= INVALID_REPEAT_MS) {
                            lastInvalidPayload = payload
                            lastInvalidAt = rejectedAt
                            mainHandler.post { if (!disposed) onInvalid(message) }
                        }
                    }
                }
            } catch (_: Exception) {
                // Non-QR frame or transient decode failure; keep scanning.
            } finally {
                try { image.close() } catch (_: Exception) { }
            }
        }

        val surfaceListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                if (disposed || camera != null || session != null) return
                surfaceTexture = st
                try {
                    val cameraId = manager.cameraIdList.firstOrNull { id ->
                        manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                            CameraCharacteristics.LENS_FACING_BACK
                    } ?: manager.cameraIdList.firstOrNull() ?: run {
                        postError("No camera is available on this device.")
                        return
                    }
                    val characteristics = manager.getCameraCharacteristics(cameraId)
                    rotationDegrees = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
                    val sizes = characteristics
                        .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                        ?.getOutputSizes(ImageFormat.YUV_420_888)
                        ?.toList()
                        .orEmpty()
                    val scanSize = chooseScanSize(sizes)
                    reader = ImageReader.newInstance(scanSize.width, scanSize.height, ImageFormat.YUV_420_888, 2)
                        .apply { setOnImageAvailableListener(readerListener, handler) }
                    st.setDefaultBufferSize(scanSize.width, scanSize.height)
                    previewSurface = Surface(st)
                    val surface = previewSurface!!
                    if (ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        postError("Camera permission is required to scan the QR code.")
                        return
                    }
                    try {
                        manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                            override fun onOpened(device: CameraDevice) {
                                camera = device
                                try {
                                    val afModes = characteristics
                                        .get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                                        ?.toList()
                                        .orEmpty()
                                    val afMode = when {
                                        afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) ->
                                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                        afModes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) ->
                                            CaptureRequest.CONTROL_AF_MODE_AUTO
                                        else -> CaptureRequest.CONTROL_AF_MODE_OFF
                                    }
                                    val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        addTarget(surface)
                                        addTarget(reader!!.surface)
                                        set(CaptureRequest.CONTROL_AF_MODE, afMode)
                                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                    }.build()
                                    device.createCaptureSession(
                                        listOf(surface, reader!!.surface),
                                        object : CameraCaptureSession.StateCallback() {
                                            override fun onConfigured(s: CameraCaptureSession) {
                                                session = s
                                                try { s.setRepeatingRequest(request, null, handler) }
                                                catch (_: Exception) { postError("Camera preview failed.") }
                                            }
                                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                                postError("Camera could not be configured.")
                                            }
                                        },
                                        handler
                                    )
                                } catch (_: Exception) {
                                    postError("Camera could not be started.")
                                }
                            }

                            override fun onDisconnected(device: CameraDevice) { device.close() }
                            override fun onError(device: CameraDevice, error: Int) {
                                device.close()
                                postError("Camera error $error.")
                            }
                        }, handler)
                    } catch (_: SecurityException) {
                        postError("Camera permission is required to scan the QR code.")
                    } catch (_: Exception) {
                        postError("Camera is unavailable.")
                    }
                } catch (_: Exception) {
                    postError("Camera is unavailable.")
                }
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                try { session?.close() } catch (_: Exception) { }
                session = null
                try { camera?.close() } catch (_: Exception) { }
                camera = null
                try { reader?.close() } catch (_: Exception) { }
                reader = null
                try { previewSurface?.release() } catch (_: Exception) { }
                previewSurface = null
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
            session = null
            try { camera?.close() } catch (_: Exception) { }
            camera = null
            try { reader?.close() } catch (_: Exception) { }
            reader = null
            try { previewSurface?.release() } catch (_: Exception) { }
            previewSurface = null
            try { surfaceTexture?.release() } catch (_: Exception) { }
            thread.quitSafely()
        }
    }

    AndroidView(
        factory = { textureView },
        modifier = Modifier.fillMaxSize()
    )
}

private fun chooseScanSize(sizes: List<Size>): Size {
    if (sizes.isEmpty()) return Size(1280, 720)
    val targetArea = 1280L * 720L
    val bounded = sizes.filter {
        it.width in 480..1920 && it.height in 480..1920
    }
    val pool = bounded.ifEmpty { sizes }
    val atLeastTarget = pool.filter { it.width.toLong() * it.height.toLong() >= targetArea }
        .minByOrNull { it.width.toLong() * it.height.toLong() }
    return atLeastTarget
        ?: pool.maxByOrNull { it.width.toLong() * it.height.toLong() }
        ?: sizes.minByOrNull { it.width.toLong() * it.height.toLong() }
        ?: Size(1280, 720)
}

private const val DECODE_INTERVAL_MS = 120L
private const val INVALID_REPEAT_MS = 1_200L
