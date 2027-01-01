// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.home

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import tv.own.owntv.R
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.home.ChannelRail
import tv.own.owntv.core.home.GuideSliceState
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.StagePill
import tv.own.owntv.ui.stage.StageStill
import tv.own.owntv.ui.stage.stageStillBack
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

/**
 * Owner 14.12 (п.214, п.222; 18.12, п.232–233): the channel categories on Home are cards of the same look as
 * «Продолжить просмотр» — a still with the category's name set large inside it (31.12, п.471: only the channel count under it) —
 * laid out as a grid across the whole width (five, more on a wider layout) that scrolls DOWN with the page, not as one row to the side. Only names and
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
    loadGuide: suspend (List<ChannelEntity>) -> GuideSliceState = { GuideSliceState() },
    /** The quick switch beside the heading; the argument is whether the tap currently expands (then it goes to Live TV). */
    onToggleTap: (Boolean) -> Unit = {},
    onPlayChannel: (Long, List<ChannelEntity>) -> Unit = { _, _ -> },
    /** The focus reached the first line of tiles (or the switch above it): Home may show its top again. */
    onFirstLine: () -> Unit = {},
) {
    if (categories.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    // Turning the setting off while a category is open must not leave it open.
    val openId = if (expandHere) expanded else null
    var visibleLines by rememberSaveable(openId) { mutableStateOf(FIRST_LINES) }
    // One load per opened category: the channels and what is on now. Until it lands a placeholder of the
    // row's own height is drawn, so the tiles below do not jump while the focus is on a tile above.
    val opened by produceState<Pair<List<ChannelEntity>, GuideSliceState>?>(null, openId) {
        value = null
        value = openId?.let { id ->
            val list = loadChannels(id)
            list to loadGuide(list)
        }
    }
    // Owner 31.12 (п.470): on some TVs the layout is wider than the design, and fixed-width tiles left a gap at the
    // right. The tiles now share the real width; a layout with room for another one gets it.
    BoxWithConstraints(modifier) {
    val room = maxWidth - start - 64.mpx
    val columns = columnsIn(room, TILE_WIDTH.mpx, 20.mpx, TILES_PER_ROW)
    val tileWidth = (room - 20.mpx * (columns - 1)) / columns
    val channelColumns = columnsIn(room, CHANNEL_WIDTH.mpx, 16.mpx, CHANNELS_PER_ROW)
    val channelWidth = (room - 16.mpx * (channelColumns - 1)) / channelColumns
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HomeRowHeader(title, small = categories.size.toString(), start = start)
            // Owner 18.12: a small switch right here — what a tap on a category does — so it need not be hunted for in Settings.
            StagePill(
                text = androidx.compose.ui.res.stringResource(if (expandHere) R.string.home_category_tap_expand else R.string.home_category_tap_open),
                icon = if (expandHere) OwnTVIcon.EXPAND else OwnTVIcon.LIVE_TV,
                onClick = { onToggleTap(expandHere) },
                modifier = Modifier.padding(start = 24.mpx).onFocusChanged { if (it.hasFocus) { onFocus(); onFirstLine() } },
            )
        }
        categories.chunked(columns).forEachIndexed { rowIndex, chunk ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(20.mpx),
                modifier = Modifier.padding(start = start, end = 64.mpx, bottom = 20.mpx).focusRestorer().focusGroup(),
            ) {
                chunk.forEachIndexed { col, rail ->
                    val name = ProviderTags.parse(rail.title).name.ifBlank { rail.title }
                    StageStill(
                        title = null,
                        line = if (rail.count > 0) pluralStringResource(R.plurals.content_live_channel_count, rail.count, rail.count) else null,
                        onClick = {
                            if (expandHere) expanded = if (expanded == rail.categoryId) null else rail.categoryId
                            else onOpenCategory(rail.categoryId)
                        },
                        width = tileWidth,
                        height = tileWidth * 9f / 16f,
                        titleSize = 19,
                        lineSize = 15,
                        modifier = Modifier
                            .then(if (rowIndex == 0 && col == 0 && firstItemFocusRequester != null) Modifier.focusRequester(firstItemFocusRequester) else Modifier)
                            .tracked(track = track)
                            .onFocusChanged { if (it.hasFocus) { onFocus(); if (rowIndex == 0) onFirstLine() } },
                    ) {
                        CategoryArtwork(name, rail.categoryId, tileWidth)
                    }
                }
            }
            if (openId != null && chunk.any { it.categoryId == openId }) {
                val (list, guide) = opened ?: (emptyList<ChannelEntity>() to GuideSliceState())
                if (opened == null || list.isEmpty()) {
                    Spacer(Modifier.height(108.mpx + 16.mpx))
                } else {
                    // Owner 18.12: the channels go DOWN under the tile row, smaller cards, six across: three lines
                    // first, then «Загрузить ещё» adds three more (so the page never builds hundreds of cards at once)
                    // beside «Перейти в прямой эфир», which opens the category in Live TV.
                    val shown = list.take(visibleLines * channelColumns)
                    shown.chunked(channelColumns).forEach { line ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.mpx),
                            modifier = Modifier.padding(start = start, end = 64.mpx, bottom = 14.mpx).focusGroup(),
                        ) {
                            line.forEach { channel ->
                                OnNowCard(
                                    channel = channel,
                                    programme = guide.programmes[channel.id].orEmpty()
                                        .lastOrNull { guide.now in it.startMs until it.stopMs },
                                    now = guide.now,
                                    onClick = { onPlayChannel(channel.id, list) },
                                    width = channelWidth,
                                    height = 108.mpx,
                                    oneLine = true,
                                    modifier = Modifier.onFocusChanged { if (it.hasFocus) onFocus() },
                                )
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.mpx),
                        modifier = Modifier.padding(start = start, end = 64.mpx, bottom = 14.mpx).focusGroup(),
                    ) {
                        if (list.size > shown.size) StageStill(
                            title = androidx.compose.ui.res.stringResource(R.string.home_category_load_more),
                            line = pluralStringResource(R.plurals.content_live_channel_count, list.size - shown.size, list.size - shown.size),
                            onClick = { visibleLines += LINES_STEP },
                            width = channelWidth,
                            height = 108.mpx,
                            titleSize = 17,
                            lineSize = 13,
                            modifier = Modifier.onFocusChanged { if (it.hasFocus) onFocus() },
                        ) { ArtworkIcon(OwnTVIcon.ADD) }
                        StageStill(
                            title = androidx.compose.ui.res.stringResource(R.string.home_category_all_channels),
                            line = null,
                            onClick = { onOpenCategory(openId) },
                            width = channelWidth,
                            height = 108.mpx,
                            titleSize = 17,
                            lineSize = 13,
                            modifier = Modifier.onFocusChanged { if (it.hasFocus) onFocus() },
                        ) { ArtworkIcon(OwnTVIcon.LIVE_TV) }
                    }
                }
            }
        }
    }
    }
}

