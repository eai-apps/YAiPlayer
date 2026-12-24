// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.mobile.ui.screens.live

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.interaction.collectIsPressedAsState
import app.yai.shells.vizo.vizoGlass
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.core.parser.XtEpgEntry
import tv.own.owntv.mobile.ui.components.ChannelLogoImage
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.StageIcon
import tv.own.owntv.mobile.ui.stage.stageAccent
import tv.own.owntv.mobile.ui.stage.stageText

/** From Slyx (13.12): the thin 3 dp progress line of the programme on air. */
@Composable
internal fun ProgrammeLine(entry: XtEpgEntry?, modifier: Modifier = Modifier) {
    val now = System.currentTimeMillis()
    val p = if (entry == null || entry.stopMs <= entry.startMs) 0f
    else ((now - entry.startMs).toFloat() / (entry.stopMs - entry.startMs)).coerceIn(0f, 1f)
    val shape = RoundedCornerShape(2.dp)
    val palette = LocalStagePalette.current
    Box(modifier.fillMaxWidth().height(3.dp).clip(shape).background(palette.text.copy(alpha = 0.12f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(p).clip(shape).background(stageAccent.accent))
    }
}

/** Owner 13.12 (п.195/199, phone parity): the channel list as a list, tiles, a grid or posters in the Vizo theme. */
internal enum class LiveViewMode(val key: String, @StringRes val label: Int, val columns: Int) {
    LIST("list", CoreR.string.live_view_list, 1),
    TILE("tile", CoreR.string.live_view_tile, 2),
    GRID("grid", CoreR.string.live_view_grid, 3),
    POSTER("poster", CoreR.string.live_view_poster, 2),
    ;

    companion object {
        fun of(key: String?): LiveViewMode = entries.firstOrNull { it.key == key } ?: LIST
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LiveChannelCard(
    channel: ChannelEntity,
    mode: LiveViewMode,
    now: XtEpgEntry?,
    current: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val palette = LocalStagePalette.current
    val name = androidx.compose.runtime.remember(channel.name) { ProviderTags.parse(channel.name).name }
    val glass = tv.own.owntv.mobile.ui.nav.mobileVizoPalette()
    val interaction = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState().value
    val height = when (mode) {
        LiveViewMode.TILE -> 112.dp
        LiveViewMode.GRID -> 104.dp
        else -> 150.dp
    }
    Box(
        Modifier.fillMaxWidth().height(height)
            .vizoGlass(glass, 16.dp, lit = pressed, selected = current, frame = app.yai.shells.vizo.LocalShellModes.current.frames)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick)
            .padding(8.dp),
    ) {
        when (mode) {
            // Owner 24.12 (п.264): the logo and the name on top, the programme on air under them — as on the TV.
            LiveViewMode.TILE -> Column(Modifier.fillMaxSize().padding(2.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(52.dp, 38.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        ChannelLogoImage(url = channel.displayLogoUrl, modifier = Modifier.fillMaxSize(), plateOn = palette.page,
                            fallback = { StageIcon(MobileIcons.LiveTv, 19.dp, palette.dim) })
                    }
                    Text(name, style = stageText(14f, 700), color = palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                Text(now?.title.orEmpty(), style = stageText(12f, 500), color = palette.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (now != null) ProgrammeLine(now)
            }
            LiveViewMode.GRID -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                Box(Modifier.size(64.dp, 46.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                    ChannelLogoImage(url = channel.displayLogoUrl, modifier = Modifier.fillMaxSize(), plateOn = palette.page,
                        fallback = { StageIcon(MobileIcons.LiveTv, 19.dp, palette.dim) })
                }
                Text(name, style = stageText(12f, 600), color = palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            else -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    ChannelLogoImage(url = channel.displayLogoUrl, modifier = Modifier.fillMaxSize(), plateOn = palette.page,
                        fallback = { StageIcon(MobileIcons.LiveTv, 19.dp, palette.dim) })
                }
                Text(name, style = stageText(14f, 700), color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now?.title.orEmpty(), style = stageText(12f, 400), color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (now != null) ProgrammeLine(now)
            }
        }
    }
}
