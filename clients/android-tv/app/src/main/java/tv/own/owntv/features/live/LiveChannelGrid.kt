// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.live

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import app.yai.shells.vizo.VizoChannelView
import app.yai.shells.vizo.vizoGlass
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.stage.StageFocus
import tv.own.owntv.ui.stage.StageSurface
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

/**
 * Owner 13.12 (п.195, п.199): like Televizo — the channel list can be shown as a list, tiles, a grid or posters.
 * Chosen from the «Вид» button in the Vizo theme; kept by the theme (ShellModes.liveView).
 * Tiles, grid and posters are drawn by the theme (VizoChannels.kt) as a page of its home; the list keeps its preview.
 */
internal enum class LiveViewMode(val key: String, @StringRes val label: Int, val page: VizoChannelView?) {
    LIST("list", CoreR.string.live_view_list, null),
    TILE("tile", CoreR.string.live_view_tile, VizoChannelView.TILE),
    GRID("grid", CoreR.string.live_view_grid, VizoChannelView.GRID),
    POSTER("poster", CoreR.string.live_view_poster, VizoChannelView.POSTER),
    ;

    companion object {
        fun of(key: String?): LiveViewMode = entries.firstOrNull { it.key == key } ?: LIST
    }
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
    val glass = tv.own.owntv.features.shell.tvVizoPalette()
    val frames = app.yai.shells.vizo.LocalShellModes.current.frames
    val focusAt = selectedIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = modifier,
        state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(initialFirstVisibleItemIndex = focusAt),
        contentPadding = PaddingValues(start = 18.mpx, end = 18.mpx, top = 20.mpx, bottom = 40.mpx),
        horizontalArrangement = Arrangement.spacedBy(20.mpx),
        verticalArrangement = Arrangement.spacedBy(20.mpx),
    ) {
        items(count = entries.size, key = { entries[it].item.key.hashCode() * 31 + it }) { index ->
            val e = entries[index]
            val chosen = index == selectedIndex
            StageSurface(
                onClick = { onSelect(index) },
                onLongClick = { onLongSelect(index) },
                radius = 22.mpx,
                focusStyle = StageFocus.FX,
                idle = Modifier.vizoGlass(glass, 22.mpx, selected = chosen, frame = frames),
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
