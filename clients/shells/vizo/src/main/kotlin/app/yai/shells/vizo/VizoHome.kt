/*
 * Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy.
 */
package app.yai.shells.vizo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

enum class VizoSource { M3U, XTREAM, STALKER }

enum class VizoAction {
    CONTINUE, ACCOUNT, REMOTE, SEARCH, GUIDE, PLAYLISTS, GUIDE_SOURCES, SETTINGS,
    MOVIES, SERIES, FAVORITES, RADIO, SPORTS, DOWNLOADS, SYNC,
}

enum class VizoCategoryKind(val icon: VizoIcon?) {
    ALL(VizoIcon.TV), HISTORY(VizoIcon.CLOCK), FAVORITES(VizoIcon.HEART), ARCHIVE(VizoIcon.REWIND),
    MOVIES(VizoIcon.FILM), SERIES(VizoIcon.SERIES), RADIO(VizoIcon.RADIO), GROUP(null), LOCKED(VizoIcon.LOCK),
}

data class VizoCategory(
    val id: String,
    val title: String,
    val count: Int? = null,
    val kind: VizoCategoryKind = VizoCategoryKind.GROUP,
) {
    val icon: VizoIcon get() = kind.icon ?: VizoIcon.forCategory(title)
}

/**
 * The Vizo home: the categories as tiles or a list, and two glass menus — «Меню» (films, series, radio, sport…) and
 * «Настройки». [available] are the sections this build and profile have; a missing one is not offered.
 */
