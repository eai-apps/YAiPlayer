/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.R as ShellR
import app.yai.shells.vizo.VizoButton
import app.yai.shells.vizo.VizoIcon
import app.yai.shells.vizo.VizoIconButton
import app.yai.shells.vizo.VizoPalette
import app.yai.shells.vizo.VizoProgress
import app.yai.shells.vizo.VizoText
import app.yai.shells.vizo.vizoGlass

/** What is on, ready to show; [progress] and [left] only for the programme on air. */
class MateNow(val title: String, val time: String?, val left: String?, val progress: Float?, val plot: String?)

/**
 * Owner 24.12 (п.249): what stands under Mate's picture, where there was nothing: the channel and its programme on
 * glass, the buttons for it, and the channels watched last — one press back to any of them.
 */
@Composable
fun MateNowPane(
    palette: VizoPalette,
    channel: String,
    now: MateNow?,
    favorite: Boolean,
    recent: List<Pair<Long, String>>,
    logo: @Composable (Modifier) -> Unit,
    recentLogo: @Composable (Long, Modifier) -> Unit,
    onWatch: () -> Unit,
    onFavorite: () -> Unit,
    onMore: () -> Unit,
    onRecent: (Long) -> Unit,
    firstFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val frames = LocalShellModes.current.frames
    Column(modifier.fillMaxWidth().focusGroup(), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Column(
            Modifier.fillMaxWidth().vizoGlass(palette, 18.dp, frame = frames).padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                logo(Modifier.size(52.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    VizoText(channel, palette.accent, size = 13, strong = true, font = palette.font, maxLines = 1)
                    VizoText(now?.title ?: stringResource(ShellR.string.vizo_no_guide), palette.text, size = 16, strong = true, font = palette.font)
                }
            }
            if (now?.time != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VizoText(now.time, palette.muted, Modifier.weight(1f), size = 13, font = palette.font, maxLines = 1)
                if (now.left != null) VizoText(now.left, palette.muted, size = 13, font = palette.font, maxLines = 1)
            }
            if (now?.progress != null) VizoProgress(now.progress, palette)
            if (!now?.plot.isNullOrBlank()) VizoText(now.plot, palette.muted, size = 13, font = palette.font, maxLines = if (recent.isEmpty()) 7 else 2)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            VizoButton(stringResource(R.string.mate_watch), palette, onWatch, Modifier.weight(1f).focusRequester(firstFocus),
                accent = true, icon = VizoIcon.PLAY, textSize = 14)
            VizoIconButton(VizoIcon.HEART, stringResource(if (favorite) R.string.mate_favorite_on else ShellR.string.vizo_favorites), palette, onFavorite, selected = favorite)
            VizoIconButton(VizoIcon.MENU, stringResource(R.string.mate_more), palette, onMore)
        }
        if (recent.isNotEmpty()) {
            VizoText(stringResource(R.string.mate_recent), palette.muted, size = 13, strong = true, font = palette.font, maxLines = 1)
            // Without a guide the card is short, so there is room for a second row.
            recent.take(if (now == null) RECENT * 2 else RECENT).chunked(RECENT).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    row.forEach { (id, name) ->
                        val interaction = remember(id) { MutableInteractionSource() }
                        val lit by interaction.collectIsFocusedAsState()
                        Column(
                            Modifier.weight(1f).vizoGlass(palette, 14.dp, lit = lit, frame = frames)
                                .clickable(interactionSource = interaction, indication = null, role = Role.Button) { onRecent(id) }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            recentLogo(id, Modifier.width(46.dp).height(27.dp))
                            VizoText(name, if (lit) palette.text else palette.muted, size = 11, strong = lit, font = palette.font, maxLines = 1)
                        }
                    }
                    repeat(RECENT - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private const val RECENT = 4
