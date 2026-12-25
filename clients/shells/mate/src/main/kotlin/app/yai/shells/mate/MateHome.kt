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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import app.yai.shells.vizo.ShellModes
import app.yai.shells.vizo.VizoButton
import app.yai.shells.vizo.VizoGlassRow
import app.yai.shells.vizo.VizoIcon
import app.yai.shells.vizo.VizoMark
import app.yai.shells.vizo.VizoPalette
import app.yai.shells.vizo.VizoSource
import app.yai.shells.vizo.VizoText
import app.yai.shells.vizo.VizoTile
import app.yai.shells.vizo.vizoBackdrop
import app.yai.shells.vizo.vizoGlass

enum class MateAction {
    CONTINUE, ACCOUNT, SEARCH, CHANNELS, ARCHIVE, HISTORY, FAVORITES, MOVIES, SERIES, DOWNLOADS,
    APPEARANCE, PLAYLISTS, GUIDE_SOURCES, PLAYER, RECORDING_SETTINGS, PHONE_REMOTE, REMOTE_SHORTCUTS, PARENTAL, SETTINGS,
    RADIO, SPORTS, SYNC,
}

private enum class MatePage { GUIDE, LIBRARY, SETTINGS, ADD_SOURCE }

private class Item(val title: Int, val icon: VizoIcon, val action: MateAction)

/**
 * The Mate home: the channels with their programme and picture ([guide]); Back or Menu opens the glass menu — the
 * sections on the left, the library or the settings on the right. Where the menu stood is kept in
 * [app.yai.shells.vizo.ShellModes], so Back out of Movies returns to the menu and not to the channels.
 */
