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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.lunaris.clockmaker.ClockDesign
import org.lunaris.clockmaker.ClockDesignAppearance
import org.lunaris.clockmaker.ClockDesignPositioning
import org.lunaris.clockmaker.ClockDesignView
import org.lunaris.clockmaker.ClockEffects
import org.lunaris.clockmaker.ClockPreviewGeometry
import org.lunaris.clockmaker.ClockViewTransform
import org.lunaris.lockstyles.ClockStyle
import org.lunaris.lockstyles.CustomClocks
import org.lunaris.lockstyles.GalleryWallpaper

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MakerClockLayer(style: ClockStyle, tuning: CustomClocks.Tuning, modifier: Modifier = Modifier,
    thumbnail: Boolean = false, dozing: Boolean = false, selectedId: String? = null, onSelect: ((String) -> Unit)? = null,
    onMove: ((String, Float, Float) -> Unit)? = null, onDragFinished: (() -> Unit)? = null,
    onPositioningChanged: ((ClockDesignPositioning) -> Unit)? = null,
    onBottomChanged: ((ClockPreviewBounds) -> Unit)? = null, wallpaper: GalleryWallpaper? = null,
    onPinchStart: (() -> Unit)? = null, onPinch: ((Float) -> Unit)? = null,
    onPinchEnd: (() -> Unit)? = null, homeScreen: Boolean = false) {
    val context = LocalContext.current
    val fallback = remember { ClockDesign() }
    val selectionColor = MaterialTheme.colorScheme.primary.toArgb()
    val geometry = CustomClocks.geometry(context, homeScreen)
    val needsWallpaper = style.design?.elements?.any {
        it.visible && (it.glass || (it.imageFill && it.image.isEmpty()))
    } == true
    val glass = rememberClockGlass(wallpaper, needsWallpaper,
        style.design?.elements?.filter { it.glass && it.visible }?.map { it.glassStyle.blurRadius }?.distinct().orEmpty(),
        homeScreen = homeScreen)
    val wantGlass = !dozing && style.design?.elements?.any { it.glass && it.visible } == true
    val startedDozing = remember { dozing }
    val hold = holdPreview(wantGlass && !startedDozing && wallpaper != null, glass != null, wallpaper)
    val shown by animateFloatAsState(
        if (hold) 0f else 1f,
        MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "glass_ready",
    )
    AndroidView(factory = { MakerPreview(it) }, modifier = modifier.fillMaxSize().alpha(shown), update = {
        it.onPinchStart = onPinchStart
        it.onPinch = onPinch
        it.onPinchEnd = onPinchEnd
        it.clock.setGlassPreview(glass, it.stage)
        it.thumbnail = thumbnail
        it.homeScreen = homeScreen
        it.geometry = geometry
        it.tuning = tuning
        it.clock.selectedId = selectedId
        it.clock.selectionColor = selectionColor
        it.clock.onSelect = onSelect
        it.onMove = onMove
        it.onPositioningChanged = onPositioningChanged
        it.onBottomChanged = onBottomChanged
        it.clock.onDragFinished = onDragFinished
        it.clock.animationsEnabled = !thumbnail && !dozing && tuning.opacity > 0
        val design = style.design ?: fallback
        if (it.clock.design != design) it.clock.setDesign(design)
        it.clock.setAppearance(ClockDesignAppearance(
            color = if (tuning.accent) context.getColor(android.R.color.system_accent1_100) else style.color ?: Color.WHITE,
            gradient = tuning.gradient, gradientStart = tuning.gradientStart, gradientEnd = tuning.gradientEnd,
            gradientAnchor = tuning.gradientAnchorY, gradientRadius = tuning.gradientRadius,
            weather = tuning.weather, weatherCondition = tuning.weatherCondition,
            dozing = dozing, aodAnimation = tuning.aodAnimation,
            digitAlignment = tuning.digitAlignment))
        it.setPreviewDozing(dozing)
        it.requestLayout()
    })
}

