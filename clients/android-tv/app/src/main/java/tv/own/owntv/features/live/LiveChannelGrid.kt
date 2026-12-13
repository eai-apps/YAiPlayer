// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.live

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Text
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.core.parser.XtEpgEntry
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.stage.StageFocus
import tv.own.owntv.ui.stage.StageSurface
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

/**
 * Owner 13.12 (п.195, п.199): like Televizo — the channel list can be shown as a list, tiles, a grid or posters.
 * Chosen from the «Вид» button in the Vizo theme; kept in the same preferences file as the theme itself.
 */
internal enum class LiveViewMode(val key: String, @StringRes val label: Int, val columns: Int) {
    LIST("list", CoreR.string.live_view_list, 1),
    TILE("tile", CoreR.string.live_view_tile, 3),
    GRID("grid", CoreR.string.live_view_grid, 6),
    POSTER("poster", CoreR.string.live_view_poster, 4),
    ;

    companion object {
        fun of(key: String?): LiveViewMode = entries.firstOrNull { it.key == key } ?: LIST
    }
}

internal object LiveViewPrefs {
    private const val FILE = "yai_shell_appearance"
    private const val KEY = "live_view"
    fun get(ctx: Context): LiveViewMode = LiveViewMode.of(ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null))
    fun set(ctx: Context, mode: LiveViewMode) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, mode.key).apply()
    }
}

/** From Slyx (13.12): the thin 3 px progress line of the programme on air; 0 when there is no guide for the channel. */
@Composable
private fun ProgrammeLine(entry: XtEpgEntry?, focused: Boolean, modifier: Modifier = Modifier) {
    val now = System.currentTimeMillis()
    val p = if (entry == null || entry.stopMs <= entry.startMs) 0f
    else ((now - entry.startMs).toFloat() / (entry.stopMs - entry.startMs)).coerceIn(0f, 1f)
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(2.mpx)
    androidx.compose.foundation.layout.Box(modifier.fillMaxWidth().height(3.mpx).clip(shape).background(androidx.compose.ui.graphics.Color.White.copy(alpha = if (focused) 0.25f else 0.12f))) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxHeight().fillMaxWidth(p).clip(shape).background(if (focused) StageColors.FxText else StageColors.Text.copy(alpha = 0.85f)))
    }
}

@Composable
internal fun LiveChannelGrid(
    channels: LazyPagingItems<ChannelEntity>,
    mode: LiveViewMode,
    nowProgrammes: Map<Long, XtEpgEntry>,
    nowTitles: Map<Long, String>,
    firstItemFocus: FocusRequester,
    onFocus: (ChannelEntity) -> Unit,
    onClick: (ChannelEntity) -> Unit,
    onLongClick: (ChannelEntity) -> Unit,
    onLeft: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyGridState()
    val cardHeight = when (mode) {
        LiveViewMode.TILE -> 110.mpx
        LiveViewMode.GRID -> 168.mpx
        else -> 232.mpx
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(mode.columns),
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.mpx, end = 8.mpx, top = 8.mpx, bottom = 24.mpx),
        horizontalArrangement = Arrangement.spacedBy(14.mpx),
        verticalArrangement = Arrangement.spacedBy(14.mpx),
    ) {
        items(count = channels.itemCount, key = channels.itemKey { it.id }) { index ->
            val channel = channels[index] ?: return@items
            val title = nowProgrammes[channel.id]?.title ?: nowTitles[channel.id]
            val name = ProviderTags.parse(channel.name).name
            val edge = Modifier.onPreviewKeyEvent { e ->
                // ◀ from the first column opens the categories, as from a list row.
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft && index % mode.columns == 0) { onLeft(); true } else false
            }
            StageSurface(
                onClick = { onClick(channel) },
                onLongClick = { onLongClick(channel) },
                radius = 22.mpx,
                focusStyle = StageFocus.FX,
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth().height(cardHeight)
                    .then(if (index == 0) Modifier.focusRequester(firstItemFocus) else Modifier)
                    .then(edge)
                    .onFocusChanged { if (it.hasFocus) onFocus(channel) },
            ) { focused ->
                when (mode) {
                    LiveViewMode.TILE -> Row(
                        Modifier.fillMaxSize().padding(horizontal = 14.mpx),
                        horizontalArrangement = Arrangement.spacedBy(14.mpx),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LivePlate(channel.displayLogoUrl, 84.mpx, 60.mpx, name = channel.name)
                        Column(Modifier.weight(1f)) {
                            Text(name, style = stageText(20, 700), color = if (focused) StageColors.FxText else StageColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (title != null) Text(title, style = stageText(15, 400), color = if (focused) StageColors.FxLine else StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (title != null) ProgrammeLine(nowProgrammes[channel.id], focused, Modifier.padding(top = 6.mpx))
                        }
                    }
                    LiveViewMode.GRID -> Column(
                        Modifier.fillMaxSize().padding(10.mpx),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.mpx, Alignment.CenterVertically),
                    ) {
                        LivePlate(channel.displayLogoUrl, 96.mpx, 72.mpx, name = channel.name)
                        Text(name, style = stageText(15, 600), color = if (focused) StageColors.FxText else StageColors.Text,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                    else -> Column(
                        Modifier.fillMaxSize().padding(14.mpx),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.mpx),
                    ) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            LivePlate(channel.displayLogoUrl, 168.mpx, 108.mpx, radius = 16.mpx, name = channel.name)
                        }
                        Text(name, style = stageText(19, 700), color = if (focused) StageColors.FxText else StageColors.Text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(title.orEmpty(), style = stageText(14, 400), color = if (focused) StageColors.FxLine else StageColors.Muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (title != null) ProgrammeLine(nowProgrammes[channel.id], focused)
                    }
                }
            }
        }
    }
    LaunchedEffect(mode) { runCatching { firstItemFocus.requestFocus() } }
}

/**
 * From Slyx `VizoCategoryGrid` (13.12, п.200): the Vizo theme's categories as a grid of tiles, 4 per row,
 * instead of the narrow sheet. The tile holds the name (2 lines) and the channel count in the corner.
 */
@Composable
internal fun VizoCategoryGrid(
    entries: List<LiveCategoryEntry>,
    selectedIndex: Int,
    focusRequester: FocusRequester,
    onSelect: (Int) -> Unit,
    onLongSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusAt = selectedIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 24.mpx),
        horizontalArrangement = Arrangement.spacedBy(14.mpx),
        verticalArrangement = Arrangement.spacedBy(14.mpx),
    ) {
        items(count = entries.size, key = { entries[it].item.key.hashCode() * 31 + it }) { index ->
            val e = entries[index]
            val chosen = index == selectedIndex
            StageSurface(
                onClick = { onSelect(index) },
                onLongClick = { onLongSelect(index) },
                radius = 18.mpx,
                focusStyle = StageFocus.FX,
                modifier = Modifier
                    .fillMaxWidth().height(120.mpx)
                    .then(if (index == focusAt) Modifier.focusRequester(focusRequester) else Modifier),
            ) { focused ->
                Row(Modifier.fillMaxSize().padding(18.mpx), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        ProviderTags.parse(e.label).name,
                        style = stageText(18, if (chosen) 700 else 500),
                        color = if (focused) StageColors.FxText else StageColors.Text,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (e.count != null) Text(
                        e.count.toString(), style = stageText(18, 500),
                        color = if (focused) StageColors.FxLine else StageColors.Muted,
                    )
                }
            }
        }
    }
}
