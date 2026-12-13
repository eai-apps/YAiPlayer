// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.home

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import tv.own.owntv.core.home.ChannelRail
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.ui.stage.StageFocus
import tv.own.owntv.ui.stage.StageSurface
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

/**
 * Owner 14.12 (п.214): the channel categories on Home are tiles (two rows that scroll sideways), not a rail of
 * channel cards per category. A tile shows the name and how many channels it holds; OK opens Live TV on it.
 * Only names and numbers are drawn, so a 4,000-channel playlist no longer loads a logo and a programme for
 * every card of every category.
 */
@Composable
internal fun HomeCategoryTiles(
    title: String,
    categories: List<ChannelRail>,
    onOpenCategory: (Long) -> Unit,
    onFocus: () -> Unit,
    firstItemFocusRequester: FocusRequester?,
    start: Dp,
    track: (FocusRequester) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (categories.isEmpty()) return
    Column(modifier) {
        HomeRowHeader(title, small = null, start = start)
        LazyHorizontalGrid(
            rows = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(16.mpx),
            verticalArrangement = Arrangement.spacedBy(16.mpx),
            contentPadding = PaddingValues(start = start, end = 64.mpx),
            modifier = Modifier.fillMaxWidth().height(232.mpx).focusRestorer().focusGroup(),
        ) {
            items(count = categories.size, key = { categories[it].categoryId }) { index ->
                val rail = categories[index]
                StageSurface(
                    onClick = { onOpenCategory(rail.categoryId) },
                    radius = 18.mpx,
                    focusStyle = StageFocus.FX,
                    modifier = Modifier
                        .width(300.mpx).height(108.mpx)
                        .then(if (index == 0 && firstItemFocusRequester != null) Modifier.focusRequester(firstItemFocusRequester) else Modifier)
                        .tracked(track = track)
                        .onFocusChanged { if (it.hasFocus) onFocus() },
                ) { focused ->
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = 20.mpx, vertical = 16.mpx),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ProviderTags.parse(rail.title).name,
                            style = stageText(18, 600),
                            color = if (focused) StageColors.FxText else StageColors.Text,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (rail.count > 0) Text(
                            rail.count.toString(), style = stageText(16, 500),
                            color = if (focused) StageColors.FxLine else StageColors.Muted,
                            modifier = Modifier.padding(start = 12.mpx),
                        )
                    }
                }
            }
        }
    }
}
