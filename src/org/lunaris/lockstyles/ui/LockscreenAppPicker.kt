/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.lunaris.lockstyles.LockscreenApps
import org.lunaris.lockstyles.R
import org.lunaris.lockstyles.settings.ui.components.squishable

internal data class LockscreenAppEntry(val app: LockscreenApps.App, val icon: ImageBitmap?)

internal fun LockscreenApps.entry(
    app: LockscreenApps.App,
    cache: MutableMap<String, ImageBitmap>? = null,
): LockscreenAppEntry {
    val icon = cache?.get(app.packageName) ?: icon(app)?.let {
        runCatching { it.toBitmap(ICON_PX, ICON_PX).asImageBitmap() }.getOrNull()
    }?.also { cache?.put(app.packageName, it) }
    return LockscreenAppEntry(app, icon)
}

private const val ICON_PX = 144

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LockscreenAppCard(
    entry: LockscreenAppEntry?,
    hasChoice: Boolean,
    onChange: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val fadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val scaleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = colors.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AnimatedContent(
                    targetState = entry,
                    transitionSpec = {
                        (fadeIn(fadeSpec) + scaleIn(scaleSpec, initialScale = 0.8f))
                            .togetherWith(fadeOut(fadeSpec))
                    },
                    contentKey = { it?.app?.packageName },
                    label = "lockscreen_app_icon",
                ) { current ->
                    AppIcon(current?.icon, Modifier.size(48.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.lockscreen_app_title),
                        style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text(entry?.app?.label ?: stringResource(R.string.lockscreen_app_none),
                        style = MaterialTheme.typography.titleMedium, color = colors.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ExpressiveButton(
                    stringResource(if (entry == null) R.string.lockscreen_app_choose else R.string.lockscreen_app_change),
                    onClick = onChange,
                    primary = entry == null,
                )
            }
            AnimatedVisibility(
                visible = hasChoice && entry == null,
                enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            ) {
                Notice(Icons.Rounded.Lock, stringResource(R.string.lockscreen_app_unavailable), colors.error)
            }
            Notice(Icons.Rounded.Lock, stringResource(R.string.lockscreen_app_summary), colors.primary)
            AnimatedVisibility(
                visible = entry?.app?.showsPrivateContent == true,
                enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                    fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            ) {
                Notice(Icons.Rounded.Visibility, stringResource(R.string.lockscreen_app_private_warning), colors.tertiary)
            }
        }
    }
}

@Composable
private fun Notice(icon: ImageVector, text: String, tint: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.size(18.dp).padding(top = 1.dp), tint = tint)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AppIcon(icon: ImageBitmap?, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (icon != null) {
            Image(icon, null, Modifier.matchParentSize())
        } else {
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.matchParentSize()) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Apps, null, Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LockscreenAppPickerSheet(
    apps: LockscreenApps,
    selected: String?,
    onDismiss: () -> Unit,
    onPick: (LockscreenAppEntry) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(apps) {
        apps.lockStateChanges().collect { refresh++ }
    }
    val iconCache = remember(apps) { ConcurrentHashMap<String, ImageBitmap>() }
    val entries by produceState<List<LockscreenAppEntry>?>(null, refresh) {
        value = withContext(Dispatchers.IO) {
            apps.candidates().map { apps.entry(it, iconCache) }
        }
    }
    LockStylesBottomSheet(onDismissRequest = onDismiss) {
        Text(stringResource(R.string.lockscreen_app_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 24.dp))
        Text(stringResource(R.string.lockscreen_app_summary),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text(stringResource(R.string.lockscreen_app_search)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        )
        val loaded = entries
        val search = query.trim()
        val visible = remember(loaded, search) {
            when {
                loaded == null -> emptyList()
                search.isEmpty() -> loaded
                else -> loaded.filter { it.app.label.contains(search, ignoreCase = true) }
            }
        }
        if (loaded == null) {
            Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                ExpressiveLoadingIndicator()
            }
        } else LazyColumn(
            state = rememberLazyListState(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (visible.isEmpty()) item(key = "empty") {
                Text(
                    stringResource(if (loaded.isEmpty()) R.string.lockscreen_app_empty else R.string.lockscreen_app_no_results),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp).animateItem(),
                )
            }
            items(visible, key = { it.app.packageName }) { entry ->
                AppRow(entry, entry.app.packageName == selected, { onPick(entry) }, Modifier.animateItem())
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AppRow(entry: LockscreenAppEntry, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val fadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val scaleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val interactions = remember { MutableInteractionSource() }
    val container by animateColorAsState(
        if (isSelected) colors.secondaryContainer else colors.surfaceContainerLow,
        MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "lockscreen_app_row",
    )
    Surface(
        onClick = onClick,
        interactionSource = interactions,
        shape = RoundedCornerShape(24.dp),
        color = container,
        modifier = modifier
            .fillMaxWidth()
            .squishable(interactions)
            .semantics {
                role = Role.RadioButton
                this.selected = isSelected
            },
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AppIcon(entry.icon, Modifier.size(44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entry.app.label, style = MaterialTheme.typography.titleMedium, color = colors.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (entry.app.showsPrivateContent) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.Visibility, null, Modifier.size(14.dp), tint = colors.tertiary)
                        Text(stringResource(R.string.lockscreen_app_private_badge),
                            style = MaterialTheme.typography.labelMedium, color = colors.tertiary)
                    }
                }
            }
            AnimatedVisibility(
                visible = isSelected,
                enter = scaleIn(scaleSpec) + fadeIn(fadeSpec),
                exit = scaleOut(scaleSpec) + fadeOut(fadeSpec),
            ) {
                Icon(Icons.Rounded.CheckCircle, null, Modifier.size(24.dp), tint = colors.primary)
            }
        }
    }
}
