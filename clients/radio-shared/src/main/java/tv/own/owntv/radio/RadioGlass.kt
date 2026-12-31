// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.radio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yai.shells.vizo.R as VizoR
import app.yai.shells.vizo.VizoButton
import app.yai.shells.vizo.VizoIcon
import app.yai.shells.vizo.VizoIconButton
import app.yai.shells.vizo.VizoPalette
import app.yai.shells.vizo.VizoRadioBars
import app.yai.shells.vizo.VizoRadioControls
import app.yai.shells.vizo.VizoRadioGroups
import app.yai.shells.vizo.VizoRadioItem
import app.yai.shells.vizo.VizoRadioKind
import app.yai.shells.vizo.VizoRadioLabels
import app.yai.shells.vizo.VizoRadioLogo
import app.yai.shells.vizo.VizoRadioMotif
import app.yai.shells.vizo.VizoRadioNow
import app.yai.shells.vizo.VizoRadioPlayer
import app.yai.shells.vizo.VizoRadioShelf
import app.yai.shells.vizo.VizoRadioShelves
import app.yai.shells.vizo.VizoRadioSong
import app.yai.shells.vizo.VizoRegion
import app.yai.shells.vizo.VizoText
import app.yai.shells.vizo.radioPlace
import app.yai.shells.vizo.vizoBackdrop
import coil3.compose.AsyncImage
import java.util.Locale

/** The radio's words from the app's own strings; the names of genres come through functions. */
class RadioTexts(
    val title: String, val lucky: String, val luckyNote: String, val luckyFailed: String, val myCountry: String, val myCountryNote: String,
    val favorites: String, val favoritesEmpty: String, val collections: String, val account: String,
    val failed: String, val retry: String, val empty: String, val back: String, val stop: String, val playPause: String, val favorite: String,
    val open: String, val clip: String, val clipNone: String, val buffering: String, val error: String, val tiles: String, val list: String,
    val kbps: (Int) -> String,
)

private val QUICK = longArrayOf(0xFF7C3AED, 0xFFDB2777, 0xFFF59E0B)
private val RED = longArrayOf(0xFF9F1239, 0xFFDB2777, 0xFF9333EA)
private val SEA = longArrayOf(0xFF0E7490, 0xFF2563EB, 0xFF6D28D9)
private val DUSK = longArrayOf(0xFF1E293B, 0xFF0F766E, 0xFF4C1D95)

private fun LongArray.asColors(): List<Color> = map { Color(it) }

/** The drawing of a genre's cover. */
internal fun motifOf(genre: String?): VizoRadioMotif = when (genre) {
    "popular", "2000s", "kpop" -> VizoRadioMotif.SPARKS
    "pop", "electronic", "latino", "reggae" -> VizoRadioMotif.WAVES
    "rock", "country", "folk", "indie", "chanson" -> VizoRadioMotif.STRINGS
    "80s", "synthwave" -> VizoRadioMotif.SUN
    "70s", "oldies", "hiphop", "funk", "90s" -> VizoRadioMotif.VINYL
    "disco" -> VizoRadioMotif.DISCO
    "dance", "house", "techno", "trance", "dnb" -> VizoRadioMotif.BARS
    "jazz", "blues", "classical", "rnb" -> VizoRadioMotif.KEYS
    "chillout", "lofi", "ambient" -> VizoRadioMotif.STARS
    "metal" -> VizoRadioMotif.BOLT
    "soundtracks" -> VizoRadioMotif.FILM
    "kids", "comedy" -> VizoRadioMotif.BALLOONS
    "christmas" -> VizoRadioMotif.SNOW
    "sport" -> VizoRadioMotif.BALL
    else -> VizoRadioMotif.RINGS
}

private fun collectionLook(id: String): Pair<VizoRadioMotif, String> = when (id) {
    "morning" -> VizoRadioMotif.SUN to "latino"
    "drive" -> VizoRadioMotif.WAVES to "dance"
    "focus" -> VizoRadioMotif.STARS to "lofi"
    "friday" -> VizoRadioMotif.DISCO to "disco"
    "chill" -> VizoRadioMotif.STARS to "chillout"
    "jazz" -> VizoRadioMotif.KEYS to "jazz"
    "retro" -> VizoRadioMotif.VINYL to "80s"
    else -> VizoRadioMotif.SPARKS to "rnb"
}

