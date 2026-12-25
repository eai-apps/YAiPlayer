/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The radio (owner 25.12, п.307–310): shelves of covers instead of a wall of small tiles — quick actions, favourites,
 * what is listened to now, countries with their flags, collections and the genres in seven groups. A genre's stations
 * are gathered by country, a country's by genre. Neon and glass are the theme's own; the covers are drawn, not loaded.
 */

enum class VizoRadioKind { STATION, COVER, COUNTRY }

@Immutable
data class VizoRadioItem(
    val key: String,
    val title: String,
    val colors: List<Color>,
    val motif: VizoRadioMotif,
    val note: String? = null,
    val kind: VizoRadioKind = VizoRadioKind.STATION,
    /** ISO code: the whole picture of a country, a small flag on a station's cover. */
    val flag: String? = null,
    /** The station's own logo; drawn by the app over the cover. */
    val logo: String? = null,
    /** The cover of the song on the air: fills the picture instead of the logo. */
    val picture: String? = null,
    /** The letter shown until (or instead of) the logo. */
    val letter: String = "",
    val favorite: Boolean = false,
    /** Chosen: plays, connects or stands on pause. */
    val current: Boolean = false,
    /** Sounds right now, so its bars move. */
    val sounding: Boolean = false,
)

@Immutable
data class VizoRadioShelf(val key: String, val title: String?, val items: List<VizoRadioItem>, val flag: String? = null, val count: Int? = null)

/** What the app draws over a cover: the logo, once it has loaded. */
typealias VizoRadioLogo = @Composable BoxScope.(VizoRadioItem) -> Unit

private val HEART_RED = Color(0xFFFF5C8A)

/** A loop 0..1 while [moving]; standing at 0 otherwise. Read it only while drawing: nothing is recomposed. */
@Composable
private fun rememberPhase(moving: Boolean, periodMs: Int = 5200): State<Float> =
    if (!moving) remember { mutableFloatStateOf(0f) }
    else rememberInfiniteTransition(label = "radioCover").animateFloat(
        0f, 1f, infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart), label = "radioPhase",
    )

/** Neon around a cover in its own colour: [strength] 0 — only a thin glass edge, 1 — under the cursor. */
private fun Modifier.radioNeon(color: Color, radius: Dp, strength: Float): Modifier = drawWithCache {
    val r = radius.toPx()
    val line = (if (strength > 0f) 2.2f else 1f).dp.toPx()
    val edge = if (strength > 0f) Brush.linearGradient(listOf(lerp(color, Color.White, 0.55f), color, lerp(color, Color.White, 0.55f)))
        else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.06f)))
    onDrawWithContent {
        for ((spread, alpha) in GLOW) {
            val w = spread.dp.toPx() * (if (strength > 0f) 1f else 0.5f)
            drawRoundRect(
                color.copy(alpha = alpha * (0.42f + 1.05f * strength).coerceAtMost(1.6f)), Offset(-w / 2f, -w / 2f), Size(size.width + w, size.height + w),
                CornerRadius(r + w / 2f), style = Stroke(w),
            )
        }
        drawContent()
        drawRoundRect(edge, Offset(line / 2f, line / 2f), Size(size.width - line, size.height - line), CornerRadius(r - line / 2f), style = Stroke(line))
    }
}

/** The cover itself: the gradient, the drawing, a glass sheen; the flag for a country; the logo for a station. */
@Composable
private fun RadioCover(item: VizoRadioItem, moving: Boolean, modifier: Modifier, radius: Dp, letterSize: Int, palette: VizoPalette, logo: VizoRadioLogo) {
    val phase = rememberPhase(moving)
    val neon = remember(item.colors) { neonOf(item.colors) }
    val flag = if (item.kind == VizoRadioKind.COUNTRY) vizoFlag(item.flag) else null
    Box(modifier.clip(RoundedCornerShape(radius)), contentAlignment = Alignment.Center) {
        if (flag != null) Image(painterResource(flag), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.linearGradient(item.colors, Offset.Zero, Offset(size.width, size.height)))
            drawRect(Brush.radialGradient(listOf(neon.copy(alpha = 0.42f), Color.Transparent), Offset(size.width * 0.78f, size.height * 0.30f), size.maxDimension * 0.62f))
            radioMotif(item.motif, neon, phase.value)
        }
        if (item.kind == VizoRadioKind.STATION) {
            Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.16f)) })
            VizoText(item.letter, Color.White, size = letterSize, strong = true, font = palette.font, maxLines = 1)
            logo(item)
        }
        // The sheen of glass over everything, and a dark foot for the words.
        Box(Modifier.fillMaxSize().drawWithCache {
            val sheen = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.Transparent), endY = size.height * 0.42f)
            val foot = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.66f)), startY = size.height * 0.38f)
            onDrawBehind { drawRect(sheen); if (item.kind != VizoRadioKind.STATION) drawRect(foot) }
        })
    }
}

