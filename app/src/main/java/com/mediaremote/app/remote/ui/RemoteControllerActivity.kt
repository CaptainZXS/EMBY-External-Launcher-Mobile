package com.mediaremote.app.remote.ui

import android.os.Bundle
import android.view.KeyEvent
import java.util.concurrent.atomic.AtomicBoolean
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.WindowCompat
import com.mediaremote.app.ui.theme.EmbyLauncherTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Hardware keyboard events captured by the Activity for key-binding capture/triggering. */
val LocalRemoteKeyEvents = staticCompositionLocalOf<SharedFlow<KeyEvent>> {
    error("Remote key events unavailable outside RemoteControllerActivity")
}

/** True while a key-binding slot is capturing a physical key, including Back. */
val LocalRemoteKeyCapture = staticCompositionLocalOf<AtomicBoolean> {
    error("Remote key capture state unavailable outside RemoteControllerActivity")
}

/**
 * Native Jetpack Compose remote controller for the Windows receiver.
 *
 * Android is the sole controller: it discovers, pairs, authenticates and sends
 * whitelisted commands/mouse inputs over WebSocket. Windows strictly receives.
 */
class RemoteControllerActivity : ComponentActivity() {
    private val keyEvents = MutableSharedFlow<KeyEvent>(extraBufferCapacity = 16)
    private val capturingKey = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        val startWithQrScanner = intent?.getBooleanExtra(EXTRA_START_QR_SCANNER, false) == true
        setContent {
            EmbyLauncherTheme {
                CompositionLocalProvider(
                    LocalRemoteKeyEvents provides keyEvents,
                    LocalRemoteKeyCapture provides capturingKey
                ) {
                    RemoteControllerRoot(
                        onExit = { finish() },
                        startWithQrScanner = startWithQrScanner
                    )
                }
            }
        }
    }

    companion object {
        const val EXTRA_START_QR_SCANNER = "startQrScanner"
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        keyEvents.tryEmit(event)
        // Consume the event during key-binding capture so KEYCODE_BACK is bound
        // instead of triggering default Activity back/finish behavior.
        if (capturingKey.get()) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        super.onPause()
        // Never leave a mouse button held down when leaving the controller.
        com.mediaremote.app.EmbyLauncherApp.instance?.container?.remoteController?.onBackground()
    }
}
