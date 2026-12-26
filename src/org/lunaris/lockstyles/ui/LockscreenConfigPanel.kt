/*
 * Copyright (C) 2026 RisingOS (revived) Android Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.lunaris.lockstyles.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.lunaris.lockstyles.R

enum class CustomizerTab { WALLPAPER, CLOCK, SHORTCUTS, DEPTH, WIDGETS, AVATAR }

data class CustomizerTabSpec(val tab: CustomizerTab, val label: String)

private val DETENTS = floatArrayOf(0.34f, 0.5f, 0.88f)
private const val HALF_DETENT = 1
private const val FLING_PROJECTION = 0.12f
private const val MIN_PREVIEW_SCALE = 0.2f
private val PREVIEW_CORNER = 28.dp
private val PREVIEW_GAP = 16.dp

@Stable
internal class ConfigPanelState(
    private val scope: CoroutineScope,
    private val openSpec: AnimationSpec<Float>,
    private val closeSpec: AnimationSpec<Float>,
    private val imeInset: () -> Int,
) {
    private var containerHeight by mutableFloatStateOf(0f)
    private var animation: Job? = null
    private var visible = false

    var height by mutableFloatStateOf(0f)
        private set
    var detent by mutableIntStateOf(HALF_DETENT)
        private set

    val coversPreview: Boolean get() = detent == DETENTS.lastIndex
    val peekHeight: Float get() = detentHeight(0)

    val openness: Float
        get() = if (containerHeight > 0f) (height / peekHeight).coerceIn(0f, 1f) else 0f

    val occupiedHeight: Float
        get() = (height + imeInset() * openness)
            .coerceAtMost(maxOf(height, detentHeight(DETENTS.lastIndex)))

    private fun detentHeight(index: Int) = containerHeight * DETENTS[index]

    fun update(visible: Boolean, containerHeight: Float) {
        this.containerHeight = containerHeight
        this.visible = visible
        if (visible) {
            animateTo(detentHeight(detent), 0f, openSpec)
        } else {
            if (coversPreview) detent = HALF_DETENT
            animateTo(0f, 0f, closeSpec)
        }
    }

    fun moveToNextDetent() = moveTo((detent + 1) % DETENTS.size, 0f)

    fun dragBy(delta: Float): Float = dragBy(delta, 0f, detentHeight(DETENTS.lastIndex))

    fun dragByContent(delta: Float): Float = dragBy(delta, minOf(peekHeight, height),
        maxOf(detentHeight(maxOf(detent, HALF_DETENT)), height))

    private fun dragBy(delta: Float, min: Float, max: Float): Float {
        if (!visible) return 0f
        val before = height
        val next = (before - delta).coerceIn(min, max)
        if (next == before) return 0f
        animation?.cancel()
        height = next
        return before - next
    }

    fun settle(velocity: Float, dismissible: Boolean): Boolean {
        val projected = height - velocity * FLING_PROJECTION
        if (dismissible && projected < peekHeight / 2f) return false
        moveTo(DETENTS.indices.minBy { abs(detentHeight(it) - projected) }, -velocity)
        return true
    }

    private fun moveTo(index: Int, velocity: Float) {
        if (!visible) return
        detent = index
        animateTo(detentHeight(index), velocity, openSpec)
    }

    private fun animateTo(target: Float, velocity: Float, spec: AnimationSpec<Float>) {
        animation?.cancel()
        if (height == target) return
        animation = scope.launch {
            animate(height, target, velocity, spec) { value, _ -> height = value.coerceAtLeast(0f) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun rememberConfigPanelState(): ConfigPanelState {
    val scope = rememberCoroutineScope()
    val openSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val closeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    return remember(ime, density) {
        ConfigPanelState(scope, openSpec, closeSpec) { ime.getBottom(density) }
    }
}

internal fun Modifier.aboveConfigPanel(
    state: ConfigPanelState,
    topInset: () -> Int,
    outline: Color,
): Modifier {
    fun Density.previewScale(height: Float): Float {
        val inset = (topInset() + PREVIEW_GAP.toPx()) * state.openness
        return ((height - state.occupiedHeight - inset) / height).coerceIn(MIN_PREVIEW_SCALE, 1f)
    }
    return graphicsLayer {
        val open = state.openness
        if (open > 0f) {
            val scale = previewScale(size.height)
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0.5f, 0f)
            translationY = topInset() * open
            shape = RoundedCornerShape(PREVIEW_CORNER.toPx() * open / scale)
            clip = true
        }
    }.drawWithContent {
        drawContent()
        val open = state.openness
        if (open > 0f) {
            val scale = previewScale(size.height)
            drawRoundRect(outline, alpha = open,
                cornerRadius = CornerRadius(PREVIEW_CORNER.toPx() * open / scale),
                style = Stroke(2.dp.toPx() / scale))
        }
    }
}

private class PanelContentScroll(
    private val state: ConfigPanelState,
    private val onSettle: (Float) -> Unit,
) : NestedScrollConnection {
    private var moved = false

    private fun drag(delta: Float): Float =
        state.dragByContent(delta).also { if (it != 0f) moved = true }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y < 0f) Offset(0f, drag(available.y))
        else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        Offset(available.x,
            if (source == NestedScrollSource.UserInput && available.y > 0f) drag(available.y) else 0f)

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!moved) return Velocity.Zero
        moved = false
        onSettle(available.y)
        return Velocity(0f, available.y)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(available.x, 0f)
}

@Composable
internal fun LockscreenConfigPanel(
    state: ConfigPanelState,
    visible: Boolean,
    containerHeight: Int,
    tabs: List<CustomizerTabSpec>,
    selectedTab: CustomizerTab,
    onTabChange: (CustomizerTab) -> Unit,
    onDismiss: () -> Unit,
    selfScrolling: (CustomizerTab) -> Boolean = { false },
    content: @Composable (CustomizerTab) -> Unit,
) {
    LaunchedEffect(state, visible, containerHeight) { state.update(visible, containerHeight.toFloat()) }
    val shown by remember(state) { derivedStateOf { state.height > 0f } }
    if (!visible && !shown) return
    PanelSheet(state, tabs, selectedTab, onTabChange, onDismiss, selfScrolling, content)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PanelSheet(
    state: ConfigPanelState,
    tabs: List<CustomizerTabSpec>,
    selectedTab: CustomizerTab,
    onTabChange: (CustomizerTab) -> Unit,
    onDismiss: () -> Unit,
    selfScrolling: (CustomizerTab) -> Boolean,
    content: @Composable (CustomizerTab) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val latestTab by rememberUpdatedState(selectedTab)
    val latestTabChange by rememberUpdatedState(onTabChange)
    val index = tabs.indexOfFirst { it.tab == selectedTab }
    val pager = remember { PagerState(currentPage = index) { tabs.size } }

    val pill = remember { Animatable(index.toFloat()) }
    var jumping by remember { mutableStateOf(false) }
    val pagerPosition = { pager.currentPage + pager.currentPageOffsetFraction }
    LaunchedEffect(index) {
        if (pager.targetPage == index) return@LaunchedEffect
        pill.snapTo(pagerPosition())
        jumping = true
        try {
            coroutineScope {
                launch { pill.animateTo(index.toFloat(), spatial) }
                pager.animateScrollToPage(index)
            }
        } finally {
            jumping = false
        }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.targetPage }.collect { page ->
            val tab = tabs[page].tab
            if (tab != latestTab) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                latestTabChange(tab)
            }
        }
    }

    fun settle(velocity: Float, dismissible: Boolean) {
        val before = state.detent
        if (!state.settle(velocity, dismissible)) onDismiss()
        else if (state.detent != before) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    var dragging by remember { mutableStateOf(false) }
    val dragState = rememberDraggableState { state.dragBy(it) }
    val contentScroll = remember(state) { PanelContentScroll(state) { settle(it, dismissible = false) } }

    Surface(
        modifier = Modifier.fillMaxSize().layout { measurable, constraints ->
            val height = state.occupiedHeight.roundToInt()
            val measured = maxOf(height, state.peekHeight.roundToInt()).coerceAtMost(constraints.maxHeight)
            val placeable = measurable.measure(constraints.copy(minHeight = measured, maxHeight = measured))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.place(0, constraints.maxHeight - height)
            }
        },
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, Brush.verticalGradient(
            listOf(colors.outlineVariant.copy(alpha = 0.5f), Color.Transparent))),
        shadowElevation = 16.dp,
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
            Column(
                Modifier.draggable(
                    dragState,
                    Orientation.Vertical,
                    onDragStarted = { dragging = true },
                    onDragStopped = { velocity ->
                        dragging = false
                        settle(velocity, dismissible = true)
                    },
                ),
            ) {
                PanelHandle(dragging) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    state.moveToNextDetent()
                }
                PillTabRow(
                    tabs = tabs,
                    selected = index,
                    position = { if (jumping) pill.value else pagerPosition() },
                    onSelect = {
                        if (it != index) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTabChange(tabs[it].tab)
                        }
                    },
                )
            }
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().weight(1f),
                key = { tabs[it].tab },
                verticalAlignment = Alignment.Top,
            ) { page ->
                val tab = tabs[page].tab
                Box(Modifier.fillMaxSize().nestedScroll(contentScroll)) {
                    if (selfScrolling(tab)) {
                        content(tab)
                    } else {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) { content(tab) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PanelHandle(dragging: Boolean, onClick: () -> Unit) {
    val grab by animateFloatAsState(if (dragging) 1f else 0f,
        MaterialTheme.motionScheme.fastSpatialSpec(), label = "grab")
    val resize = stringResource(R.string.gallery_panel_resize)
    Box(
        Modifier.fillMaxWidth().height(32.dp)
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = resize },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.width((44 + 20 * grab).dp).height(4.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = (0.35f + 0.35f * grab).coerceIn(0f, 1f)), CircleShape)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PillTabRow(
    tabs: List<CustomizerTabSpec>,
    selected: Int,
    position: () -> Float,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelLarge
    val bounds = remember(tabs.size) {
        mutableStateListOf<Rect>().apply { repeat(tabs.size) { add(Rect.Zero) } }
    }
    val requesters = remember(tabs.size) { List(tabs.size) { BringIntoViewRequester() } }
    val neighbourPeek = with(LocalDensity.current) { 72.dp.toPx() }
    LaunchedEffect(selected) {
        val tab = snapshotFlow { bounds[selected] }.first { !it.isEmpty }
        requesters[selected].bringIntoView(
            Rect(-neighbourPeek, 0f, tab.width + neighbourPeek, tab.height))
    }
    Surface(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
    ) {
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(4.dp)) {
            Row(
                Modifier.selectableGroup().drawBehind {
                    val current = position().coerceIn(0f, tabs.lastIndex.toFloat())
                    val from = current.toInt()
                    val to = minOf(from + 1, tabs.lastIndex)
                    val rect = lerp(bounds[from], bounds[to], current - from)
                    drawRoundRect(colors.primary, rect.topLeft, rect.size, CornerRadius(rect.height / 2f))
                },
            ) {
                tabs.forEachIndexed { index, spec ->
                    Box(
                        Modifier
                            .onPlaced {
                                val placed = it.boundsInParent()
                                if (bounds[index] != placed) bounds[index] = placed
                            }
                            .bringIntoViewRequester(requesters[index])
                            .clip(CircleShape)
                            .selectable(index == selected, role = Role.Tab, onClick = { onSelect(index) })
                            .height(44.dp)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            spec.label,
                            style = style,
                            maxLines = 1,
                            color = ColorProducer {
                                lerp(colors.onSurfaceVariant, colors.onPrimary,
                                    (1f - abs(position() - index)).coerceIn(0f, 1f))
                            },
                        )
                    }
                }
            }
        }
    }
}
