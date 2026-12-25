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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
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

class VizoRadioLabels(val back: String, val stop: String, val playPause: String, val favorite: String, val open: String)

class VizoRadioControls(val onToggle: () -> Unit, val onStop: () -> Unit, val onFavorite: () -> Unit, val onOpen: () -> Unit)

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
    Column(if (television) Modifier.widthIn(max = 190.dp) else Modifier.weight(1f)) {
        VizoText(item.title, palette.text, size = 15, strong = true, font = palette.font, maxLines = 1)
        if (!status.isNullOrBlank()) VizoText(status, palette.muted, size = 12, maxLines = 1)
    }
    VizoRadioBars(palette.focus, item.sounding, animate, Modifier.size(24.dp, 18.dp))
    VizoIconButton(if (pause) VizoIcon.PAUSE else VizoIcon.PLAY, labels.playPause, palette, controls.onToggle)
    if (television) VizoIconButton(VizoIcon.HEART, labels.favorite, palette, controls.onFavorite, selected = item.favorite)
    VizoIconButton(VizoIcon.STOP, labels.stop, palette, controls.onStop)
    if (television) VizoIconButton(VizoIcon.FULLSCREEN, labels.open, palette, controls.onOpen)
}

/** The full player: the cover (the song's when it is known) in a neon frame, moving bars and three big buttons. */
@Composable
fun VizoRadioPlayer(
    item: VizoRadioItem, status: String?, pause: Boolean, palette: VizoPalette, television: Boolean, animate: Boolean,
    labels: VizoRadioLabels, controls: VizoRadioControls, onBack: () -> Unit, logo: VizoRadioLogo,
    modifier: Modifier = Modifier, focus: FocusRequester? = null,
) {
    val neon = remember(item.colors) { neonOf(item.colors) }
    Box(Modifier.fillMaxSize().vizoBackdrop(palette).drawWithCache {
        val wash = Brush.verticalGradient(listOf(item.colors.first().copy(alpha = 0.55f), Color.Transparent))
        val light = Brush.radialGradient(listOf(neon.copy(alpha = 0.26f), Color.Transparent), Offset(size.width * (if (television) 0.24f else 0.5f), size.height * 0.42f), size.maxDimension * 0.5f)
        onDrawWithContent { drawRect(wash); drawRect(light); drawContent() }
    }.then(modifier)) {
        @Composable fun Cover(side: Dp) = Box(Modifier.size(side).radioNeon(neon, 34.dp, 1f)) {
            RadioCover(item, animate && item.sounding, Modifier.fillMaxSize(), 34.dp, 96, palette, logo)
        }
        @Composable fun Words(centered: Boolean) {
            VizoText(item.title, palette.text, size = if (television) 34 else 25, strong = true, font = palette.font, centered = centered)
            if (!status.isNullOrBlank()) VizoText(status, palette.focus, size = if (television) 20 else 17, font = palette.font, centered = centered)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Flag(item.flag, 28.dp)
                if (item.note != null) VizoText(item.note, palette.muted, size = if (television) 17 else 15, font = palette.font, maxLines = 1)
            }
        }
        @Composable fun Buttons() = Row(
            if (television) Modifier.focusGroup() else Modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            VizoButton(labels.playPause, palette, controls.onToggle, if (focus != null) Modifier.height(58.dp).focusRequester(focus) else Modifier.height(58.dp),
                accent = true, icon = if (pause) VizoIcon.PAUSE else VizoIcon.PLAY, textSize = 18)
            VizoIconButton(VizoIcon.HEART, labels.favorite, palette, controls.onFavorite, selected = item.favorite)
            VizoIconButton(VizoIcon.STOP, labels.stop, palette, controls.onStop)
        }
        if (television) Row(
            Modifier.fillMaxSize().padding(horizontal = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(52.dp),
        ) {
            Cover(290.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Words(centered = false)
                VizoRadioBars(palette.focus, item.sounding, animate, Modifier.padding(vertical = 8.dp).size(200.dp, 54.dp), count = 14)
                Buttons()
            }
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = minOf(maxWidth - 72.dp, maxHeight * 0.44f, 340.dp).coerceAtLeast(120.dp)
            Column(
                Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                Cover(side)
                Spacer(Modifier.height(10.dp))
                Words(centered = true)
                VizoRadioBars(palette.focus, item.sounding, animate, Modifier.padding(vertical = 6.dp).size(170.dp, 44.dp), count = 14)
                Buttons()
            }
            VizoIconButton(VizoIcon.EXPAND_DOWN, labels.back, palette, onBack, Modifier.padding(14.dp))
        }
    }
}
