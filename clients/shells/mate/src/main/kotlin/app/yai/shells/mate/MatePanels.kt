/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.R as ShellR
import app.yai.shells.vizo.ShellModes
import app.yai.shells.vizo.VizoGlyph
import app.yai.shells.vizo.VizoIcon
import app.yai.shells.vizo.VizoMark
import app.yai.shells.vizo.VizoPalette
import app.yai.shells.vizo.VizoText
import app.yai.shells.vizo.rememberLit
import app.yai.shells.vizo.vizoGlass
import app.yai.shells.vizo.vizoLift

/*
 * Owner 26.12 (п.359–364): Mate is one long shelf. The channels, their programme and the picture stand on it; every ◀
 * brings in what is further left — the categories, the main menu, the settings — and the channels move over for it
 * instead of being covered. Only places change while it moves (no measuring), so a set-top box keeps up.
 */

/** How far to the left the person went; kept in [ShellModes.mateLevel], so a section returns to where it was opened. */
object MateLevel {
    const val CHANNELS = 0
    const val CATEGORIES = 1
    const val MENU = 2
    const val SETTINGS = 3
}

/** Whatever sends the cursor into the page finds the open panel's row through this one. */
internal val LocalMateFocus = staticCompositionLocalOf<FocusRequester?> { null }

/** One row of a panel. [heading]: a quiet title between rows, never under the cursor. */
class MateEntry(
    val key: String,
    val label: String,
    val icon: VizoIcon? = null,
    val value: String? = null,
    val selected: Boolean = false,
    val opens: Boolean = false,
    val heading: Boolean = false,
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit = {},
)

/** What the app puts on the panels. */
class MateShell(
    val playlist: String,
    val onPlaylist: () -> Unit,
    val version: String,
    val profile: String,
    /** Rows of the categories that lead out of the channels: films and series of a portal, the radio. */
    val library: List<MateEntry>,
    val menu: List<MateEntry>,
    val settings: List<MateEntry>,
    /** The round buttons under the picture. */
    val quick: List<MateQuick>,
)

/** Where everything stands, in 1/1920 of the screen: at the channels, categories, menu, settings. */
internal object MatePlace {
    val LIST = floatArrayOf(45f, 652f, 1072f, 1292f)
    val STAGE = floatArrayOf(0f, 14f, 434f, 654f)
    val CATEGORIES = floatArrayOf(-520f, 136f, 556f, 776f)
    val STRIP = floatArrayOf(-120f, 18f, -120f, -120f)
    val MENU = floatArrayOf(-540f, -540f, 24f, -540f)
    val SETTINGS = floatArrayOf(-760f, -760f, -760f, 24f)
    const val CATEGORIES_W = 484f
    const val MENU_W = 500f
    const val SETTINGS_W = 720f
    const val STRIP_W = 96f

    fun at(stops: FloatArray, level: Float): Float {
        val i = level.toInt().coerceIn(0, stops.lastIndex - 1)
        return stops[i] + (stops[i + 1] - stops[i]) * (level - i).coerceIn(0f, 1f)
    }
}

/** The way between the levels, 0..3; everything on the shelf reads it while being placed. */
@Composable
fun rememberMateSlide(): State<Float> {
    val modes = LocalShellModes.current
    return animateFloatAsState(
        modes.mateLevel.toFloat(), if (modes.animate) tween(SLIDE_MS, easing = FastOutSlowInEasing) else snap(), label = "mateSlide",
    )
}

/** The list of channels moves over for the panels: put on a layer that starts where the list does at rest. */
fun Modifier.mateListShift(slide: State<Float>, screen: Dp): Modifier =
    offset { IntOffset(((MatePlace.at(MatePlace.LIST, slide.value) - MatePlace.LIST[0]) / 1920f * screen.toPx()).toInt(), 0) }

/** The picture keeps its place beside the list, and leaves the screen with it once the menu is out. */
fun Modifier.mateStageShift(slide: State<Float>, screen: Dp): Modifier =
    offset { IntOffset((MatePlace.at(MatePlace.STAGE, slide.value) / 1920f * screen.toPx()).toInt(), 0) }

/** The programme between them gives way to the list. */
fun mateScheduleAlpha(slide: State<Float>): Float = (1f - slide.value * 2.2f).coerceIn(0f, 1f)

private fun Modifier.matePlace(stops: FloatArray, slide: State<Float>, screen: Dp): Modifier =
    offset { IntOffset((MatePlace.at(stops, slide.value) / 1920f * screen.toPx()).toInt(), 0) }

