/*
 * Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy.
 */
package app.yai.shells.vizo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

data class VizoProgramme(
    val id: Long,
    val title: String,
    val time: String,
    val onNow: Boolean,
    val canReplay: Boolean,
    /** 0..1 of the programme on air. */
    val progress: Float = 0f,
    /** «Сегодня», «Пт, 25 дек.»: a heading is drawn above the first programme of each day. */
    val day: String? = null,
    /** «1 ч 43 мин», at the right edge. */
    val length: String? = null,
    /** This one is being watched from the archive now. */
    val replaying: Boolean = false,
)

/**
 * The programme beside the picture. [firstFocus] is the line the cursor was on last, else the programme on air (OK =
 * full screen); a past one with an archive replays beside the list, and OK on it once more is full screen; ◀ hands the
 * cursor back to the picture through [onLeave]. Owner 25.12 (п.337–338): the whole programme can be paged through, the
 * days of the archive included — the list may get them later than the rest, so it keeps its place when it grows upwards.
 * [bare]: the list alone — no background, name or button, for a place that has its own (Mate, owner 26.12, п.356).
 */
@Composable
fun VizoSchedule(
    channel: String,
    programmes: List<VizoProgramme>,
    palette: VizoPalette,
    onFullScreen: () -> Unit,
    onReplay: (Long) -> Unit,
    modifier: Modifier = Modifier,
    firstFocus: FocusRequester? = null,
    onLeave: (() -> Unit)? = null,
    hint: String? = null,
    /** While the archive is on screen: OK on the programme on air goes back to it. */
    onLive: (() -> Unit)? = null,
    bare: Boolean = false,
    /** The programme under the cursor. */
    onFocused: ((Long) -> Unit)? = null,
    /** OK on a programme that is neither on air nor in the archive. */
    onOpen: ((Long) -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val frames = LocalShellModes.current.frames
    val current = programmes.indexOfFirst { it.onNow }
    // Programme positions and the day headings between them.
    val lines = remember(programmes) {
        buildList {
            programmes.forEachIndexed { i, p ->
                if (p.day != null && p.day != programmes.getOrNull(i - 1)?.day) add(p.day to -1)
                add(null to i)
            }
        }
    }
    var last by remember(channel) { mutableStateOf<Long?>(null) }
    var inside by remember { mutableStateOf(false) }
    val lastAt = programmes.indexOfFirst { it.id == last }
    suspend fun show(at: Int) {
        // One earlier programme stays in view above it.
        if (at >= 0) listState.scrollToItem((lines.indexOfFirst { it.second == at } - 1).coerceAtLeast(0))
    }
    // The next programme began: the list follows it, unless somebody is paging through it.
    LaunchedEffect(channel, programmes.getOrNull(current)?.id) { if (!inside) show(current) }
    LaunchedEffect(programmes.firstOrNull()?.id) { show(if (lastAt >= 0) lastAt else current) }
    val entry = if (lastAt >= 0) lastAt else if (current >= 0) current else 0
    fun Modifier.entry(): Modifier = if (firstFocus != null) focusRequester(firstFocus) else this
    Column(
        (if (bare) modifier else modifier.vizoBackdrop(palette))
            .onFocusChanged { inside = it.hasFocus }
            .onPreviewKeyEvent {
                if (onLeave != null && it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft) { onLeave(); true } else false
            }
            // The right and bottom edges are cut off by old televisions (owner's photo 24.12, п.269).
            .then(if (bare) Modifier else Modifier.padding(start = 10.dp, end = 30.dp, top = 22.dp)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!bare) VizoText(channel, palette.text, Modifier.padding(horizontal = 6.dp), size = 20, strong = true, font = palette.font, maxLines = 1)
        if (programmes.isEmpty()) {
            VizoText(stringResource(R.string.vizo_no_guide), palette.muted, Modifier.padding(horizontal = 6.dp), font = palette.font)
            if (!bare) VizoButton(stringResource(R.string.vizo_fullscreen), palette, onFullScreen, Modifier.padding(horizontal = 6.dp).entry(),
                accent = true, icon = VizoIcon.FULLSCREEN, textSize = 14)
        } else LazyColumn(
            state = listState, modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(lines.size, key = { i -> lines[i].let { (day, at) -> if (at < 0) "day $day" else programmes[at].id } }) { i ->
                val (day, at) = lines[i]
                val programme = programmes.getOrNull(at)
                if (programme == null) {
                    VizoText(day.orEmpty(), palette.accent, Modifier.padding(start = 4.dp, top = if (i == 0) 0.dp else 8.dp, bottom = 2.dp),
                        size = 14, strong = true, font = palette.font, maxLines = 1)
                } else ProgrammeRow(
                    programme, palette, frames,
                    onClick = {
                        when {
                            programme.replaying -> onFullScreen()
                            programme.canReplay -> onReplay(programme.id)
                            programme.onNow -> if (onLive != null) onLive() else onFullScreen()
                            else -> onOpen?.invoke(programme.id)
                        }
                    },
                    modifier = (if (at == entry) Modifier.entry() else Modifier).onFocusChanged { if (it.isFocused) { last = programme.id; onFocused?.invoke(programme.id) } },
                )
            }
        }
        if (hint != null) VizoText(hint, palette.muted, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 24.dp), size = 12, font = palette.font)
    }
}

@Composable
private fun ProgrammeRow(programme: VizoProgramme, palette: VizoPalette, frames: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    Row(
        modifier.fillMaxWidth()
            .vizoGlass(palette, 16.dp, lit = lit, selected = programme.onNow || programme.replaying, frame = frames)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            VizoText(programme.title, palette.text, size = 15, strong = true, font = palette.font)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val state = if (programme.replaying) R.string.vizo_from_archive else if (programme.onNow) R.string.vizo_on_now else null
                val time = if (state != null) "${stringResource(state)} · ${programme.time}" else programme.time
                VizoText(time, if (state != null) palette.focus else palette.muted, Modifier.weight(1f), size = 13, font = palette.font, maxLines = 1)
                if (programme.length != null) VizoText(programme.length, palette.muted, size = 13, font = palette.font, maxLines = 1)
            }
            if (programme.onNow) VizoProgress(programme.progress, palette, Modifier.padding(top = 2.dp))
        }
        if (programme.canReplay && !programme.replaying) VizoGlyph(VizoIcon.REWIND, if (lit) palette.text else palette.accent, Modifier.size(20.dp))
        else if (programme.onNow || programme.replaying) VizoGlyph(VizoIcon.PLAY, if (lit) palette.text else palette.accent, Modifier.size(18.dp))
    }
}

@Composable
fun VizoScheduleButton(palette: VizoPalette, onClick: () -> Unit, modifier: Modifier = Modifier) {
    VizoButton(stringResource(R.string.vizo_guide), palette, onClick, modifier, icon = VizoIcon.GUIDE)
}
