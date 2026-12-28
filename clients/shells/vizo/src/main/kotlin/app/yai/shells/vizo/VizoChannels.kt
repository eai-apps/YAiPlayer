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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
    GRID(5, 3, 124.dp, 138.dp),
    POSTER(4, 2, 170.dp, 186.dp),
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
                actions.forEach { VizoIconButton(it.icon, it.label, palette, it.onClick, selected = it.selected, expand = true) }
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
                        channel(index), view, palette, television, cell, frames, selected(index),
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
    height: Dp,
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
        // Owner 24.12 (п.280–282): every view names the programme on air; the logo takes all the room the text leaves;
        // the plain system face, as in Televizo — the wide main font at this size smeared on his television.
        val small = view == VizoChannelView.GRID && !television
        val nameSize = when { view == VizoChannelView.POSTER -> 16; small -> 12; television -> 15; else -> 14 }
        val programmeSize = if (small) 11 else 13
        val nameLines = if (view == VizoChannelView.GRID && television || view == VizoChannelView.POSTER) 1 else 2
        @Composable fun Name(modifier: Modifier = Modifier, centered: Boolean = false) =
            VizoText(channel.name, palette.text, modifier, size = nameSize, maxLines = nameLines, centered = centered, weight = FontWeight.Medium)
        @Composable fun Programme(lines: Int, centered: Boolean = false) =
            VizoText(channel.programme.orEmpty(), soft, if (centered) Modifier.fillMaxWidth() else Modifier, size = programmeSize, maxLines = lines, centered = centered, weight = FontWeight.Normal)
        val line = @Composable { if (channel.progress != null) VizoProgress(channel.progress, palette) else Spacer(Modifier.height(4.dp)) }
        if (view == VizoChannelView.TILE) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LogoLight(palette, lit) { if (television) logo(52.dp, 40.dp) else logo(54.dp, 42.dp) }
                Name(Modifier.weight(1f))
                if (channel.favorite) VizoGlyph(VizoIcon.HEART, soft, Modifier.size(13.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) { Programme(if (television && height < 104.dp) 1 else 2); line() }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Text rows below: the name, the programme, the progress and the gaps between them.
            val text = (nameSize * 1.22f * nameLines + programmeSize * 1.22f + 4f + 14f).dp
            val tall = (height - text - (if (television) 16.dp else 20.dp)).coerceAtLeast(30.dp)
            LogoLight(palette, lit) { logo(if (small) tall * 1.5f else tall * 1.7f, tall) }
            Spacer(Modifier.height(5.dp))
            Name(Modifier.fillMaxWidth(), centered = true)
            Spacer(Modifier.weight(1f))
            Programme(1, centered = true)
            Spacer(Modifier.height(5.dp))
            line()
        }
        if (channel.favorite && view != VizoChannelView.TILE) VizoGlyph(VizoIcon.HEART, soft, Modifier.align(Alignment.TopEnd).size(13.dp))
    }
}

/** A soft light of the accent behind the logo, stronger under the cursor. */
@Composable
private fun LogoLight(palette: VizoPalette, lit: Boolean, logo: @Composable () -> Unit) = Box(
    Modifier.drawWithCache {
        val light = Brush.radialGradient(
            listOf(palette.accent.copy(alpha = if (lit) 0.55f else 0.26f), Color.Transparent),
            center = Offset(size.width / 2f, size.height / 2f), radius = size.maxDimension * 0.72f,
        )
        onDrawBehind { drawCircle(light, radius = size.maxDimension * 0.72f) }
    },
    contentAlignment = Alignment.Center,
) { logo() }

/** One category of the favourites with its channels. */
class VizoChannelSection(val title: String, val channels: List<Pair<Long, VizoChannel>>)

/**
 * Owner 28.12 (п.410, п.413): the favourites of the Vizo home, each channel under the heading of its own category.
 * The list is short, so an ordinary grid: headings across the whole width, the tiles of [view] under them.
 */
@Composable
fun VizoGroupedChannels(
    sections: List<VizoChannelSection>,
    view: VizoChannelView,
    /** A phone's «Список»: one channel in a row. */
    single: Boolean,
    palette: VizoPalette,
    television: Boolean,
    onClick: (Long) -> Unit,
    onLongClick: (Long) -> Unit,
    logo: @Composable (id: Long, width: Dp, height: Dp) -> Unit,
    modifier: Modifier = Modifier,
    /** Gets the cursor: the channel [target], else the first one. */
    first: FocusRequester? = null,
    target: Long? = null,
    /** ◀ from the first column. */
    onLeft: () -> Unit = {},
) {
    val frames = LocalShellModes.current.frames
    val columns = if (single) 1 else if (television) view.tvColumns else view.phoneColumns
    val cell = if (television) view.tvHeight else view.phoneHeight
    val ids = remember(sections) { sections.flatMap { s -> s.channels.map { it.first } } }
    val at = target?.takeIf { it in ids } ?: ids.firstOrNull()
    val state = rememberLazyGridState()
    LaunchedEffect(television, ids.isNotEmpty()) {
        if (!television || first == null || at == null) return@LaunchedEffect
        // Its place among the items: the headings count as well.
        var index = 0
        for (section in sections) {
            index++
            val inside = section.channels.indexOfFirst { it.first == at }
            if (inside >= 0) { index += inside; break }
            index += section.channels.size
        }
        state.scrollToItem((index - 1).coerceAtLeast(0))
        repeat(6) {
            withFrameNanos { }
            if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        modifier = modifier.then(if (television) Modifier.focusGroup() else Modifier),
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
        verticalArrangement = Arrangement.spacedBy(GRID_GAP),
    ) {
        sections.forEachIndexed { s, section ->
            item(key = "title$s", span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    VizoText(section.title, palette.text, Modifier.weight(1f, fill = false), size = if (television) 19 else 17, strong = true, font = palette.font, maxLines = 1)
                    VizoText(section.channels.size.toString(), palette.accent, size = if (television) 17 else 15, strong = true, font = palette.font, maxLines = 1)
                }
            }
            itemsIndexed(section.channels, key = { _, c -> "c${c.first}" }, contentType = { _, _ -> view }) { i, (id, channel) ->
                val keys = if (!television) Modifier else Modifier.onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        e.key == Key.Menu -> { onLongClick(id); true }
                        e.key == Key.DirectionLeft && i % columns == 0 -> { onLeft(); true }
                        else -> false
                    }
                }
                VizoChannelTile(
                    channel, view, palette, television, cell, frames, false, { onClick(id) }, { onLongClick(id) },
                    Modifier.fillMaxWidth().height(cell)
                        .then(if (first != null && id == at) Modifier.focusRequester(first) else Modifier).then(keys),
                ) { w, h -> logo(id, w, h) }
            }
        }
    }
}
