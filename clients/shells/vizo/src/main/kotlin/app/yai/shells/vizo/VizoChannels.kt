/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * The channels of a category as a page of the Vizo home (owner 24.12, п.276–279): the same backdrop, header, glass and
 * neon as the categories. On a television the grid never scrolls by itself: every row has the same height, whole rows
 * fill the page, and the list moves by exactly one row when the cursor crosses its edge.
 */

/** One channel of the grid. [progress] is null without a guide. */
data class VizoChannel(val name: String, val programme: String? = null, val progress: Float? = null, val favorite: Boolean = false)

enum class VizoChannelView(internal val tvColumns: Int, internal val phoneColumns: Int, internal val tvHeight: Dp, internal val phoneHeight: Dp) {
    TILE(4, 2, 96.dp, 122.dp),
    GRID(6, 3, 104.dp, 112.dp),
    POSTER(5, 2, 138.dp, 160.dp),
}

class VizoHeaderAction(val icon: VizoIcon, val label: String, val selected: Boolean = false, val onClick: () -> Unit)

/** «←  Кино  52» and the page's tools: round buttons on a television, labelled ones under the title on a phone. */
@Composable
fun VizoChannelsHeader(
    title: String,
    count: String?,
    palette: VizoPalette,
    television: Boolean,
    backLabel: String,
    onBack: () -> Unit,
    actions: List<VizoHeaderAction>,
    modifier: Modifier = Modifier,
    /** The app's search field while it is open. */
    search: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (television) 12.dp else 10.dp),
        ) {
            VizoIconButton(VizoIcon.BACK, backLabel, palette, onBack)
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                VizoText(title, palette.text, Modifier.weight(1f, fill = false), size = if (television) 23 else 20, strong = true, font = palette.font, maxLines = 1)
                if (count != null) VizoText(count, palette.accent, size = if (television) 17 else 15, strong = true, font = palette.font, maxLines = 1)
            }
            if (television) {
                search?.invoke()
                actions.forEach { VizoIconButton(it.icon, it.label, palette, it.onClick, selected = it.selected) }
            }
        }
        if (!television) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                actions.forEach { VizoButton(it.label, palette, it.onClick, accent = it.selected, icon = it.icon, textSize = 14) }
            }
            if (search != null) Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) { search() }
        }
    }
}

/** Nothing here scrolls on its own: focus and size changes leave the page where it is. */
@OptIn(ExperimentalFoundationApi::class)
private val StillSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

private val GRID_GAP = 14.dp

/** Which row stands on top once [row] has to be on a page of [rows] rows that now starts at [first]. */
internal fun topRowFor(row: Int, first: Int, rows: Int): Int = when {
    row < first -> row
    row >= first + rows -> row - rows + 1
    else -> first
}

/** Where the cursor goes from [index]; null = it leaves the grid that way. */
internal fun gridStep(index: Int, count: Int, columns: Int, dx: Int, dy: Int): Int? = when {
    dx != 0 -> (index + dx).takeIf { it in 0 until count && it / columns == index / columns }
    dy < 0 -> (index - columns).takeIf { it >= 0 }
    // The last row may be shorter: its last tile takes the cursor.
    else -> if (index / columns >= (count - 1) / columns) null else (index + columns).coerceAtMost(count - 1)
}