@Composable
fun VizoHome(
    palette: VizoPalette,
    television: Boolean,
    categories: List<VizoCategory>,
    hasSources: Boolean,
    canContinue: Boolean,
    available: Set<VizoAction>,
    onAppearance: () -> Unit,
    onCategory: (String) -> Unit,
    onAction: (VizoAction) -> Unit,
    onAddSource: (VizoSource) -> Unit,
    modifier: Modifier = Modifier,
    firstFocus: FocusRequester? = null,
    /** Holding OK (a finger) on a category: rename, hide, lock, move. */
    onCategoryMenu: ((String) -> Unit)? = null,
    /** Owner 25.12 (п.304): a Stalker portal's films and series get tiles of their own among the categories. */
    portalLibrary: Boolean = false,
    /** Owner 28.12 (п.412), a phone: when the playlist and the guide were refreshed; with the button to do it now. */
    updated: String? = null,
    /** False in an edition whose playlists come from its operator: nothing here adds or lists them. */
    ownSources: Boolean = true,
    /** The app's own lines: in «Меню» and at the end of «Настройки». */
    menuExtras: List<VizoExtra> = emptyList(),
    settingsExtras: List<VizoExtra> = emptyList(),
) {
    val modes = LocalShellModes.current
    val channels = categories
    val sections = buildList {
        // Owner 25.12 (п.315): a tile like «Все каналы» and right after it, with a radio drawn on it.
        if (VizoAction.RADIO in available) add(VizoCategory(SECTION + VizoAction.RADIO.name, stringResource(R.string.vizo_radio), kind = VizoCategoryKind.RADIO))
        if (portalLibrary && VizoAction.MOVIES in available) add(VizoCategory(SECTION + VizoAction.MOVIES.name, stringResource(R.string.vizo_portal_movies), kind = VizoCategoryKind.MOVIES))
        if (portalLibrary && VizoAction.SERIES in available) add(VizoCategory(SECTION + VizoAction.SERIES.name, stringResource(R.string.vizo_portal_series), kind = VizoCategoryKind.SERIES))
    }
    @Suppress("NAME_SHADOWING")
    val categories = if (channels.isEmpty() || sections.isEmpty()) channels else {
        val own = channels.takeWhile { it.kind != VizoCategoryKind.GROUP && it.kind != VizoCategoryKind.LOCKED }
        // Owner 28.12 (п.409): on a phone the radio is the first row of all.
        val radio = if (television) emptyList() else sections.filter { it.kind == VizoCategoryKind.RADIO }
        radio + own + (sections - radio.toSet()) + channels.drop(own.size)
    }
    var page by rememberSaveable { mutableStateOf(VizoPage.HOME) }
    var sourcesParent by rememberSaveable { mutableStateOf(VizoPage.HOME) }
    val internalFocus = remember { FocusRequester() }
    val focus = firstFocus ?: internalFocus
    val grid = rememberLazyGridState()
    fun openSources() {
        sourcesParent = page
        page = VizoPage.SOURCES
    }
    fun goBack() {
        page = if (page == VizoPage.SOURCES) sourcesParent else VizoPage.HOME
    }
    BackHandler(enabled = page != VizoPage.HOME) { goBack() }
    DisposableEffect(Unit) { onDispose { modes.homeScroll = grid.firstVisibleItemIndex } }
    // The cursor goes to the category opened last (else the first one), never to the header's buttons.
    LaunchedEffect(page, television, categories.isNotEmpty(), hasSources, modes.categoryList) {
        if (page == VizoPage.HOME && categories.isNotEmpty() && modes.homeScroll > 0 && grid.firstVisibleItemIndex == 0) {
            runCatching { grid.scrollToItem(modes.homeScroll.coerceAtMost(categories.lastIndex)) }
            modes.homeScroll = 0
        }
        if (television) repeat(FOCUS_TRIES) {
            withFrameNanos { }
            if (runCatching { focus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }

    Column(
        modifier.fillMaxSize().vizoBackdrop(palette)
            // Focus coming in from outside (a closed player, a dialog) lands on the remembered tile as well.
            .then(if (television) Modifier.focusProperties { onEnter = { runCatching { focus.requestFocus() } } }.focusGroup() else Modifier)
            // Old televisions cut the edges off (the owner's photos, 24.12): nothing starts right at the border.
            .padding(horizontal = if (television) 32.dp else 14.dp)
            .padding(top = if (television) 22.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (television) 10.dp else 8.dp),
    ) {
        Header(page, palette, television, VizoAction.SYNC in available, onAction, ::goBack, onAppearance) { page = it }
        when {
            page != VizoPage.HOME -> {
                val rows = when (page) {
                    VizoPage.SOURCES -> listOf(
                        MenuItem(R.string.vizo_m3u, VizoIcon.PLAYLIST) { onAddSource(VizoSource.M3U) },
                        MenuItem(R.string.vizo_xtream, VizoIcon.PLAYLIST) { onAddSource(VizoSource.XTREAM) },
                        MenuItem(R.string.vizo_stalker, VizoIcon.TV) { onAddSource(VizoSource.STALKER) },
                    )
                    VizoPage.MENU -> {
                        fun item(action: VizoAction, title: Int, icon: VizoIcon) =
                            if (action in available) MenuItem(title, icon) { onAction(action) } else null
                        listOfNotNull(
                            if (canContinue) MenuItem(R.string.vizo_continue, VizoIcon.PLAY) { onAction(VizoAction.CONTINUE) } else null,
                            item(VizoAction.FAVORITES, R.string.vizo_favorites, VizoIcon.HEART),
                            item(VizoAction.MOVIES, R.string.vizo_movies, VizoIcon.FILM),
                            item(VizoAction.SERIES, R.string.vizo_series, VizoIcon.SERIES),
                            MenuItem(R.string.vizo_guide, VizoIcon.GUIDE) { onAction(VizoAction.GUIDE) },
                            item(VizoAction.RADIO, R.string.vizo_radio, VizoIcon.RADIO),
                            item(VizoAction.SPORTS, R.string.vizo_sport, VizoIcon.SPORT),
                            item(VizoAction.DOWNLOADS, R.string.vizo_downloads, VizoIcon.DOWNLOAD),
                            item(VizoAction.REMOTE, R.string.vizo_remote, VizoIcon.REMOTE),
                            item(VizoAction.SYNC, R.string.vizo_sync, VizoIcon.SYNC),
                        ) + menuExtras.map { MenuItem(0, it.icon, onClick = it.onClick).apply { name = it.title } }
                    }
                    else -> listOfNotNull(
                        MenuItem(R.string.shell_appearance, VizoIcon.PALETTE, "Vizo", onAppearance),
                        MenuItem(R.string.shell_categories_view, if (modes.categoryList) VizoIcon.LIST else VizoIcon.TILES,
                            stringResource(if (modes.categoryList) R.string.shell_view_list else R.string.shell_view_tile), modes::toggleCategoryList),
                        MenuItem(R.string.shell_channels_view, if (modes.liveView == "list") VizoIcon.LIST else VizoIcon.TILES,
                            stringResource(liveViewLabel(modes.liveView)), modes::nextLiveView),
                        MenuItem(R.string.shell_frames, VizoIcon.FRAME,
                            stringResource(if (modes.frames) R.string.shell_on else R.string.shell_off), modes::toggleFrames),
                        MenuItem(R.string.shell_fog, VizoIcon.TV,
                            stringResource(modes.fogLabel), modes::nextFog),
                        if (ownSources) MenuItem(R.string.vizo_playlists, VizoIcon.PLAYLIST) { onAction(VizoAction.PLAYLISTS) } else null,
                        if (ownSources) MenuItem(R.string.vizo_add, VizoIcon.PLUS) { openSources() } else null,
                        MenuItem(R.string.vizo_epg, VizoIcon.GUIDE) { onAction(VizoAction.GUIDE_SOURCES) },
                        MenuItem(R.string.vizo_account, VizoIcon.USER) { onAction(VizoAction.ACCOUNT) },
                        if (modes.canCheckUpdates) MenuItem(R.string.shell_check_updates, VizoIcon.UPDATE, onClick = modes::checkUpdates) else null,
                        MenuItem(R.string.vizo_full_settings, VizoIcon.SETTINGS) { onAction(VizoAction.SETTINGS) },
                    ) + settingsExtras.map { MenuItem(0, it.icon, onClick = it.onClick).apply { name = it.title } }
                }
                VizoMenu(rows, palette, television, modes.frames, focus, Modifier.weight(1f))
            }
            !hasSources -> Column(
                Modifier.fillMaxWidth().weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
            ) {
                VizoMark(palette, Modifier.size(76.dp))
                VizoText(stringResource(R.string.vizo_empty), palette.text, size = 18, strong = true, font = palette.font)
                if (ownSources) VizoButton(stringResource(R.string.vizo_add), palette, { openSources() }, Modifier.focusRequester(focus),
                    accent = true, icon = VizoIcon.PLUS, textSize = 17)
                else VizoButton(stringResource(R.string.vizo_account), palette, { onAction(VizoAction.ACCOUNT) }, Modifier.focusRequester(focus),
                    accent = true, icon = VizoIcon.BACK, textSize = 17)
            }
            else -> {
                val current = categories.indexOfFirst { it.id == modes.lastCategory }.coerceAtLeast(0)
                val asList = modes.categoryList
                if (!television && VizoAction.SYNC in available) Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    VizoButton(stringResource(R.string.vizo_sync), palette, { onAction(VizoAction.SYNC) }, Modifier.fillMaxWidth(), icon = VizoIcon.SYNC, textSize = 14)
                    if (updated != null) VizoText(updated, palette.muted, size = 12, maxLines = 3)
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (asList) 1 else if (television) 4 else 2),
                    state = grid,
                    modifier = Modifier.weight(1f),
                    // Room for the glow: the list clips whatever is drawn past its edge.
                    contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(if (asList) 8.dp else 14.dp),
                ) {
                    itemsIndexed(categories, key = { _, c -> c.id }) { index, category ->
                        val target = if (index == current) Modifier.focusRequester(focus) else Modifier
                        val open = {
                            modes.lastCategory = category.id
                            if (category.id.startsWith(SECTION)) onAction(VizoAction.valueOf(category.id.removePrefix(SECTION))) else onCategory(category.id)
                        }
                        val menu: (() -> Unit)? = onCategoryMenu?.takeIf { category.kind == VizoCategoryKind.GROUP }
                            ?.let { show -> { modes.lastCategory = category.id; show(category.id) } }
                        if (category.kind == VizoCategoryKind.RADIO) VizoRadioTile(category.title, palette, open,
                            target.fillMaxWidth().height(if (asList) 64.dp else if (television) 106.dp else 112.dp), textSize = if (television) 17 else 15, animate = modes.animate)
                        else if (asList) VizoGlassRow(category.title, palette, open, target.fillMaxWidth(), television,
                            icon = category.icon, value = category.count?.toString(), frame = modes.frames, selected = category.id.startsWith(SECTION), onLongClick = menu)
                        else VizoTile(category.title, palette, open, target.fillMaxWidth().height(if (television) 106.dp else 112.dp),
                            icon = category.icon, count = category.count?.toString(), frame = modes.frames, selected = category.id.startsWith(SECTION),
                            textSize = if (television) 17 else 15, onLongClick = menu)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(
    page: VizoPage,
    palette: VizoPalette,
    television: Boolean,
    sync: Boolean,
    onAction: (VizoAction) -> Unit,
    onBack: () -> Unit,
    onAppearance: () -> Unit,
    onPage: (VizoPage) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (television) 12.dp else 8.dp),
    ) {
        if (page == VizoPage.HOME) VizoMark(palette, Modifier.size(if (television) 38.dp else 34.dp))
        else VizoIconButton(VizoIcon.BACK, stringResource(R.string.vizo_back), palette, onBack)
        val title = when (page) {
            VizoPage.HOME -> if (television) R.string.vizo_home else R.string.vizo_short
            VizoPage.SOURCES -> R.string.vizo_sources
            VizoPage.SETTINGS -> R.string.vizo_settings
            VizoPage.MENU -> R.string.vizo_menu
        }
        VizoText(stringResource(title), palette.text, Modifier.weight(1f), size = if (television) 23 else 20, strong = true, font = palette.font, maxLines = 1)
        if (page == VizoPage.HOME) {
            VizoIconButton(VizoIcon.SEARCH, stringResource(R.string.vizo_search), palette, { onAction(VizoAction.SEARCH) }, expand = television)
            VizoIconButton(VizoIcon.GUIDE, stringResource(R.string.vizo_guide), palette, { onAction(VizoAction.GUIDE) }, expand = television)
            // Owner 25.12 (п.314): everything anew — the playlist, the guide, the portal — as in Classic.
            if (sync && television) VizoIconButton(VizoIcon.SYNC, stringResource(R.string.vizo_sync), palette, { onAction(VizoAction.SYNC) }, expand = true)
            // Owner 28.12 (п.399): a phone changes the theme from the home screen.
            if (!television) VizoIconButton(VizoIcon.PALETTE, stringResource(R.string.shell_appearance), palette, onAppearance)
            VizoIconButton(VizoIcon.MENU, stringResource(R.string.vizo_menu), palette, { onPage(VizoPage.MENU) }, expand = television)
            VizoIconButton(VizoIcon.SETTINGS, stringResource(R.string.vizo_settings), palette, { onPage(VizoPage.SETTINGS) }, expand = television)
        }
    }
}

/** The glass menu: one column on a phone, two on a television. */
@Composable
private fun VizoMenu(
    rows: List<MenuItem>, palette: VizoPalette, television: Boolean, frames: Boolean, first: FocusRequester, modifier: Modifier,
) {
    val perRow = if (television) 2 else 1
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(if (television) 12.dp else 9.dp),
    ) {
        rows.chunked(perRow).forEachIndexed { line, pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEachIndexed { i, row ->
                    val cell = Modifier.weight(1f)
                    VizoGlassRow(row.name ?: stringResource(row.title), palette, row.onClick,
                        if (line == 0 && i == 0) cell.focusRequester(first) else cell,
                        television, icon = row.icon, value = row.value, frame = frames, chevron = row.value == null)
                }
                if (pair.size < perRow) Box(Modifier.weight(1f))
            }
        }
    }
}

private enum class VizoPage { HOME, SOURCES, SETTINGS, MENU }

private class MenuItem(val title: Int, val icon: VizoIcon, val value: String? = null, val onClick: () -> Unit) {
    /** The app's own words for a line of its own ([VizoExtra]). */
    var name: String? = null
}

/** A line the app adds to a theme's menus. */
class VizoExtra(val title: String, val icon: VizoIcon, val onClick: () -> Unit)

private const val SECTION = "section:"
private const val FOCUS_TRIES = 6

/** The app's own logo in place of the themes' play sign; null = the play sign. */
val LocalShellMark = androidx.compose.runtime.staticCompositionLocalOf<(@Composable (Modifier) -> Unit)?> { null }

/** The theme's mark: a play sign in a glowing glass square. */
@Composable
fun VizoMark(palette: VizoPalette, modifier: Modifier = Modifier) {
    LocalShellMark.current?.let { own -> own(modifier); return }
    Box(modifier.vizoGlass(palette, 12.dp, selected = true), contentAlignment = Alignment.Center) {
        VizoGlyph(VizoIcon.PLAY, palette.focus, Modifier.fillMaxSize(0.5f))
    }
}
