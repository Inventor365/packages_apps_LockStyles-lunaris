/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package org.lunaris.lockstyles.ui

import android.content.Intent
import android.graphics.Bitmap
import android.icu.text.CompactDecimalFormat
import android.net.Uri
import android.text.format.Formatter
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.lunaris.lockstyles.R
import org.lunaris.lockstyles.SharedCatalogue
import org.lunaris.lockstyles.SharedCount
import org.lunaris.lockstyles.SharedDesign
import org.lunaris.lockstyles.SharedGallery
import org.lunaris.lockstyles.SharedStats
import org.lunaris.lockstyles.UnsupportedCatalogueException
import org.lunaris.lockstyles.settings.ui.components.squishable

private const val PREVIEW_ASPECT = 0.46f
private const val PREVIEW_RETRY_MS = 5_000L
private const val MAX_PREVIEW_RETRY_MS = 60_000L

private enum class SharedSort(val label: Int) {
    NEWEST(R.string.shared_sort_newest),
    DOWNLOADS(R.string.shared_sort_downloads),
    STARS(R.string.shared_sort_stars),
}

@Stable
internal class SharedGalleryState(val gallery: SharedGallery, private val scope: CoroutineScope) {
    enum class Failure { NETWORK, UNSUPPORTED }

    var catalogue by mutableStateOf<SharedCatalogue?>(null)
        private set
    private var loads = 0
    var failure by mutableStateOf<Failure?>(null)
        private set
    var added by mutableStateOf(emptyMap<String, String>())
        private set
    var stats by mutableStateOf(SharedStats.EMPTY)
        private set
    var starred by mutableStateOf(emptySet<String>())
        private set
    var addingId by mutableStateOf<String?>(null)
        private set
    var progress by mutableFloatStateOf(0f)
        private set

    suspend fun load() {
        loads++
        failure = null
        try {
            added = gallery.addedLockScreens()
            starred = gallery.starred()
            if (catalogue == null) {
                gallery.cachedStats()?.let { stats = it }
                catalogue = gallery.cached()
            }
            catalogue = gallery.refresh()
            loadStats()
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnsupportedCatalogueException) {
            catalogue = null
            failure = Failure.UNSUPPORTED
        } catch (e: Exception) {
            Log.w("SharedGallery", "Could not load the shared designs", e)
            failure = Failure.NETWORK
        } finally {
            loads--
        }
    }

    private suspend fun loadStats() {
        try {
            stats = gallery.refreshStats()
            gallery.sendCounts(stats.ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SharedGallery", "Could not load the downloads and stars", e)
        }
    }

    fun toggleStar(design: SharedDesign) {
        gallery.setStarred(design.id, design.id !in starred)
        starred = gallery.starred()
        scope.launch { gallery.sendCounts(stats.ids) }
    }

    fun retry() {
        if (loads == 0) scope.launch { load() }
    }

    fun add(design: SharedDesign, onFinished: (Boolean) -> Unit) {
        if (addingId != null) return
        addingId = design.id
        progress = 0f
        scope.launch {
            try {
                gallery.add(design) { progress = it }
                added = gallery.addedLockScreens()
                onFinished(true)
                scope.launch { gallery.sendCounts(stats.ids) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("SharedGallery", "Could not add ${design.id}", e)
                onFinished(false)
            } finally {
                addingId = null
            }
        }
    }
}

@Composable
internal fun SharedGalleryScreen(
    state: SharedGalleryState,
    canAdd: Boolean,
    onClose: () -> Unit,
    onView: (String) -> Unit,
) {
    val context = LocalContext.current
    val gallery = state.gallery
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(SharedSort.NEWEST) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    LaunchedEffect(state) { state.load() }
    DisposableEffect(gallery) { onDispose { gallery.releasePreviews() } }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(stringResource(R.string.shared_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    FilledTonalIconButton(
                        onClick = onClose,
                        shapes = IconButtonDefaults.shapes(),
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.gallery_back))
                    }
                },
                actions = {
                    FilledTonalIconButton(
                        onClick = { sharing = true },
                        shapes = IconButtonDefaults.shapes(),
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Icon(Icons.Rounded.IosShare, stringResource(R.string.shared_share), Modifier.size(20.dp))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = scroll,
            )
        },
    ) { padding ->
        val catalogue = state.catalogue
        val content = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
        when {
            catalogue == null && state.failure == null -> Box(content, contentAlignment = Alignment.Center) {
                ExpressiveLoadingIndicator()
            }
            catalogue == null && state.failure == SharedGalleryState.Failure.UNSUPPORTED -> SharedMessage(
                Icons.Rounded.SystemUpdate, stringResource(R.string.shared_unsupported_title),
                stringResource(R.string.shared_unsupported_summary), content)
            catalogue == null -> SharedMessage(Icons.Rounded.CloudOff,
                stringResource(R.string.shared_error_title), stringResource(R.string.shared_error_summary),
                content, stringResource(R.string.shared_retry), state::retry)
            catalogue.designs.isEmpty() && catalogue.unsupported > 0 -> SharedMessage(
                Icons.Rounded.SystemUpdate, stringResource(R.string.shared_unsupported_title),
                stringResource(R.string.shared_unsupported_summary), content)
            catalogue.designs.isEmpty() -> SharedMessage(Icons.Rounded.Explore,
                stringResource(R.string.shared_empty_title), stringResource(R.string.shared_empty_summary),
                content, stringResource(R.string.shared_share)) { sharing = true }
            else -> SharedDesignGrid(
                catalogue = catalogue,
                gallery = gallery,
                stats = state.stats,
                starred = state.starred,
                sort = sort,
                onSort = { sort = it },
                added = state.added.keys,
                offline = state.failure != null,
                query = query,
                category = category?.takeIf { id -> catalogue.categories.any { it.id == id } },
                onQuery = { query = it },
                onCategory = { category = it },
                onRetry = state::retry,
                onSelect = { selectedId = it.id },
                modifier = content,
            )
        }
    }