/** What the held key is heading for: the next press counts from there, not from the tile still lit. */
private class GridCursor { var target: Int? = null; var job: Job? = null }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VizoChannelGrid(
    count: Int,
    key: (Int) -> Any,
    /** Null while the channel is being read: its place is kept, so nothing moves when it arrives. */
    channel: (Int) -> VizoChannel?,
    view: VizoChannelView,
    palette: VizoPalette,
    television: Boolean,
    state: LazyGridState,
    focusOf: (Int) -> FocusRequester,
    onFocus: (Int) -> Unit,
    onClick: (Int) -> Unit,
    onLongClick: (Int) -> Unit,
    /** ◀ from the first column. */
    onLeft: () -> Unit,
    logo: @Composable (index: Int, width: Dp, height: Dp) -> Unit,
    modifier: Modifier = Modifier,
    /** The channel that is playing. */
    selected: (Int) -> Boolean = { false },
) {
    val frames = LocalShellModes.current.frames
    val columns = if (television) view.tvColumns else view.phoneColumns
    val scope = rememberCoroutineScope()
    val cursor = remember { GridCursor() }
    val total by rememberUpdatedState(count)
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    BoxWithConstraints(modifier) {
        val top = if (television) 12.dp else 8.dp
        val bottom = if (television) 20.dp else 28.dp
        val room = maxHeight - top - bottom
        val rows = if (television) ((room + GRID_GAP) / (view.tvHeight + GRID_GAP)).toInt().coerceAtLeast(1) else 1
        val cell = if (television) ((room - GRID_GAP * (rows - 1)) / rows).coerceAtLeast(40.dp) else view.phoneHeight
        fun moveTo(to: Int) {
            cursor.target = to
            cursor.job?.cancel()
            cursor.job = scope.launch {
                val first = state.firstVisibleItemIndex / columns
                val want = topRowFor(to / columns, first, rows)
                if (want != first || state.firstVisibleItemScrollOffset > 2) state.scrollToItem(want * columns)
                for (attempt in 0 until 4) {
                    if (runCatching { focusOf(to).requestFocus() }.getOrDefault(false)) break
                    withFrameNanos { }
                }
                cursor.target = null
            }
        }
        val grid = @Composable {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = state,
                modifier = Modifier.fillMaxSize().then(if (television) Modifier.focusGroup() else Modifier),
                // A little more than the page holds, so the last row can also stand exactly at its place.
                contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = top, bottom = bottom + 4.dp),
                horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
                verticalArrangement = Arrangement.spacedBy(GRID_GAP),
            ) {
                items(count, key = key, contentType = { view }) { index ->
                    val keys = if (!television) Modifier else Modifier.onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val from = (cursor.target ?: index).coerceAtMost(total - 1)
                        when (e.key) {
                            Key.Menu -> { onLongClick(index); true }
                            Key.DirectionDown -> { gridStep(from, total, columns, 0, 1)?.let(::moveTo); true }
                            // ▲ from the first row: the header's buttons, by the ordinary search.
                            Key.DirectionUp -> gridStep(from, total, columns, 0, -1)?.let { moveTo(it); true } ?: false
                            Key.DirectionLeft, Key.DirectionRight -> {
                                val dx = if ((e.key == Key.DirectionRight) == ltr) 1 else -1
                                val to = gridStep(from, total, columns, dx, 0)
                                if (to != null) moveTo(to) else if (dx < 0 && from % columns == 0) onLeft()
                                true
                            }
                            else -> false
                        }
                    }
                    VizoChannelTile(
                        channel(index), view, palette, television, frames, selected(index),
                        { onClick(index) }, { onLongClick(index) },
                        Modifier.fillMaxWidth().height(cell).focusRequester(focusOf(index))
                            .onFocusChanged { if (it.hasFocus) onFocus(index) }.then(keys),
                    ) { w, h -> logo(index, w, h) }
                }
            }
        }
        if (television) CompositionLocalProvider(LocalBringIntoViewSpec provides StillSpec) { grid() } else grid()
    }
}

/** The home's glass tile with a channel in it: the logo and the name, the programme on air and its progress. */
@Composable
private fun VizoChannelTile(
    channel: VizoChannel?,
    view: VizoChannelView,
    palette: VizoPalette,
    television: Boolean,
    frame: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier,
    logo: @Composable (Dp, Dp) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    Box(
        modifier
            .vizoLift(lit)
            .vizoGlass(palette, 20.dp, lit = lit, selected = selected, frame = frame)
            .vizoClick(interaction, onClick, onLongClick)
            .padding(horizontal = 12.dp, vertical = if (television) 8.dp else 10.dp),
    ) {
        if (channel == null) return@Box
        val soft = if (lit) palette.text else palette.focus
        when (view) {
            VizoChannelView.TILE -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (television) logo(48.dp, 38.dp) else logo(50.dp, 40.dp)
                    VizoText(channel.name, palette.text, Modifier.weight(1f), size = if (television) 15 else 14, strong = true, font = palette.font)
                    if (channel.favorite) VizoGlyph(VizoIcon.HEART, soft, Modifier.size(13.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    VizoText(channel.programme.orEmpty(), soft, size = 12, font = palette.font)
                    if (channel.progress != null) VizoProgress(channel.progress, palette) else Spacer(Modifier.height(4.dp))
                }
            }
            else -> Column(
                Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            ) {
                if (view == VizoChannelView.GRID) logo(62.dp, 44.dp) else logo(104.dp, 66.dp)
                VizoText(channel.name, palette.text, size = if (view == VizoChannelView.GRID) 12 else 14, strong = true, font = palette.font,
                    maxLines = if (view == VizoChannelView.GRID) 2 else 1, centered = true)
                if (view == VizoChannelView.POSTER) {
                    VizoText(channel.programme.orEmpty(), soft, size = 12, font = palette.font, maxLines = 1)
                    if (channel.progress != null) VizoProgress(channel.progress, palette)
                }
            }
        }
    }
}
