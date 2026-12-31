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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeRenderEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val BURST_MS = 1900
private const val CELLS_ACROSS = 100f

private const val BURST_SHADER = """
uniform shader content;
uniform float2 size;
uniform float2 origin;
uniform float button;
uniform float corner;
uniform float cell;
uniform float progress;

float bayer2(float2 p) {
    p = mod(p, 2.0);
    return mod(2.0 * p.x + 3.0 * p.y, 4.0);
}

float threshold(float2 p) {
    return (4.0 * bayer2(p) + bayer2(floor(p * 0.5)) + 0.5) / 16.0;
}

float3 spectrum(float x) {
    return 0.5 + 0.5 * cos(6.28318 * (x + float3(0.0, 0.36, 0.64)));
}

float3 ramp(float x) {
    float3 color = mix(float3(1.0, 0.62, 0.16), float3(0.96, 0.24, 0.16), smoothstep(0.0, 0.22, x));
    color = mix(color, float3(0.90, 0.26, 0.58), smoothstep(0.22, 0.45, x));
    color = mix(color, float3(0.50, 0.26, 0.92), smoothstep(0.45, 0.72, x));
    return mix(color, float3(0.16, 0.38, 0.92), smoothstep(0.72, 1.0, x));
}

float dotMask(float2 offset, float radius) {
    return radius <= 0.0 ? 0.0 : 1.0 - smoothstep(radius - 0.75, radius + 0.75, length(offset));
}

half4 main(float2 position) {
    float reach = length(max(origin, size - origin));
    float width = reach * 0.34;
    float sweep = clamp((progress - 0.2) / 0.36, 0.0, 1.0);
    float front = (reach + 2.0 * width) * sweep * (1.6 - 0.6 * sweep) - width * 0.25;
    float charge = smoothstep(0.0, 0.18, progress);
    float settle = 1.0 - smoothstep(0.5, 0.8, progress);

    float2 away = position - origin;
    float d = length(away);
    float2 direction = away / max(d, 1.0);
    float ahead = smoothstep(-0.1 * width, 0.25 * width, d - front);
    float wake = (1.0 - ahead) * exp(-max(front - d, 0.0) / (1.3 * width)) * step(0.0001, sweep);

    float pull = (charge * ahead * exp(-d / (0.55 * reach)) + 0.9 * wake * settle) *
        smoothstep(button * 1.1, button * 2.8, d);
    float crest = ((front - d) / width - 0.3) / 0.42;
    float push = exp(-crest * crest) * settle * step(0.0001, sweep) *
        smoothstep(button * 1.1, button * 2.8, d);
    float2 shift = direction * (pull * 0.05 + push * 0.17) * size.x;
    float2 split = direction * (pull * 0.018 + push * 0.012) * size.x;
    float3 base = float3(
        content.eval(clamp(position - shift - split, float2(0.5), size - 0.5)).r,
        content.eval(clamp(position - shift, float2(0.5), size - 0.5)).g,
        content.eval(clamp(position - shift + split, float2(0.5), size - 0.5)).b);

    base *= 1.0 - 0.55 * push * crest;
    base += 0.10 * push * (1.0 - smoothstep(-0.9, 0.2, crest));

    float2 grid = floor(position / cell);
    float2 middle = (grid + 0.5) * cell;
    float2 offset = position - middle;
    float2 cellAway = middle - origin;
    float cellDistance = length(cellAway);
    float limit = threshold(grid);

    float press = charge * ahead * (1.0 - smoothstep(button, button * 1.12, d));
    if (press > 0.0) {
        float3 dotted = float3(content.eval(middle).rgb) * dotMask(offset, cell * 0.42);
        base = mix(base, dotted, press);
    }

    float behind = front - cellDistance;
    float ring = smoothstep(-0.3 * width, 0.05 * width, behind) *
        (1.0 - smoothstep(0.2 * width, 1.6 * width, behind)) * step(0.0001, sweep);
    float spark = charge * (1.0 - smoothstep(0.0, 0.3, sweep)) *
        exp(-max(cellDistance - button, 0.0) / (0.16 * reach)) *
        smoothstep(button, button * 1.3, cellDistance) * 0.6;

    float2 halfSize = size * 0.5;
    float2 q = abs(middle - halfSize) - halfSize + corner;
    float edge = corner - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);
    float arrived = smoothstep(0.0, 0.4 * width, behind);
    float fade = 1.0 - smoothstep(0.68, 1.0, progress);
    float angle = atan(cellAway.y, cellAway.x) / 6.28318;
    float patches = 0.5 + 0.5 * sin(angle * 37.69911 + progress * 5.0);
    float rim = arrived * fade * max(
        1.0 - smoothstep(0.9 * cell, 1.6 * cell, edge),
        0.85 * fade * patches * exp(-max(edge, 0.0) / (0.09 * size.x)));

    float3 ringColor = ramp(clamp(behind / (1.25 * width) + 0.12 * cellAway.x / size.x + 0.12, 0.0, 1.0));
    float3 rimColor = spectrum(angle * 2.0 + 0.15);
    float light = max(max(ring, spark), rim);
    float3 color = mix(rimColor, ringColor, clamp((ring + spark) / max(light, 0.001), 0.0, 1.0));
    color = mix(color, float3(1.0), 0.12);

    base *= 1.0 - 0.28 * ring;
    base += ringColor * ring * 0.07;
    float radius = cell * 0.62 * clamp(light * 1.5 - limit * 0.9, 0.0, 0.85);
    float opacity = mix(0.9, 0.6, clamp(ring / max(light, 0.001), 0.0, 1.0));
    base = mix(base, color, dotMask(offset, radius) * opacity);
    return half4(half3(clamp(base, 0.0, 1.0)), 1.0);
}
"""

internal class ApplyBurst {
    private val shader = RuntimeShader(BURST_SHADER)
    private val progress = Animatable(0f)

    var active by mutableStateOf(false)
        private set

    val chrome: Float
        get() = if (!active) 1f else maxOf(1f - progress.value / 0.12f, (progress.value - 0.8f) / 0.2f, 0f)

    fun start(scope: CoroutineScope, onEnd: () -> Unit): Job {
        active = true
        return scope.launch {
            try {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(BURST_MS, easing = LinearEasing))
            } finally {
                active = false
                onEnd()
            }
        }
    }

    fun effect(width: Float, height: Float, origin: Offset, button: Float, corner: Float):
        androidx.compose.ui.graphics.RenderEffect? {
        if (!active || width <= 0f || height <= 0f) return null
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("origin", origin.x, origin.y)
        shader.setFloatUniform("button", button)
        shader.setFloatUniform("corner", corner)
        shader.setFloatUniform("cell", width / CELLS_ACROSS)
        shader.setFloatUniform("progress", progress.value)
        return RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}
