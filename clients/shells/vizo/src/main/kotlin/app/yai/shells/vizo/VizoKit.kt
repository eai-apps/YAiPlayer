/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The Vizo / Mate look (owner 23.12, п.242): neon light and «liquid glass» — one set of parts for both themes, so
 * every screen lights up the same way. Everything is drawn with plain gradients and strokes, without blur or
 * elevation shadows: a set-top box redraws it on every key press.
 */

data class VizoPalette(
    val background: Color,
    val surface: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val focus: Color,
    /** The app's own main font (Settings › Appearance › Font); null = the system one. */
    val font: FontFamily? = null,
)

/** True while Vizo or Mate is on: the app's shared controls add the neon light to their focus. */
val LocalShellNeon = staticCompositionLocalOf { false }

/** The page behind every Vizo / Mate screen: the app's page colour with two soft lights. */
fun Modifier.vizoBackdrop(palette: VizoPalette): Modifier = drawWithCache {
    val top = Brush.radialGradient(
        listOf(palette.accent.copy(alpha = 0.20f), Color.Transparent),
        center = Offset(size.width * 0.08f, 0f), radius = size.maxDimension * 0.62f,
    )
    val second = lerp(palette.accent, Color(0xFF6E5BFF), 0.72f)
    val bottom = Brush.radialGradient(
        listOf(second.copy(alpha = 0.18f), Color.Transparent),
        center = Offset(size.width, size.height), radius = size.maxDimension * 0.60f,
    )
    onDrawBehind {
        drawRect(palette.background)
        drawRect(top)
        drawRect(bottom)
    }
}

/**
 * A pane of glass. Idle: a faint translucent fill, lighter at the top, and (with [frame]) a thin light edge.
 * [selected]: the accent shows through. [lit] (focused or pressed): an accent fill, a bright edge and a neon glow
 * around it. The glow is drawn outside the bounds, so nothing after this may clip it.
 */
fun Modifier.vizoGlass(
    palette: VizoPalette,
    radius: Dp,
    lit: Boolean = false,
    selected: Boolean = false,
    frame: Boolean = true,
): Modifier = drawWithCache {
    val r = CornerRadius(radius.toPx())
    val fill = when {
        lit -> Brush.verticalGradient(listOf(palette.accent.copy(alpha = 0.46f), palette.accent.copy(alpha = 0.20f)))
        selected -> Brush.verticalGradient(listOf(palette.accent.copy(alpha = 0.24f), palette.accent.copy(alpha = 0.10f)))
        // «Без рамок»: only a breath of glass, so the switch is seen at once.
        !frame -> Brush.verticalGradient(listOf(palette.text.copy(alpha = 0.045f), palette.text.copy(alpha = 0.03f)))
        else -> Brush.verticalGradient(listOf(palette.text.copy(alpha = 0.105f), palette.text.copy(alpha = 0.045f)))
    }
    val sheen = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = if (lit) 0.20f else if (frame || selected) 0.055f else 0f), Color.Transparent), endY = size.height * 0.5f,
    )
    val edge = when {
        lit -> Brush.linearGradient(listOf(palette.focus, palette.accent, palette.focus))
        selected -> Brush.verticalGradient(listOf(palette.accent.copy(alpha = 0.75f), palette.accent.copy(alpha = 0.30f)))
        else -> Brush.verticalGradient(listOf(palette.text.copy(alpha = 0.26f), palette.text.copy(alpha = 0.06f)))
    }
    val line = (if (lit) 2.dp else 1.dp).toPx()
    onDrawBehind {
        if (lit) for ((spread, alpha) in GLOW) {
            // One wide stroke just outside the edge per step; together they fall off like a blurred light.
            val w = spread.dp.toPx()
            drawRoundRect(
                palette.accent.copy(alpha = alpha),
                topLeft = Offset(-w / 2f, -w / 2f), size = Size(size.width + w, size.height + w),
                cornerRadius = CornerRadius(r.x + w / 2f), style = Stroke(w),
            )
        }
        drawRoundRect(fill, cornerRadius = r)
        drawRoundRect(sheen, cornerRadius = r)
        if (frame || lit || selected) drawRoundRect(
            edge, topLeft = Offset(line / 2f, line / 2f), size = Size(size.width - line, size.height - line),
            cornerRadius = CornerRadius((r.x - line / 2f).coerceAtLeast(0f)), style = Stroke(line),
        )
    }
}

