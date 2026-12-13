/*
 * Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy.
 */
package app.yai.shells.vizo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.withFrameNanos

data class VizoPalette(
    val background: Color,
    val surface: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val focus: Color,
)

enum class VizoSource { M3U, XTREAM, STALKER }

enum class VizoAction { CONTINUE, ACCOUNT, REMOTE, SEARCH, GUIDE, PLAYLISTS, GUIDE_SOURCES, SETTINGS }

data class VizoCategory(val id: String, val title: String, val count: Int? = null)

@Composable
fun ShellSettingsButton(palette: VizoPalette, onClick: () -> Unit, modifier: Modifier = Modifier) {
    VizoButton(stringResource(R.string.vizo_settings), palette, onClick, modifier)
}

@Composable
fun VizoHome(
    palette: VizoPalette,
    television: Boolean,
    categories: List<VizoCategory>,
    hasSources: Boolean,
    canContinue: Boolean,
    onAppearance: () -> Unit,
    onCategory: (String) -> Unit,
    onAction: (VizoAction) -> Unit,
    onAddSource: (VizoSource) -> Unit,
    modifier: Modifier = Modifier,
    firstFocus: FocusRequester? = null,
) {
    var page by rememberSaveable { mutableStateOf(VizoPage.HOME) }
    val internalFocus = remember { FocusRequester() }
    val focus = firstFocus ?: internalFocus
    var sourcesParent by rememberSaveable { mutableStateOf(VizoPage.HOME) }
    fun openSources() {
        sourcesParent = page
        page = VizoPage.SOURCES
    }
    fun goBack() {
        page = if (page == VizoPage.SOURCES) sourcesParent else VizoPage.HOME
    }
    BackHandler(enabled = page != VizoPage.HOME) { goBack() }
    LaunchedEffect(page, television) {
        if (television) {
            withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
    }

    val modes = LocalShellModes.current
    val menu = when (page) {
        VizoPage.SOURCES -> listOf(
            MenuItem(R.string.vizo_m3u) { onAddSource(VizoSource.M3U) },
            MenuItem(R.string.vizo_xtream) { onAddSource(VizoSource.XTREAM) },
            MenuItem(R.string.vizo_stalker) { onAddSource(VizoSource.STALKER) },
        )
        VizoPage.SETTINGS -> listOfNotNull(
            if (canContinue) MenuItem(R.string.vizo_continue) { onAction(VizoAction.CONTINUE) } else null,
            if (!television) MenuItem(R.string.vizo_remote) { onAction(VizoAction.REMOTE) } else null,
            MenuItem(R.string.shell_appearance, onAppearance),
            if (modes.canCheckUpdates) MenuItem(R.string.shell_check_updates, modes::checkUpdates) else null,
            MenuItem(R.string.vizo_account) { onAction(VizoAction.ACCOUNT) },
            MenuItem(R.string.vizo_playlists) { onAction(VizoAction.PLAYLISTS) },
            MenuItem(R.string.vizo_add) { openSources() },
            MenuItem(R.string.vizo_epg) { onAction(VizoAction.GUIDE_SOURCES) },
            MenuItem(R.string.vizo_full_settings) { onAction(VizoAction.SETTINGS) },
        )
        VizoPage.HOME -> emptyList()
    }

    // Owner 14.12 (п.216): the settings pages sit on a soft glow instead of a flat colour, for the glass rows.
    val pageBackground = if (page == VizoPage.HOME) Modifier.background(palette.background)
    else Modifier.background(palette.background).background(
        androidx.compose.ui.graphics.Brush.radialGradient(
            listOf(palette.accent.copy(alpha = 0.20f), Color.Transparent),
            center = Offset(0f, 0f), radius = 1400f,
        ),
    )
    Column(
        modifier.fillMaxSize().then(pageBackground)
            .padding(horizontal = if (television) 18.dp else 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VizoMark(palette.accent, Modifier.size(if (television) 32.dp else 28.dp))
            val title = when (page) {
                VizoPage.HOME -> R.string.vizo_home
                VizoPage.SOURCES -> R.string.vizo_sources
                VizoPage.SETTINGS -> R.string.vizo_settings
            }
            VizoText(stringResource(title), palette.text, Modifier.weight(1f), size = if (television) 20 else 18, strong = true)
            val target = if (television) Modifier.focusRequester(focus) else Modifier
            if (page == VizoPage.HOME) {
                VizoTool(VizoToolIcon.SEARCH, stringResource(R.string.vizo_search), television, palette,
                    { onAction(VizoAction.SEARCH) })
                VizoTool(VizoToolIcon.GUIDE, stringResource(R.string.vizo_guide), television, palette,
                    { onAction(VizoAction.GUIDE) })
                VizoTool(VizoToolIcon.SETTINGS, stringResource(R.string.vizo_settings), television, palette,
                    { page = VizoPage.SETTINGS }, target)
            } else {
                VizoButton(stringResource(R.string.vizo_back), palette, { goBack() }, target)
            }
        }

        if (page != VizoPage.HOME) {
            // Owner 14.12 (п.216): «жидкое стекло» — glass rows, two columns on a television.
            val perRow = if (television) 2 else 1
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                menu.chunked(perRow).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        pair.forEach { row ->
                            VizoGlassRow(stringResource(row.title), palette, row.onClick, Modifier.weight(1f), television)
                        }
                        if (pair.size < perRow) Box(Modifier.weight(1f))
                    }
                }
            }
        } else if (!hasSources) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    VizoMark(palette.accent, Modifier.size(72.dp))
                    VizoText(stringResource(R.string.vizo_empty), palette.text)
                }
            }
            VizoButton(stringResource(R.string.vizo_add), palette, { openSources() },
                Modifier.fillMaxWidth(), accent = true)
        } else if (television) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                items(categories, key = { it.id }) { category ->
                    VizoButton(category.title, palette, { onCategory(category.id) }, Modifier.height(84.dp), count = category.count, textSize = 18)
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(categories, key = { it.id }) { category ->
                    VizoButton(category.title, palette, { onCategory(category.id) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), count = category.count, textSize = 16)
                }
            }
        }
    }
}