/** Bars of the station that plays; they stand still on pause and with the animations off. */
@Composable
fun VizoRadioBars(color: Color, sounding: Boolean, animate: Boolean, modifier: Modifier = Modifier, count: Int = 4) {
    val phase = rememberPhase(sounding && animate, 1500)
    Canvas(modifier) {
        val step = size.width / count
        for (i in 0 until count) {
            val part = if (phase.value == 0f) 0.35f + 0.5f * ((i * 2 + 1) % 4) / 4f
                else 0.28f + 0.72f * kotlin.math.abs(kotlin.math.sin(phase.value * (i % 3 + 1) * Math.PI.toFloat() + i * 0.9f))
            drawRoundRect(color, Offset(i * step + step * 0.16f, size.height * (1f - part)), Size(step * 0.68f, size.height * part), CornerRadius(step * 0.3f))
        }
    }
}

@Composable
private fun Flag(code: String?, width: Dp, modifier: Modifier = Modifier) {
    val picture = vizoFlag(code) ?: return
    Image(painterResource(picture), null, modifier.size(width, width * 0.72f).clip(RoundedCornerShape(width * 0.16f)), contentScale = ContentScale.Crop)
}

@Composable
private fun RadioCard(
    item: VizoRadioItem,
    palette: VizoPalette,
    television: Boolean,
    animate: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    /** A phone's heart on the cover; a television has the long press. */
    onHeart: (() -> Unit)?,
    heartLabel: String,
    logo: VizoRadioLogo,
    modifier: Modifier,
    coverHeight: Dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    val neon = if (item.current) palette.accent else if (item.kind == VizoRadioKind.COUNTRY) palette.accent else remember(item.colors) { neonOf(item.colors) }
    val radius = if (television) 20.dp else 18.dp
    val strength = if (lit) 1f else if (item.current) 0.6f else 0f
    Column(modifier.vizoLift(lit, 1.05f).vizoClick(interaction, onClick, onLongClick)) {
        Box(Modifier.fillMaxWidth().height(coverHeight).radioNeon(neon, radius, strength)) {
            RadioCover(item, animate && (lit || item.sounding), Modifier.fillMaxSize(), radius, if (television) 44 else 38, palette, logo)
            if (item.kind != VizoRadioKind.STATION) Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 9.dp)) {
                VizoText(item.title, Color.White, size = if (item.kind == VizoRadioKind.COUNTRY) 15 else 17, strong = true, font = palette.font, maxLines = if (item.note == null) 2 else 1)
                if (item.note != null) VizoText(item.note, Color.White.copy(alpha = 0.82f), size = 12, font = palette.font, maxLines = 1)
            } else {
                Flag(item.flag, if (television) 24.dp else 22.dp, Modifier.align(Alignment.BottomStart).padding(7.dp))
                if (item.current) VizoRadioBars(palette.focus, item.sounding, animate, Modifier.align(Alignment.BottomEnd).padding(9.dp).size(24.dp, 18.dp))
                if (onHeart != null) Box(
                    Modifier.align(Alignment.TopEnd).size(40.dp).semantics { contentDescription = heartLabel }
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onHeart),
                    contentAlignment = Alignment.Center,
                ) { Heart(item.favorite) } else if (item.favorite) Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { Heart(true) }
            }
        }
        if (item.kind == VizoRadioKind.STATION) {
            Spacer(Modifier.height(8.dp))
            VizoText(item.title, if (item.current) palette.focus else palette.text, Modifier.padding(horizontal = 3.dp), size = if (television) 15 else 14, strong = true, maxLines = 1)
            VizoText(item.note.orEmpty(), palette.muted, Modifier.padding(horizontal = 3.dp), size = if (television) 13 else 12, maxLines = 1)
        }
    }
}

