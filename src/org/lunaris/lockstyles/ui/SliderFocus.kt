/*
 * Copyright (C) 2024-2026 Lunaris AOSP
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.lunaris.lockstyles.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

internal const val SLIDER_FOCUS_RELEASE_DELAY = 220L

@Stable
internal class SliderFocus {
    private var owner by mutableStateOf<Any?>(null)

    var target by mutableStateOf<LayoutCoordinates?>(null)
        private set
    var shape by mutableStateOf<Shape>(RectangleShape)
        private set
    internal var container: LayoutCoordinates? = null

    val active: Boolean get() = owner != null

    fun focus(key: Any, coordinates: LayoutCoordinates?, shape: Shape) {
        owner = key
        target = coordinates
        this.shape = shape
    }

    fun release(key: Any) {
        if (owner == key) owner = null
    }
}

internal val LocalSliderFocus = staticCompositionLocalOf<SliderFocus?> { null }

internal fun Modifier.sliderFocusMask(focus: SliderFocus, progress: () -> Float): Modifier = this
    .onGloballyPositioned { focus.container = it }
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val amount = progress().coerceIn(0f, 1f)
        if (amount <= 0f) return@drawWithContent
        val mask = Color.Black.copy(alpha = amount)
        val container = focus.container
        val target = focus.target
        val hole = if (container != null && target != null && container.isAttached && target.isAttached) {
            runCatching { container.localBoundingBoxOf(target, clipBounds = false) }.getOrNull()
        } else null
        if (hole == null || hole.isEmpty) {
            drawRect(mask, blendMode = BlendMode.DstOut)
        } else {
            val cutout = Path().apply {
                addOutline(focus.shape.createOutline(hole.size, layoutDirection, this@drawWithContent))
                translate(hole.topLeft)
            }
            clipPath(cutout, ClipOp.Difference) { drawRect(mask, blendMode = BlendMode.DstOut) }
        }
    }
