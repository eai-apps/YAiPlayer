/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** What the panel under the picture says about the channel on air. */
data class VizoNowPlaying(
    val channel: String,
    val now: String? = null,
    val next: String? = null,
    val about: String? = null,
    val starts: String = "",
    val ends: String = "",
    val left: String? = null,
    val progress: Float = 0f,
    val playing: Boolean = true,
    val favorite: Boolean = false,
    /** Watching the archive, not the live edge. */
    val behind: Boolean = false,
)

/** The panel's buttons; a null one is not offered (no archive, nothing to rewind). */
class VizoPlayerActions(
    val onPlayPause: () -> Unit,
    val onFullScreen: () -> Unit,
    val onFavorite: (() -> Unit)? = null,
    val onBack: (() -> Unit)? = null,
    val onForward: (() -> Unit)? = null,
    val onLive: (() -> Unit)? = null,
    val onSubtitles: (() -> Unit)? = null,
    val onSound: (() -> Unit)? = null,
)

/**
 * Owner 24.12 (п.268, as in Televizo): under the picture — the channel, what is on now and next, the time line and the
 * player's buttons. ▲ goes to the picture, ▶ past the last button to the programme ([onRight]).
 */
@Composable
fun VizoPlayerPanel(
    state: VizoNowPlaying,
    actions: VizoPlayerActions,
    palette: VizoPalette,
    fullScreenFocus: FocusRequester,
    onUp: () -> Unit,
    onRight: () -> Unit,
    modifier: Modifier = Modifier,
    logo: @Composable () -> Unit = {},
) {
    var about by remember(state.channel) { mutableStateOf(false) }
    Column(
        modifier.vizoBackdrop(palette)
            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) { onUp(); true } else false }
            .padding(start = 32.dp, end = 14.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            logo()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                VizoText(state.channel, palette.text, size = 18, strong = true, font = palette.font, maxLines = 1)
                if (about) VizoText(state.about ?: stringResource(R.string.vizo_no_about), palette.text, size = 13, font = palette.font, maxLines = 3)
                else {
                    Line(state.now ?: stringResource(R.string.vizo_no_guide), state.left, palette, true)
                    if (state.next != null) Line(state.next, stringResource(R.string.vizo_next), palette, false)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VizoText(state.starts, palette.muted, size = 13, font = palette.font, maxLines = 1)
            VizoProgress(state.progress, palette, Modifier.weight(1f))
            VizoText(state.ends, palette.muted, size = 13, font = palette.font, maxLines = 1)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun button(icon: VizoIcon, label: Int, onClick: (() -> Unit)?, modifier: Modifier = Modifier, on: Boolean = false) {
                if (onClick != null) VizoIconButton(icon, stringResource(label), palette, onClick, modifier, selected = on)
            }
            button(VizoIcon.STEP_BACK, R.string.vizo_step_back, actions.onBack)
            button(if (state.playing) VizoIcon.PAUSE else VizoIcon.PLAY, if (state.playing) R.string.vizo_pause else R.string.vizo_play, actions.onPlayPause)
            button(VizoIcon.STEP_FORWARD, R.string.vizo_step_forward, actions.onForward)
            button(VizoIcon.LIVE, R.string.vizo_to_live, actions.onLive, on = true)
            Spacer(Modifier.weight(1f))
            button(VizoIcon.INFO, R.string.vizo_about, { about = !about }, on = about)
            button(VizoIcon.HEART, R.string.vizo_favorites, actions.onFavorite, on = state.favorite)
            button(VizoIcon.SUBTITLES, R.string.vizo_subtitles, actions.onSubtitles)
            button(VizoIcon.SOUND, R.string.vizo_sound, actions.onSound)
            button(
                VizoIcon.FULLSCREEN, R.string.vizo_fullscreen, actions.onFullScreen,
                Modifier.focusRequester(fullScreenFocus).onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionRight) { onRight(); true } else false
                },
                on = true,
            )
        }
    }
}

@Composable
private fun Line(title: String, side: String?, palette: VizoPalette, strong: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        VizoText(title, if (strong) palette.focus else palette.muted, Modifier.weight(1f), size = if (strong) 15 else 13, strong = strong, font = palette.font, maxLines = 1)
        if (side != null) VizoText(side, if (strong) palette.focus else palette.muted, size = 13, font = palette.font, maxLines = 1)
    }
}

/**
 * The picture itself as a button (п.271): lit while the cursor is on it; OK or ◀ = full screen, ▼ = the buttons,
 * ▶ = the programme. It draws only its edge, the video shows through.
 */
@Composable
fun VizoPicture(
    palette: VizoPalette, focus: FocusRequester, onFullScreen: () -> Unit, onDown: () -> Unit, onRight: () -> Unit, modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    val label = stringResource(R.string.vizo_fullscreen)
    Box(
        modifier.focusRequester(focus)
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.DirectionLeft -> { onFullScreen(); true }
                    Key.DirectionRight -> { onRight(); true }
                    Key.DirectionDown -> { onDown(); true }
                    Key.DirectionUp -> true
                    else -> false
                }
            }
            .drawWithContent {
                drawContent()
                if (lit) for ((width, alpha) in PICTURE_EDGE) {
                    val w = width.dp.toPx()
                    drawRect(palette.accent.copy(alpha = alpha), Offset(w / 2f, w / 2f), Size(size.width - w, size.height - w), style = Stroke(w))
                }
            }
            .semantics { contentDescription = label }
            .clickable(interactionSource = interaction, indication = null, onClick = onFullScreen),
        contentAlignment = Alignment.Center,
    ) {
        if (lit) Box(Modifier.size(64.dp).vizoGlass(palette, 32.dp, lit = true), contentAlignment = Alignment.Center) {
            VizoGlyph(VizoIcon.FULLSCREEN, palette.text, Modifier.size(30.dp))
        }
    }
}

private val PICTURE_EDGE = listOf(12f to 0.18f, 7f to 0.35f, 3f to 1f)