@Composable
private fun Heart(on: Boolean) = Box(
    Modifier.size(24.dp).drawBehind { drawCircle(Color.Black.copy(alpha = 0.38f)) }, contentAlignment = Alignment.Center,
) { VizoGlyph(VizoIcon.HEART, if (on) HEART_RED else Color.White.copy(alpha = 0.55f), Modifier.size(14.dp)) }

private fun coverHeight(kind: VizoRadioKind, television: Boolean): Dp = when (kind) {
    VizoRadioKind.STATION -> if (television) 126.dp else 118.dp
    VizoRadioKind.COVER -> if (television) 116.dp else 104.dp
    VizoRadioKind.COUNTRY -> if (television) 92.dp else 82.dp
}

private fun cardWidth(kind: VizoRadioKind, television: Boolean): Dp = when (kind) {
    VizoRadioKind.STATION -> if (television) 150.dp else 132.dp
    VizoRadioKind.COVER -> if (television) 204.dp else 168.dp
    VizoRadioKind.COUNTRY -> if (television) 136.dp else 118.dp
}

@Composable
private fun ShelfTitle(shelf: VizoRadioShelf, palette: VizoPalette, television: Boolean, modifier: Modifier = Modifier) {
    val title = shelf.title ?: return
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (shelf.flag != null) Flag(shelf.flag, if (television) 30.dp else 27.dp)
        else Box(Modifier.size(4.dp, 18.dp).drawBehind { drawRoundRect(palette.accent, cornerRadius = CornerRadius(size.width / 2f)) })
        VizoText(title, palette.text, size = if (television) 20 else 18, strong = true, font = palette.font, maxLines = 1)
        if (shelf.count != null) VizoText(shelf.count.toString(), palette.accent, size = 14, strong = true, font = palette.font, maxLines = 1)
    }
}

/** A television keeps the row under the cursor in the upper part of the page: its title and the next row stay in sight. */
@OptIn(ExperimentalFoundationApi::class)
private val UpperSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - containerSize * 0.26f
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UpperRows(television: Boolean, page: @Composable (row: @Composable (@Composable () -> Unit) -> Unit) -> Unit) {
    val usual = LocalBringIntoViewSpec.current
    if (!television) page { it() }
    else CompositionLocalProvider(LocalBringIntoViewSpec provides UpperSpec) {
        page { row -> CompositionLocalProvider(LocalBringIntoViewSpec provides usual, content = row) }
    }
}

/** The key the cursor remembers: the same station may stand on two shelves. */
fun radioPlace(shelf: VizoRadioShelf, item: VizoRadioItem): String = shelf.key + "/" + item.key

