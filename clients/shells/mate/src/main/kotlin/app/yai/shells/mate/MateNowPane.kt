/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
        if (quick.isNotEmpty()) QuickRow(quick, palette)
    }
}

/** One line of round buttons: the open one moves the rest aside, and the line follows the cursor. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickRow(quick: List<MateQuick>, palette: VizoPalette) {
    // ▼ enters on the first one, not on whichever is below the middle of «Смотреть».
    val start = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val edge = with(LocalDensity.current) { GLOW.toPx() }
    // Only as far as the button and its light need; the television's default pulls it a third of the way in.
    val follow = remember(edge) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val before = offset - edge
                val after = offset + size + edge - containerSize
                return if (before < 0f) before else if (after > 0f) minOf(after, before) else 0f
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides follow) {
        Row(
            // The scrolling line cuts off what is outside it: it is made larger by the neon light, and placed back.
            Modifier.layout { measurable, constraints ->
                val room = GLOW.roundToPx()
                val row = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + room * 2, maxWidth = constraints.maxWidth + room * 2))
                layout(constraints.maxWidth, (row.height - room * 2).coerceAtLeast(0)) { row.place(-room, -room) }
            }.focusProperties { onEnter = { runCatching { start.requestFocus() } } }.focusGroup()
                .horizontalScroll(rememberScrollState()).padding(GLOW),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            quick.forEachIndexed { i, q ->
                val view = remember { BringIntoViewRequester() }
                var focused by remember { mutableStateOf(false) }
                VizoIconButton(
                    q.icon, q.label, palette, q.onClick,
                    // It grows after it took the cursor: the line follows it again, so its name is seen whole.
                    (if (i == 0) Modifier.focusRequester(start) else Modifier).bringIntoViewRequester(view)
                        .onFocusChanged { focused = it.hasFocus }
                        .onSizeChanged { if (focused) scope.launch { view.bringIntoView() } },
                    selected = q.on, expand = true,
                )
            }
        }
    }
}

private val GLOW = 16.dp

/** A round button under the picture; [on] lights a switch that is on. */
class MateQuick(val icon: VizoIcon, val label: String, val on: Boolean = false, val onClick: () -> Unit)