private fun titleOf(g: RadioGroups.Group): Int = when (g) {
    RadioGroups.Group.HITS -> VizoR.string.vizo_radio_hits
    RadioGroups.Group.ERAS -> VizoR.string.vizo_radio_eras
    RadioGroups.Group.ELECTRONIC -> VizoR.string.vizo_radio_electronic
    RadioGroups.Group.ROCK -> VizoR.string.vizo_radio_rock
    RadioGroups.Group.CALM -> VizoR.string.vizo_radio_calm
    RadioGroups.Group.WORLD -> VizoR.string.vizo_radio_folk
    RadioGroups.Group.TALK -> VizoR.string.vizo_radio_talk
}

/** The radio's own account belongs to YAiPlayer; the operator edition (miptv) does not offer it (owner to decide, 31.12). */
private val ACCOUNT_OFFERED: Boolean get() = !tv.own.owntv.core.CoreBuildInfo.operatorEdition

/** The countries of the first page; the rest are one press away. */
private val NEAR = listOf("DE", "UA", "RU", "GB", "US", "FR", "IT", "ES", "PL", "KZ", "BY", "TR", "NL", "BR", "JP")

/**
 * The radio of both apps (owner 25.12, п.307–310): shelves of covers, genres in groups, stations by country, neon and
 * glass. One screen, so the television and the phone cannot drift apart; [account] and [search] are the app's own.
 */