/** The radio's first page: one shelf under another, each a row of covers. */
@Composable
fun VizoRadioShelves(
    shelves: List<VizoRadioShelf>,
    palette: VizoPalette,
    television: Boolean,
    animate: Boolean,
    heartLabel: String,
    onClick: (VizoRadioShelf, VizoRadioItem) -> Unit,
    onFavorite: (VizoRadioItem) -> Unit,
    logo: VizoRadioLogo,
    modifier: Modifier = Modifier,
    /** The cover that holds [focus]: the one opened last, else the first. */
    place: String? = null,
    focus: FocusRequester? = null,
) {
    val first = shelves.firstOrNull { it.items.isNotEmpty() }?.let { radioPlace(it, it.items.first()) }
    val target = place?.takeIf { p -> shelves.any { s -> s.items.any { radioPlace(s, it) == p } } } ?: first
    UpperRows(television) { inRow -> LazyColumn(
        modifier.fillMaxSize().then(if (television) Modifier.focusGroup() else Modifier),
        contentPadding = PaddingValues(top = 10.dp, bottom = 34.dp),
        verticalArrangement = Arrangement.spacedBy(if (television) 18.dp else 20.dp),
    ) {
        items(shelves, key = { it.key }) { shelf ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ShelfTitle(shelf, palette, television, Modifier.padding(horizontal = 8.dp))
                inRow { LazyRow(
                    Modifier.fillMaxWidth().then(if (television) Modifier.focusGroup() else Modifier),
                    // Room for the neon: a row clips whatever is drawn past its edge.
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (television) 16.dp else 12.dp),
                ) {
                    items(shelf.items, key = { it.key }, contentType = { it.kind }) { item ->
                        val station = item.kind == VizoRadioKind.STATION
                        RadioCard(
                            item, palette, television, animate, { onClick(shelf, item) }, if (station) ({ onFavorite(item) }) else null,
                            if (station && !television) ({ onFavorite(item) }) else null, heartLabel, logo,
                            Modifier.width(cardWidth(item.kind, television))
                                .then(if (focus != null && radioPlace(shelf, item) == target) Modifier.focusRequester(focus) else Modifier),
                            coverHeight(item.kind, television),
                        )
                    }
                } }
            }
        }
    } }
}

/** A page of stations or countries: groups with their titles, one under another. */
@Composable
fun VizoRadioGroups(
    groups: List<VizoRadioShelf>,
    palette: VizoPalette,
    television: Boolean,
    animate: Boolean,
    heartLabel: String,
    onClick: (VizoRadioShelf, VizoRadioItem) -> Unit,
    onFavorite: (VizoRadioItem) -> Unit,
    logo: VizoRadioLogo,
    modifier: Modifier = Modifier,
    /** A phone may show the stations as lines instead of covers. */
    asList: Boolean = false,
    place: String? = null,
    focus: FocusRequester? = null,
) {
    val first = groups.firstOrNull { it.items.isNotEmpty() }?.let { radioPlace(it, it.items.first()) }
    val target = place?.takeIf { p -> groups.any { s -> s.items.any { radioPlace(s, it) == p } } } ?: first
    UpperRows(television) { _ -> LazyVerticalGrid(
        columns = when {
            asList -> GridCells.Fixed(1)
            television -> GridCells.Adaptive(142.dp)
            else -> GridCells.Adaptive(104.dp)
        },
        modifier = modifier.fillMaxSize().then(if (television) Modifier.focusGroup() else Modifier),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 34.dp),
        horizontalArrangement = Arrangement.spacedBy(if (television) 16.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (asList) 8.dp else 16.dp),
    ) {
        groups.forEach { group ->
            if (group.title != null) item(key = "title/" + group.key, span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
                ShelfTitle(group, palette, television, Modifier.padding(top = if (group === groups.first()) 0.dp else 10.dp))
            }
            items(group.items, key = { radioPlace(group, it) }, contentType = { it.kind }) { item ->
                val station = item.kind == VizoRadioKind.STATION
                val cell = Modifier.fillMaxWidth().then(if (focus != null && radioPlace(group, item) == target) Modifier.focusRequester(focus) else Modifier)
                if (asList && station) RadioLine(item, palette, animate, { onClick(group, item) }, { onFavorite(item) }, heartLabel, logo, cell)
                else RadioCard(
                    item, palette, television, animate, { onClick(group, item) }, if (station) ({ onFavorite(item) }) else null,
                    if (station && !television) ({ onFavorite(item) }) else null, heartLabel, logo, cell,
                    if (station && !television) 100.dp else coverHeight(item.kind, television),
                )
            }
        }
    } }
}