private enum class VizoPage { HOME, SOURCES, SETTINGS }

private data class MenuItem(val title: Int, val onClick: () -> Unit)

@Composable
fun VizoButton(
    label: String,
    palette: VizoPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    count: Int? = null,
    textSize: Int = 15,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(13.dp)
    val line = when {
        focused -> palette.focus
        accent -> palette.accent.copy(alpha = 0.65f)
        else -> Color.Transparent
    }
    Row(
        modifier.heightIn(min = 48.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(if (focused || accent) palette.accent.copy(alpha = 0.14f) else palette.surface)
            .border(if (focused) 2.dp else 1.dp, line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (count == null) {
            VizoText(label, palette.text, size = textSize, strong = focused || accent)
        } else {
            VizoText(label, palette.text, Modifier.weight(1f), size = textSize, strong = focused)
            VizoText(count.toString(), palette.muted, size = 13)
        }
    }
}

/**
 * Owner 14.12 (п.216): a settings row in «liquid glass» — a translucent fill that is lighter at the top, a thin
 * light edge, a soft accent glow and a slight lift on focus, the name in a clean medium weight and a chevron.
 */
@Composable
fun VizoGlassRow(
    label: String,
    palette: VizoPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    television: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.dp)
    val fill = if (focused) {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(palette.accent.copy(alpha = 0.34f), palette.accent.copy(alpha = 0.14f)))
    } else {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.11f), Color.White.copy(alpha = 0.035f)))
    }
    val edge = if (focused) {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(palette.focus, palette.accent.copy(alpha = 0.6f)))
    } else {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.06f)))
    }
    Row(
        modifier
            .heightIn(min = if (television) 72.dp else 58.dp)
            .graphicsLayer { val k = if (focused) 1.025f else 1f; scaleX = k; scaleY = k }
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(palette.surface.copy(alpha = 0.55f))
            .background(fill)
            .border(if (focused) 2.dp else 1.dp, edge, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(
                androidx.compose.ui.graphics.Brush.linearGradient(listOf(palette.accent, palette.focus)),
            ),
        )
        BasicText(
            text = label,
            modifier = Modifier.weight(1f),
            style = TextStyle(
                color = palette.text,
                fontSize = (if (television) 19 else 16).sp,
                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
                fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
                letterSpacing = (-0.2).sp,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        BasicText(
            text = "›",
            style = TextStyle(color = if (focused) palette.text else palette.muted, fontSize = (if (television) 26 else 22).sp, fontWeight = FontWeight.Light),
        )
    }
}

@Composable
fun VizoText(text: String, color: Color, modifier: Modifier = Modifier, size: Int = 15, strong: Boolean = false) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(color = color, fontSize = size.sp, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

private enum class VizoToolIcon { SEARCH, GUIDE, SETTINGS }

@Composable
private fun VizoTool(
    icon: VizoToolIcon,
    label: String,
    television: Boolean,
    palette: VizoPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.size(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(if (focused) palette.accent.copy(alpha = 0.18f) else palette.surface)
            .border(1.dp, if (focused) palette.focus else Color.Transparent, shape)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(if (television) 24.dp else 21.dp)) {
            val u = size.minDimension / 24f
            val stroke = 1.8f * u
            fun point(x: Float, y: Float) = Offset(x * u, y * u)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
                drawLine(palette.text, point(x1, y1), point(x2, y2), stroke)
            when (icon) {
                VizoToolIcon.SEARCH -> {
                    drawCircle(palette.text, 6f * u, point(10f, 10f), style = Stroke(stroke))
                    line(14.5f, 14.5f, 21f, 21f)
                }
                VizoToolIcon.GUIDE -> {
                    drawRect(palette.text, point(3f, 4f), Size(18f * u, 16f * u), style = Stroke(stroke))
                    line(3f, 9f, 21f, 9f)
                    line(8f, 9f, 8f, 20f)
                    line(8f, 14.5f, 21f, 14.5f)
                }
                VizoToolIcon.SETTINGS -> {
                    for ((y, x) in listOf(5f to 8f, 12f to 15f, 19f to 11f)) {
                        line(3f, y, 21f, y)
                        drawCircle(palette.text, 2.4f * u, point(x, y))
                    }
                }
            }
        }
    }
}

@Composable
private fun VizoMark(accent: Color, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.17f)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(23.dp)) {
            val width = size.width
            val height = size.height
            val mark = Path().apply {
                moveTo(width * 0.06f, height * 0.24f)
                lineTo(width * 0.35f, height * 0.24f)
                lineTo(width * 0.51f, height * 0.56f)
                lineTo(width * 0.74f, height * 0.15f)
                lineTo(width * 0.98f, height * 0.15f)
                lineTo(width * 0.51f, height * 0.87f)
                close()
            }
            drawPath(mark, accent)
        }
    }
}