private class MakerPreview(context: Context) : ViewGroup(context) {
    val clock = ClockDesignView(context)
    var tuning = CustomClocks.Tuning()
    var thumbnail = false
    var homeScreen = false
    var geometry: ClockPreviewGeometry = CustomClocks.geometry(context)
    private var dozing = false
    private var aodProgress = 0f
    private var aodAnimator: ValueAnimator? = null
    private var initialized = false
    var onMove: ((String, Float, Float) -> Unit)? = null
    var onPositioningChanged: ((ClockDesignPositioning) -> Unit)? = null
    var onBottomChanged: ((ClockPreviewBounds) -> Unit)? = null
    var onPinchStart: (() -> Unit)? = null
    var onPinch: ((Float) -> Unit)? = null
    var onPinchEnd: (() -> Unit)? = null
    private var pinching = false
    private val pinch = TwoFingerPinch(context, { onPinchStart?.invoke() }, { onPinch?.invoke(it) },
        { onPinchEnd?.invoke() })
    private var positioning: ClockDesignPositioning? = null
    private var frame = CustomClocks.frame(context, tuning, ClockDesign.STYLE)

    fun setPreviewDozing(value: Boolean) {
        val target = if (value) 1f else 0f
        if (!initialized || !isAttachedToWindow || thumbnail || !tuning.aodAnimation) {
            initialized = true
            dozing = value
            aodAnimator?.cancel()
            aodAnimator = null
            aodProgress = target
            applyAodProgress()
            return
        }
        if (dozing == value) {
            applyAodProgress()
            return
        }
        dozing = value
        aodAnimator?.cancel()
        aodAnimator = ValueAnimator.ofFloat(aodProgress, target).apply {
            duration = if (value) ClockViewTransform.AOD_ANIM_OUT_MS else ClockViewTransform.AOD_ANIM_IN_MS
            interpolator = if (value) AccelerateInterpolator(1.5f) else DecelerateInterpolator(1.2f)
            addUpdateListener {
                aodProgress = it.animatedValue as Float
                applyAodProgress()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (aodAnimator === animation) aodAnimator = null
                }
            })
            start()
        }
    }

    private fun applyAodProgress() {
        val progress = if (tuning.aodAnimation) aodProgress else if (dozing) 1f else 0f
        clock.setAodProgress(progress)
        clock.scaleX = ClockViewTransform.renderScale(frame.scale, progress, tuning.aodAnimation)
        clock.scaleY = clock.scaleX
        clock.alpha = ClockViewTransform.alpha(tuning.opacity, progress)
        clock.setRenderEffect(if (tuning.shadowEnabled && progress < 1f) ClockEffects.shadow(tuning.shadowColor,
            (tuning.shadowOpacity * (1f - progress)).toInt(), tuning.shadowSoftness,
            resources.displayMetrics.density) else null)
        updatePositioning()
    }

    override fun onDetachedFromWindow() {
        aodAnimator?.cancel()
        aodAnimator = null
        initialized = false
        aodProgress = if (dozing) 1f else 0f
        applyAodProgress()
        super.onDetachedFromWindow()
    }

    val stage = object : ViewGroup(context) {
        init {
            clipChildren = false
            clipToPadding = false
            addView(clock)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            clock.measure(MeasureSpec.makeMeasureSpec(frame.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = clock.measuredWidth
            val h = clock.measuredHeight
            clock.layout(frame.side, frame.top, frame.side + w, frame.top + h)
            clock.pivotX = w / 2f
            clock.pivotY = clock.transformPivotY
            ClockViewTransform.applyClockTransform(clock, tuning.rotation,
                tuning.previewTiltX(homeScreen), tuning.previewTiltY(homeScreen))
            applyAodProgress()
        }
    }

    init {
        clipChildren = false
        clipToPadding = false
        addView(stage)
        clock.onMove = { id, x, y ->
            val position = positioning?.move(x, y) ?: (x to y)
            onMove?.invoke(id, position.first, position.second)
        }
    }

    private fun updatePositioning() {
        if (clock.width <= 0 || stage.width <= 0 || stage.height <= 0) return
        val matrix = Matrix(clock.matrix).apply {
            postTranslate(clock.left.toFloat(), clock.top.toFloat())
        }
        val placement = ClockDesignPositioning(clock.width, stage.width, stage.height, matrix)
        if (positioning != placement) {
            positioning = placement
            onPositioningChanged?.invoke(placement)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (aodAnimator?.isRunning == true) return false
        if (clock.onSelect == null) return super.dispatchTouchEvent(event)
        if (onPinch != null) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) pinching = false
            if (event.pointerCount >= 2 || pinching) {
                if (!pinching) {
                    pinching = true
                    val cancel = MotionEvent.obtain(event.downTime, event.eventTime, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                    try { clock.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                pinch.onTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    pinching = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                return true
            }
            pinch.onTouchEvent(event)
        }
        val matrix = Matrix()
        if (!ClockViewTransform.toAncestor(clock, this, matrix)) return false
        val inverse = Matrix()
        if (!matrix.invert(inverse)) return false
        val mapped = MotionEvent.obtain(event)
        return try {
            mapped.transform(inverse)
            clock.dispatchTouchEvent(mapped)
        } finally {
            mapped.recycle()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val h = MeasureSpec.getSize(heightMeasureSpec).coerceAtLeast(1)
        setMeasuredDimension(w, h)
        frame = CustomClocks.frame(context, tuning, ClockDesign.STYLE, homeScreen)
        stage.forceLayout()
        stage.measure(MeasureSpec.makeMeasureSpec(geometry.screenWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(geometry.screenHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        stage.layout(0, 0, stage.measuredWidth, stage.measuredHeight)
        val bounds = RectF(0f, 0f, clock.width.toFloat(), clock.layoutHeight.toFloat())
        val matrix = Matrix()
        ClockViewTransform.toAncestor(clock, stage, matrix)
        matrix.mapRect(bounds)
        if (thumbnail || onBottomChanged != null) {
            for (index in 0 until clock.childCount) {
                val child = clock.getChildAt(index)
                if (child.visibility != VISIBLE || child.alpha == 0f) continue
                val childBounds = RectF(0f, 0f, child.width.toFloat(), child.height.toFloat())
                if (!ClockViewTransform.toAncestor(child, stage, matrix)) continue
                matrix.mapRect(childBounds)
                bounds.union(childBounds)
            }
        }
        val scale = if (thumbnail) minOf(width / bounds.width().coerceAtLeast(1f),
            height / bounds.height().coerceAtLeast(1f)) * 0.9f else width / stage.width.toFloat()
        stage.pivotX = 0f
        stage.pivotY = 0f
        stage.scaleX = scale
        stage.scaleY = scale
        stage.translationX = if (thumbnail) width / 2f - bounds.centerX() * scale else 0f
        stage.translationY = if (thumbnail) height / 2f - bounds.centerY() * scale else 0f
        val layoutBottom = (frame.top + ClockViewTransform.layoutHeight(clock.width,
            clock.layoutHeight, clock.scaleX, clockMaker = true).coerceAtLeast(0)) * scale + stage.translationY
        onBottomChanged?.invoke(ClockPreviewBounds(layoutBottom, if (clock.alpha > 0f)
            maxOf(layoutBottom, bounds.bottom * scale + stage.translationY) else layoutBottom,
            visual = Rect(
                bounds.left * scale + stage.translationX, bounds.top * scale + stage.translationY,
                bounds.right * scale + stage.translationX, bounds.bottom * scale + stage.translationY),
            pivot = Offset(
                (clock.left + clock.pivotX) * scale + stage.translationX,
                (clock.top + clock.pivotY) * scale + stage.translationY)))
    }
}