@Composable
private fun RadioLine(
    item: VizoRadioItem, palette: VizoPalette, animate: Boolean, onClick: () -> Unit, onFavorite: () -> Unit,
    heartLabel: String, logo: VizoRadioLogo, modifier: Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    Row(
        modifier.vizoGlass(palette, 18.dp, lit = lit, selected = item.current).vizoClick(interaction, onClick, onFavorite).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioCover(item, animate && item.sounding, Modifier.size(56.dp), 14.dp, 22, palette, logo)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            VizoText(item.title, if (item.current) palette.focus else palette.text, size = 15, strong = true, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Flag(item.flag, 18.dp)
                VizoText(item.note.orEmpty(), palette.muted, size = 13, maxLines = 1)
            }
        }
        if (item.current) VizoRadioBars(palette.focus, item.sounding, animate, Modifier.size(24.dp, 18.dp))
        Box(
            Modifier.size(40.dp).semantics { contentDescription = heartLabel }
                .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onFavorite),
            contentAlignment = Alignment.Center,
        ) { Heart(item.favorite) }
    }
}

class VizoRadioLabels(
    val back: String, val stop: String, val playPause: String, val favorite: String, val open: String,
    /** The button to the song on YouTube. */
    val clip: String = "",
)

class VizoRadioControls(
    val onToggle: () -> Unit, val onStop: () -> Unit, val onFavorite: () -> Unit, val onOpen: () -> Unit,
    /** Null while the station has not said what plays. */
    val onClip: (() -> Unit)? = null,
)

/** What the station says is on the air (RDS / stream title). */
@Immutable
data class VizoRadioSong(val artist: String, val title: String)

/** What plays now: at the top on a television (▲ from the first row reaches it), at the bottom on a phone. */
@Composable
fun VizoRadioNow(
    item: VizoRadioItem, status: String?, pause: Boolean, palette: VizoPalette, television: Boolean, animate: Boolean,
    labels: VizoRadioLabels, controls: VizoRadioControls, logo: VizoRadioLogo, modifier: Modifier = Modifier,
) = Row(
    modifier.vizoGlass(palette, 26.dp, selected = true)
        .then(if (television) Modifier.focusGroup() else Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = controls.onOpen))
        .padding(horizontal = 8.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    RadioCover(item, animate && item.sounding, Modifier.size(46.dp), 14.dp, 19, palette, logo)
    Column(if (television) Modifier.widthIn(max = 280.dp) else Modifier.weight(1f)) {
        VizoText(item.title, palette.text, size = 15, strong = true, font = palette.font, maxLines = 1)
        if (!status.isNullOrBlank()) VizoText(status, palette.muted, size = 12, maxLines = 1)
    }
    VizoRadioBars(palette.focus, item.sounding, animate, Modifier.size(24.dp, 18.dp))
    VizoIconButton(if (pause) VizoIcon.PAUSE else VizoIcon.PLAY, labels.playPause, palette, controls.onToggle)
    if (television) VizoIconButton(VizoIcon.HEART, labels.favorite, palette, controls.onFavorite, selected = item.favorite)
    VizoIconButton(VizoIcon.STOP, labels.stop, palette, controls.onStop)
    if (television) VizoIconButton(VizoIcon.FULLSCREEN, labels.open, palette, controls.onOpen)
}

/**
 * Waves and bars that follow the sound (owner 25.12, п.329): [levels] gives the loudness of each band, low to high,
 * 0..1, for this moment. Without levels (or with [sounding] false) they only breathe or lie still.
 */
