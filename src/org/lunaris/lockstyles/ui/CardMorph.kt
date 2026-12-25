/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.lockstyles.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.lunaris.lockstyles.LockScreen

private const val MORPH_MS = 620
private const val CHROME_MS = 200
private const val ARRIVAL_TIMEOUT_MS = 700L

private const val MORPH_SHADER = """
uniform shader content;
uniform float2 size;
uniform float progress;
uniform float4 source;
uniform float4 destination;
uniform float4 drawn;

half4 main(float2 position) {
    float2 centre = size * 0.5;
    float2 p = (position - centre) / centre;
    float right = 0.5 + 0.5 * p.x;
    float up = 0.5 - 0.5 * p.y;
    float weight = 0.22 * right + 0.22 * up + 0.56 * right * up;
    float x = clamp((progress - (1.0 - weight) * 0.31) / 0.69, 0.0, 1.0);
    float eased = x * x * x * (x * (x * 6.0 - 15.0) + 10.0);
    float4 area = mix(source, destination, eased);
    float2 uv = (position - area.xy) / (area.zw - area.xy);
    return content.eval(drawn.xy + uv * (drawn.zw - drawn.xy));
}
"""

internal class CardSlot(val lockScreen: LockScreen?, val bounds: Rect)

internal class CardPose(val slots: List<CardSlot>, val corner: Float) {
    val focusId: String? get() = slots.getOrNull(1)?.lockScreen?.id
}

internal class CardMorph {
    class Run(val from: CardPose) {
        var to by mutableStateOf<CardPose?>(null)
        val progress = Animatable(0f)

        fun position(): Float {
            val x = ((progress.value - 0.155f) / 0.69f).coerceIn(0f, 1f)
            return x * x * x * (x * (x * 6f - 15f) + 10f)
        }
    }

    var run by mutableStateOf<Run?>(null)
        private set
    val chrome = Animatable(1f)
    var departure: (() -> CardPose?)? = null
    var departureId: (() -> String?)? = null

    val active get() = run != null

    fun start(pose: CardPose?) {
        if (pose == null) {
            run = null
            return
        }
        val current = run
        val to = current?.to
        run = Run(if (current != null && to != null) {
            CardPose(
                pose.slots.mapIndexed { index, slot ->
                    CardSlot(slot.lockScreen, lerp(current.from.slots[index].bounds,
                        to.slots[index].bounds, current.position()))
                },
                pose.corner,
            )
        } else pose)
    }

    fun arrive(pose: CardPose?) {
        val current = run ?: return
        if (pose != null && current.to == null) current.to = pose
    }

    suspend fun play(current: Run) {
        chrome.snapTo(0f)
        val arrived = withTimeoutOrNull(ARRIVAL_TIMEOUT_MS) {
            snapshotFlow { current.to }.first { it != null }
        }
        if (arrived != null) {
            repeat(2) { withFrameNanos { } }
            current.progress.animateTo(1f, tween(MORPH_MS, easing = LinearEasing))
        }
        if (run === current) run = null
    }
}

@Composable
internal fun CardMorphOverlay(morph: CardMorph) {
    val run = morph.run
    LaunchedEffect(run) {
        if (run != null) morph.play(run) else morph.chrome.animateTo(1f, tween(CHROME_MS))
    }
    if (run == null) return
    val to = run.to
    BoxWithConstraints(Modifier.fillMaxSize()) {
        listOf(0, 2, 1).forEach { index ->
            val source = run.from.slots[index]
            val target = to?.slots?.get(index)
            val same = target == null || source.lockScreen?.id == target.lockScreen?.id
            source.lockScreen?.let { lockScreen ->
                key(index, lockScreen.id, "source") {
                    MorphingCard(run, lockScreen, source.bounds, target?.bounds ?: source.bounds,
                        run.from.corner, to?.corner ?: run.from.corner) {
                        if (same) 1f else 1f - run.progress.value
                    }
                }
            }
            if (!same) target?.lockScreen?.let { lockScreen ->
                key(index, lockScreen.id, "target") {
                    MorphingCard(run, lockScreen, source.bounds, target.bounds,
                        run.from.corner, to.corner) { run.progress.value }
                }
            }
        }
    }
}

@Composable
private fun MorphingCard(
    run: CardMorph.Run,
    lockScreen: LockScreen,
    from: Rect,
    to: Rect,
    fromCorner: Float,
    toCorner: Float,
    opacity: () -> Float,
) {
    val shader = remember { RuntimeShader(MORPH_SHADER) }
    val image = rememberThumbnail(lockScreen, 0)
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer {
            clip = true
            alpha = opacity()
            val drawn = drawnSize(from, to, size)
            val left = (size.width - drawn.width) / 2f
            val top = (size.height - drawn.height) / 2f
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("progress", run.progress.value)
            shader.setFloatUniform("source", from.left, from.top, from.right, from.bottom)
            shader.setFloatUniform("destination", to.left, to.top, to.right, to.bottom)
            shader.setFloatUniform("drawn", left, top, left + drawn.width, top + drawn.height)
            renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
        },
        contentAlignment = Alignment.Center,
    ) {
        val drawn = drawnSize(from, to,
            Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()))
        Box(
            Modifier
                .size(with(density) { drawn.width.toDp() }, with(density) { drawn.height.toDp() })
                .graphicsLayer {
                    clip = true
                    shape = RoundedCornerShape(size.width *
                        (fromCorner + (toCorner - fromCorner) * run.progress.value))
                },
        ) {
            if (image != null) {
                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            } else {
                LockScreenWallpaper(lockScreen.wallpaper, Modifier.fillMaxSize(), live = false)
            }
        }
    }
}

private fun drawnSize(from: Rect, to: Rect, limit: Size) = Size(
    maxOf(from.width, to.width).coerceAtMost(limit.width).toInt().toFloat(),
    maxOf(from.height, to.height).coerceAtMost(limit.height).toInt().toFloat(),
)
