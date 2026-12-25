/* SPDX-License-Identifier: Apache-2.0 */
package org.lunaris.lockstyles.settings.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.lunaris.lockscreenwidgets.LockscreenWidgetHostView
import org.lunaris.lockscreenwidgets.WidgetGridView
import org.lunaris.lockscreenwidgets.viewKey
import org.lunaris.lockscreenwidgets.R as WidgetR

@Composable
internal fun AppWidgetGrid(
    modifier: Modifier = Modifier,
    editing: Boolean = false,
    selectedId: Int = -1,
    onSelect: (Int) -> Unit = {},
    showBackdrop: Boolean = false,
    wallpaper: Bitmap? = null,
    wallpaperX: Float = 0f,
    wallpaperY: Float = 0f,
) {
    val state = LocalAppWidgets.current
    val snapshot = state.snapshot
    AndroidView(
        factory = { ScaledWidgetGrid(it, state) },
        modifier = modifier,
        update = {
            it.grid.editing = editing
            it.grid.selectedId = selectedId
            it.grid.onSelect = onSelect
            it.setBackdrop(showBackdrop, wallpaper, wallpaperX, wallpaperY)
            it.render(snapshot.getInt("gridWidth").takeIf { width -> width > 0 } ?: state.gridWidth)
        },
        onRelease = { it.release() },
    )
}

private class ScaledWidgetGrid(context: Context, private val state: AppWidgetState) : ViewGroup(context) {
    val grid = WidgetGridView(context)
    private val backdrop = WidgetBackdrop(context)
    private var sizingWidth = 1
    private var providerKeys = emptyMap<Int, String?>()
    private val hosts = mutableMapOf<Int, LockscreenWidgetHostView>()

    init {
        backdrop.visibility = INVISIBLE
        addView(backdrop)
        addView(grid)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun release() {
        hosts.forEach { (id, host) -> state.detach(id, host) }
        hosts.clear()
        grid.clearWidgets()
    }

    fun setBackdrop(visible: Boolean, wallpaper: Bitmap?, x: Float, y: Float) {
        backdrop.visibility = if (visible) VISIBLE else INVISIBLE
        if (backdrop.set(wallpaper, x, y)) hosts.values.forEach { it.setBlurSource(backdrop) }
    }

    fun render(width: Int) {
        sizingWidth = width.coerceAtLeast(1)
        val entries = state.entries
        val keys = entries.associate { it.id to state.info(it.id)?.viewKey() }
        if (keys != providerKeys) {
            release()
            providerKeys = keys
        }
        grid.setWidgets(entries) { entry ->
            val info = state.info(entry.id)
            if (info == null) TextView(context).apply { setText(WidgetR.string.app_widgets_unavailable) }
            else LockscreenWidgetHostView(context, RemoteViews.InteractionHandler { _, _, _ -> true }).apply {
                setBlurSource(backdrop)
                setAppWidget(entry.id, info)
                hosts[entry.id] = this
                state.attach(entry.id, this)
            }
        }
        hosts.values.forEach { it.setBackgroundStyle(state.blur, state.clearBackground) }
        requestLayout()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        if (grid.editing) super.dispatchTouchEvent(event) else false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        grid.measure(MeasureSpec.makeMeasureSpec(sizingWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val scale = width / sizingWidth.toFloat()
        setMeasuredDimension(width, resolveSize((grid.measuredHeight * scale).toInt(), heightMeasureSpec))
        backdrop.measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        backdrop.layout(0, 0, backdrop.measuredWidth, backdrop.measuredHeight)
        grid.layout(0, 0, grid.measuredWidth, grid.measuredHeight)
        grid.pivotX = 0f
        grid.pivotY = 0f
        grid.scaleX = width / sizingWidth.toFloat()
        grid.scaleY = grid.scaleX
    }
}

private class WidgetBackdrop(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val gradient = Paint()
    private var wallpaper: Bitmap? = null
    private var offsetX = 0f
    private var offsetY = 0f

    fun set(bitmap: Bitmap?, x: Float, y: Float): Boolean {
        if (wallpaper === bitmap && offsetX == x && offsetY == y) return false
        wallpaper = bitmap
        offsetX = x
        offsetY = y
        invalidate()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        gradient.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(0xFF29465B.toInt(), 0xFF4C3557.toInt(), 0xFF1E2635.toInt()), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = wallpaper
        if (bitmap != null && !bitmap.isRecycled) canvas.drawBitmap(bitmap, -offsetX, -offsetY, paint)
        else canvas.drawPaint(gradient)
    }
}