@Composable
fun VizoRadioWaves(first: Color, second: Color, sounding: Boolean, animate: Boolean, levels: (() -> FloatArray)?, modifier: Modifier = Modifier) {
    val moving = sounding && animate
    val clock = remember { mutableLongStateOf(0L) }
    val shown = remember { FloatArray(BANDS) }
    LaunchedEffect(moving) {
        var skip = false
        // Every second frame is enough for the eye and half the work for a weak box.
        while (moving) withFrameNanos { skip = !skip; if (!skip) clock.longValue = it }
    }
    Canvas(modifier) {
        val t = (clock.longValue / 1_000_000L % 3_600_000L) / 1000f
        val now = if (moving) levels?.invoke() else null
        for (i in 0 until BANDS) {
            val want = when {
                now != null && now.isNotEmpty() -> now[(i * now.size / BANDS).coerceAtMost(now.size - 1)]
                moving -> 0.30f + 0.26f * kotlin.math.abs(kotlin.math.sin(t * 2.1f + i * 0.7f))
                else -> 0.10f + 0.05f * ((i * 5) % 4)
            }.coerceIn(0.04f, 1f)
            // Up at once, down slowly — as the bars of a stereo do.
            shown[i] = if (!moving || want > shown[i]) want else shown[i] + (want - shown[i]) * 0.22f
        }
        val base = size.height * 0.86f
        val low = shown.sliceAverage(0, BANDS / 3)
        val middle = shown.sliceAverage(BANDS / 3, BANDS * 2 / 3)
        val high = shown.sliceAverage(BANDS * 2 / 3, BANDS)
        listOf(Triple(low, 1.3f, 0.34f), Triple(middle, 2.2f, 0.26f), Triple(high, 3.6f, 0.20f)).forEachIndexed { k, (loud, turns, alpha) ->
            val path = Path()
            for (x in 0..WAVE_STEPS) {
                val part = x / WAVE_STEPS.toFloat()
                val edge = kotlin.math.sin(part * Math.PI.toFloat())
                val y = size.height * 0.46f + kotlin.math.sin(part * turns * 6.2832f + t * (1.6f + k * 0.8f) + k) * size.height * 0.42f * loud * edge
                if (x == 0) path.moveTo(0f, y) else path.lineTo(part * size.width, y)
            }
            drawPath(path, lerp(first, second, k / 2f).copy(alpha = alpha + 0.35f * loud), style = Stroke((3.2f - k * 0.7f).dp.toPx(), cap = StrokeCap.Round))
        }
        val step = size.width / BANDS
        for (i in 0 until BANDS) {
            val tall = base * shown[i]
            val color = lerp(first, second, i / (BANDS - 1f))
            drawRoundRect(
                Brush.verticalGradient(listOf(color, color.copy(alpha = 0.25f)), startY = base - tall, endY = base),
                Offset(i * step + step * 0.18f, base - tall), Size(step * 0.64f, tall), CornerRadius(step * 0.3f),
            )
            // The glass table under them.
            drawRoundRect(color.copy(alpha = 0.16f), Offset(i * step + step * 0.18f, base + 3.dp.toPx()), Size(step * 0.64f, (size.height - base) * shown[i]), CornerRadius(step * 0.3f))
        }
    }
}

private const val BANDS = 24
private const val WAVE_STEPS = 48
private fun FloatArray.sliceAverage(from: Int, to: Int): Float { var sum = 0f; for (i in from until to) sum += this[i]; return sum / (to - from) }