@Composable
fun RadioGlass(
    vm: RadioViewModel,
    palette: VizoPalette,
    television: Boolean,
    animate: Boolean,
    texts: RadioTexts,
    genreName: @Composable (String) -> String,
    genreNote: @Composable (String) -> String?,
    onBack: () -> Unit,
    account: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /** A phone's search field: the text and what to do with a new one. */
    search: (@Composable (String, (String) -> Unit) -> Unit)? = null,
    onMessage: (String) -> Unit = {},
    /** Opens the song on YouTube; false when the device cannot. */
    onClip: (artist: String, title: String) -> Boolean = { _, _ -> false },
) {
    val pages by vm.pages.collectAsStateWithLifecycle()
    val home by vm.home.collectAsStateWithLifecycle()
    val stations by vm.stations.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val failed by vm.failed.collectAsStateWithLifecycle()
    val favorites by vm.repository.favorites.collectAsStateWithLifecycle()
    val current by vm.player.current.collectAsStateWithLifecycle()
    val status by vm.player.status.collectAsStateWithLifecycle()
    val cover by vm.player.cover.collectAsStateWithLifecycle()
    val nowTitle by vm.player.title.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var asList by rememberSaveable { mutableStateOf(false) }
    val page = pages.lastOrNull()
    val mode = page?.mode
    val pageKey = mode?.toString() ?: "home"
    val focus = remember { FocusRequester() }
    val playerFocus = remember { FocusRequester() }
    val saved = rememberSaveableStateHolder()
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val mine = remember { vm.myCountry() }
    fun country(code: String) = Locale.Builder().setRegion(code).build().getDisplayCountry(locale)

    LaunchedEffect(Unit) { vm.loadHome() }
    // Stopped (the remote's Stop, the button): nothing to show large any more.
    LaunchedEffect(current == null) { if (current == null) expanded = false }
    BackHandler {
        when {
            expanded -> expanded = false
            vm.back() -> { query = "" }
            else -> onBack()
        }
    }

    val hearts = remember(favorites) { favorites.mapTo(HashSet()) { it.id } }
    val sounding = status == RadioPlayer.Status.PLAYING
    @Composable fun item(s: RadioStation, byCountry: Boolean = false): VizoRadioItem {
        val genre = remember(s.id) { RadioGroups.genreOf(s) }
        val place = s.countryCode?.let(::country) ?: s.country
        val speed = s.bitrate.takeIf { it > 0 }?.let(texts.kbps)
        // The station that plays says what is on the air, wherever it stands in the lists (п.327).
        val onAir = nowTitle?.takeIf { s.id == current?.id && status != RadioPlayer.Status.ERROR }
        val note = onAir ?: if (byCountry) genre?.let { genreName(it) } ?: speed else place ?: speed
        return VizoRadioItem(
            key = s.id, title = s.name, colors = (genre?.let(RadioLook::colorsOf) ?: RadioLook.placeholderColors(s.name)).asColors(), motif = motifOf(genre),
            note = note, flag = s.countryCode, logo = s.favicon, letter = RadioLook.initial(s.name),
            favorite = s.id in hearts, current = s.id == current?.id, sounding = sounding && s.id == current?.id,
        )
    }
    @Composable fun genre(id: String) =
        VizoRadioItem(id, genreName(id), RadioLook.colorsOf(id).asColors(), motifOf(id), genreNote(id), VizoRadioKind.COVER)
    fun land(code: String) =
        VizoRadioItem(code, country(code), RadioLook.placeholderColors(code).asColors(), VizoRadioMotif.GLOBE, kind = VizoRadioKind.COUNTRY, flag = code)

    val allCountries = stringResource(VizoR.string.vizo_radio_all_countries)
    val homeCountry = stringResource(VizoR.string.vizo_radio_popular_in, country(mine))
    val byId = remember(home, stations, favorites) {
        (home.popular + home.country + home.collections.flatMap { it.stations } + stations + favorites).associateBy { it.id }
    }
    val logo: VizoRadioLogo = { StationLogo(it) }

    fun press(shelf: VizoRadioShelf, item: VizoRadioItem) {
        vm.places[pageKey] = radioPlace(shelf, item)
        when {
            item.kind == VizoRadioKind.STATION -> byId[item.key]?.let { s ->
                // Owner 25.12 (п.328): the station opens over the whole screen; Back — choose on, it keeps playing.
                if (s.id != current?.id || status !in setOf(RadioPlayer.Status.PLAYING, RadioPlayer.Status.BUFFERING)) vm.player.play(s)
                expanded = true
            }
            item.kind == VizoRadioKind.COUNTRY -> vm.open(RadioMode.Country(item.key), item.title)
            shelf.key == "quick" -> when (item.key) {
                "lucky" -> vm.lucky { ok -> if (ok) expanded = true else onMessage(texts.luckyFailed) }
                "favorites" -> vm.open(RadioMode.Favorites, item.title)
                "country" -> vm.open(RadioMode.Country(mine), country(mine))
                "account" -> vm.open(RadioMode.Account, item.title)
                else -> vm.open(RadioMode.Countries, item.title)
            }
            shelf.key == "collections" -> vm.open(RadioMode.Collection(item.key), item.title)
            item.key == ALL_COUNTRIES -> vm.open(RadioMode.Countries, item.title)
            else -> RadioGenres.all.firstOrNull { it.id == item.key }?.let { vm.open(RadioMode.Genre(it), item.title) }
        }
    }
    fun heart(item: VizoRadioItem) { byId[item.key]?.let(vm::toggleFavorite) }

    val song = nowTitle?.let(RadioCover::split)?.let { (artist, title) -> VizoRadioSong(artist, title) }
    val now = current?.let { s -> item(s).copy(picture = cover?.takeIf { it.isNotBlank() }) }
    val line = when (status) {
        RadioPlayer.Status.BUFFERING -> texts.buffering
        RadioPlayer.Status.ERROR -> texts.error
        else -> nowTitle
    }
    val pause = RadioPlayback.showsPause(status)
    val labels = VizoRadioLabels(texts.back, texts.stop, texts.playPause, texts.favorite, texts.open, texts.clip)
    val controls = VizoRadioControls(vm.player::toggle, { vm.player.stop() }, { current?.let(vm::toggleFavorite) }, { expanded = true },
        song?.let { s -> { if (!onClip(s.artist, s.title)) onMessage(texts.clipNone) } })

    if (expanded && now != null) {
        // Alone on the screen, so the cursor cannot wander into the page behind it.
        if (television) LaunchedEffect(Unit) { repeat(6) { withFrameNanos { }; if (runCatching { playerFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect } }
        // Under a song the line beneath is about the station itself, not the song once more.
        val station = now.copy(note = listOfNotNull(current?.countryCode?.let(::country), current?.bitrate?.takeIf { it > 0 }?.let(texts.kbps)).joinToString("  ·  "))
        VizoRadioPlayer(station, line, pause, palette, television, animate, labels, controls, { expanded = false }, logo, modifier,
            if (television) playerFocus else null, song.takeIf { status != RadioPlayer.Status.BUFFERING && status != RadioPlayer.Status.ERROR }, vm.player.spectrum::levels)
        return
    }

    val ready = mode == null || mode == RadioMode.Countries || !loading
    if (television) LaunchedEffect(pageKey, ready) {
        if (ready) repeat(8) { withFrameNanos { }; if (runCatching { focus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect }
    }
    Column(
        Modifier.fillMaxSize().vizoBackdrop(palette).then(modifier)
            .padding(horizontal = if (television) 30.dp else 8.dp).padding(top = if (television) 20.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VizoIconButton(VizoIcon.BACK, texts.back, palette, { if (vm.back()) query = "" else onBack() })
            VizoText(page?.title ?: texts.title, palette.text, Modifier.weight(1f), size = if (television) 25 else 22, strong = true, font = palette.font, maxLines = 1)
            if (television) now?.let { VizoRadioNow(it, line, pause, palette, true, animate, labels, controls, logo) }
            else {
                val lines = mode != null && mode != RadioMode.Countries && mode != RadioMode.Account
                if (lines) VizoIconButton(if (asList) VizoIcon.TILES else VizoIcon.LIST, if (asList) texts.tiles else texts.list, palette, { asList = !asList })
                if (mode == null && ACCOUNT_OFFERED) VizoIconButton(VizoIcon.USER, texts.account, palette, { vm.open(RadioMode.Account, texts.account) })
            }
        }
        if (search != null && mode != RadioMode.Account) Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { search(query) { query = it; vm.search(it) } }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            saved.SaveableStateProvider(pageKey) {
                when {
                    mode == null -> {
                        val quick = buildList {
                            add(VizoRadioItem("lucky", texts.lucky, QUICK.asColors(), VizoRadioMotif.SPARKS, texts.luckyNote, VizoRadioKind.COVER))
                            add(VizoRadioItem("favorites", texts.favorites, RED.asColors(), VizoRadioMotif.HEART, null, VizoRadioKind.COVER))
                            add(VizoRadioItem("country", texts.myCountry, SEA.asColors(), VizoRadioMotif.RINGS, texts.myCountryNote, VizoRadioKind.COVER))
                            add(VizoRadioItem("countries", allCountries, DUSK.asColors(), VizoRadioMotif.GLOBE, null, VizoRadioKind.COVER))
                            if (television && ACCOUNT_OFFERED) add(VizoRadioItem("account", texts.account, DUSK.asColors(), VizoRadioMotif.WAVES, null, VizoRadioKind.COVER))
                        }
                        val shelves = buildList {
                            add(VizoRadioShelf("quick", null, quick))
                            if (favorites.isNotEmpty()) add(VizoRadioShelf("favorites", texts.favorites, favorites.take(SHELF).map { item(it) }, count = favorites.size))
                            if (home.popular.isNotEmpty()) add(VizoRadioShelf("popular", stringResource(VizoR.string.vizo_radio_now), home.popular.map { item(it) }))
                            if (home.country.isNotEmpty()) add(VizoRadioShelf("mine", homeCountry, home.country.map { item(it, byCountry = true) }, flag = mine))
                            add(VizoRadioShelf(
                                "countries", stringResource(VizoR.string.vizo_radio_countries),
                                (listOf(mine) + (NEAR - mine)).map(::land) + VizoRadioItem(ALL_COUNTRIES, allCountries, SEA.asColors(), VizoRadioMotif.GLOBE, kind = VizoRadioKind.COVER),
                            ))
                            if (home.collections.isNotEmpty()) add(VizoRadioShelf("collections", texts.collections, home.collections.map { c ->
                                val (motif, palette) = collectionLook(c.id)
                                VizoRadioItem(c.id, c.name, RadioLook.colorsOf(palette).asColors(), motif, c.note, VizoRadioKind.COVER)
                            }))
                            RadioGroups.Group.entries.forEach { g -> add(VizoRadioShelf(g.name, stringResource(titleOf(g)), g.genres.map { genre(it) })) }
                        }
                        VizoRadioShelves(shelves, palette, television, animate, texts.favorite, ::press, ::heart, logo, place = vm.places[pageKey], focus = focus.takeIf { television })
                    }
                    mode == RadioMode.Account -> Box(Modifier.fillMaxSize().padding(horizontal = 8.dp)) { account() }
                    mode == RadioMode.Countries -> VizoRadioGroups(
                        VizoRegion.entries.map { r ->
                            VizoRadioShelf(r.name, stringResource(r.title), r.codes.map(::land).sortedWith(compareBy(java.text.Collator.getInstance(locale)) { it.title }))
                        },
                        palette, television, animate, texts.favorite, ::press, ::heart, logo, place = vm.places[pageKey], focus = focus.takeIf { television },
                    )
                    loading -> VizoRadioBars(palette.accent, true, animate, Modifier.align(Alignment.Center).size(96.dp, 48.dp), count = 7)
                    failed && stations.isEmpty() -> Message(texts.failed, palette) {
                        VizoButton(texts.retry, palette, vm::retry, if (television) Modifier.focusRequester(focus) else Modifier, accent = true, icon = VizoIcon.SYNC, textSize = 17)
                    }
                    stations.isEmpty() -> Message(if (mode == RadioMode.Favorites) texts.favoritesEmpty else texts.empty, palette) {
                        if (television) VizoButton(texts.back, palette, { vm.back() }, Modifier.focusRequester(focus), icon = VizoIcon.BACK, textSize = 17)
                    }
                    else -> {
                        val groups = when (mode) {
                            is RadioMode.Country -> remember(stations) { RadioGroups.byGenre(stations) }.map { (g, list) ->
                                VizoRadioShelf(g?.name ?: "other", stringResource(g?.let(::titleOf) ?: VizoR.string.vizo_radio_other), list.map { item(it, byCountry = true) }, count = list.size)
                            }
                            is RadioMode.Collection -> listOf(VizoRadioShelf("all", null, stations.map { item(it) }))
                            else -> remember(stations) { RadioGroups.byCountry(stations, mine, if (mode == RadioMode.Favorites) 1 else 3) }.map { c ->
                                VizoRadioShelf(c.code ?: "other", c.code?.let(::country) ?: stringResource(VizoR.string.vizo_radio_other_countries),
                                    c.stations.map { item(it, byCountry = c.code != null) }, flag = c.code, count = c.stations.size)
                            }
                        }
                        VizoRadioGroups(groups, palette, television, animate, texts.favorite, ::press, ::heart, logo, asList = asList && !television,
                            place = vm.places[pageKey], focus = focus.takeIf { television })
                    }
                }
            }
        }
        if (!television) now?.let {
            VizoRadioNow(it, line, pause, palette, false, animate, labels, controls, logo, Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp))
        }
    }
}

private const val ALL_COUNTRIES = "all"
private const val SHELF = 30

@Composable
private fun BoxScope.Message(text: String, palette: VizoPalette, button: @Composable () -> Unit) = Column(
    Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
) {
    VizoText(text, palette.muted, size = 18, strong = true, font = palette.font, centered = true, maxLines = 4)
    button()
}

/** The station's own logo on a light plate, once it has loaded; until then (or without one) the drawn cover stays. */
@Composable
private fun BoxScope.StationLogo(item: VizoRadioItem) {
    // The song's cover fills the picture; the station's logo waits under it until the cover has come.
    val picture = item.picture
    var covered by remember(picture) { mutableStateOf(false) }
    if (picture != null) AsyncImage(
        model = picture, contentDescription = null, contentScale = ContentScale.Crop, onSuccess = { covered = true }, modifier = Modifier.fillMaxSize(),
    )
    if (covered) return
    val address = item.logo?.takeIf { it.isNotBlank() } ?: return
    var shown by remember(address) { mutableStateOf(false) }
    AsyncImage(
        model = address, contentDescription = null, contentScale = ContentScale.Fit, onSuccess = { shown = true }, onError = { shown = false },
        modifier = Modifier.align(Alignment.Center).fillMaxSize(0.70f)
            .then(if (shown) Modifier.background(Color.White.copy(alpha = 0.94f), RoundedCornerShape(14.dp)).padding(6.dp) else Modifier),
    )
}
