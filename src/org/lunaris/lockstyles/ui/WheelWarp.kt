/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.lockstyles.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.ui.graphics.asComposeRenderEffect

internal const val WHEEL_CARD_FRACTION = 0.7f
internal const val WHEEL_MAX_BEND = 1.15f

private const val GROWTH = 1f / WHEEL_CARD_FRACTION - 1f
private const val LEAD = 0.31f
private const val TRAILING_WEIGHT = -0.05f

private const val WARP_SHADER = """
uniform shader content;
uniform float2 size;
uniform float bend;
uniform float progress;
uniform float growth;
uniform float lead;
uniform float baseScale;

half4 main(float2 position) {
    float2 centre = size * 0.5;
    float2 p = (position - centre) / centre;

    float right = 0.5 + 0.59 * p.x;
    float up = 0.5 - 0.59 * p.y;
    float weight = 0.22 * right + 0.22 * up + 0.56 * right * up;
    float x = clamp((progress - (1.0 - weight) * lead) / (1.0 - lead), 0.0, 1.0);
    float eased = x * x * x * (x * (x * 6.0 - 15.0) + 10.0);
    p *= baseScale / (1.0 + growth * eased);

    p.x /= 1.0 + bend * (0.265 * p.y * p.y - 0.17);
    p.y /= 1.0 + 0.11 * bend;

    return content.eval(centre + p * centre);
}
"""

internal class WheelWarp {
    private val shader = RuntimeShader(WARP_SHADER)

    fun baseScale(progress: Float): Float {
        val x = ((progress - (1f - TRAILING_WEIGHT) * LEAD) / (1f - LEAD)).coerceIn(0f, 1f)
        return 1f + GROWTH * (x * x * x * (x * (x * 6f - 15f) + 10f))
    }

    fun effect(width: Float, height: Float, bend: Float, progress: Float):
        androidx.compose.ui.graphics.RenderEffect? {
        if (width <= 0f || height <= 0f) return null
        if (bend == 0f && (progress <= 0f || progress >= 1f)) return null
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("bend", bend)
        shader.setFloatUniform("progress", progress)
        shader.setFloatUniform("growth", GROWTH)
        shader.setFloatUniform("lead", LEAD)
        shader.setFloatUniform("baseScale", baseScale(progress))
        return RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}
