/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.lockstyles.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlin.math.roundToInt
import org.lunaris.lockstyles.ClockStyle
import org.lunaris.lockstyles.CustomClocks
import org.lunaris.lockstyles.GalleryWallpaper
import org.lunaris.lockstyles.HomeClockLayout
import org.lunaris.lockstyles.R
import org.lunaris.lockstyles.settings.ui.DialogSystemBars

private const val MIN_SCALE = 25
private const val MAX_SCALE = 150
private val FRAME_PAD = 6.dp

private enum class HomeClockGesture { None, Move, Resize }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HomeClockEditor(
    clock: ClockStyle,
    tuning: CustomClocks.Tuning,
    layout: HomeClockLayout,
    customised: Boolean,
    wallpaper: GalleryWallpaper,
    onChange: (HomeClockLayout?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val geometry = CustomClocks.geometry(context, true)
    val screenWidth = geometry.screenWidth.toFloat()
    val screenHeight = geometry.screenHeight.toFloat()
    val dp = geometry.density
    val maxTop = (screenHeight / dp).roundToInt()
    val maxStart = (screenWidth / dp).roundToInt()
    val original = remember { if (customised) layout else null }

    var committed by remember { mutableStateOf(layout) }
    var gesture by remember { mutableStateOf(HomeClockGesture.None) }
    LaunchedEffect(layout) { if (gesture == HomeClockGesture.None) committed = layout }
    var bounds by remember { mutableStateOf<ClockPreviewBounds?>(null) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val snapDistance = with(LocalDensity.current) { 10.dp.toPx() }

    val visual = bounds?.visual?.takeIf { it.width > 0f && it.height > 0f }
    val pivot = bounds?.pivot?.takeIf { it.isSpecified } ?: visual?.center
        ?: Offset(screenWidth / 2f, screenHeight / 4f)

    fun livePan(raw: Offset, scaleFactor: Float, previewScale: Float, snap: Boolean): Pair<Offset, Boolean> {
        var x = raw.x.coerceIn(-pivot.x, screenWidth - pivot.x)
        val y = raw.y.coerceIn(-pivot.y, screenHeight - pivot.y)
        val centre = visual?.let { pivot.x + (it.center.x - pivot.x) * scaleFactor } ?: pivot.x
        val snapped = snap && abs(centre + x - screenWidth / 2f) * previewScale < snapDistance
        if (snapped) x = screenWidth / 2f - centre
        return Offset(x, y) to snapped
    }

    val previewScale = if (boxSize.width > 0) boxSize.width / screenWidth else 1f

    fun resolve(raw: Offset, rawZoom: Float): Pair<HomeClockLayout, Boolean> {
        val scale = (committed.scale * rawZoom).roundToInt().coerceIn(MIN_SCALE, MAX_SCALE)
        val (move, snapped) = livePan(raw, scale / committed.scale.toFloat(), previewScale,
            gesture == HomeClockGesture.Move)
        return committed.copy(
            scale = scale,
            marginStart = (committed.marginStart + move.x / dp).roundToInt().coerceIn(-maxStart, maxStart),
            marginTop = (committed.marginTop + move.y / dp).roundToInt().coerceIn(0, maxTop),
        ) to snapped
    }

    val (live, snapped) = resolve(pan, zoom)
    val factor = live.scale / committed.scale.toFloat()
    val shift = Offset((live.marginStart - committed.marginStart) * dp,
        (live.marginTop - committed.marginTop) * dp)
    val liveBox = visual?.let {
        Rect(pivot + (it.topLeft - pivot) * factor + shift, pivot + (it.bottomRight - pivot) * factor + shift)
    }
    LaunchedEffect(snapped) {
        if (snapped) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val currentResolve by rememberUpdatedState({ raw: Offset, rawZoom: Float -> resolve(raw, rawZoom) })
    val currentLayout by rememberUpdatedState(layout)
    val currentOnChange by rememberUpdatedState(onChange)
    val currentBox by rememberUpdatedState(liveBox)
    val currentPivot by rememberUpdatedState(pivot + shift)
    fun commit() {
        val next = currentResolve(pan, zoom).first
        committed = next
        pan = Offset.Zero
        zoom = 1f
        gesture = HomeClockGesture.None
        if (next != currentLayout) currentOnChange(next)
    }

    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogSystemBars(hidden = false)
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Box(
                Modifier.aspectRatio(geometry.aspect, matchHeightConstraintsFirst = true)
                    .onSizeChanged { boxSize = it }
                    .pointerInput(screenWidth, screenHeight) {
                        val handleRadius = 32.dp.toPx()
                        val framePad = FRAME_PAD.toPx()
                        val grabSlop = 24.dp.toPx()
                        awaitEachGesture {
                            val s = size.width / screenWidth
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val box = currentBox?.let {
                                Rect(it.left * s, it.top * s, it.right * s, it.bottom * s)
                            }
                            val corners = box?.inflate(framePad)?.let {
                                listOf(it.topLeft, it.topRight, it.bottomLeft, it.bottomRight)
                            }
                            val onCorner = corners?.any { (it - down.position).getDistance() < handleRadius } == true
                            val onClock = box == null || box.inflate(grabSlop).contains(down.position)
                            var mode = when {
                                onCorner -> HomeClockGesture.Resize
                                onClock -> HomeClockGesture.Move
                                else -> HomeClockGesture.None
                            }
                            val centre = currentPivot * s
                            val startDistance = (down.position - centre).getDistance().coerceAtLeast(1f)
                            if (mode != HomeClockGesture.None) {
                                gesture = mode
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    if (gesture == HomeClockGesture.None) gesture = HomeClockGesture.Move
                                    mode = HomeClockGesture.Move
                                    zoom = (zoom * event.calculateZoom()).coerceIn(
                                        MIN_SCALE / committed.scale.toFloat(), MAX_SCALE / committed.scale.toFloat())
                                    pan += event.calculatePan() / s
                                } else when (mode) {
                                    HomeClockGesture.Resize -> {
                                        zoom = ((pressed.first().position - centre).getDistance() / startDistance)
                                            .coerceIn(MIN_SCALE / committed.scale.toFloat(),
                                                MAX_SCALE / committed.scale.toFloat())
                                    }
                                    HomeClockGesture.Move ->
                                        pan += pressed.first().positionChangeIgnoreConsumed() / s
                                    HomeClockGesture.None -> Unit
                                }
                                event.changes.forEach { it.consume() }
                            }
                            if (gesture != HomeClockGesture.None) commit()
                        }
                    },
            ) {
                LockScreenPreviewLayout(Modifier.fillMaxSize(), homeScreen = true) {
                    WallpaperImage(wallpaper, Modifier.fillMaxSize())
                    CustomClockLayer(clock,
                        Modifier.graphicsLayer {
                            transformOrigin = TransformOrigin(pivot.x / screenWidth, pivot.y / screenHeight)
                            scaleX = factor
                            scaleY = factor
                            translationX = shift.x
                            translationY = shift.y
                        },
                        tuning = committed.applyTo(tuning),
                        onBottomChanged = { if (gesture == HomeClockGesture.None) bounds = it },
                        wallpaper = wallpaper, homeScreen = true)
                }
                SelectionFrame(liveBox, previewScale, active = gesture != HomeClockGesture.None,
                    centreGuide = snapped)
            }

            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalIconButton(onClick = { onChange(original); onDismiss() },
                    shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.Rounded.Close, stringResource(android.R.string.cancel))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    EditorChip(stringResource(R.string.home_clock_editor_values,
                        live.scale, live.marginStart, live.marginTop))
                }
                FilledTonalIconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onChange(null)
                    },
                    enabled = customised,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Rounded.RestartAlt, stringResource(R.string.home_clock_match_lock))
                }
                FilledIconButton(onClick = onDismiss, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.Rounded.Check, stringResource(R.string.home_clock_editor_done))
                }
            }

            AnimatedVisibility(gesture == HomeClockGesture.None,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
                enter = fadeIn(), exit = fadeOut()) {
                EditorChip(stringResource(R.string.home_clock_editor_hint))
            }
        }
    }
}

@Composable
private fun EditorChip(text: String) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun SelectionFrame(box: Rect?, previewScale: Float, active: Boolean, centreGuide: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        if (centreGuide) {
            drawLine(primary.copy(alpha = 0.8f), Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())))
        }
        val rect = box ?: return@Canvas
        val pad = FRAME_PAD.toPx()
        val frame = Rect(rect.left * previewScale - pad, rect.top * previewScale - pad,
            rect.right * previewScale + pad, rect.bottom * previewScale + pad)
        drawRoundRect(Color.White.copy(alpha = if (active) 0.9f else 0.7f), frame.topLeft, frame.size,
            CornerRadius(12.dp.toPx()),
            style = Stroke(1.5.dp.toPx(),
                pathEffect = if (active) null else PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
        val radius = 7.dp.toPx()
        for (corner in listOf(frame.topLeft, frame.topRight, frame.bottomLeft, frame.bottomRight)) {
            drawCircle(Color.White, radius, corner)
            drawCircle(primary, radius, corner, style = Stroke(2.5.dp.toPx()))
        }
    }
}

