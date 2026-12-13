/*
 * Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy.
 */
package app.yai.shells.vizo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

data class VizoProgramme(
    val id: Long,
    val title: String,
    val time: String,
    val onNow: Boolean,
    val canReplay: Boolean,
)

@Composable
fun VizoSchedule(
    channel: String,
    programmes: List<VizoProgramme>,
    palette: VizoPalette,
    onFullScreen: () -> Unit,
    onReplay: (Long) -> Unit,
    modifier: Modifier = Modifier,
    firstFocus: FocusRequester? = null,
) {
    val listState = rememberLazyListState()
    val current = programmes.indexOfFirst { it.onNow }
    LaunchedEffect(programmes.getOrNull(current)?.id) {
        if (current >= 0) listState.scrollToItem(current)
    }
    // Owner 13.12 (п.196): not a flat box — a neon-edged liquid-glass panel. A dark base, a soft accent light in the
    // top corner, a thin glowing edge; rows are frosted cards that light up in the accent when focused.
    val shape = RoundedCornerShape(26.dp)
    Column(
        modifier.padding(12.dp)
            .shadow(18.dp, shape, ambientColor = palette.accent, spotColor = palette.accent)
            .clip(shape)
            .background(palette.background)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(palette.accent.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(size.width, 0f), radius = size.maxDimension * 0.75f,
                    ),
                )
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.07f), Color.Transparent), endY = size.height * 0.35f))
            }
            .border(
                1.5.dp,
                Brush.linearGradient(listOf(palette.accent.copy(alpha = 0.85f), palette.accent.copy(alpha = 0.12f), palette.accent.copy(alpha = 0.55f))),
                shape,
            )
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VizoText(channel, palette.text, Modifier.weight(1f), size = 24, strong = true)
            VizoButton(
                stringResource(R.string.vizo_fullscreen), palette, onFullScreen,
                firstFocus?.let { Modifier.focusRequester(it) } ?: Modifier,
                accent = true,
            )
        }
        if (programmes.isEmpty()) {
            VizoText(stringResource(R.string.vizo_no_guide), palette.muted)
        }
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(programmes, key = { it.id }) { programme ->
                if (programme.canReplay) {
                    VizoButton(
                        "${programme.title} · ${programme.time}", palette, { onReplay(programme.id) },
                        Modifier.fillMaxWidth(),
                    )
                } else {
                    var focused by remember { mutableStateOf(false) }
                    val row = RoundedCornerShape(16.dp)
                    Column(
                        Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.focusable()
                            .then(if (focused) Modifier.shadow(10.dp, row, ambientColor = palette.accent, spotColor = palette.accent) else Modifier)
                            .clip(row)
                            .background(
                                when {
                                    focused -> palette.accent.copy(alpha = 0.22f)
                                    programme.onNow -> palette.accent.copy(alpha = 0.10f)
                                    else -> Color.White.copy(alpha = 0.06f)
                                },
                            )
                            .border(
                                if (focused) 2.dp else 1.dp,
                                if (focused) palette.focus else Color.White.copy(alpha = if (programme.onNow) 0.22f else 0.10f),
                                row,
                            )
                            .padding(horizontal = 15.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        VizoText(programme.title, palette.text, strong = programme.onNow)
                        val time = if (programme.onNow) {
                            "${stringResource(R.string.vizo_on_now)} · ${programme.time}"
                        } else programme.time
                        VizoText(time, if (programme.onNow || focused) palette.focus else palette.muted, size = 13)
                    }
                }
            }
        }
    }
}

@Composable
fun VizoScheduleButton(palette: VizoPalette, onClick: () -> Unit, modifier: Modifier = Modifier) {
    VizoButton(stringResource(R.string.vizo_guide), palette, onClick, modifier)
}