/** The full player: the cover (the song's when it is known) in a neon frame, the artist and the song, waves under the sound. */
@Composable
fun VizoRadioPlayer(
    item: VizoRadioItem, status: String?, pause: Boolean, palette: VizoPalette, television: Boolean, animate: Boolean,
    labels: VizoRadioLabels, controls: VizoRadioControls, onBack: () -> Unit, logo: VizoRadioLogo,
    modifier: Modifier = Modifier, focus: FocusRequester? = null, song: VizoRadioSong? = null, levels: (() -> FloatArray)? = null,
) {
    val neon = remember(item.colors) { neonOf(item.colors) }
    Box(Modifier.fillMaxSize().vizoBackdrop(palette).drawWithCache {
        val wash = Brush.verticalGradient(listOf(item.colors.first().copy(alpha = 0.55f), Color.Transparent))
        val light = Brush.radialGradient(listOf(neon.copy(alpha = 0.26f), Color.Transparent), Offset(size.width * (if (television) 0.24f else 0.5f), size.height * 0.42f), size.maxDimension * 0.5f)
        onDrawWithContent { drawRect(wash); drawRect(light); drawContent() }
    }.then(modifier)) {
        @Composable fun Cover(side: Dp) = Box(Modifier.size(side).radioNeon(neon, 34.dp, 1f)) {
            RadioCover(item, animate && item.sounding && item.picture == null, Modifier.fillMaxSize(), 34.dp, 96, palette, logo)
        }
        @Composable fun Station() = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Flag(item.flag, 28.dp)
            val line = listOfNotNull(item.title.takeIf { song != null }, item.note).joinToString("  ·  ")
            if (line.isNotEmpty()) VizoText(line, palette.muted, size = if (television) 17 else 15, font = palette.font, maxLines = 1)
        }
        @Composable fun Words(centered: Boolean) {
            if (song != null) {
                VizoText(song.title, palette.text, size = if (television) 34 else 25, strong = true, font = palette.font, centered = centered)
                VizoText(song.artist, palette.focus, size = if (television) 24 else 19, strong = true, font = palette.font, centered = centered)
            } else {
                VizoText(item.title, palette.text, size = if (television) 34 else 25, strong = true, font = palette.font, centered = centered)
                if (!status.isNullOrBlank()) VizoText(status, palette.focus, size = if (television) 20 else 17, font = palette.font, centered = centered)
            }
            Station()
        }
        @Composable fun Buttons() = Row(
            if (television) Modifier.focusGroup() else Modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (television) 16.dp else 12.dp),
        ) {
            VizoButton(stringResource(if (pause) R.string.vizo_pause else R.string.vizo_radio_listen), palette, controls.onToggle, if (focus != null) Modifier.height(58.dp).focusRequester(focus) else Modifier.height(58.dp),
                accent = true, icon = if (pause) VizoIcon.PAUSE else VizoIcon.PLAY, textSize = if (television) 18 else 16)
            VizoIconButton(VizoIcon.HEART, labels.favorite, palette, controls.onFavorite, selected = item.favorite, expand = television)
            if (television) controls.onClip?.let { VizoButton(labels.clip, palette, it, Modifier.height(58.dp), icon = VizoIcon.CLIP, textSize = 18) }
            VizoIconButton(VizoIcon.STOP, labels.stop, palette, controls.onStop, expand = television)
        }
        if (television) Row(
            Modifier.fillMaxSize().padding(horizontal = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(38.dp),
        ) {
            Cover(270.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Words(centered = false)
                VizoRadioWaves(palette.accent, neon, item.sounding, animate, levels, Modifier.padding(vertical = 4.dp).fillMaxWidth().height(104.dp))
                Buttons()
            }
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = minOf(maxWidth - 72.dp, maxHeight * 0.38f, 340.dp).coerceAtLeast(120.dp)
            Column(
                Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                Cover(side)
                Spacer(Modifier.height(8.dp))
                Words(centered = true)
                VizoRadioWaves(palette.accent, neon, item.sounding, animate, levels, Modifier.padding(vertical = 4.dp).fillMaxWidth().height(84.dp))
                Buttons()
                controls.onClip?.let { VizoButton(labels.clip, palette, it, icon = VizoIcon.CLIP, textSize = 16) }
            }
            VizoIconButton(VizoIcon.EXPAND_DOWN, labels.back, palette, onBack, Modifier.padding(14.dp))
        }
    }
}

private val BRAND = listOf(Color(0xFF7C1FD6), Color(0xFFD6249F), Color(0xFFFF6A3D))

/**
 * The way into the radio (owner 25.12, п.315–316): a tile of the same size as its neighbours with a radio set drawn on
 * it, lit in a colour of its own — on the Vizo home and beside the profiles of the account.
 */
@Composable
fun VizoRadioTile(
    title: String, palette: VizoPalette, onClick: () -> Unit, modifier: Modifier = Modifier, textSize: Int = 17, animate: Boolean = false, radius: Dp = 20.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val lit = rememberLit(interaction)
    val neon = Color(0xFFFF4FC3)
    val phase = rememberPhase(lit && animate)
    Box(modifier.vizoLift(lit).vizoClick(interaction, onClick, null).radioNeon(neon, radius, if (lit) 1f else 0.28f)) {
        Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(radius))) {
            drawRect(Brush.linearGradient(BRAND, Offset.Zero, Offset(size.width, size.height)), alpha = if (lit) 1f else 0.82f)
            radioMotif(VizoRadioMotif.RECEIVER, Color(0xFFFFE3F6), phase.value)
            drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent), endY = size.height * 0.4f))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f)), startY = size.height * 0.45f))
        }
        VizoText(title, Color.White, Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp, vertical = 10.dp), size = textSize, strong = true, font = palette.font, maxLines = 1)
    }
}
