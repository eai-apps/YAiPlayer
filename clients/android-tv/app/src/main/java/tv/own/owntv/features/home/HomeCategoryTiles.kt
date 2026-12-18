// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.home

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.home.ChannelRail
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.ui.stage.StageStill
import tv.own.owntv.ui.stage.stageStillBack
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

/**
 * Owner 14.12 (п.214, п.222; 18.12, п.232–233): the channel categories on Home are cards of the same look as
 * «Продолжить просмотр» — a still with the category's name set large inside it and the channel count underneath —
 * laid out as a grid of five across that scrolls DOWN with the page, not as one row to the side. Only names and
 * numbers are drawn, so a 4,000-channel playlist no longer loads a logo and a programme for every card.
 * OK opens Live TV on the category, or — when [expandHere] is on (Settings → Home screen) — opens that
 * category's channels right under its row of tiles; OK on the same tile closes them again.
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
    expandHere: Boolean = false,
    loadChannels: suspend (Long) -> List<ChannelEntity> = { emptyList() },
    onPlayChannel: (Long, List<ChannelEntity>) -> Unit = { _, _ -> },
) {
    if (categories.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    // Turning the setting off while a category is open must not leave it open.
    val openId = if (expandHere) expanded else null
    val channels by produceState(emptyList<ChannelEntity>(), openId) {
        value = emptyList()
        value = openId?.let { loadChannels(it) }.orEmpty()
    }
    Column(modifier) {
        HomeRowHeader(title, small = categories.size.toString(), start = start)
        categories.chunked(TILES_PER_ROW).forEachIndexed { rowIndex, chunk ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(20.mpx),
                modifier = Modifier.padding(start = start, end = 64.mpx, bottom = 20.mpx).focusRestorer().focusGroup(),
            ) {
                chunk.forEachIndexed { col, rail ->
                    val name = ProviderTags.parse(rail.title).name.ifBlank { rail.title }
                    StageStill(
                        title = name,
                        line = if (rail.count > 0) pluralStringResource(R.plurals.content_live_channel_count, rail.count, rail.count) else null,
                        onClick = {
                            if (expandHere) expanded = if (expanded == rail.categoryId) null else rail.categoryId
                            else onOpenCategory(rail.categoryId)
                        },
                        width = 300.mpx,
                        height = 169.mpx,
                        titleSize = 19,
                        lineSize = 15,
                        modifier = Modifier
                            .then(if (rowIndex == 0 && col == 0 && firstItemFocusRequester != null) Modifier.focusRequester(firstItemFocusRequester) else Modifier)
                            .tracked(track = track)
                            .onFocusChanged { if (it.hasFocus) onFocus() },
                    ) {
                        CategoryArtwork(name, rail.categoryId)
                    }
                }
            }
            if (openId != null && chunk.any { it.categoryId == openId } && channels.isNotEmpty()) {
                channels.chunked(CHANNELS_PER_ROW).forEach { line ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(20.mpx),
                        modifier = Modifier.padding(start = start, end = 64.mpx, bottom = 16.mpx).focusGroup(),
                    ) {
                        line.forEach { channel ->
                            OnNowCard(
                                channel = channel,
                                programme = null,
                                now = 0L,
                                onClick = { onPlayChannel(channel.id, channels) },
                                modifier = Modifier.onFocusChanged { if (it.hasFocus) onFocus() },
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val TILES_PER_ROW = 5
private const val CHANNELS_PER_ROW = 4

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
