package com.mediaremote.app.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediaremote.app.remote.controller.RemoteControllerState
import com.mediaremote.app.remote.domain.RemoteButtonLayout
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemotePreferredLayout
import com.mediaremote.app.remote.domain.RemoteUserSettings
import com.mediaremote.app.remote.presentation.RemoteControllerViewModel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel
import kotlin.math.roundToInt
import kotlin.math.truncate

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing
private val R = EmbyDesign.radius

@Composable
internal fun RemoteSettingsScreen(
    vm: RemoteControllerViewModel = viewModel(),
    state: RemoteControllerState,
    settings: RemoteUserSettings,
    onBack: () -> Unit,
    onOpenKeyBindings: () -> Unit
) {
    var liveTestToPc by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(C.background)
            .statusBarsPadding()
            .padding(horizontal = S.screenHorizontal),
        contentPadding = PaddingValues(bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(S.lg)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth().padding(top = S.md), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = C.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Remote Settings", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold, color = C.textPrimary)
                    Text("Applied immediately and saved across restarts.",
                        style = MaterialTheme.typography.bodySmall, color = C.textMuted)
                }
            }
        }

        item {
            RemoteSectionCard(
                title = "Mouse & trackpad",
                subtitle = "Relative movement and wheel sensitivity"
            ) {
                RemoteSliderRow(
                    title = "Mouse speed",
                    value = settings.mouseSpeed,
                    valueRange = RemoteUserSettings.MIN_MOUSE_SPEED..RemoteUserSettings.MAX_MOUSE_SPEED,
                    displayValue = "%.2fx".format(settings.mouseSpeed),
                    onValueChange = { speed -> vm.updateSettings { current -> current.copy(mouseSpeed = speed) } },
                    hint = "Multiplies every relative dx/dy sent to the receiver."
                )
                RemoteSliderRow(
                    title = "Scroll sensitivity",
                    value = settings.scrollSensitivity,
                    valueRange = RemoteUserSettings.MIN_SCROLL_SENSITIVITY..RemoteUserSettings.MAX_SCROLL_SENSITIVITY,
                    displayValue = "%.2fx".format(settings.scrollSensitivity),
                    onValueChange = { speed -> vm.updateSettings { current -> current.copy(scrollSensitivity = speed) } },
                    hint = "Multiplies wheel delta for two-finger scrolling."
                )
                RemoteToggleRow(
                    title = "Send live test moves to PC",
                    description = "When on, dragging the test area also moves the Windows cursor.",
                    checked = liveTestToPc && state.isConnected,
                    onCheckedChange = { liveTestToPc = it && state.isConnected }
                )
                MouseLiveTestArea(
                    vm = vm,
                    settings = settings,
                    sendToPc = liveTestToPc && state.isConnected
                )
            }
        }

        item {
            RemoteSectionCard(title = "Button layout", subtitle = "Control size and spacing") {
                Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                    RemoteButtonLayout.entries.forEach { layout: RemoteButtonLayout ->
                        RemoteChip(
                            text = layout.label,
                            selected = settings.buttonLayout == layout,
                            onClick = { vm.updateSettings { current -> current.copy(buttonLayout = layout) } },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(S.sm))
                Text("Preferred remote layout", style = MaterialTheme.typography.titleSmall, color = C.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                    RemotePreferredLayout.entries.forEach { layout: RemotePreferredLayout ->
                        RemoteChip(
                            text = layout.label,
                            selected = settings.preferredLayout == layout,
                            onClick = { vm.updateSettings { current -> current.copy(preferredLayout = layout) } },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            RemoteSectionCard(title = "Interaction") {
                RemoteToggleRow(
                    title = "Haptic feedback",
                    description = "Subtle vibration on button presses and mouse clicks.",
                    checked = settings.hapticFeedback,
                    onCheckedChange = { enabled -> vm.updateSettings { current -> current.copy(hapticFeedback = enabled) } }
                )
            }
        }

        item {
            RemoteSectionCard(
                title = "Key bindings",
                subtitle = "Assign logical commands to remote buttons and capture physical keys"
            ) {
                RemoteActionButton(
                    label = "Open key bindings",
                    icon = Icons.Rounded.Keyboard,
                    emphasized = true,
                    onClick = onOpenKeyBindings
                )
            }
        }

        item {
            RemoteActionButton(
                label = "Restore default settings",
                onClick = { vm.restoreDefaults() }
            )
        }
    }
}

/** Interactive sensitivity test pad showing computed dx/dy and wheel deltas. */
@Composable
private fun MouseLiveTestArea(
    vm: RemoteControllerViewModel,
    settings: RemoteUserSettings,
    sendToPc: Boolean
) {
    var readout by remember { mutableStateOf("Drag to test movement · two fingers to test scroll") }
    var accumX by remember { mutableFloatStateOf(0f) }
    var accumY by remember { mutableFloatStateOf(0f) }
    var wheelY by remember { mutableFloatStateOf(0f) }
    val shape = RoundedCornerShape(R.md)

    Column(verticalArrangement = Arrangement.spacedBy(S.sm)) {
        Text("Live sensitivity test area", style = MaterialTheme.typography.titleSmall, color = C.textPrimary)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .clip(shape)
                .background(C.surfaceSunken)
                .border(1.dp, C.border, shape)
                .pointerInput(sendToPc, settings.mouseSpeed, settings.scrollSensitivity) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                        val changes = event.changes
                        if (changes.size >= 2) {
                            val avgY = changes.map { it.position.y }.average().toFloat()
                            if (wheelY != 0f) {
                                val dy = avgY - wheelY
                                if (kotlin.math.abs(dy) >= 18f) {
                                    val notches = truncate(dy / 18f)
                                    val delta = (-notches * 120 * settings.scrollSensitivity).roundToInt()
                                    readout = "Wheel delta: $delta (%.2fx)".format(settings.scrollSensitivity)
                                    if (sendToPc) vm.sendMouse(RemoteMouseAction.WHEEL, delta = delta / settings.scrollSensitivity)
                                }
                            }
                            wheelY = avgY
                        } else if (changes.size == 1) {
                            wheelY = 0f
                            val change = changes.first()
                            if (change.pressed) {
                                val dx = accumX + change.position.x - change.previousPosition.x
                                val dy = accumY + change.position.y - change.previousPosition.y
                                if (kotlin.math.abs(dx) >= 4f || kotlin.math.abs(dy) >= 4f) {
                                    val scaledX = (dx * settings.mouseSpeed).roundToInt()
                                    val scaledY = (dy * settings.mouseSpeed).roundToInt()
                                    readout = "dx $dx → $scaledX · dy $dy → $scaledY"
                                    if (sendToPc) vm.sendMouse(RemoteMouseAction.MOVE, dx = dx, dy = dy)
                                    accumX = 0f
                                    accumY = 0f
                                } else {
                                    accumX = dx
                                    accumY = dy
                                }
                            }
                        }
                        changes.forEach { it.consume() }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(readout, style = MaterialTheme.typography.bodySmall, color = C.accentBright)
        }
    }
}
