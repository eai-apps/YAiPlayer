/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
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
 * glass and the buttons for it.
 */
@Composable
fun MateNowPane(
    palette: VizoPalette,
    channel: String,
    now: MateNow?,
    favorite: Boolean,
    quick: List<MateQuick>,
    logo: @Composable (Modifier) -> Unit,
    onWatch: () -> Unit,
    onFavorite: () -> Unit,
    onMore: () -> Unit,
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
            if (!now?.plot.isNullOrBlank()) VizoText(now.plot, palette.muted, size = 13, font = palette.font, maxLines = if (quick.isEmpty()) 7 else 3)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            VizoButton(stringResource(R.string.mate_watch), palette, onWatch, Modifier.weight(1f).focusRequester(firstFocus),
                accent = true, icon = VizoIcon.PLAY, textSize = 14)
            VizoIconButton(VizoIcon.HEART, stringResource(if (favorite) R.string.mate_favorite_on else ShellR.string.vizo_favorites), palette, onFavorite, selected = favorite)
            VizoIconButton(VizoIcon.MENU, stringResource(R.string.mate_more), palette, onMore)
        }
        // Owner 26.12 (п.357): instead of the channels watched last (they have a row of their own): what is changed or
        // refreshed most often, as round buttons that open into their name under the cursor.
        // ▼ enters on the first one, not on whichever is below the middle of «Смотреть».
        val start = remember { FocusRequester() }
        // One line: the open one moves the rest aside, and the line follows the cursor.
        if (quick.isNotEmpty()) Row(
            // The neon light around a button needs room before the edge that cuts it off.
            Modifier.offset(x = (-10).dp).focusProperties { onEnter = { runCatching { start.requestFocus() } } }.focusGroup()
                .horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            quick.forEachIndexed { i, q ->
                VizoIconButton(q.icon, q.label, palette, q.onClick, if (i == 0) Modifier.focusRequester(start) else Modifier, selected = q.on, expand = true)
            }
        }
    }
}

/** A round button under the picture; [on] lights a switch that is on. */
class MateQuick(val icon: VizoIcon, val label: String, val on: Boolean = false, val onClick: () -> Unit)
