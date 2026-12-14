// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.home

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import tv.own.owntv.R
import tv.own.owntv.core.home.ChannelRail
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.ui.stage.StageStill
import tv.own.owntv.ui.stage.stageStillBack
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

/**
 * Owner 14.12 (п.214, п.222): the channel categories on Home are cards of the same size and look as «Продолжить
 * просмотр» — a 336 × 189 still with the category's name set large inside it and the channel count underneath.
 * Only names and numbers are drawn, so a 4,000-channel playlist no longer loads a logo and a programme for every
 * card of every category. OK opens Live TV on the category.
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
        HomeRowHeader(title, small = categories.size.toString(), start = start)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(20.mpx),
            contentPadding = PaddingValues(start = start, end = 64.mpx),
            modifier = Modifier.focusRestorer().focusGroup(),
        ) {
            itemsIndexed(categories, key = { _, rail -> rail.categoryId }) { index, rail ->
                val name = ProviderTags.parse(rail.title).name.ifBlank { rail.title }
                StageStill(
                    title = name,
                    line = if (rail.count > 0) pluralStringResource(R.plurals.content_live_channel_count, rail.count, rail.count) else null,
                    onClick = { onOpenCategory(rail.categoryId) },
                    width = 336.mpx,
                    height = 189.mpx,
                    titleSize = 19,
                    lineSize = 15,
                    modifier = Modifier
                        .then(if (index == 0 && firstItemFocusRequester != null) Modifier.focusRequester(firstItemFocusRequester) else Modifier)
                        .tracked(track = track)
                        .onFocusChanged { if (it.hasFocus) onFocus() },
                ) {
                    CategoryArtwork(name, rail.categoryId)
                }
            }
        }
    }
}

/** The still of a category card: a soft gradient (its hue follows the category, so neighbours differ) and the name. */
@Composable
private fun CategoryArtwork(name: String, categoryId: Long) {
    val hue = ((categoryId * 47L) % 360L).toFloat().let { if (it < 0f) it + 360f else it }
    val base = stageStillBack
    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color.hsv(hue, 0.55f, 0.46f), Color.hsv((hue + 40f) % 360f, 0.6f, 0.2f), base)),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name,
            style = stageText(32, 800),
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 22.mpx),
        )
    }
}