    state.catalogue?.designs?.firstOrNull { it.id == selectedId }?.let { design ->
        SharedDesignSheet(
            design = design,
            gallery = gallery,
            count = state.stats.of(design.id, design.id in state.starred),
            starred = design.id in state.starred,
            onStar = { state.toggleStar(design) },
            canAdd = canAdd,
            addedId = state.added[design.id],
            busy = state.addingId != null,
            progress = if (state.addingId == design.id) ({ state.progress }) else null,
            onDismiss = { selectedId = null },
            onAdd = {
                state.add(design) { success ->
                    Toast.makeText(context, if (success) R.string.shared_added else R.string.shared_add_error,
                        if (success) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                }
            },
            onView = onView,
        )
    }

    if (sharing) {
        AlertDialog(
            onDismissRequest = { sharing = false },
            shape = MaterialTheme.shapes.extraLarge,
            icon = { Icon(Icons.Rounded.IosShare, null) },
            title = { Text(stringResource(R.string.shared_share), textAlign = TextAlign.Center) },
            text = {
                Text(stringResource(R.string.shared_share_summary),
                    Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium)
            },
            confirmButton = {
                ExpressiveButton(stringResource(R.string.shared_share_continue), onClick = {
                    sharing = false
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SharedGallery.CONTRIBUTE_URL)))
                    }
                })
            },
            dismissButton = {
                TextButton(onClick = { sharing = false }) { Text(stringResource(R.string.gallery_cancel)) }
            },
        )
    }
}

