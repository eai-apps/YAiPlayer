/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.R as ShellR
import app.yai.shells.vizo.VizoBigRow
import app.yai.shells.vizo.VizoIcon
import app.yai.shells.vizo.VizoPalette
import app.yai.shells.vizo.VizoSource
import app.yai.shells.vizo.VizoText
import app.yai.shells.vizo.vizoBackdrop

/**
 * The Mate home: the channels with their programme and picture ([guide], which draws the [MatePanels] itself). The
 * remote's Menu key opens the menu from anywhere. Without a playlist: what can be added, beside the menu.
 */
@Composable
fun MateHome(
    palette: VizoPalette,
    hasSources: Boolean,
    shell: MateShell,
    homeFocus: FocusRequester,
    active: Boolean,
    onAddSource: (VizoSource) -> Unit,
    modifier: Modifier = Modifier,
    /** False in an edition whose playlists come from its operator. */
    ownSources: Boolean = true,
    guide: @Composable () -> Unit,
) {
    val modes = LocalShellModes.current
    val atChannels = modes.mateLevel == MateLevel.CHANNELS
    LaunchedEffect(active, hasSources, hasSources || atChannels) {
        // Further left the panels take the cursor themselves.
        if (active && atChannels) repeat(FOCUS_TRIES) {
            withFrameNanos { }
            if (runCatching { homeFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    Box(
        modifier.fillMaxSize().vizoBackdrop(palette).onPreviewKeyEvent {
            if (active && hasSources && it.key == Key.Menu) {
                if (it.type == KeyEventType.KeyUp) modes.mateLevel = MateLevel.MENU
                true
            } else false
        },
    ) {
        if (hasSources) {
            val panel = remember { FocusRequester() }
            Box(
                Modifier.fillMaxSize().focusRequester(homeFocus)
                    .focusProperties { onEnter = { if (modes.mateLevel != MateLevel.CHANNELS) runCatching { panel.requestFocus() } } }
                    .focusGroup(),
            ) { CompositionLocalProvider(LocalMateFocus provides panel, content = guide) }
            return@Box
        }
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            MateMenu(palette, shell, active = false, onRight = { runCatching { homeFocus.requestFocus() } }, modifier = Modifier.width(250.dp))
            // Nothing to slide aside without channels: the settings take the place of what can be added.
            if (modes.mateLevel == MateLevel.SETTINGS) {
                BackHandler(active) { modes.mateLevel = MateLevel.CHANNELS }
                Column(Modifier.width(380.dp).fillMaxHeight().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    VizoText(stringResource(ShellR.string.vizo_settings), palette.text, Modifier.padding(start = 14.dp), size = 24, strong = true, font = palette.font)
                    MateList(shell.settings, palette, MateLevel.SETTINGS, active, remember { FocusRequester() },
                        onLeft = { modes.mateLevel = MateLevel.CHANNELS }, onRight = {}, start = null)
                }
            } else Column(Modifier.weight(1f).fillMaxHeight().padding(end = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
                if (ownSources) VizoText(stringResource(ShellR.string.vizo_add), palette.text, size = 30, strong = true, font = palette.font)
                VizoText(stringResource(ShellR.string.vizo_empty), palette.muted, Modifier.padding(bottom = 10.dp), size = 18, font = palette.font)
                if (!ownSources) return@Column
                VizoBigRow(stringResource(ShellR.string.vizo_m3u), palette, { onAddSource(VizoSource.M3U) }, Modifier.focusRequester(homeFocus), VizoIcon.PLAYLIST, accent = true)
                VizoBigRow(stringResource(ShellR.string.vizo_stalker), palette, { onAddSource(VizoSource.STALKER) }, icon = VizoIcon.TV)
                VizoBigRow(stringResource(ShellR.string.vizo_xtream), palette, { onAddSource(VizoSource.XTREAM) }, icon = VizoIcon.PLAYLIST)
            }
        }
    }
}

private const val FOCUS_TRIES = 6
