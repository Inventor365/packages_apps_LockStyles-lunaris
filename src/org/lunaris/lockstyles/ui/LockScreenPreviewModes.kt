package org.lunaris.lockstyles.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.lunaris.clockmaker.DynamicClockSettings
import org.lunaris.lockstyles.CustomClocks
import org.lunaris.lockstyles.R
import org.lunaris.lockstyles.settings.AodAvatar
import org.lunaris.lockstyles.settings.Keys
import org.lunaris.lockstyles.settings.state
import org.lunaris.lockstyles.settings.ui.components.squishable

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PreviewModeToolbar(
    aod: Boolean,
    onToggleAod: () -> Unit,
    notifications: Boolean,
    onToggleNotifications: () -> Unit,
    showClockSize: Boolean,
    smallClock: Boolean,
    onSelectSmallClock: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val spatialSize = MaterialTheme.motionScheme.fastSpatialSpec<IntSize>()
    val effectsFloat = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val toggleColors = ToggleButtonDefaults.toggleButtonColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    )
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PreviewModeIconToggle(
                checked = aod,
                icon = Icons.Rounded.Bedtime,
                label = stringResource(R.string.gallery_preview_aod),
                onToggle = onToggleAod,
            )
            PreviewModeIconToggle(
                checked = notifications,
                icon = if (notifications) Icons.Rounded.NotificationsActive else Icons.Rounded.Notifications,
                label = stringResource(R.string.gallery_preview_notifications),
                onToggle = onToggleNotifications,
            )
            AnimatedVisibility(
                visible = showClockSize,
                enter = fadeIn(effectsFloat) + expandHorizontally(spatialSize),
                exit = fadeOut(effectsFloat) + shrinkHorizontally(spatialSize),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        Modifier
                            .padding(horizontal = 2.dp)
                            .width(1.dp)
                            .height(22.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    )
                    val labels = listOf(
                        stringResource(R.string.gallery_clock_large),
                        stringResource(R.string.gallery_clock_small),
                    )
                    val descriptions = listOf(
                        stringResource(R.string.extra_info_clock_large),
                        stringResource(R.string.extra_info_clock_small),
                    )
                    Row(
                        Modifier.selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    ) {
                        labels.forEachIndexed { index, label ->
                            val checked = (index == 1) == smallClock
                            ToggleButton(
                                checked = checked,
                                onCheckedChange = {
                                    if (!checked) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectSmallClock(index == 1)
                                    }
                                },
                                colors = toggleColors,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .semantics {
                                        contentDescription = descriptions[index]
                                        role = Role.RadioButton
                                        selected = checked
                                    },
                                shapes = if (index == 0) ButtonGroupDefaults.connectedLeadingButtonShapes()
                                else ButtonGroupDefaults.connectedTrailingButtonShapes(),
                            ) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PreviewModeRail(
    aod: Boolean,
    onToggleAod: () -> Unit,
    notifications: Boolean,
    onToggleNotifications: () -> Unit,
    showClockSize: Boolean,
    smallClock: Boolean,
    onSelectSmallClock: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(27.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(5.dp)) {
            PreviewModeIconToggle(aod, Icons.Rounded.Bedtime,
                stringResource(R.string.gallery_preview_aod), onToggleAod)
            PreviewModeIconToggle(notifications,
                if (notifications) Icons.Rounded.NotificationsActive else Icons.Rounded.Notifications,
                stringResource(R.string.gallery_preview_notifications), onToggleNotifications,
                Modifier.padding(top = 4.dp))
            AnimatedVisibility(showClockSize) {
                PreviewModeIconToggle(smallClock, Icons.Rounded.FormatSize,
                    stringResource(R.string.extra_info_clock_small), { onSelectSmallClock(!smallClock) },
                    Modifier.padding(top = 4.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PreviewModeIconToggle(
    checked: Boolean,
    icon: ImageVector,
    label: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    val spatialDp = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val effectsColor = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val interactions = remember { MutableInteractionSource() }
    val corner by animateDpAsState(if (checked) 14.dp else 22.dp, spatialDp, label = "preview_toggle_corner")
    val container by animateColorAsState(
        if (checked) colors.primaryContainer else colors.surfaceContainerHigh,
        effectsColor,
        label = "preview_toggle_container",
    )
    val tint by animateColorAsState(
        if (checked) colors.onPrimaryContainer else colors.onSurfaceVariant,
        effectsColor,
        label = "preview_toggle_tint",
    )
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onToggle()
        },
        shape = RoundedCornerShape(corner),
        color = container,
        interactionSource = interactions,
        modifier = modifier
            .size(44.dp)
            .squishable(interactions, scaleDown = 0.92f)
            .semantics {
                contentDescription = label
                toggleableState = ToggleableState(checked)
                role = Role.Switch
            },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = tint)
        }
    }
}

@Composable
internal fun AodAvatarPreviewLayer(
    active: Boolean,
    aodProgress: () -> Float,
    clockBottom: Float?,
) {
    val enabled by Keys.AOD_IMAGE.state()
    val path by Keys.AOD_IMAGE_URI.state()
    if (!enabled || path.isNullOrEmpty()) return
    var loadRequested by remember(path) { mutableStateOf(false) }
    if (active && !loadRequested) loadRequested = true
    val context = LocalContext.current
    val avatar by produceState<Bitmap?>(null, path, loadRequested) {
        if (!loadRequested) return@produceState
        value = withContext(Dispatchers.IO) {
            path?.let { runCatching { AodAvatar.decode(context, it, 256) }.getOrNull() }
        }
    }
    val bitmap = avatar ?: return
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val anchorPx = aodAvatarTopPx(constraints.maxHeight, clockBottom, with(density) { 28.dp.toPx() })
        val top = with(density) { anchorPx.toDp() }
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = top)
                .size(112.dp)
                .graphicsLayer {
                    val p = aodProgress().coerceIn(0f, 1f)
                    alpha = p
                    val s = 0.72f + 0.28f * p
                    scaleX = s
                    scaleY = s
                }
                .clip(CircleShape)
                .border(1.5.dp, Color.White.copy(alpha = 0.24f), CircleShape),
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

private fun aodAvatarTopPx(maxHeight: Int, clockBottom: Float?, gapPx: Float): Float =
    (clockBottom?.let { it + gapPx } ?: (maxHeight * 0.44f))
        .coerceIn(maxHeight * 0.34f, maxHeight * 0.62f)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SampleNotificationsLayer(
    visible: Boolean,
    aodProgress: () -> Float,
    clockBottom: Float?,
    contentBottom: Float?,
    hasCustomOrDynamicClock: Boolean,
) {
    val notificationsAboveClock by Keys.NOTIFICATIONS_ABOVE_CLOCK.state()
    val aodAvatarEnabled by Keys.AOD_IMAGE.state()
    val aodAvatarUri by Keys.AOD_IMAGE_URI.state()
    val hasAodAvatar = aodAvatarEnabled && !aodAvatarUri.isNullOrEmpty()
    val aboveClock = notificationsAboveClock && hasCustomOrDynamicClock
    val context = LocalContext.current
    val geometry = CustomClocks.geometry(context)
    val density = LocalDensity.current
    val duration = DynamicClockSettings.TRANSITION_DURATION.toInt()
    val fadeSpec = tween<Float>(duration, easing = FastOutSlowInEasing)
    val slideSpec = tween<IntOffset>(duration, easing = FastOutSlowInEasing)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(fadeSpec) + slideInVertically(slideSpec) { it / 12 },
        exit = fadeOut(fadeSpec) + slideOutVertically(slideSpec) { it / 12 },
        modifier = Modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val scale = constraints.maxWidth / geometry.screenWidth.toFloat()
            val gapPx = with(density) { 16.dp.toPx() } * scale
            val topPx = if (aboveClock) {
                constraints.maxHeight * 0.19f
            } else {
                val anchor = contentBottom ?: (constraints.maxHeight * 0.36f)
                (anchor + gapPx).coerceIn(constraints.maxHeight * 0.18f, constraints.maxHeight * 0.62f)
            }
            val topDp = with(density) { topPx.toDp() }
            val startPad = with(density) {
                (if (geometry.contentLeft > 0) geometry.contentLeft * scale else 16.dp.toPx() * scale).toDp()
            }
            val endPad = with(density) {
                val right = geometry.screenWidth - (geometry.contentLeft + geometry.contentWidth)
                (if (geometry.contentWidth > 0 && right >= 0) right * scale else 16.dp.toPx() * scale).toDp()
            }

            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(top = topDp, start = startPad, end = endPad)
                    .graphicsLayer {
                        val p = aodProgress().coerceIn(0f, 1f)
                        alpha = (1f - p * 1.4f).coerceIn(0f, 1f)
                        translationY = p * 12.dp.toPx()
                    },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SampleNotificationCard(
                    icon = Icons.Rounded.ChatBubble,
                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    appName = stringResource(R.string.gallery_preview_notif_first_app),
                    title = stringResource(R.string.gallery_preview_notif_first_title),
                    body = stringResource(R.string.gallery_preview_notif_first_body),
                    time = stringResource(R.string.gallery_preview_notif_first_time),
                )
                SampleNotificationCard(
                    icon = Icons.Rounded.Event,
                    iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    appName = stringResource(R.string.gallery_preview_notif_second_app),
                    title = stringResource(R.string.gallery_preview_notif_second_title),
                    body = stringResource(R.string.gallery_preview_notif_second_body),
                    time = stringResource(R.string.gallery_preview_notif_second_time),
                )
            }

            val aodTopPx = if (hasAodAvatar) {
                val avatarTop = aodAvatarTopPx(constraints.maxHeight, clockBottom, with(density) { 28.dp.toPx() })
                (avatarTop + with(density) { 132.dp.toPx() })
                    .coerceIn(constraints.maxHeight * 0.48f, constraints.maxHeight * 0.80f)
            } else {
                (clockBottom?.let { it + gapPx } ?: (constraints.maxHeight * 0.42f))
                    .coerceIn(constraints.maxHeight * 0.24f, constraints.maxHeight * 0.72f)
            }
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = with(density) { aodTopPx.toDp() })
                    .graphicsLayer {
                        val p = ((aodProgress() - 0.35f) / 0.65f).coerceIn(0f, 1f)
                        alpha = p
                        val s = 0.85f + 0.15f * p
                        scaleX = s
                        scaleY = s
                    },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AmbientNotificationBadge(Icons.Rounded.ChatBubble)
                AmbientNotificationBadge(Icons.Rounded.Event)
            }
        }
    }
}

@Composable
private fun SampleNotificationCard(
    icon: ImageVector,
    iconContainer: Color,
    iconTint: Color,
    appName: String,
    title: String,
    body: String,
    time: String,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(iconContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(18.dp), tint = iconTint)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        "· $appName · $time",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AmbientNotificationBadge(icon: ImageVector) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
            .background(Color.White.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = Color.White.copy(alpha = 0.85f))
    }
}
