/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.lockstyles.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.lunaris.lockstyles.GalleryStore
import org.lunaris.lockstyles.LockScreen
import org.lunaris.lockstyles.R

private val WheelBackground = Color.Black
private val WheelButton = Color(0xFF292627)
private val WheelCheck = Color(0xFF5F5A3C)
private val ThumbnailCorner = 28.dp
private val SpinEasing = CubicBezierEasing(0.25f, 0.5f, 0.5f, 1f)

private const val LOOP_PAGES = 100_000
private const val SPIN_PAGES = 3
private const val SPIN_MS = 900
private const val EXPAND_MS = 670
private const val MAX_FLING_PAGES = 6
private const val DETAIL_DELAY_MS = 200L
private const val COVER_MS = 900L
private const val TAP_BEND_LIMIT = 0.5f
private const val CHECK_BEND_LIMIT = 0.2f
private const val FULL_BEND_SPEED = 3.3f
private const val BEND_LAG_SECONDS = 0.08f
private const val GAP_FRACTION = 0.054f
private const val CORNER_FRACTION = 0.105f
private const val CHECK_FRACTION = 0.13f
private const val CHECK_MARGIN = 0.075f

@Composable
internal fun WheelScreen(
    store: GalleryStore,
    version: Int,
    spin: Boolean,
    startExpanded: Boolean,
    focusId: String?,
    morph: CardMorph,
    onHome: (CardPose?) -> Unit,
    onApply: (LockScreen, Job) -> Unit,
    onCustomise: (LockScreen) -> Unit,
) {
    var changes by remember { mutableIntStateOf(0) }
    val burst = remember { ApplyBurst() }
    DisposableEffect(store) {
        val listener: () -> Unit = { if (!burst.active) changes++ }
        store.addListener(listener)
        onDispose { store.removeListener(listener) }
    }
    val lockScreens = remember(version, changes) { wheelEntries(store, focusId) }
    if (lockScreens.isEmpty()) {
        LaunchedEffect(Unit) { onHome(null) }
        Box(Modifier.fillMaxSize().background(WheelBackground))
        return
    }

    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val latest = rememberUpdatedState(lockScreens)
    val latestApply by rememberUpdatedState(onApply)
    val target = remember {
        val index = lockScreens.indexOfFirst { it.id == (focusId ?: store.currentId) }.coerceAtLeast(0)
        if (lockScreens.size > 1) loopStart(lockScreens.size) + index else 0
    }
    val spins = remember { spin && lockScreens.size > 1 }
    val pager = rememberPagerState(initialPage = if (spins) target + SPIN_PAGES else target) {
        if (latest.value.size > 1) LOOP_PAGES else 1
    }
    val warp = remember { WheelWarp() }
    val zoom = remember { Animatable(if (startExpanded) 1f else 0f) }
    val reveal = remember { Animatable(if (spins) 0f else 1f) }
    var bend by remember { mutableFloatStateOf(0f) }
    var arrived by remember { mutableStateOf(!spins) }
    val collapsed by remember { derivedStateOf { zoom.value == 0f } }
    val expanded by remember { derivedStateOf { zoom.value == 1f } }
    val revealed by remember { derivedStateOf { reveal.value > 0f } }
    var preloaded by remember { mutableStateOf(false) }
    var captures by remember { mutableIntStateOf(0) }
    var detailed by remember { mutableStateOf(false) }

    fun itemAt(page: Int): LockScreen? =
        latest.value.let { if (it.isEmpty()) null else it[page.mod(it.size)] }

    suspend fun animateZoom(to: Float) {
        val duration = (EXPAND_MS * abs(to - zoom.value)).toInt()
        zoom.animateTo(to, tween(duration, easing = LinearEasing))
    }

    fun isCentred(page: Int) =
        pager.currentPage == page && abs(pager.currentPageOffsetFraction) < 0.001f

    fun glideTo(page: Int) = scope.launch {
        pager.animateScrollToPage(page, animationSpec = spring(stiffness = 500f))
    }

    fun expandThen(page: Int, action: (() -> Unit)? = null) {
        if (morph.active) return
        scope.launch {
            if (pager.isScrollInProgress || !isCentred(page)) {
                repeat(2) { withFrameNanos { } }
                glideTo(page)
            }
            animateZoom(1f)
            if (!isCentred(page)) pager.scrollToPage(page)
            action?.invoke()
        }
    }

    fun applyWithBurst(lockScreen: LockScreen) {
        if (!burst.active) latestApply(lockScreen, burst.start(scope) { changes++ })
    }

    BackHandler(enabled = !collapsed && !morph.active && !burst.active) {
        scope.launch { animateZoom(0f) }
    }

    LaunchedEffect(version) {
        if (zoom.value > 0f) animateZoom(0f)
    }

    LaunchedEffect(lockScreens, arrived) {
        if (!arrived) return@LaunchedEffect
        LockScreenThumbnails.preload(context, lockScreens)
        preloaded = true
        captures++
    }
    LaunchedEffect(expanded) {
        if (expanded) delay(DETAIL_DELAY_MS)
        detailed = expanded
    }

    var focused by remember { mutableStateOf(itemAt(target)?.id) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { if (arrived) focused = itemAt(it)?.id }
    }
    val ids = remember(lockScreens) { lockScreens.map { it.id } }
    LaunchedEffect(ids) {
        if (!arrived) return@LaunchedEffect
        val looped = ids.size == 1 || pager.currentPage >= ids.size
        if (looped && itemAt(pager.currentPage)?.id == focused) return@LaunchedEffect
        val index = ids.indexOf(focused)
        if (index >= 0) pager.scrollToPage(if (ids.size > 1) loopStart(ids.size) + index else 0)
    }

    val idle = remember {
        { arrived && !pager.isScrollInProgress && zoom.value == 0f && !morph.active }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(WheelBackground)) {
        val fullWidth = maxWidth
        val fullHeight = maxHeight
        val cardWidth = fullWidth * WHEEL_CARD_FRACTION
        val cardHeight = fullHeight * WHEEL_CARD_FRACTION
        val gap = fullWidth * GAP_FRACTION
        val corner = with(density) { (fullWidth * CORNER_FRACTION).toPx() }
        val pitch = with(density) { cardHeight.roundToPx() + gap.roundToPx() }.toFloat()
        val height = constraints.maxHeight.toFloat()
        val checkSize = cardWidth * CHECK_FRACTION
        val checkMargin = cardWidth * CHECK_MARGIN
        val fullMargin = fullWidth * CHECK_MARGIN
        val navigationLift = with(density) {
            (WindowInsets.navigationBars.getBottom(this).toDp() + 8.dp - fullMargin)
                .coerceAtLeast(0.dp).toPx()
        }

        fun pose(): CardPose {
            val scale = warp.baseScale(zoom.value)
            val cardSize = Size(constraints.maxWidth * WHEEL_CARD_FRACTION * scale,
                height * WHEEL_CARD_FRACTION * scale)
            val page = pager.currentPage
            return CardPose(
                listOf(-1, 0, 1).map { side ->
                    val centre = Offset(constraints.maxWidth / 2f,
                        height / 2f + (side - pager.currentPageOffsetFraction) * pitch * scale)
                    CardSlot(
                        if (page + side in 0 until pager.pageCount) itemAt(page + side) else null,
                        Rect(Offset(centre.x - cardSize.width / 2f, centre.y - cardSize.height / 2f), cardSize),
                    )
                },
                CORNER_FRACTION / WHEEL_CARD_FRACTION * (1f - zoom.value),
            )
        }
        LaunchedEffect(Unit) { morph.arrive(pose()) }

        if (spins) LaunchedEffect(Unit) {
            try {
                loadSpin(context, lockScreens, target)
                scope.launch { reveal.animateTo(1f, tween(120)) }
                pager.animateScrollBy(-SPIN_PAGES * pitch, tween(SPIN_MS, easing = SpinEasing))
                pager.scrollToPage(target)
            } finally {
                arrived = true
                focused = itemAt(pager.currentPage)?.id
            }
        }

        LaunchedEffect(pager, pitch, height) {
            fun position() =
                (pager.currentPage + pager.currentPageOffsetFraction) * (pitch / height)
            snapshotFlow { pager.isScrollInProgress }.collectLatest { scrolling ->
                var previous = position()
                var previousTime = withFrameNanos { it }
                while (scrolling || bend > 0.002f) {
                    withFrameNanos { now ->
                        val seconds = (now - previousTime) / 1e9f
                        if (seconds > 0f) {
                            val here = position()
                            val speed = abs(here - previous) / seconds
                            val wanted = (speed / FULL_BEND_SPEED).coerceAtMost(WHEEL_MAX_BEND)
                            bend += (wanted - bend) * (1f - exp(-seconds / BEND_LAG_SECONDS))
                            previous = here
                            previousTime = now
                        }
                    }
                }
                bend = 0f
            }
        }

        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val inset = size.width * (CHECK_MARGIN + CHECK_FRACTION / 2f)
                renderEffect = burst.effect(size.width, size.height,
                    Offset(size.width - inset, size.height - inset - navigationLift),
                    size.width * CHECK_FRACTION / 2f, corner)
            }.graphicsLayer {
                clip = true
                alpha = if (morph.active) 0f else reveal.value
                renderEffect = warp.effect(size.width, size.height, bend, zoom.value)
            }.pointerInput(pager, pitch) {
                val cardWidthPx = size.width * WHEEL_CARD_FRACTION
                val cardHeightPx = size.height * WHEEL_CARD_FRACTION
                val checkArea = cardWidthPx * (CHECK_FRACTION + 2f * CHECK_MARGIN)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (!pager.isScrollInProgress || !collapsed || bend > TAP_BEND_LIMIT) return@awaitEachGesture
                    val heading = pager.targetPage
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var released: PointerInputChange? = null
                        while (released == null) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || event.changes.size > 1 ||
                                (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                            if (change.changedToUpIgnoreConsumed()) released = change
                        }
                        released
                    } ?: return@awaitEachGesture
                    val x = up.position.x - size.width / 2f
                    val y = (up.position.y - size.height / 2f) / (1f + 0.11f * bend)
                    if (abs(x) > cardWidthPx / 2f) return@awaitEachGesture
                    val scrolled = pager.currentPage + pager.currentPageOffsetFraction
                    val page = (scrolled + y / pitch).roundToInt()
                    if (page !in 0 until pager.pageCount) return@awaitEachGesture
                    up.consume()
                    val fromTop = y - (page - scrolled) * pitch + cardHeightPx / 2f
                    val onCheck = bend < CHECK_BEND_LIMIT &&
                        x > cardWidthPx / 2f - checkArea && fromTop > cardHeightPx - checkArea
                    when {
                        page != pager.currentPage && page != heading -> scope.launch {
                            repeat(2) { withFrameNanos { } }
                            glideTo(page)
                        }
                        onCheck -> expandThen(page) { itemAt(page)?.let(::applyWithBurst) }
                        else -> expandThen(page)
                    }
                }
            },
        ) {
            VerticalPager(
                state = pager,
                contentPadding = PaddingValues(vertical = (fullHeight - cardHeight) / 2),
                pageSize = PageSize.Fixed(cardHeight),
                pageSpacing = gap,
                beyondViewportPageCount = 1,
                horizontalAlignment = Alignment.CenterHorizontally,
                userScrollEnabled = collapsed && revealed && !morph.active,
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pager,
                    pagerSnapDistance = PagerSnapDistance.atMost(MAX_FLING_PAGES),
                    decayAnimationSpec = exponentialDecay(frictionMultiplier = 1.6f),
                    snapAnimationSpec = spring(Spring.DampingRatioNoBouncy, stiffness = 220f),
                ),
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val scale = warp.baseScale(zoom.value)
                    scaleX = scale
                    scaleY = scale
                },
            ) { page ->
                val lockScreen = itemAt(page) ?: return@VerticalPager
                val focusedPage = page == pager.currentPage
                val image = rememberThumbnail(lockScreen, captures)
                val uncaptured = remember(lockScreen) {
                    startExpanded && page == target && LockScreenThumbnails.latest(lockScreen) == null
                }
                val live = (detailed && expanded && focusedPage) || (uncaptured && image == null)
                val cover = remember(lockScreen) { Animatable(1f) }
                LaunchedEffect(live) {
                    cover.snapTo(1f)
                    if (live) {
                        delay(COVER_MS)
                        cover.animateTo(0f, tween(220))
                    }
                }
                val label = lockScreenTitle(lockScreen)
                Box(
                    Modifier
                        .size(cardWidth, cardHeight)
                        .graphicsLayer {
                            val closing = ((zoom.value - 0.75f) / 0.25f).coerceIn(0f, 1f)
                            val square = closing * closing * (3f - 2f * closing)
                            clip = true
                            shape = RoundedCornerShape(corner * (1f - square))
                        }
                        .semantics { contentDescription = label }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            when {
                                burst.active -> Unit
                                !collapsed -> scope.launch { animateZoom(0f) }
                                !arrived || morph.active -> Unit
                                page != pager.currentPage -> glideTo(page)
                                else -> expandThen(page)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if ((image == null && !live) || (focusedPage && !collapsed)) {
                        LockScreenWallpaper(lockScreen.wallpaper, Modifier.fillMaxSize(), live = false)
                    }
                    if (live) {
                        LockScreenCard(
                            wallpaper = lockScreen.wallpaper,
                            clock = lockScreen.dynamicClock?.takeIf { it.enabled }?.large
                                ?: lockScreen.clock,
                            dynamicClock = lockScreen.dynamicClock?.enabled == true,
                            extraInfo = lockScreen.extraInfo,
                            depthSubject = lockScreen.depthSubject,
                            presetSettings = lockScreen.settings,
                            live = true,
                            fixedTime = false,
                            corner = 0.dp,
                            modifier = Modifier
                                .requiredSize(fullWidth, fullHeight)
                                .graphicsLayer {
                                    scaleX = WHEEL_CARD_FRACTION
                                    scaleY = WHEEL_CARD_FRACTION
                                },
                        )
                    }
                    if (image != null) {
                        Image(image, null, Modifier.fillMaxSize().graphicsLayer {
                            alpha = if (live) cover.value else 1f
                        }, contentScale = ContentScale.FillBounds)
                    }
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .graphicsLayer {
                                val distance = abs(pager.currentPage - page +
                                    pager.currentPageOffsetFraction)
                                alpha = (1f - distance * 2.5f).coerceIn(0f, 1f) *
                                    (1f - bend * 4f).coerceIn(0f, 1f) * morph.chrome.value
                                translationY = -navigationLift * WHEEL_CARD_FRACTION * zoom.value
                            }
                            .clickable(
                                enabled = arrived && focusedPage,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { expandThen(page) { applyWithBurst(lockScreen) } }
                            .padding(checkMargin)
                            .size(checkSize)
                            .background(Color.White, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Check, stringResource(R.string.gallery_apply),
                            Modifier.size(checkSize * 0.5f), tint = WheelCheck)
                    }
                }
            }
        }

        if (preloaded) {
            val page = pager.settledPage
            val near = listOf(page, page - 1, page + 1).mapNotNull(::itemAt).distinct()
            ThumbnailCapturer(
                near = near,
                others = lockScreens - near.toSet(),
                width = cardWidth,
                height = cardHeight,
                corner = ThumbnailCorner,
                offscreenX = constraints.maxWidth * 2,
                idle = idle,
                onCaptured = { captures++ },
            )
        }

        Box(
            Modifier
                .statusBarsPadding()
                .padding(start = 12.dp, top = 8.dp)
                .graphicsLayer { alpha = burst.chrome }
                .size(44.dp)
                .clip(CircleShape)
                .drawBehind { drawCircle(WheelButton, alpha = 1f - 0.6f * zoom.value) }
                .clickable { onHome(pose()) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Home, stringResource(R.string.gallery_wheel_home),
                Modifier.size(22.dp), tint = Color.White)
        }

        if (!collapsed) Box(
            Modifier
                .align(Alignment.BottomStart)
                .graphicsLayer {
                    alpha = ((zoom.value - 0.85f) / 0.15f).coerceIn(0f, 1f) * burst.chrome
                    translationY = -navigationLift
                }
                .padding(fullMargin)
                .size(fullWidth * CHECK_FRACTION)
                .clip(CircleShape)
                .background(WheelButton.copy(alpha = 0.4f))
                .clickable(enabled = expanded) { itemAt(pager.currentPage)?.let(onCustomise) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Edit, stringResource(R.string.gallery_customise),
                Modifier.size(22.dp), tint = Color.White)
        }
    }
}

private fun wheelEntries(store: GalleryStore, focusId: String?): List<LockScreen> {
    val all = store.lockScreens
    val hidden = store.hiddenIds
    val current = store.currentId
    return all.filter { it.id !in hidden || it.id == current || it.id == focusId }.ifEmpty { all }
}

private suspend fun loadSpin(context: Context, lockScreens: List<LockScreen>, target: Int) {
    coroutineScope {
        (target - 1..target + SPIN_PAGES + 1)
            .map { lockScreens[it.mod(lockScreens.size)] }
            .distinct()
            .forEach { launch { LockScreenThumbnails.load(context, it) } }
    }
}

internal suspend fun warmWheel(context: Context, store: GalleryStore) {
    val lockScreens = wheelEntries(store, null)
    if (lockScreens.isEmpty()) return
    loadSpin(context, lockScreens,
        lockScreens.indexOfFirst { it.id == store.currentId }.coerceAtLeast(0))
}

private fun loopStart(count: Int): Int = LOOP_PAGES / 2 - (LOOP_PAGES / 2) % count