internal val GLOW = listOf(3f to 0.26f, 7f to 0.15f, 12f to 0.085f, 18f to 0.045f)

/** Pressed or focused, with the small lift both share. */
@Composable
fun rememberLit(interaction: MutableInteractionSource): Boolean {
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    return focused || pressed
}

@Composable
fun Modifier.vizoLift(lit: Boolean, to: Float = 1.03f): Modifier {
    val scale by animateFloatAsState(if (lit) to else 1f, tween(140), label = "vizoLift")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
fun VizoText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    size: Int = 15,
    strong: Boolean = false,
    font: FontFamily? = null,
    maxLines: Int = 2,
    centered: Boolean = false,
    weight: FontWeight = if (strong) FontWeight.Bold else FontWeight.Medium,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color, fontSize = size.sp, lineHeight = (size * 1.22f).sp, fontFamily = font,
            fontWeight = weight,
            letterSpacing = if (size >= 20) (-0.3).sp else 0.sp,
            textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Unspecified,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A glass button: an optional icon and a short label. */
@Composable
fun VizoButton(
    label: String,
    palette: VizoPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    icon: VizoIcon? = null,
    textSize: Int = 15,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    Row(
        modifier
            .heightIn(min = 44.dp)
            .vizoLift(lit)
            .vizoGlass(palette, 16.dp, lit = lit, selected = accent)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (icon != null) VizoGlyph(icon, if (lit) palette.text else palette.accent, Modifier.size(19.dp))
        VizoText(label, palette.text, size = textSize, strong = true, font = palette.font, maxLines = 1)
    }
}

/**
 * A round glass icon button of the header. [expand]: under the remote's cursor it says its name beside the icon (owner
 * 25.12, п.313: «непонятно, что это означает — часики назад»).
 */
@Composable
fun VizoIconButton(
    icon: VizoIcon, label: String, palette: VizoPalette, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, expand: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    val focused by interaction.collectIsFocusedAsState()
    val named = expand && focused
    Row(
        modifier
            .height(46.dp)
            .vizoLift(lit, if (named) 1.03f else 1.07f)
            .vizoGlass(palette, 23.dp, lit = lit, selected = selected)
            .semantics { contentDescription = label }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            // It opens into its name and closes again, not in one jump (owner 26.12, п.357). Inside the glass: the
            // animation cuts off what is outside it, and that was the neon light.
            .then(if (expand) Modifier.animateContentSize(tween(200)) else Modifier)
            .then(if (named) Modifier else Modifier.width(46.dp))
            .padding(horizontal = if (named) 15.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (named) Arrangement.spacedBy(9.dp) else Arrangement.Center,
    ) {
        VizoGlyph(icon, if (selected && !lit) palette.accent else palette.text, Modifier.size(21.dp))
        if (named) VizoText(label, palette.text, size = 15, strong = true, font = palette.font, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.vizoClick(interaction: MutableInteractionSource, onClick: () -> Unit, onLongClick: (() -> Unit)?): Modifier =
    if (onLongClick == null) clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
    else combinedClickable(interactionSource = interaction, indication = null, role = Role.Button, onLongClick = onLongClick, onClick = onClick)

/** A menu / settings line: icon, name, the current value (or a count) and a chevron. */
@Composable
fun VizoGlassRow(
    label: String,
    palette: VizoPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    television: Boolean = true,
    icon: VizoIcon? = null,
    value: String? = null,
    frame: Boolean = true,
    selected: Boolean = false,
    chevron: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    Row(
        modifier
            .heightIn(min = if (television) 60.dp else 56.dp)
            .vizoLift(lit, 1.02f)
            .vizoGlass(palette, 18.dp, lit = lit, selected = selected, frame = frame)
            .vizoClick(interaction, onClick, onLongClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        if (icon != null) VizoIconChip(icon, palette, lit)
        VizoText(label, palette.text, Modifier.weight(1f), size = 16, strong = true, font = palette.font)
        if (value != null) VizoText(value, if (lit) palette.text else palette.accent, size = 14, strong = true, font = palette.font, maxLines = 1)
        if (chevron) VizoGlyph(VizoIcon.CHEVRON, if (lit) palette.text else palette.muted, Modifier.size(16.dp))
    }
}

/** A tile: the icon and the count on top, the name (two lines at most) below. */
@Composable
fun VizoTile(
    label: String,
    palette: VizoPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: VizoIcon? = null,
    count: String? = null,
    frame: Boolean = true,
    selected: Boolean = false,
    textSize: Int = 17,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    Column(
        modifier
            .vizoLift(lit)
            .vizoGlass(palette, 20.dp, lit = lit, selected = selected, frame = frame)
            .vizoClick(interaction, onClick, onLongClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) VizoIconChip(icon, palette, lit)
            Spacer(Modifier.weight(1f))
            if (count != null) VizoText(count, if (lit) palette.text else palette.muted, size = 14, strong = true, font = palette.font, maxLines = 1)
        }
        VizoText(label, palette.text, size = textSize, strong = true, font = palette.font)
    }
}

@Composable
fun VizoIconChip(icon: VizoIcon, palette: VizoPalette, lit: Boolean, side: Dp = 34.dp) {
    Box(
        Modifier.size(side).drawWithCache {
            val fill = Brush.linearGradient(
                listOf(palette.accent.copy(alpha = if (lit) 0.62f else 0.30f), palette.accent.copy(alpha = if (lit) 0.34f else 0.10f)),
            )
            onDrawBehind { drawRoundRect(fill, cornerRadius = CornerRadius((side * 0.32f).toPx())) }
        },
        contentAlignment = Alignment.Center,
    ) { VizoGlyph(icon, if (lit) palette.text else palette.focus, Modifier.size(side * 0.56f)) }
}

/** The thin progress line of the programme on air. */
@Composable
fun VizoProgress(fraction: Float, palette: VizoPalette, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().size(4.dp)) {
        val r = CornerRadius(size.height / 2f)
        drawRoundRect(palette.text.copy(alpha = 0.16f), cornerRadius = r)
        val w = size.width * fraction.coerceIn(0f, 1f)
        if (w > 0f) drawRoundRect(
            Brush.horizontalGradient(listOf(palette.accent, palette.focus)), size = Size(w, size.height), cornerRadius = r,
        )
    }
}

enum class VizoIcon {
    SEARCH, MENU, GUIDE, SETTINGS, PLAY, HEART, CLOCK, REWIND, TV, FILM, SERIES, RADIO, SPORT, DOWNLOAD, SYNC, USER,
    PALETTE, PLUS, PLAYLIST, LOCK, REMOTE, FRAME, TILES, LIST, BACK, CHEVRON, UPDATE, KIDS, NEWS, FULLSCREEN, FOLDER,
    PAUSE, STEP_BACK, STEP_FORWARD, LIVE, INFO, SUBTITLES, SOUND, SORT, BOLT, MOON, FOG, STOP, EXPAND_DOWN, CLIP;

    companion object {
        /** An icon for a provider's category, guessed from its name (ru / uk / en / de); a folder otherwise. */
        fun forCategory(title: String): VizoIcon {
            val t = title.lowercase()
            fun has(vararg words: String) = words.any { it in t }
            return when {
                has("кино", "кіно", "фильм", "фільм", "movie", "film", "cinema", "kino") -> FILM
                has("спорт", "sport", "футбол", "football") -> SPORT
                has("музык", "музик", "music", "musik", "радио", "радіо", "radio") -> RADIO
                has("детск", "дитяч", "мульт", "kids", "child", "kinder") -> KIDS
                has("новост", "новин", "информац", "інформац", "news", "nachricht") -> NEWS
                has("сериал", "серіал", "series", "serien") -> SERIES
                else -> FOLDER
            }
        }
    }
}

/** The icons, drawn on a 24-unit grid with round strokes. */
@Composable
fun VizoGlyph(icon: VizoIcon, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val stroke = Stroke(1.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        fun line(vararg xy: Float, close: Boolean = false, fill: Boolean = false) {
            val path = Path().apply {
                moveTo(xy[0] * u, xy[1] * u)
                for (i in 2 until xy.size step 2) lineTo(xy[i] * u, xy[i + 1] * u)
                if (close) close()
            }
            if (fill) drawPath(path, color) else drawPath(path, color, style = stroke)
        }
        fun box(x: Float, y: Float, w: Float, h: Float, r: Float = 2.5f) =
            drawRoundRect(color, p(x, y), Size(w * u, h * u), CornerRadius(r * u), style = stroke)
        fun ring(x: Float, y: Float, r: Float) = drawCircle(color, r * u, p(x, y), style = stroke)
        fun dot(x: Float, y: Float, r: Float) = drawCircle(color, r * u, p(x, y))
        fun arc(x: Float, y: Float, r: Float, from: Float, sweep: Float) =
            drawArc(color, from, sweep, false, p(x - r, y - r), Size(2 * r * u, 2 * r * u), style = stroke)
        when (icon) {
            VizoIcon.SEARCH -> { ring(10.5f, 10.5f, 6.5f); line(15.5f, 15.5f, 21f, 21f) }
            VizoIcon.MENU -> { line(4f, 6.5f, 20f, 6.5f); line(4f, 12f, 20f, 12f); line(4f, 17.5f, 14f, 17.5f) }
            VizoIcon.GUIDE -> { box(3f, 4.5f, 18f, 15.5f); line(3f, 9.5f, 21f, 9.5f); line(9f, 9.5f, 9f, 20f); line(12.5f, 14.5f, 17.5f, 14.5f) }
            VizoIcon.SETTINGS -> {
                line(4f, 6f, 20f, 6f); line(4f, 12f, 20f, 12f); line(4f, 18f, 20f, 18f)
                dot(9f, 6f, 2.6f); dot(15.5f, 12f, 2.6f); dot(8f, 18f, 2.6f)
            }
            VizoIcon.PLAY -> line(7f, 4.5f, 19f, 12f, 7f, 19.5f, close = true, fill = true)
            VizoIcon.HEART -> drawPath(
                Path().apply {
                    moveTo(12f * u, 20f * u)
                    cubicTo(4f * u, 14.5f * u, 3f * u, 11f * u, 3f * u, 8.8f * u)
                    cubicTo(3f * u, 3.6f * u, 9.6f * u, 2.6f * u, 12f * u, 7f * u)
                    cubicTo(14.4f * u, 2.6f * u, 21f * u, 3.6f * u, 21f * u, 8.8f * u)
                    cubicTo(21f * u, 11f * u, 20f * u, 14.5f * u, 12f * u, 20f * u)
                    close()
                },
                color,
            )
            VizoIcon.CLOCK -> { ring(12f, 12f, 8.5f); line(12f, 7f, 12f, 12f, 15.5f, 14f) }
            VizoIcon.REWIND -> { arc(12f, 12.5f, 8f, -140f, 300f); line(4.6f, 4.2f, 5.6f, 9.2f, 10.4f, 8.2f); line(12f, 8.5f, 12f, 13f, 15f, 14.5f) }
            VizoIcon.TV -> { box(3f, 6.5f, 18f, 12.5f, 3f); line(8f, 2.8f, 12f, 6.5f, 16f, 2.8f); line(8f, 21.5f, 16f, 21.5f) }
            VizoIcon.FILM -> { box(3f, 5f, 18f, 14f); line(8f, 5f, 8f, 19f); line(16f, 5f, 16f, 19f); line(3f, 12f, 21f, 12f) }
            VizoIcon.SERIES -> { box(3f, 8f, 14f, 12f); line(7f, 4f, 19f, 4f); line(21f, 6f, 21f, 16f); line(8.5f, 11.5f, 12.8f, 14f, 8.5f, 16.5f, close = true, fill = true) }
            VizoIcon.RADIO -> { ring(7f, 18f, 2.6f); ring(17.5f, 16f, 2.6f); line(9.6f, 18f, 9.6f, 6f, 20.1f, 3.8f, 20.1f, 16f) }
            VizoIcon.SPORT -> { ring(12f, 12f, 8.7f); line(12f, 8f, 15.8f, 10.8f, 14.4f, 15.2f, 9.6f, 15.2f, 8.2f, 10.8f, close = true); line(12f, 3.5f, 12f, 8f); line(15.8f, 10.8f, 20f, 9.4f); line(8.2f, 10.8f, 4f, 9.4f) }
            VizoIcon.DOWNLOAD -> { line(12f, 3.5f, 12f, 15f); line(7f, 10.5f, 12f, 15.5f, 17f, 10.5f); line(4f, 20f, 20f, 20f) }
            VizoIcon.SYNC, VizoIcon.UPDATE -> {
                arc(12f, 12f, 7.8f, -165f, 140f); arc(12f, 12f, 7.8f, 15f, 140f)
                line(20.3f, 4.5f, 19.8f, 9.3f, 15f, 8.8f); line(3.7f, 19.5f, 4.2f, 14.7f, 9f, 15.2f)
            }
            VizoIcon.USER -> { ring(12f, 8f, 4f); arc(12f, 21f, 8f, 190f, 160f) }
            VizoIcon.PALETTE -> { ring(12f, 12f, 8.8f); dot(8.4f, 9.4f, 1.5f); dot(12.4f, 7.3f, 1.5f); dot(16.2f, 10f, 1.5f); dot(9f, 14.6f, 1.5f) }
            VizoIcon.PLUS -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
            VizoIcon.PLAYLIST -> { line(4f, 6f, 16f, 6f); line(4f, 11.5f, 12f, 11.5f); line(4f, 17f, 10f, 17f); line(14f, 12f, 20.5f, 16f, 14f, 20f, close = true, fill = true) }
            VizoIcon.LOCK -> { box(5f, 10.5f, 14f, 10f); arc(12f, 10.5f, 4.2f, 180f, 180f) }
            VizoIcon.REMOTE -> { box(7f, 2.5f, 10f, 19f, 4f); ring(12f, 8.5f, 2.3f); dot(12f, 14.5f, 1.2f); dot(12f, 18f, 1.2f) }
            VizoIcon.FRAME -> { box(3.5f, 3.5f, 17f, 17f, 4f); box(8f, 8f, 8f, 8f, 2f) }
            VizoIcon.TILES -> { box(3.5f, 3.5f, 7f, 7f, 2f); box(13.5f, 3.5f, 7f, 7f, 2f); box(3.5f, 13.5f, 7f, 7f, 2f); box(13.5f, 13.5f, 7f, 7f, 2f) }
            VizoIcon.LIST -> { for (y in listOf(6f, 12f, 18f)) { dot(4.5f, y, 1.5f); line(9f, y, 20.5f, y) } }
            VizoIcon.BACK -> { line(20f, 12f, 4.5f, 12f); line(10.5f, 5.5f, 4f, 12f, 10.5f, 18.5f) }
            VizoIcon.CHEVRON -> line(9f, 5f, 16f, 12f, 9f, 19f)
            VizoIcon.KIDS -> { ring(12f, 12f, 8.8f); dot(9f, 10f, 1.4f); dot(15f, 10f, 1.4f); arc(12f, 12.5f, 4.2f, 20f, 140f) }
            VizoIcon.NEWS -> { box(3f, 5f, 18f, 14f); line(6.5f, 9f, 11f, 9f, 11f, 13f, 6.5f, 13f, close = true); line(14f, 9f, 17.5f, 9f); line(14f, 13f, 17.5f, 13f); line(6.5f, 16f, 17.5f, 16f) }
            VizoIcon.FULLSCREEN -> { line(4f, 9f, 4f, 4f, 9f, 4f); line(15f, 4f, 20f, 4f, 20f, 9f); line(20f, 15f, 20f, 20f, 15f, 20f); line(9f, 20f, 4f, 20f, 4f, 15f) }
            VizoIcon.PAUSE -> { line(8.5f, 5f, 8.5f, 19f); line(15.5f, 5f, 15.5f, 19f) }
            VizoIcon.STEP_BACK -> { line(12f, 6f, 4f, 12f, 12f, 18f, close = true, fill = true); line(20f, 6f, 12f, 12f, 20f, 18f, close = true, fill = true) }
            VizoIcon.STEP_FORWARD -> { line(4f, 6f, 12f, 12f, 4f, 18f, close = true, fill = true); line(12f, 6f, 20f, 12f, 12f, 18f, close = true, fill = true) }
            VizoIcon.LIVE -> { dot(12f, 12f, 2.6f); arc(12f, 12f, 6f, -50f, 100f); arc(12f, 12f, 6f, 130f, 100f); arc(12f, 12f, 9.6f, -50f, 100f); arc(12f, 12f, 9.6f, 130f, 100f) }
            VizoIcon.INFO -> { ring(12f, 12f, 8.8f); dot(12f, 7.9f, 1.3f); line(12f, 11.5f, 12f, 16.5f) }
            VizoIcon.SUBTITLES -> { box(3f, 5f, 18f, 14f, 3f); line(6.5f, 11.5f, 11f, 11.5f); line(14f, 11.5f, 17.5f, 11.5f); line(6.5f, 15f, 9f, 15f); line(12f, 15f, 17.5f, 15f) }
            VizoIcon.SOUND -> { line(4f, 9.5f, 7.5f, 9.5f, 12f, 5.5f, 12f, 18.5f, 7.5f, 14.5f, 4f, 14.5f, close = true); arc(12f, 12f, 4f, -45f, 90f); arc(12f, 12f, 8f, -45f, 90f) }
            VizoIcon.SORT -> { line(4f, 6.5f, 20f, 6.5f); line(7f, 12f, 17f, 12f); line(10f, 17.5f, 14f, 17.5f) }
            VizoIcon.BOLT -> line(13f, 2.8f, 5f, 13.5f, 11.4f, 13.5f, 10.4f, 21.2f, 19f, 10f, 12.6f, 10f, close = true)
            VizoIcon.MOON -> drawPath(
                Path().apply {
                    moveTo(10f * u, 3.6f * u)
                    cubicTo(5.4f * u, 4.8f * u, 3.2f * u, 9.4f * u, 4.4f * u, 13.6f * u)
                    cubicTo(6f * u, 19.6f * u, 14f * u, 22f * u, 19.6f * u, 15.4f * u)
                    cubicTo(13f * u, 16.8f * u, 8f * u, 11f * u, 10f * u, 3.6f * u)
                    close()
                },
                color, style = stroke,
            )
            VizoIcon.FOG -> { line(4f, 7f, 14f, 7f); line(17.5f, 7f, 20f, 7f); line(4f, 12f, 7f, 12f); line(10.5f, 12f, 20f, 12f); line(4f, 17f, 15.5f, 17f); line(19f, 17f, 20f, 17f) }
            VizoIcon.CLIP -> { box(2.5f, 5f, 19f, 14f, 4.5f); line(10f, 9f, 15.4f, 12f, 10f, 15f, close = true, fill = true) }
            VizoIcon.STOP -> box(6f, 6f, 12f, 12f, 2.5f)
            VizoIcon.EXPAND_DOWN -> line(5f, 9f, 12f, 16f, 19f, 9f)
            VizoIcon.FOLDER -> line(3f, 19f, 3f, 5.5f, 9.5f, 5.5f, 12f, 8.5f, 21f, 8.5f, 21f, 19f, close = true)
        }
    }
}