/**
 * The panels left of the channels. [categories] are the profile's own; [active]: nothing is played over the page.
 * ◀ goes one level further, ▶ goes back towards the channels; the app puts the cursor there once the level is 0.
 */
@Composable
fun BoxScope.MatePanels(
    slide: State<Float>,
    screen: Dp,
    palette: VizoPalette,
    shell: MateShell,
    categories: List<MateEntry>,
    active: Boolean,
    /** The app can ask for the cursor to come back to the categories (their menu was closed). */
    categoriesFocus: FocusRequester = remember { FocusRequester() },
) {
    val modes = LocalShellModes.current
    val level = modes.mateLevel
    fun go(to: Int) { modes.mateLevel = to }
    // Back walks the same way to the left; from the menu the app leaves Mate itself.
    BackHandler(active && level != MateLevel.MENU) {
        go(if (level == MateLevel.SETTINGS) MateLevel.MENU else level + 1)
    }
    val near by remember { derivedStateOf { slide.value > 0.01f } }
    val menuNear by remember { derivedStateOf { slide.value > 1.01f } }
    val settingsNear by remember { derivedStateOf { slide.value > 2.01f } }
    fun w(px: Float) = screen * (px / 1920f)

    if (near || level > MateLevel.CHANNELS) {
        Column(
            Modifier.matePlace(MatePlace.CATEGORIES, slide, screen).width(w(MatePlace.CATEGORIES_W)).fillMaxHeight().padding(top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val rows = remember(shell, categories) {
                buildList {
                    add(MateEntry(PLAYLIST_ROW, shell.playlist, VizoIcon.PLAYLIST, opens = true, onClick = shell.onPlaylist))
                    addAll(categories.takeWhile { !it.heading })
                    addAll(shell.library)
                    addAll(categories.dropWhile { !it.heading })
                }
            }
            MateList(
                rows, palette, MateLevel.CATEGORIES, active, categoriesFocus,
                onLeft = { go(MateLevel.MENU) }, onRight = { go(MateLevel.CHANNELS) }, start = categories.firstOrNull { it.selected }?.key,
            )
        }
        MateStrip(shell.menu, palette, Modifier.align(Alignment.CenterStart).matePlace(MatePlace.STRIP, slide, screen).width(w(MatePlace.STRIP_W)))
    }
    if (menuNear || level >= MateLevel.MENU) MateMenu(
        palette, shell, active, onRight = { go(MateLevel.CATEGORIES) },
        modifier = Modifier.matePlace(MatePlace.MENU, slide, screen).width(w(MatePlace.MENU_W)),
    )
    if (settingsNear || level == MateLevel.SETTINGS) Column(
        Modifier.matePlace(MatePlace.SETTINGS, slide, screen).width(w(MatePlace.SETTINGS_W)).fillMaxHeight().padding(vertical = 12.dp)
            .vizoGlass(palette, 26.dp, frame = modes.frames).padding(start = 10.dp, end = 10.dp, top = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VizoText(stringResource(ShellR.string.vizo_settings), palette.text, Modifier.padding(start = 14.dp), size = 24, strong = true, font = palette.font, maxLines = 1)
        // ◀ and Back lead to the menu; ▶ does nothing, so a value is not lost by a wrong press.
        MateList(shell.settings, palette, MateLevel.SETTINGS, active, remember { FocusRequester() },
            onLeft = { go(MateLevel.MENU) }, onRight = {}, start = null)
    }
}

/** The main menu: whose player this is, then every section. */
@Composable
internal fun MateMenu(
    palette: VizoPalette,
    shell: MateShell,
    active: Boolean,
    onRight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxHeight().padding(vertical = 12.dp).vizoGlass(palette, 26.dp, frame = LocalShellModes.current.frames)
            .padding(start = 10.dp, end = 10.dp, top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            VizoMark(palette, Modifier.size(46.dp))
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                VizoText(stringResource(R.string.mate_brand), palette.text, size = 19, strong = true, font = palette.font, maxLines = 1)
                VizoText(shell.version, palette.accent, size = 14, strong = true, font = palette.font, maxLines = 1)
            }
        }
        Column(Modifier.padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            VizoText(shell.profile, palette.text, size = 16, strong = true, font = palette.font, maxLines = 1)
            VizoText(shell.playlist, palette.muted, size = 14, font = palette.font, maxLines = 1)
        }
        MateList(shell.menu, palette, MateLevel.MENU, active, remember { FocusRequester() }, onLeft = {}, onRight = onRight, start = shell.menu.firstOrNull { it.selected }?.key)
    }
}