@Composable
private fun SharedDesignGrid(
    catalogue: SharedCatalogue,
    gallery: SharedGallery,
    stats: SharedStats,
    starred: Set<String>,
    sort: SharedSort,
    onSort: (SharedSort) -> Unit,
    added: Set<String>,
    offline: Boolean,
    query: String,
    category: String?,
    onQuery: (String) -> Unit,
    onCategory: (String?) -> Unit,
    onRetry: () -> Unit,
    onSelect: (SharedDesign) -> Unit,
    modifier: Modifier = Modifier,
) {
    val designs = remember(catalogue, query, category, sort, stats, starred) {
        val matching = catalogue.designs.filter { (category == null || it.category == category) && it.matches(query) }
        fun count(design: SharedDesign) = stats.of(design.id, design.id in starred)
        when (sort) {
            SharedSort.NEWEST -> matching
            SharedSort.DOWNLOADS -> matching.sortedByDescending { count(it)?.downloads ?: 0L }
            SharedSort.STARS -> matching.sortedByDescending { count(it)?.stars ?: 0L }
        }
    }
    val fullWidth: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan =
        { GridItemSpan(maxLineSpan) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(148.dp),
        modifier = modifier,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "summary", span = fullWidth) {
            Text(stringResource(R.string.shared_summary),
                Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        }
        item(key = "search", span = fullWidth) { SharedSearchField(query, onQuery) }
        if (catalogue.categories.size > 1) {
            item(key = "categories", span = fullWidth) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(category == null, { onCategory(null) },
                            { Text(stringResource(R.string.shared_all)) }, shape = CircleShape)
                    }
                    items(catalogue.categories, key = { it.id }) { entry ->
                        FilterChip(category == entry.id,
                            { onCategory(if (category == entry.id) null else entry.id) },
                            { Text(entry.name) }, shape = CircleShape)
                    }
                }
            }
        }
        if (stats.ids.isNotEmpty()) {
            item(key = "sort", span = fullWidth) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SharedSort.entries, key = { it.name }) { entry ->
                        FilterChip(sort == entry, { onSort(entry) },
                            { Text(stringResource(entry.label)) }, shape = CircleShape)
                    }
                }
            }
        }
        if (offline) {
            item(key = "offline", span = fullWidth) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.CloudOff, null, Modifier.size(20.dp))
                        Text(stringResource(R.string.shared_offline), Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.shared_retry)) }
                    }
                }
            }
        }
        if (designs.isEmpty()) {
            item(key = "no_results", span = fullWidth) {
                Text(stringResource(R.string.shared_no_results), Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge)
            }
        }
        items(designs, key = { "design:${it.id}" }, contentType = { "design" }) { design ->
            SharedDesignCard(design, gallery, stats.of(design.id, design.id in starred), design.id in starred,
                design.id in added, { onSelect(design) }, Modifier.animateItem())
        }
        if (catalogue.unsupported > 0) {
            item(key = "unsupported", span = fullWidth) {
                Text(pluralStringResource(R.plurals.shared_hidden, catalogue.unsupported, catalogue.unsupported),
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SharedSearchField(query: String, onQuery: (String) -> Unit) {
    TextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.shared_search)) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = if (query.isEmpty()) null else {
            {
                IconButton(onClick = { onQuery("") }) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.shared_search_clear))
                }
            }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun compactNumber(value: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) {
        CompactDecimalFormat.getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT)
    }
    return format.format(value)
}

@Composable
private fun countText(plural: Int, value: Long): String =
    pluralStringResource(plural, value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), compactNumber(value))

