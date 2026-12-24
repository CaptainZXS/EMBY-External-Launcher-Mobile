package com.mediaremote.app.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mediaremote.app.remote.controller.RemoteControllerState
import com.mediaremote.app.remote.domain.RemoteMouseAction
import com.mediaremote.app.remote.domain.RemoteUserSettings
import com.mediaremote.app.remote.presentation.RemoteControllerViewModel
import com.mediaremote.app.ui.design.GlassSurface
import com.mediaremote.app.ui.theme.EmbyDesign
import com.mediaremote.app.ui.theme.GlassLevel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.truncate

private val C = EmbyDesign.colors
private val S = EmbyDesign.spacing
private val R = EmbyDesign.radius

/**
 * Dedicated large touchpad for relative Windows mouse control.
 *
 * Single finger: relative move, tap to left click, double tap to double click,
 * press-and-hold to drag. Two fingers: vertical wheel scrolling. Three or more
 * fingers cancel the gesture to prevent stray input. All held buttons are
 * released on exit, disconnect or leaving the controller.
 */
@Composable
internal fun RemoteTouchpadScreen(
    vm: RemoteControllerViewModel,
    state: RemoteControllerState,
    settings: RemoteUserSettings,
    onExit: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val tapSlopPx = with(density) { 9.dp.toPx() }
    var lastTouch by remember { mutableStateOf("Ready") }
    var pendingTap by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(vm) {
        onDispose {
            pendingTap?.cancel()
            vm.releaseHeldInputs()
        }
    }

    // Receiver releases held buttons on disconnect; mirror locally so a new
    // connection never starts with stale drag state.
    LaunchedEffect(state.isConnected) {
        if (!state.isConnected) vm.releaseHeldInputs()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(C.backgroundDeep)
            .statusBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = S.screenHorizontal, vertical = S.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onExit) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Exit touchpad", tint = C.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Trackpad", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, color = C.textPrimary)
                    Text(
                        if (state.isConnected) "Connected · ${state.desktopName}" else "Not connected",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.isConnected) C.accentBright else C.error
                    )
                }
                Text(
                    "%.2fx".format(settings.mouseSpeed),
                    style = MaterialTheme.typography.labelMedium,
                    color = C.textMuted
                )
            }

            // Large dedicated trackpad surface.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = S.md, vertical = S.sm)
                    .clip(RoundedCornerShape(R.xxl))
                    .background(C.surface)
                    .border(1.dp, C.border, RoundedCornerShape(R.xxl))
                    .pointerInput(vm, settings.hapticFeedback, tapSlopPx, state.isConnected) {
                        val pointers = mutableMapOf<PointerId, Offset>()
                        var activeId: PointerId? = null
                        var start = Offset.Zero
                        var last = Offset.Zero
                        var downAt = 0L
                        var moved = false
                        var dragging = false
                        var longPressJob: Job? = null
                        var tapJob: Job? = null
                        var accumX = 0f
                        var accumY = 0f
                        var lastFlushAt = 0L
                        var twoFingerY: Float? = null
                        var wheelAccum = 0f
                        var lastTapAt = 0L
                        var lastTapPos = Offset.Zero

                        fun cancelTap() {
                            tapJob?.cancel()
                            tapJob = null
                        }

                        fun releaseDrag() {
                            longPressJob?.cancel()
                            longPressJob = null
                            if (dragging) {
                                dragging = false
                                vm.sendMouse(RemoteMouseAction.LEFT_UP)
                            }
                        }

                        fun flushMove(force: Boolean) {
                            val dx = accumX
                            val dy = accumY
                            val now = System.currentTimeMillis()
                            if (abs(dx) < 0.5f && abs(dy) < 0.5f) return
                            if (!force && now - lastFlushAt < 14L) return
                            accumX = 0f
                            accumY = 0f
                            lastFlushAt = now
                            vm.sendMouse(RemoteMouseAction.MOVE, dx = dx, dy = dy)
                            lastTouch = "Move ${dx.roundToInt()}, ${dy.roundToInt()}"
                        }

                        fun tap(point: Offset, now: Long) {
                            if (tapJob != null && now - lastTapAt <= 320 &&
                                hypot((point - lastTapPos).x, (point - lastTapPos).y) <= 42f
                            ) {
                                cancelTap()
                                lastTapAt = 0L
                                vm.sendMouse(RemoteMouseAction.DOUBLE_CLICK)
                                lastTouch = "Double click"
                                if (settings.hapticFeedback) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                return
                            }
                            cancelTap()
                            lastTapAt = now
                            lastTapPos = point
                            tapJob = scope.launch {
                                delay(220)
                                tapJob = null
                                lastTapAt = 0L
                                vm.sendMouse(RemoteMouseAction.LEFT_CLICK)
                                lastTouch = "Left click"
                                if (settings.hapticFeedback) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }

                        awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val changes = event.changes
                            for (change in changes) {
                                val pos = change.position
                                if (change.changedToDownIgnoreConsumed()) {
                                    pointers[change.id] = pos
                                    when (pointers.size) {
                                        1 -> {
                                            activeId = change.id
                                            start = pos
                                            last = pos
                                            downAt = System.currentTimeMillis()
                                            moved = false
                                            dragging = false
                                            twoFingerY = null
                                            wheelAccum = 0f
                                            cancelTap()
                                            longPressJob?.cancel()
                                            longPressJob = scope.launch {
                                                delay(420)
                                                longPressJob = null
                                                if (activeId == change.id && pointers.size == 1 &&
                                                    !moved && !dragging && state.isConnected
                                                ) {
                                                    dragging = true
                                                    vm.sendMouse(RemoteMouseAction.LEFT_DOWN)
                                                    lastTouch = "Hold / drag"
                                                    if (settings.hapticFeedback) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    }
                                                }
                                            }
                                        }
                                        2 -> {
                                            releaseDrag()
                                            cancelTap()
                                            moved = true
                                            val ys = pointers.values.map { it.y }
                                            twoFingerY = (ys[0] + ys[1]) / 2f
                                            wheelAccum = 0f
                                        }
                                        else -> {
                                            releaseDrag()
                                            cancelTap()
                                            moved = true
                                            twoFingerY = null
                                        }
                                    }
                                } else if (change.pressed && pointers.containsKey(change.id)) {
                                    pointers[change.id] = pos
                                    if (pointers.size >= 2) {
                                        if (pointers.size != 2) continue
                                        val ys = pointers.values.map { it.y }
                                        val avgY = (ys[0] + ys[1]) / 2f
                                        val prev = twoFingerY
                                        twoFingerY = avgY
                                        if (prev == null) continue
                                        wheelAccum += avgY - prev
                                        if (abs(wheelAccum) >= 22f) {
                                            val notches = truncate(wheelAccum / 22f)
                                            wheelAccum -= notches * 22f
                                            vm.sendMouse(RemoteMouseAction.WHEEL, delta = -notches * 120f)
                                            lastTouch = "Scroll ${(-notches * 120).roundToInt()}"
                                        }
                                    } else if (change.id == activeId) {
                                        val dx = pos.x - last.x
                                        val dy = pos.y - last.y
                                        last = pos
                                        if (!moved && hypot((pos - start).x, (pos - start).y) > tapSlopPx) {
                                            moved = true
                                            longPressJob?.cancel()
                                            longPressJob = null
                                        }
                                        accumX += dx
                                        accumY += dy
                                        flushMove(force = false)
                                    }
                                } else if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                                    pointers.remove(change.id)
                                    if (change.id == activeId) {
                                        longPressJob?.cancel()
                                        longPressJob = null
                                        flushMove(force = true)
                                        if (dragging) {
                                            releaseDrag()
                                        } else if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Release &&
                                            !moved && System.currentTimeMillis() - downAt < 420L
                                        ) {
                                            tap(pos, System.currentTimeMillis())
                                        }
                                        activeId = null
                                    }
                                    if (pointers.isEmpty()) {
                                        twoFingerY = null
                                        wheelAccum = 0f
                                        moved = false
                                        dragging = false
                                    } else if (pointers.size == 1) {
                                        val (id, point) = pointers.entries.first()
                                        activeId = id
                                        last = point
                                        start = point
                                        moved = true
                                    }
                                }
                                change.consume()
                            }
                        }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(S.md)) {
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .clip(RoundedCornerShape(R.xl))
                            .background(C.surfaceElevated)
                            .border(1.dp, C.accentSoft, RoundedCornerShape(R.xl)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("••", style = MaterialTheme.typography.displaySmall, color = C.accentBright)
                    }
                    Text("Move finger to point", style = MaterialTheme.typography.titleMedium, color = C.textPrimary)
                    Text(
                        "Tap · Double tap · Hold to drag · Two fingers scroll",
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textMuted
                    )
                    Text(
                        lastTouch,
                        style = MaterialTheme.typography.labelMedium,
                        color = C.accentBright
                    )
                }
            }

            // Mouse buttons configured to avoid accidental clicks during movement.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = S.md, vertical = S.sm),
                horizontalArrangement = Arrangement.spacedBy(S.sm)
            ) {
                MouseHoldButton(
                    label = "Left",
                    modifier = Modifier.weight(1f),
                    onClick = { vm.sendMouse(RemoteMouseAction.LEFT_CLICK) },
                    onDown = { vm.sendMouse(RemoteMouseAction.LEFT_DOWN) },
                    onUp = { vm.sendMouse(RemoteMouseAction.LEFT_UP) }
                )
                MouseHoldButton(
                    label = "Right",
                    modifier = Modifier.weight(1f),
                    onClick = { vm.sendMouse(RemoteMouseAction.RIGHT_CLICK) },
                    onDown = { vm.sendMouse(RemoteMouseAction.RIGHT_DOWN) },
                    onUp = { vm.sendMouse(RemoteMouseAction.RIGHT_UP) }
                )
                RemoteActionButton(
                    label = "Double",
                    minHeight = 52.dp,
                    hapticFeedback = settings.hapticFeedback,
                    modifier = Modifier.weight(1f),
                    onClick = { vm.sendMouse(RemoteMouseAction.DOUBLE_CLICK) }
                )
                RemoteActionButton(
                    label = "Middle",
                    minHeight = 52.dp,
                    hapticFeedback = settings.hapticFeedback,
                    modifier = Modifier.weight(1f),
                    onClick = { vm.sendMouse(RemoteMouseAction.MIDDLE_CLICK) }
                )
            }

            GlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = S.md)
                    .padding(bottom = S.lg),
                level = GlassLevel.CONTROL,
                contentPadding = PaddingValues(S.md)
            ) {
                Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Speed %.2fx · Scroll %.2fx".format(settings.mouseSpeed, settings.scrollSensitivity),
                        style = MaterialTheme.typography.bodySmall,
                        color = C.textSecondary
                    )
                    Text(
                        if (state.isHoldingLeft || state.isHoldingRight) "Button held" else "Inputs released",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isHoldingLeft || state.isHoldingRight) C.warning else C.accentBright
                    )
                }
            }
        }
    }
}

/** Tap sends the click action; press-and-hold sends DOWN/UP with no duplicate click. */
@Composable
private fun MouseHoldButton(
    label: String,
    onClick: () -> Unit,
    onDown: () -> Unit,
    onUp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var holding by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(R.md))
            .background(if (holding) C.accentSoft else C.surfaceElevated)
            .border(1.dp, if (holding) C.accent else C.borderSubtle, RoundedCornerShape(R.md))
            .pointerInput(onClick, onDown, onUp) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var holdJob: Job? = scope.launch {
                        delay(280)
                        holding = true
                        onDown()
                    }
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    val wasHolding = holding
                    holdJob?.cancel()
                    holding = false
                    if (wasHolding) onUp() else onClick()
                    down.consume()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = if (holding) C.accentBright else C.textPrimary)
    }
}