@Composable
fun MateHome(
    palette: VizoPalette,
    hasSources: Boolean,
    canContinue: Boolean,
    available: Set<MateAction>,
    homeFocus: FocusRequester,
    active: Boolean,
    onEnterGuide: () -> Unit,
    onAction: (MateAction) -> Unit,
    onAddSource: (VizoSource) -> Unit,
    modifier: Modifier = Modifier,
    guide: @Composable () -> Unit,
) {
    val modes = LocalShellModes.current
    val page = MatePage.entries[modes.matePage]
    fun open(next: MatePage) { modes.matePage = next.ordinal; modes.mateFromChannels = false }
    val panelFocus = remember { FocusRequester() }
    var sourceParent by rememberSaveable { mutableStateOf(MatePage.GUIDE) }
    val showingGuide = hasSources && page == MatePage.GUIDE && !modes.mateMenuOpen
    fun openSources() {
        sourceParent = page
        open(MatePage.ADD_SOURCE)
    }
    fun closeMenu() {
        open(MatePage.GUIDE)
        modes.mateMenuOpen = false
    }
    BackHandler(active && (showingGuide || page != MatePage.GUIDE)) {
        when {
            showingGuide -> modes.mateMenuOpen = true
            page == MatePage.SETTINGS && modes.mateFromChannels -> closeMenu()
            page == MatePage.ADD_SOURCE -> open(sourceParent)
            else -> { modes.mateMenuOpen = true; open(MatePage.GUIDE) }
        }
    }
    LaunchedEffect(page, showingGuide, active, hasSources) {
        if (active) repeat(FOCUS_TRIES) {
            withFrameNanos { }
            if (runCatching { (if (page == MatePage.GUIDE) homeFocus else panelFocus).requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    if (showingGuide) {
        Box(modifier.fillMaxSize().vizoBackdrop(palette)
            .onPreviewKeyEvent {
                if (active && it.key == Key.Menu) {
                    if (it.type == KeyEventType.KeyUp) modes.mateMenuOpen = true
                    true
                } else false
            }.focusRequester(homeFocus).focusGroup()) { guide() }
        return
    }

    // Left: where to go. Right: the page picked, the library until one is.
    val shown = if (page == MatePage.GUIDE && hasSources) MatePage.LIBRARY else page
    Row(
        modifier.fillMaxSize().vizoBackdrop(palette).padding(horizontal = 22.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(
            Modifier.width(250.dp).fillMaxHeight().vizoGlass(palette, 26.dp, frame = modes.frames)
                .verticalScroll(rememberScrollState())
                // ◀ from the right side comes back to the first section, whichever row it left from.
                .focusProperties { onEnter = { runCatching { homeFocus.requestFocus() } } }.focusGroup()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.padding(start = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                VizoMark(palette, Modifier.size(38.dp))
                VizoText(stringResource(R.string.mate_brand), palette.text, size = 17, strong = true, font = palette.font, maxLines = 1)
            }
            @Composable
            fun section(title: Int, icon: VizoIcon, focus: Boolean = false, selected: Boolean = false, onClick: () -> Unit) = VizoGlassRow(
                stringResource(title), palette, onClick,
                if (focus) Modifier.fillMaxWidth().focusRequester(homeFocus) else Modifier.fillMaxWidth(),
                icon = icon, frame = false, selected = selected, chevron = false,
            )
            if (hasSources) section(R.string.mate_live, VizoIcon.TV, focus = true, onClick = ::closeMenu)
            else section(ShellR.string.vizo_add, VizoIcon.PLUS, focus = true, selected = page == MatePage.ADD_SOURCE, onClick = ::openSources)
            section(ShellR.string.vizo_guide, VizoIcon.GUIDE, onClick = onEnterGuide)
            if (hasSources) {
                section(ShellR.string.vizo_search, VizoIcon.SEARCH) { onAction(MateAction.SEARCH) }
                section(R.string.mate_library, VizoIcon.FILM, selected = shown == MatePage.LIBRARY) { open(MatePage.LIBRARY) }
            }
            // Owner 25.12 (п.305): the radio beside the sections, as in Classic's side menu — with or without a playlist.
            if (MateAction.RADIO in available) section(ShellR.string.vizo_radio, VizoIcon.RADIO) { onAction(MateAction.RADIO) }
            section(ShellR.string.vizo_settings, VizoIcon.SETTINGS, selected = page == MatePage.SETTINGS) { open(MatePage.SETTINGS) }
        }
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).focusGroup()
                .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (shown == MatePage.GUIDE) {
                Spacer24()
                VizoText(stringResource(ShellR.string.vizo_empty), palette.text, size = 20, strong = true, font = palette.font)
                VizoButton(stringResource(ShellR.string.vizo_add), palette, ::openSources, accent = true, icon = VizoIcon.PLUS, textSize = 17)
                return@Column
            }
            val title = when (shown) {
                MatePage.LIBRARY -> R.string.mate_library
                MatePage.ADD_SOURCE -> ShellR.string.vizo_sources
                else -> ShellR.string.vizo_settings
            }
            VizoText(stringResource(title), palette.text, Modifier.padding(bottom = 4.dp), size = 26, strong = true, font = palette.font)
            when (shown) {
                MatePage.LIBRARY -> {
                    val items = buildList {
                        if (canContinue) add(Item(ShellR.string.vizo_continue, VizoIcon.PLAY, MateAction.CONTINUE))
                        add(Item(ShellR.string.vizo_favorites, VizoIcon.HEART, MateAction.FAVORITES))
                        add(Item(ShellR.string.vizo_history, VizoIcon.CLOCK, MateAction.HISTORY))
                        add(Item(ShellR.string.vizo_archive, VizoIcon.REWIND, MateAction.ARCHIVE))
                        add(Item(R.string.mate_movies, VizoIcon.FILM, MateAction.MOVIES))
                        add(Item(R.string.mate_series, VizoIcon.SERIES, MateAction.SERIES))
                        add(Item(ShellR.string.vizo_sport, VizoIcon.SPORT, MateAction.SPORTS))
                        add(Item(R.string.mate_downloads, VizoIcon.DOWNLOAD, MateAction.DOWNLOADS))
                    }.filter { it.action !in OPTIONAL || it.action in available }
                    items.chunked(3).forEachIndexed { line, row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            row.forEachIndexed { i, item ->
                                val cell = Modifier.weight(1f).height(118.dp)
                                VizoTile(stringResource(item.title), palette, { onAction(item.action) },
                                    if (line == 0 && i == 0) cell.focusRequester(panelFocus) else cell,
                                    icon = item.icon, frame = modes.frames)
                            }
                            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                        }
                    }
                }
                MatePage.ADD_SOURCE -> {
                    @Composable
                    fun source(title: Int, icon: VizoIcon, kind: VizoSource, first: Boolean = false) = VizoGlassRow(
                        stringResource(title), palette, { onAddSource(kind) },
                        if (first) Modifier.fillMaxWidth().focusRequester(panelFocus) else Modifier.fillMaxWidth(),
                        icon = icon, frame = modes.frames,
                    )
                    source(ShellR.string.vizo_m3u, VizoIcon.PLAYLIST, VizoSource.M3U, first = true)
                    source(ShellR.string.vizo_xtream, VizoIcon.PLAYLIST, VizoSource.XTREAM)
                    source(ShellR.string.vizo_stalker, VizoIcon.TV, VizoSource.STALKER)
                }
                else -> {
                    val rows = buildList<@Composable (Modifier) -> Unit> {
                        fun row(title: Int, icon: VizoIcon, value: Int? = null, text: String? = null, onClick: () -> Unit) = add { cell ->
                            val shownValue = text ?: value?.let { stringResource(it) }
                            VizoGlassRow(stringResource(title), palette, onClick, cell, icon = icon, value = shownValue,
                                frame = modes.frames, chevron = shownValue == null)
                        }
                        row(ShellR.string.shell_appearance, VizoIcon.PALETTE, text = "Mate") { onAction(MateAction.APPEARANCE) }
                        row(ShellR.string.shell_frames, VizoIcon.FRAME, value = if (modes.frames) ShellR.string.shell_on else ShellR.string.shell_off, onClick = modes::toggleFrames)
                        row(ShellR.string.shell_fog, VizoIcon.TV, value = modes.fogLabel, onClick = modes::nextFog)
                        row(ShellR.string.vizo_playlists, VizoIcon.PLAYLIST) { onAction(MateAction.PLAYLISTS) }
                        row(ShellR.string.vizo_add, VizoIcon.PLUS, onClick = ::openSources)
                        row(ShellR.string.vizo_epg, VizoIcon.GUIDE) { onAction(MateAction.GUIDE_SOURCES) }
                        if (MateAction.SYNC in available) row(ShellR.string.vizo_sync, VizoIcon.SYNC) { onAction(MateAction.SYNC) }
                        row(R.string.mate_player, VizoIcon.PLAY) { onAction(MateAction.PLAYER) }
                        row(R.string.mate_recording_settings, VizoIcon.DOWNLOAD) { onAction(MateAction.RECORDING_SETTINGS) }
                        row(ShellR.string.vizo_remote, VizoIcon.REMOTE) { onAction(MateAction.PHONE_REMOTE) }
                        row(R.string.mate_controls, VizoIcon.REMOTE) { onAction(MateAction.REMOTE_SHORTCUTS) }
                        row(R.string.mate_parental, VizoIcon.LOCK) { onAction(MateAction.PARENTAL) }
                        row(ShellR.string.vizo_account, VizoIcon.USER) { onAction(MateAction.ACCOUNT) }
                        if (modes.canCheckUpdates) row(ShellR.string.shell_check_updates, VizoIcon.UPDATE, onClick = modes::checkUpdates)
                        row(ShellR.string.vizo_full_settings, VizoIcon.SETTINGS) { onAction(MateAction.SETTINGS) }
                    }
                    rows.chunked(2).forEachIndexed { line, pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            pair.forEachIndexed { i, row ->
                                row(if (line == 0 && i == 0) Modifier.weight(1f).focusRequester(panelFocus) else Modifier.weight(1f))
                            }
                            if (pair.size < 2) Box(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Spacer24() = Box(Modifier.height(24.dp))

/** Owner 24.12 (п.248): the settings page in one press from the channels. */
fun ShellModes.openMateSettings() {
    matePage = MatePage.SETTINGS.ordinal
    mateMenuOpen = true
    mateFromChannels = true
}

/** Sections a build or profile may not have. */
private val OPTIONAL = setOf(MateAction.MOVIES, MateAction.SERIES, MateAction.SPORTS, MateAction.DOWNLOADS, MateAction.FAVORITES)
private const val FOCUS_TRIES = 6