@Composable
private fun SharedCountLabel(icon: ImageVector, value: Long, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, null, Modifier.size(16.dp), tint = tint)
        Text(compactNumber(value), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun SharedDesignCard(
    design: SharedDesign,
    gallery: SharedGallery,
    count: SharedCount?,
    starred: Boolean,
    added: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val title = if (design.author.isEmpty()) design.name
        else stringResource(R.string.shared_design_description, design.name, design.author)
    val label = if (count == null) title else stringResource(R.string.shared_counts_description, title,
        countText(R.plurals.shared_downloads, count.downloads), countText(R.plurals.shared_stars, count.stars))
    val addedLabel = stringResource(R.string.shared_design_added)
    Card(
        onClick = onClick,
        interactionSource = interactions,
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = modifier.squishable(interactions, scaleDown = 0.96f).semantics(mergeDescendants = true) {
            contentDescription = label
            if (added) stateDescription = addedLabel
        },
    ) {
        Box {
            SharedPreview(design, gallery, Modifier.padding(6.dp).fillMaxWidth().aspectRatio(PREVIEW_ASPECT)
                .clip(MaterialTheme.shapes.extraLarge))
            if (added) {
                Surface(
                    Modifier.align(Alignment.TopEnd).padding(16.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(Icons.Rounded.Check, null, Modifier.padding(5.dp).size(16.dp),
                        tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp)) {
            Text(design.name, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(design.author, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            if (count != null) {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SharedCountLabel(Icons.Rounded.Download, count.downloads, muted)
                    SharedCountLabel(if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder, count.stars,
                        if (starred) MaterialTheme.colorScheme.primary else muted)
                }
            }
        }
    }
}

@Composable
private fun SharedPreview(design: SharedDesign, gallery: SharedGallery, modifier: Modifier = Modifier) {
    val preview by produceState<Bitmap?>(gallery.loadedPreview(design), design.previewSha256) {
        var wait = PREVIEW_RETRY_MS
        while (value == null) {
            value = gallery.preview(design)
            if (value != null || wait > MAX_PREVIEW_RETRY_MS) break
            delay(wait)
            wait *= 2
        }
    }
    Crossfade(preview, modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "shared_preview") { shown ->
        if (shown != null) {
            val image = remember(shown) { shown.asImageBitmap() }
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun SharedDesignSheet(
    design: SharedDesign,
    gallery: SharedGallery,
    count: SharedCount?,
    starred: Boolean,
    onStar: () -> Unit,
    canAdd: Boolean,
    addedId: String?,
    busy: Boolean,
    progress: (() -> Float)?,
    onDismiss: () -> Unit,
    onAdd: () -> Unit,
    onView: (String) -> Unit,
) {
    val context = LocalContext.current
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LockStylesBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SharedPreview(design, gallery, Modifier.height(400.dp).aspectRatio(PREVIEW_ASPECT)
                .clip(MaterialTheme.shapes.extraLarge))
            Text(design.name, Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
            if (design.author.isNotEmpty()) {
                Text(stringResource(R.string.shared_author, design.author), Modifier.padding(top = 2.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge)
            }
            if (design.description.isNotEmpty()) {
                Text(design.description, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
            val kind = stringResource(if (design.kind == SharedDesign.Kind.CLOCK) R.string.shared_kind_clock
                else R.string.shared_kind_lock_screen)
            Text(listOf(kind, Formatter.formatShortFileSize(context, design.size), design.license)
                .filter { it.isNotEmpty() }.joinToString(" · "), Modifier.padding(top = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelLarge)
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (count != null) {
                    Text(countText(R.plurals.shared_downloads, count.downloads),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge)
                }
                val action = stringResource(if (starred) R.string.shared_starred else R.string.shared_star)
                FilterChip(
                    selected = starred,
                    onClick = onStar,
                    label = {
                        Text(if (count == null) action
                            else stringResource(R.string.shared_star_count, action, compactNumber(count.stars)))
                    },
                    leadingIcon = {
                        Icon(if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder, null, Modifier.size(18.dp))
                    },
                    shape = CircleShape,
                )
            }
            val note = when {
                addedId != null -> null
                !canAdd -> R.string.shared_unlock
                design.kind == SharedDesign.Kind.CLOCK -> R.string.shared_kind_clock_summary
                else -> null
            }
            if (note != null) {
                Text(stringResource(note), Modifier.padding(top = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium)
            }
            AnimatedContent(
                targetState = progress != null,
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                transitionSpec = { fadeIn(effects) togetherWith fadeOut(effects) },
                label = "shared_action",
            ) { adding ->
                if (adding) {
                    val amount by animateFloatAsState(progress?.invoke() ?: 1f, effects, label = "shared_progress")
                    Column(Modifier.fillMaxWidth().height(52.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
                        LinearWavyProgressIndicator({ amount }, Modifier.fillMaxWidth())
                        Text(stringResource(R.string.shared_adding), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge)
                    }
                } else if (addedId != null) {
                    ExpressiveButton(stringResource(R.string.shared_view), { onView(addedId) },
                        Modifier.fillMaxWidth(), primary = false, icon = Icons.Rounded.Check)
                } else {
                    ExpressiveButton(stringResource(R.string.shared_add), onAdd, Modifier.fillMaxWidth(),
                        enabled = canAdd && !busy, icon = Icons.Rounded.Add)
                }
            }
        }
    }
}

@Composable
private fun SharedMessage(
    icon: ImageVector,
    title: String,
    summary: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Surface(Modifier.size(96.dp), shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.primaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Text(title, Modifier.padding(top = 24.dp), color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
        Text(summary, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        if (action != null) {
            ExpressiveButton(action, onAction, Modifier.padding(top = 24.dp), primary = false)
        }
    }
}