/** How many cards of at least [card] fit in [room], never fewer than the design's [least]. */
private fun columnsIn(room: Dp, card: Dp, gap: Dp, least: Int): Int =
    ((room + gap) / (card + gap)).toInt().coerceAtLeast(least)

private const val TILES_PER_ROW = 5
private const val TILE_WIDTH = 300
private const val CHANNELS_PER_ROW = 6
private const val CHANNEL_WIDTH = 246
private const val FIRST_LINES = 3
private const val LINES_STEP = 3

/** A plain still with one glyph in the middle: the «Загрузить ещё» and «Перейти в прямой эфир» tiles. */
@Composable
private fun ArtworkIcon(icon: OwnTVIcon) {
    Box(Modifier.fillMaxSize().background(stageStillBack), contentAlignment = Alignment.Center) {
        OwnTVIcon(icon, tint = Color.White, modifier = Modifier.size(46.mpx))
    }
}

/** The still of a category card: a soft gradient (its hue follows the category, so neighbours differ) and the name. */
@Composable
private fun CategoryArtwork(name: String, categoryId: Long, width: Dp) {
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
            style = fitLongestWord(name, stageText(32, 800), width - 44.mpx),
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 22.mpx),
        )
    }
}

/** [style], made smaller only as far as the longest word of [name] needs to stay on one line (owner 31.12: «Развлекательны-е»). */
@Composable
private fun fitLongestWord(name: String, style: TextStyle, room: Dp): TextStyle {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(name, style, room, density) {
        val longest = name.split(' ', '-').maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0
        val fit = with(density) { room.toPx() } * 0.97f
        if (longest <= fit) style else style.copy(fontSize = style.fontSize * (fit / longest).coerceAtLeast(0.45f))
    }
}