/** What the menu holds, as icons at the edge: seen from the categories, reached with one more ◀. */
@Composable
private fun MateStrip(menu: List<MateEntry>, palette: VizoPalette, modifier: Modifier) {
    Column(
        modifier.vizoGlass(palette, 24.dp, frame = LocalShellModes.current.frames).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        menu.forEach { if (it.icon != null) VizoGlyph(it.icon, if (it.selected) palette.accent else palette.text, Modifier.size(25.dp)) }
    }
}

/**
 * A panel's rows. The cursor comes back to the row it left ([start] the first time), ▲ / ▼ stay inside, ◀ and ▶ are the
 * panel's own.
 */
@Composable
internal fun MateList(
    rows: List<MateEntry>,
    palette: VizoPalette,
    level: Int,
    shown: Boolean,
    focus: FocusRequester,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    start: String?,
) {
    val modes = LocalShellModes.current
    val active = shown && modes.mateLevel == level
    // Kept outside the page: a section opened from here comes back to its row.
    var last by remember { mutableStateOf(modes.mateRows[level]) }
    val entry = LocalMateFocus.current
    val state = rememberLazyListState()
    val first = rows.firstOrNull { !it.heading }?.key
    val target = (last ?: start)?.takeIf { key -> rows.any { it.key == key } } ?: start?.takeIf { key -> rows.any { it.key == key } } ?: first
    // Rows still loading come later than the panel: asked again then, but never against a cursor already inside.
    var inside by remember { mutableStateOf(false) }
    LaunchedEffect(active, target != null) {
        if (!active || inside) return@LaunchedEffect
        val at = rows.indexOfFirst { it.key == target }
        if (at >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == at }) state.scrollToItem((at - 2).coerceAtLeast(0))
        repeat(FOCUS_TRIES) {
            withFrameNanos { }
            if (runCatching { focus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    LazyColumn(
        Modifier.fillMaxWidth().onFocusChanged { inside = it.hasFocus }.onPreviewKeyEvent {
            if (it.key != Key.DirectionLeft && it.key != Key.DirectionRight) return@onPreviewKeyEvent false
            if (it.type == KeyEventType.KeyDown) { if (it.key == Key.DirectionLeft) onLeft() else onRight() }
            true
        }.focusGroup(),
        state = state,
        // The neon light around a row needs room at the sides.
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(rows, key = { _, row -> row.key }) { _, row ->
            if (row.heading) VizoText(row.label, palette.muted, Modifier.padding(start = 14.dp, top = 12.dp, bottom = 6.dp),
                size = 15, strong = true, font = palette.font, maxLines = 1)
            else MateRow(row, palette, (if (row.key != target) Modifier else if (active && entry != null) Modifier.focusRequester(focus).focusRequester(entry) else Modifier.focusRequester(focus))
                .onFocusChanged { if (it.isFocused) { last = row.key; modes.mateRows[level] = row.key } })
        }
    }
}

/** A row in big letters: plain at rest, the neon glass under the cursor. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MateRow(row: MateEntry, palette: VizoPalette, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    val press = if (row.onLongClick == null) Modifier.clickable(interaction, null, role = Role.Button, onClick = row.onClick)
        else Modifier.combinedClickable(interaction, null, role = Role.Button, onLongClick = row.onLongClick, onClick = row.onClick)
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp).vizoLift(lit, 1.02f)
            .then(if (lit || row.selected) Modifier.vizoGlass(palette, 16.dp, lit = lit, selected = row.selected) else Modifier)
            .then(press).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (row.icon != null) VizoGlyph(row.icon, if (lit) palette.text else palette.accent, Modifier.size(23.dp))
        VizoText(row.label, palette.text, Modifier.weight(1f), size = 17, strong = true, font = palette.font, maxLines = 2)
        if (row.value != null) VizoText(row.value, if (lit) palette.text else palette.muted, size = 14, strong = true, font = palette.font, maxLines = 1)
        if (row.opens) VizoGlyph(VizoIcon.CHEVRON, if (lit) palette.text else palette.muted, Modifier.size(15.dp))
    }
}

private const val PLAYLIST_ROW = "__playlist__"
private const val SLIDE_MS = 340
private const val FOCUS_TRIES = 8
