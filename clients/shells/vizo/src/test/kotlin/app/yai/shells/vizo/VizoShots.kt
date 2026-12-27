/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The colours of the app's default dark scheme. */
val SHOT_PALETTE = VizoPalette(
    Color(0xFF070B0A), Color(0xFF0E1513), Color(0xFFEAF2EF), Color(0xFF9BA9A4), Color(0xFF52DBC8), Color(0xFF9FF5E8),
)

val SHOT_CATEGORIES = listOf(
    VizoCategory("all", "Все каналы", 3665, VizoCategoryKind.ALL),
    VizoCategory("history", "Недавно просмотренное", 24, VizoCategoryKind.HISTORY),
    VizoCategory("fav", "Избранное", 12, VizoCategoryKind.FAVORITES),
    VizoCategory("archive", "Архив", 540, VizoCategoryKind.ARCHIVE),
) + listOf("Украина" to 78, "Россия" to 128, "Информационные" to 31, "Развлекательные" to 155, "Фильмы" to 459, "Познавательные" to 158,
    "Детские" to 130, "Спорт" to 423, "Музыка" to 330, "Германия" to 96, "Польша" to 61, "Сериалы" to 88)
    .map { (t, n) -> VizoCategory(t, t, n) }

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ru-w960dp-h540dp-land-television-xhdpi")
class VizoShots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var modes: ShellModes
    private val opened = mutableListOf<Any>()


    private fun shot(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("shots.dir")}/$name.png")
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onRoot() = onNode(isRoot())
    private fun press(first: Key, second: Key? = null) = listOfNotNull(first, second).forEach { k -> compose.onRoot().performKeyInput { pressKey(k) }; compose.waitForIdle() }

    private fun show(television: Boolean = true, content: @Composable () -> Unit) = compose.setContent {
        ShellModeHost(television, SHOT_PALETTE, animate = false) {
            modes = LocalShellModes.current
            if (television) Remote { content() } else content()
        }
    }

    @Composable private fun Home(television: Boolean, sources: Boolean = true, portal: Boolean = false) = VizoHome(
        SHOT_PALETTE, television, if (sources) SHOT_CATEGORIES else emptyList(), sources, true, VizoAction.entries.toSet(), portalLibrary = portal,
        onAppearance = { opened += "appearance" }, onCategory = { opened += it }, onAction = { opened += it }, onAddSource = { opened += it },
    )

    // Owner 27.12: the theme cards of «Кто смотрит?» — every theme there and back, by remote and by touch.
    @Composable private fun Cards() = Box(Modifier.fillMaxSize().background(SHOT_PALETTE.background), contentAlignment = androidx.compose.ui.Alignment.Center) {
        ThemeCards(modes, SHOT_PALETTE, modes.gateTheme(false, -1L), { modes.pickFromGate(it, -1L) }, first = cardFocus)
    }
    private val cardFocus = FocusRequester()

    @Test fun tvThemeCards() {
        show { Cards() }
        compose.runOnIdle { cardFocus.requestFocus() }
        // Nothing picked yet: the guest's VIZO is the card marked, whatever the general theme.
        assertEquals(ShellMode.VIZO, modes.gateTheme(false, -1L))
        shot("themes-tv-1-default")
        press(Key.DirectionRight)
        shot("themes-tv-2-cursor-mate")
        press(Key.DirectionCenter)
        assertEquals(ShellMode.MATE, modes.general)
        assertEquals(ShellMode.MATE, modes.guestTheme(-1L))
        shot("themes-tv-3-mate")
        press(Key.DirectionLeft, Key.DirectionLeft)
        press(Key.DirectionCenter)
        assertEquals(ShellMode.CLASSIC, modes.general)
        assertEquals(ShellMode.CLASSIC, modes.guestTheme(-1L))
        compose.runOnIdle { modes.enterProfile(7); modes.openAppearance() }
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.isDialog()).captureRoboImage("${System.getProperty("shots.dir")}/themes-tv-4-settings.png")
        compose.onNode(hasText("Своя тема", substring = true)).performClick()
        compose.onNode(hasText("VIZO") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
        compose.runOnIdle {
            assertEquals(ShellMode.VIZO, modes.selected)
            assertEquals(ShellMode.CLASSIC, modes.general) // the profile's own theme leaves the general one alone
            modes.pickForProfile(7, null)
        }
    }

    @Test fun tvGuestHint() {
        var entered = 0
        show {
            androidx.compose.runtime.remember { modes.pickFromGate(ShellMode.MATE, -1L) }
            GuestThemeDialog(SHOT_PALETTE, -1L, onContinue = { entered++ }, onDismiss = {})
        }
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.isDialog()).captureRoboImage("${System.getProperty("shots.dir")}/themes-tv-5-guest.png")
        compose.onNode(hasText("Продолжить с темой", substring = true)).performClick()
        compose.runOnIdle { assertEquals(ShellMode.MATE, modes.guestTheme(-1L)) }
        compose.onNode(hasText("Включить VIZO и продолжить")).performClick()
        compose.runOnIdle {
            assertEquals(2, entered)
            assertEquals(ShellMode.VIZO, modes.guestTheme(-1L))
            assertEquals(ShellMode.VIZO, modes.themeOf(5, guest = true))
            assertEquals(ShellMode.MATE, modes.general) // the advice is for the guest alone
        }
    }

    @Test @Config(qualifiers = "ru-w320dp-h640dp-port-xhdpi") fun phoneThemeCards() {
        show(television = false) { Cards() }
        shot("themes-phone-1-classic")
        compose.onNode(hasText("VIZO")).performClick()
        assertEquals(ShellMode.VIZO, modes.general)
        shot("themes-phone-2-vizo")
        compose.onNode(hasText("Классика")).performClick()
        assertEquals(ShellMode.CLASSIC, modes.general)
        compose.runOnIdle { modes.openAppearance() }
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.isDialog()).captureRoboImage("${System.getProperty("shots.dir")}/themes-phone-3-settings.png")
    }

    @Test fun tvHome() {
        show { Home(true) }
        // The cursor starts on the first tile, not on a header button; OK opens that category.
        shot("vizo-tv-1-home")
        press(Key.DirectionRight, Key.DirectionDown)
        shot("vizo-tv-2-home-moved")
        press(Key.DirectionCenter)
        assertEquals("Украина", opened.last()) // the radio (п.315) stands after the four own tiles
        assertEquals("tile", modes.liveView) // п.264: channels are tiles unless picked otherwise
        compose.runOnIdle { modes.toggleFrames() }
        shot("vizo-tv-3-home-no-frames")
        compose.runOnIdle { modes.toggleFrames(); modes.toggleCategoryList() }
        shot("vizo-tv-4-home-list")
    }

    @Test fun tvMenus() {
        show { Home(true) }
        compose.onNodeWithContentDescription("Меню").performClick()
        shot("vizo-tv-5-menu")
        compose.onNode(hasText("Фильмы")).performClick()
        assertEquals(VizoAction.MOVIES, opened.last())
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithContentDescription("Настройки").performClick()
        shot("vizo-tv-6-settings")
        val before = modes.liveView
        compose.onNode(hasText("Вид каналов")).performClick()
        compose.runOnIdle { check(modes.liveView != before) }
        compose.onNode(hasText("Добавить источник")).performClick()
        shot("vizo-tv-7-sources")
        compose.onNode(hasText("Портал Stalker")).performClick()
        assertEquals(VizoSource.STALKER, opened.last())
    }

    /** Owner 24.12 (п.250): a bright picture turned into fog, with a list over it. */
    @Test fun fog() {
        val scene = android.graphics.Bitmap.createBitmap(FOG_W, FOG_H, android.graphics.Bitmap.Config.ARGB_8888)
        val out = scene.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        val mist = FogMist(SHOT_PALETTE.background)
        check(!mist.aim(scene) && !mist.step(1f, out)) // nothing drawn yet: no fog
        android.graphics.Canvas(scene).apply {
            val paint = android.graphics.Paint()
            fun part(color: Long, l: Float, t: Float, r: Float, b: Float) { paint.color = color.toInt(); drawRect(l, t, r, b, paint) }
            part(0xFF4A90D9, 0f, 0f, 64f, 18f); part(0xFFFFFFFF, 40f, 3f, 52f, 13f)
            part(0xFF3E8E41, 0f, 18f, 64f, 36f); part(0xFFD9482B, 10f, 12f, 22f, 32f)
        }
        check(mist.aim(scene) && mist.step(1f, out))
        check(!mist.step(0.1f, out)) // arrived: a still picture is not redrawn
        // п.295: the next picture is reached in many small steps, never in one jump.
        val dark = scene.copy(android.graphics.Bitmap.Config.ARGB_8888, true).apply { eraseColor(0xFF000000.toInt()) }
        fun red() = out.getPixel(32, 6) shr 16 and 255
        val flow = mutableListOf(red())
        mist.aim(dark)
        repeat(40) { mist.step(0.12f, out); flow += red() }
        check(flow.zipWithNext().all { (a, b) -> a >= b && a - b <= 12 } && flow.first() - flow.last() > 25) { "fog jumps: $flow" }
        mist.aim(scene); mist.step(1f, out)
        for (y in 0 until FOG_H) for (x in 0 until FOG_W) {
            val p = out.getPixel(x, y)
            check((p shr 16 and 255) * 0.3f + (p shr 8 and 255) * 0.59f + (p and 255) * 0.11f < 90f) { "too bright for white text at $x,$y" }
        }
        show {
            androidx.compose.foundation.Image(
                out.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
            )
            Column(Modifier.padding(30.dp).width(420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("Первый канал", "Россия 1", "Матч ТВ", "Кинозал 1", "Культура", "Наука").forEachIndexed { i, name ->
                    VizoGlassRow(name, SHOT_PALETTE, {}, icon = VizoIcon.TV, value = "20:3$i")
                    if (i == 0) VizoText("Новости · осталось 12 мин", androidx.compose.ui.graphics.lerp(SHOT_PALETTE.muted, SHOT_PALETTE.text, 0.6f))
                }
            }
        }
        shot("vizo-tv-9-fog")
    }

    /** Owner 25.12 (п.292): every profile may have a theme of its own; the rest follow the general one. */
    @Test fun profileThemes() {
        var profile by androidx.compose.runtime.mutableStateOf(1L)
        val seen = mutableListOf<ShellMode>()
        compose.setContent {
            ShellModeHost(true, SHOT_PALETTE, animate = false, profileId = profile) { modes = LocalShellModes.current; seen += modes.selected }
        }
        fun now(): ShellMode { compose.waitForIdle(); return modes.selected }
        compose.runOnIdle { modes.pickGeneral(ShellMode.VIZO); modes.pickForProfile(2, ShellMode.MATE) }
        assertEquals(ShellMode.VIZO, now())
        seen.clear(); compose.runOnIdle { profile = 2 }
        assertEquals(ShellMode.MATE, now())
        assertEquals(setOf(ShellMode.MATE), seen.toSet()) // not one frame of the other theme
        compose.runOnIdle { modes.select(ShellMode.CLASSIC) } // from inside: this profile's own
        assertEquals(ShellMode.CLASSIC, now()); assertEquals(ShellMode.VIZO, modes.general)
        compose.runOnIdle { profile = 1 }
        assertEquals(ShellMode.VIZO, now())
        compose.runOnIdle { modes.pickForProfile(2, null); profile = 2 }
        assertEquals(ShellMode.VIZO, now())
    }

    /** Owner 26.12 (п.351–355): the first page for a playlist or a portal, and the code for the phone. */
    @Test fun tvAddSource() {
        var link by mutableStateOf("")
        show {
            VizoAddSource(SHOT_PALETTE, listOf("Плейлист M3U", "Портал Stalker", "Xtream Codes"), 0, { opened += "kind$it" },
                listOf(VizoField("Ссылка на плейлист", link, "http://", address = true) { link = it }), "Введите ссылку, которую дал провайдер.",
                link.isNotBlank(), { opened += "save" }, { opened += "phone" }, { opened += "file" }, { opened += "all" }, { opened += "back" })
        }
        shot("vizo-tv-20-add-source")
        compose.onNode(hasText("Ввести с телефона")).performClick()
        assertEquals("phone", opened.last())
        compose.runOnIdle { link = "http://example.com/list.m3u" }
        compose.onNode(hasText("Сохранить")).performClick()
        assertEquals("save", opened.last())
        shot("vizo-tv-21-add-source-filled")
    }

    @Test fun tvPhoneEntry() {
        val code = android.graphics.Bitmap.createBitmap(240, 240, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
        show {
            VizoPhoneEntry(SHOT_PALETTE, code.asImageBitmap(), listOf("http://192.168.1.20:8090"), "4821",
                "Подключите телефон к той же домашней сети и наведите камеру на код.", "Пока ничего не прислано", false, { opened += "new" }, { opened += "back" })
        }
        shot("vizo-tv-22-phone")
    }

    @Test fun tvEmpty() { show { Home(true, sources = false) }; shot("vizo-tv-8-empty") }

    /** Owner 25.12 (п.337–338): the archive's days arrive after the near hours; the whole list is paged and replayed. */
    @Test fun tvScheduleArchive() {
        val guide = FocusRequester(); val picture = FocusRequester()
        fun row(i: Int, playing: Long?) = VizoProgramme(i.toLong(), "Передача $i", "$i:00", i == 60, i < 60, day = "День ${i / 24}", replaying = i.toLong() == playing)
        var from by androidx.compose.runtime.mutableIntStateOf(58)
        var playing by androidx.compose.runtime.mutableStateOf<Long?>(null)
        show {
            Row(Modifier.fillMaxSize()) {
                VizoPicture(SHOT_PALETTE, picture, { opened += "full" }, {}, { guide.requestFocus() }, Modifier.weight(0.58f).fillMaxHeight())
                VizoSchedule("Канал", (from..70).map { row(it, playing) }, SHOT_PALETTE, { opened += "full" }, { opened += it; playing = it },
                    Modifier.weight(0.42f).fillMaxHeight(), guide, onLeave = { picture.requestFocus() },
                    hint = androidx.compose.ui.res.stringResource(R.string.vizo_split_hint_archive),
                    onLive = if (playing != null) ({ opened += "live"; playing = null }) else null)
            }
        }
        compose.runOnIdle { guide.requestFocus() }
        press(Key.DirectionUp)
        compose.runOnIdle { from = 0 } // the week arrives above the cursor
        compose.waitForIdle()
        repeat(40) { press(Key.DirectionUp) }
        press(Key.DirectionCenter); assertEquals(19L, opened.last())
        shot("vizo-tv-9-split-archive")
        press(Key.DirectionCenter); assertEquals("full", opened.last()) // the one playing: full screen
        press(Key.DirectionLeft, Key.DirectionRight); opened += "-"
        press(Key.DirectionCenter); assertEquals("full", opened.last()) // back on the same line
        repeat(41) { press(Key.DirectionDown) }
        press(Key.DirectionCenter); assertEquals("live", opened.last())
        repeat(80) { press(Key.DirectionUp) }
        press(Key.DirectionCenter); assertEquals(0L, opened.last())
    }

    @Test fun tvSchedule() {
        val guide = FocusRequester(); val picture = FocusRequester(); val full = FocusRequester()
        val today = "Сегодня"; val friday = "Пт, 25 дек."
        val rows = listOf(
            VizoProgramme(1, "Вечерние новости", "18:00 – 18:45", false, true, day = today, length = "45 мин"),
            VizoProgramme(2, "Документальный фильм «Океаны»", "18:45 – 20:00", false, true, day = today, length = "1 ч 15 мин"),
            VizoProgramme(3, "Художественный фильм «Дальний берег»: длинное название в две строки", "20:00 – 21:50", true, false, 0.42f, today, "1 ч 50 мин"),
            VizoProgramme(4, "Погода", "21:50 – 22:00", false, false, day = today, length = "10 мин"),
            VizoProgramme(5, "Ночной эфир", "22:00 – 00:30", false, false, day = today, length = "2 ч 30 мин"),
            VizoProgramme(6, "Утро", "06:00 – 09:00", false, false, day = friday, length = "3 ч 0 мин"),
            VizoProgramme(7, "Кино", "09:00 – 11:00", false, false, day = friday, length = "2 ч 0 мин"),
        )
        fun hit(name: String): () -> Unit = { opened += name }
        val toGuide = { guide.requestFocus(); Unit }
        show {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(0.58f).fillMaxHeight()) {
                    VizoPicture(SHOT_PALETTE, picture, hit("full"), { full.requestFocus() }, toGuide,
                        Modifier.fillMaxWidth().weight(0.6f).background(Color(0xFF16324A)))
                    VizoPlayerPanel(
                        VizoNowPlaying("Пример канала HD", "Художественный фильм «Дальний берег»", "Погода", "Описание передачи.", "20:00", "21:50", "осталось 1 ч 4 мин", 0.42f, favorite = true),
                        VizoPlayerActions(hit("pause"), hit("full"), hit("fav"), hit("back"), hit("forward"), hit("live"), hit("subs"), hit("sound")),
                        SHOT_PALETTE, full, { picture.requestFocus() }, toGuide, Modifier.fillMaxWidth().weight(0.4f),
                        logo = { Box(Modifier.size(52.dp).vizoGlass(SHOT_PALETTE, 12.dp)) },
                    )
                }
                VizoSchedule("Пример канала HD", rows, SHOT_PALETTE, hit("full"), { opened += it }, Modifier.weight(0.42f).fillMaxHeight(),
                    guide, onLeave = { picture.requestFocus() }, hint = androidx.compose.ui.res.stringResource(R.string.vizo_split_hint))
            }
        }
        compose.runOnIdle { full.requestFocus() }
        shot("vizo-tv-9-split")
        // The panel's buttons answer in their order, right to left from «На весь экран».
        for (name in listOf("full", "sound", "subs", "fav")) { press(Key.DirectionCenter); assertEquals(name, opened.last()); press(Key.DirectionLeft) }
        press(Key.DirectionCenter) // «О передаче»
        shot("vizo-tv-9-split-about")
        press(Key.DirectionCenter)
        for (name in listOf("live", "forward", "pause", "back")) { press(Key.DirectionLeft, Key.DirectionCenter); assertEquals(name, opened.last()) }
        // ▲ the picture, ◀ or OK there = full screen; ▶ the programme on air, ◀ back to the picture.
        press(Key.DirectionUp); opened += "-"
        shot("vizo-tv-9-split-picture")
        press(Key.DirectionLeft); assertEquals("full", opened.last()); opened += "-"
        press(Key.DirectionCenter); assertEquals("full", opened.last()); opened += "-"
        press(Key.DirectionRight)
        shot("vizo-tv-9-split-guide")
        press(Key.DirectionCenter); assertEquals("full", opened.last())
        press(Key.DirectionUp, Key.DirectionCenter); assertEquals(2L, opened.last())
        press(Key.DirectionLeft, Key.DirectionDown); press(Key.DirectionCenter); assertEquals("full", opened.last())
        press(Key.DirectionRight, Key.DirectionDown); press(Key.DirectionDown); opened += "-" // ▶ returns to the line left, not to the one on air
        press(Key.DirectionCenter); assertEquals("-", opened.last()) // a later programme does nothing
    }

    private val channelNames = listOf("Кинозал Рейтинг", "Кинозал Премьера", "Кинозал Франшиза", "VHS Ретро", "VHS Комедия", "VHS Боевик", "Классика", "Топ комедий")
    private val shows = listOf("Молчаливый друг", "Перевозчик 2: длинное название передачи на две строки", "Восток-Запад", "Перевёртыши", "Два Папы", "Химера")

    /** 52 channels, as in the owner's playlist; the ones in [missing] are still being read. */
    @Composable private fun Channels(
        television: Boolean, view: VizoChannelView, state: androidx.compose.foundation.lazy.grid.LazyGridState,
        cells: Map<Int, FocusRequester>, missing: () -> Set<Int> = { emptySet() },
    ) = Column(
        Modifier.fillMaxSize().vizoBackdrop(SHOT_PALETTE).padding(horizontal = if (television) 32.dp else 14.dp).padding(top = if (television) 22.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        fun act(icon: VizoIcon, label: String) = VizoHeaderAction(icon, label) { opened += label }
        VizoChannelsHeader("Кино", "52", SHOT_PALETTE, television, "Назад", { opened += "back" },
            listOf(act(VizoIcon.SEARCH, "Поиск"), act(VizoIcon.SORT, "Сортировка"), act(VizoIcon.TILES, "Вид каналов"), act(VizoIcon.REWIND, "Только с архивом"), act(VizoIcon.GUIDE, "Программа")))
        VizoChannelGrid(
            52, { it }, { i -> if (i in missing()) null else VizoChannel(channelNames[i % 8] + " " + (i + 1), shows[i % 6], (i * 17 % 100) / 100f, i % 9 == 2) },
            view, SHOT_PALETTE, television, state, { cells.getValue(it) }, { opened += it }, { opened += "open$it" }, { opened += "menu$it" }, { opened += "left" },
            { _, w, h -> Box(Modifier.size(w, h).background(Color(0xFF2453C6), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))) },
            Modifier.fillMaxWidth().weight(1f),
        )
    }

    /** Owner 24.12 (п.278): going down never shakes the page — it stands still, or moves by exactly one whole row. */
    @Test fun tvChannels() {
        val state = androidx.compose.foundation.lazy.grid.LazyGridState()
        val cells = List(52) { it to FocusRequester() }.toMap()
        var missing by androidx.compose.runtime.mutableStateOf((20 until 52).toSet())
        show { Channels(true, VizoChannelView.TILE, state, cells) { missing } }
        compose.runOnIdle { cells.getValue(0).requestFocus() }
        shot("vizo-tv-A-channels")
        fun top() = compose.runOnIdle { assertEquals(0, state.firstVisibleItemScrollOffset); state.firstVisibleItemIndex / 4 }
        val seen = mutableListOf(top())
        for (row in 1..12) {
            press(Key.DirectionDown)
            assertEquals(row * 4, opened.last())
            seen += top()
            // The rest of the channels arrives in the middle of the way: nothing may move.
            if (row == 5) { compose.runOnIdle { missing = emptySet() }; assertEquals(seen.last(), top()) }
            if (row == 6) shot("vizo-tv-A-channels-moved")
        }
        assertEquals(listOf(0, 0, 0, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9), seen)
        press(Key.DirectionDown); assertEquals(9, top()); assertEquals(48, opened.last())
        shot("vizo-tv-A-channels-end")
        for (row in 11 downTo 0) { press(Key.DirectionUp); assertEquals(row * 4, opened.last()); assertEquals(minOf(9, row), top()) }
        press(Key.DirectionRight, Key.DirectionRight); assertEquals(2, opened.last())
        press(Key.DirectionRight, Key.DirectionRight); assertEquals(3, opened.last()) // the row's end holds
        press(Key.DirectionCenter); assertEquals("open3", opened.last())
        press(Key.Menu); assertEquals("menu3", opened.last())
        repeat(3) { press(Key.DirectionLeft) }
        press(Key.DirectionLeft); assertEquals("left", opened.last())
        press(Key.DirectionUp, Key.DirectionCenter); assertEquals("back", opened.last())
    }

    @Test fun tvChannelViews() {
        val cells = List(52) { it to FocusRequester() }.toMap()
        var view by androidx.compose.runtime.mutableStateOf(VizoChannelView.GRID)
        show { Channels(true, view, androidx.compose.foundation.lazy.grid.rememberLazyGridState(), cells) }
        shot("vizo-tv-B-grid")
        compose.runOnIdle { view = VizoChannelView.POSTER }
        shot("vizo-tv-B-poster")
    }

    @Test @Config(qualifiers = "ru-w393dp-h851dp-port-xhdpi") fun phoneChannels() {
        val cells = List(52) { it to FocusRequester() }.toMap()
        show(false) { Channels(false, VizoChannelView.TILE, androidx.compose.foundation.lazy.grid.rememberLazyGridState(), cells) }
        shot("vizo-phone-5-channels")
        compose.onNode(hasText("Кинозал Премьера 2")).performClick()
        assertEquals("open1", opened.last())
    }

    @Test @Config(qualifiers = "ru-w393dp-h851dp-port-xhdpi") fun phoneGrid() {
        val cells = List(52) { it to FocusRequester() }.toMap()
        show(false) { Channels(false, VizoChannelView.GRID, androidx.compose.foundation.lazy.grid.rememberLazyGridState(), cells) }
        shot("vizo-phone-6-grid")
    }

    @Test @Config(qualifiers = "ru-w393dp-h851dp-port-xhdpi") fun phone() {
        show(false) { Home(false) }
        shot("vizo-phone-1-list")
        compose.runOnIdle { modes.toggleCategoryList() }
        shot("vizo-phone-2-tiles")
        compose.onNodeWithContentDescription("Меню").performClick()
        shot("vizo-phone-3-menu")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithContentDescription("Настройки").performClick()
        shot("vizo-phone-4-settings")
    }

    // --- Radio (п.307–310) and the settings of the main menu (п.298–300) ---

    private fun colors(vararg c: Long) = c.map { Color(it) }
    private fun station(name: String, note: String, code: String, motif: VizoRadioMotif, vararg c: Long, favorite: Boolean = false, current: Boolean = false) =
        VizoRadioItem(name, name, colors(*c), motif, note, flag = code, letter = name.take(1), favorite = favorite, current = current, sounding = current)

    private val stations = listOf(
        station("Rock Antenne", "Рок · 128 кбит/с", "DE", VizoRadioMotif.STRINGS, 0xFF0F172A, 0xFF083344, 0xFF4C1D95, favorite = true),
        station("Sunshine Live", "Dance", "DE", VizoRadioMotif.BARS, 0xFF06B6D4, 0xFF2563EB, 0xFF4338CA, current = true),
        station("Kiss FM", "Хаус", "UA", VizoRadioMotif.WAVES, 0xFF2563EB, 0xFF0891B2, 0xFF14B8A6),
        station("Jazz 24", "Джаз", "US", VizoRadioMotif.KEYS, 0xFF1E293B, 0xFF1E3A8A, 0xFF155E75),
        station("Retro 80", "Диско 80-х", "PL", VizoRadioMotif.SUN, 0xFF1D4ED8, 0xFF0891B2, 0xFF7C3AED),
        station("Vinyl Club", "Ретро 70-х", "FR", VizoRadioMotif.VINYL, 0xFF78350F, 0xFF7C2D12, 0xFF854D0E),
        station("Night Lounge", "Лаунж", "IT", VizoRadioMotif.STARS, 0xFF0D9488, 0xFF7C3AED, 0xFF06B6D4),
    )
    private val covers = VizoRadioMotif.entries.mapIndexed { i, m ->
        val c = listOf(colors(0xFF7C3AED, 0xFFDB2777, 0xFFF59E0B), colors(0xFF09090B, 0xFF171717, 0xFF2E1065), colors(0xFF1D4ED8, 0xFF0891B2, 0xFF7C3AED),
            colors(0xFF0D9488, 0xFF7C3AED, 0xFF06B6D4), colors(0xFFB91C1C, 0xFF0E7490, 0xFF5B21B6), colors(0xFF9A3412, 0xFFB45309, 0xFFCA8A04))[i % 6]
        VizoRadioItem(m.name, listOf("Диско 80-х", "Хаус", "Рок", "Джаз", "Мне повезёт")[i % 5], c, m, "Клубные сеты и хиты", VizoRadioKind.COVER)
    }
    private fun land(code: String, name: String) = VizoRadioItem(code, name, colors(0xFF0E7490, 0xFF2563EB), VizoRadioMotif.GLOBE, kind = VizoRadioKind.COUNTRY, flag = code)
    private val lands = listOf(land("DE", "Германия"), land("UA", "Украина"), land("FR", "Франция"), land("US", "США"), land("PL", "Польша"), land("BR", "Бразилия"), land("JP", "Япония"), land("KZ", "Казахстан"))
    private val shelves = listOf(
        VizoRadioShelf("quick", null, covers.take(5)), VizoRadioShelf("popular", "Сейчас слушает мир", stations), VizoRadioShelf("countries", "Страны", lands),
        VizoRadioShelf("a", "Танцевальная и электроника", covers.drop(5).take(6)), VizoRadioShelf("b", "Рок", covers.drop(11)),
    )
    private val radioLabels = VizoRadioLabels("Назад", "Стоп", "Пуск или пауза", "В избранное", "На весь экран", "Клип на YouTube")
    private val radioControls = VizoRadioControls({ opened += "toggle" }, { opened += "stop" }, { opened += "heart" }, { opened += "open" }, { opened += "clip" })

    @Composable private fun RadioHome(television: Boolean, focus: FocusRequester? = null) = Column(Modifier.fillMaxSize().vizoBackdrop(SHOT_PALETTE).padding(if (television) 24.dp else 8.dp)) {
        VizoRadioNow(stations[1], "Artist — Song", true, SHOT_PALETTE, television, false, radioLabels, radioControls, {})
        VizoRadioShelves(shelves, SHOT_PALETTE, television, false, "В избранное", { s, i -> opened += radioPlace(s, i) }, { opened += "heart " + it.key }, {}, focus = focus)
    }

    @Test fun radioTv() {
        val focus = FocusRequester()
        show { RadioHome(true, focus) }
        compose.runOnIdle { focus.requestFocus() }
        shot("radio-tv-1-home")
        press(Key.DirectionDown, Key.DirectionRight)
        shot("radio-tv-2-stations")
        press(Key.DirectionCenter)
        check((opened.last() as String).startsWith("popular/")) { opened.last() }
        press(Key.DirectionDown); press(Key.DirectionDown)
        shot("radio-tv-3-countries")
        press(Key.DirectionDown)
        shot("radio-tv-4-genres")
    }

    @Test fun radioGroupsTv() {
        val focus = FocusRequester()
        show { Box(Modifier.fillMaxSize().vizoBackdrop(SHOT_PALETTE).padding(24.dp)) {
            VizoRadioGroups(listOf(VizoRadioShelf("DE", "Германия", stations.take(5), "DE", 5), VizoRadioShelf("UA", "Украина", stations, "UA", 7)),
                SHOT_PALETTE, true, false, "В избранное", { s, i -> opened += radioPlace(s, i) }, {}, {}, focus = focus)
        } }
        compose.runOnIdle { focus.requestFocus() }
        shot("radio-tv-5-by-country")
        press(Key.DirectionDown); press(Key.DirectionDown)
        press(Key.DirectionCenter)
        check((opened.last() as String).startsWith("UA/")) { "the cursor stays in the first country: ${opened.last()}" }
    }

    @Test fun radioPlayerTv() {
        val focus = FocusRequester()
        show { VizoRadioPlayer(stations[1], "Artist — Song", true, SHOT_PALETTE, true, false, radioLabels, radioControls, {}, {}, focus = focus, song = VizoRadioSong("Кино", "Группа крови")) }
        compose.runOnIdle { focus.requestFocus() }
        shot("radio-tv-6-player")
        press(Key.DirectionCenter); assertEquals("toggle", opened.last())
        press(Key.DirectionRight, Key.DirectionCenter); assertEquals("heart", opened.last())
        press(Key.DirectionRight, Key.DirectionCenter); assertEquals("clip", opened.last())
        shot("radio-tv-7-player-clip")
    }

    /** Owner 25.12 (п.329): the waves with sound under them. */
    @Test fun radioWaves() {
        val loud = FloatArray(24) { 0.25f + 0.7f * kotlin.math.abs(kotlin.math.sin(it * 0.55f)) }
        compose.mainClock.autoAdvance = false
        show { Box(Modifier.fillMaxSize().vizoBackdrop(SHOT_PALETTE).padding(60.dp)) {
            VizoRadioWaves(SHOT_PALETTE.accent, Color(0xFFFF4FC3), true, true, { loud }, Modifier.fillMaxSize())
        } }
        compose.mainClock.advanceTimeBy(900)
        compose.onRoot().captureRoboImage("${System.getProperty("shots.dir")}/radio-tv-8-waves.png")
    }

    /**
     * Owner's log 25.12 (п.312): «only with archive» empties a category while its tiles are on screen. The page is measured
     * once more with the old number of channels; a key for a channel that is gone must not bring the app down.
     */
    @Test fun listEmptiesUnderTheTiles() {
        val names = androidx.compose.runtime.mutableStateListOf<String>().apply { repeat(40) { add("Канал $it") } }
        val cells = List(40) { it to FocusRequester() }.toMap()
        var count by androidx.compose.runtime.mutableIntStateOf(40)
        show {
            VizoChannelGrid(
                count = count, key = { i -> names.getOrNull(i) ?: "gone-$i" }, channel = { i -> names.getOrNull(i)?.let { VizoChannel(it) } },
                view = VizoChannelView.TILE, palette = SHOT_PALETTE, television = true, state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
                focusOf = { cells.getValue(it) }, onFocus = {}, onClick = {}, onLongClick = {}, onLeft = {}, logo = { _, _, _ -> }, modifier = Modifier.fillMaxSize(),
            )
        }
        compose.runOnIdle { cells.getValue(5).requestFocus() }
        compose.runOnIdle { names.clear() }
        compose.waitForIdle()
        press(Key.DirectionDown, Key.DirectionRight)
        compose.runOnIdle { count = 0 }
        compose.waitForIdle()
        compose.runOnIdle { names.add("Один"); count = 1 }
        compose.waitForIdle()
    }

    private val about = "Включён — без анимаций и тяжёлых эффектов: меню отвечает быстрее, приставка меньше греется. Включите, если меню подтормаживает. Выключен — все движения и подсветка, для быстрой приставки."
    @Composable private fun Settings(television: Boolean, focus: FocusRequester? = null) {
        fun row(id: String, icon: VizoIcon, title: String, value: String?, selected: Boolean = false) = VizoSetting(id, icon, title, value, about, selected) { opened += id }
        VizoSettingsPage("Настройки", "Настройте заранее, до входа в плеер. Строки про плейлист — для профиля «Гость».", listOf(
            VizoSettingGroup("Внешний вид", listOf(row("theme", VizoIcon.PALETTE, "Тема оформления", "YAiPlayer VIZO", true), row("own", VizoIcon.USER, "Тема для каждого профиля", null),
                row("fog", VizoIcon.FOG, "Туман за каналами", "Без звука"), row("light", VizoIcon.BOLT, "Лёгкий режим", "Выкл."))),
            VizoSettingGroup("Запуск и просмотр", listOf(row("quick", VizoIcon.PLAY, "Быстрая загрузка портала", "Выкл."), row("sleep", VizoIcon.MOON, "Таймер отключения", "90 мин"), row("lock", VizoIcon.LOCK, "Родительский контроль", null))),
            VizoSettingGroup("Обновление и телепрограмма", listOf(row("sync", VizoIcon.SYNC, "Синхронизация: обновить сейчас", "miptvStalker"))),
        ), SHOT_PALETTE, television, "Назад", "Нажмите OK, чтобы изменить", {}, focus = focus)
    }

    @Test fun settingsTv() {
        val focus = FocusRequester()
        show { Settings(true, focus) }
        compose.runOnIdle { focus.requestFocus() }
        shot("settings-tv-1")
        repeat(3) { press(Key.DirectionDown) }
        shot("settings-tv-2")
        press(Key.DirectionCenter); assertEquals("light", opened.last())
    }

    @Test @Config(qualifiers = "ru-w400dp-h860dp-port-xhdpi") fun radioAndSettingsPhone() {
        val page = androidx.compose.runtime.mutableIntStateOf(0)
        show(false) {
            when (page.intValue) {
                0 -> RadioHome(false)
                1 -> Box(Modifier.fillMaxSize().vizoBackdrop(SHOT_PALETTE)) { VizoRadioGroups(listOf(VizoRadioShelf("DE", "Германия", stations, "DE", 7)), SHOT_PALETTE, false, false, "В избранное", { _, _ -> }, {}, {}) }
                2 -> Box(Modifier.fillMaxSize().vizoBackdrop(SHOT_PALETTE)) { VizoRadioGroups(listOf(VizoRadioShelf("DE", "Германия", stations, "DE", 7)), SHOT_PALETTE, false, false, "В избранное", { _, _ -> }, {}, {}, asList = true) }
                3 -> VizoRadioPlayer(stations[1], "Artist — Song", true, SHOT_PALETTE, false, false, radioLabels, radioControls, {}, {}, song = VizoRadioSong("Кино", "Группа крови"))
                else -> Settings(false)
            }
        }
        listOf("radio-phone-1-home", "radio-phone-2-stations", "radio-phone-3-list", "radio-phone-4-player", "settings-phone").forEachIndexed { i, name ->
            compose.runOnIdle { page.intValue = i }
            shot(name)
        }
    }

    /** Owner 25.12 (п.301–303): the fog's three states and the guest's own theme. */
    @Test fun fogAndGuest() {
        show { Home(true) }
        compose.runOnIdle {
            // п.341: Classic starts without the fog and keeps a choice of its own; Vizo and Mate start with it.
            modes.pickGeneral(ShellMode.CLASSIC); check(!modes.fog)
            modes.pickGeneral(ShellMode.VIZO); check(modes.fog && !modes.fogSoundPicked)
            modes.pickFog(FogMode.SOUND); assertEquals(FogMode.SOUND, modes.fogMode)
            modes.nextFog(); check(!modes.fog)
            modes.nextFog(); assertEquals(FogMode.SILENT, modes.fogMode)
            modes.pickGeneral(ShellMode.CLASSIC); check(!modes.fog)
            modes.pickFog(FogMode.SILENT); check(modes.fog); modes.pickFog(FogMode.OFF)
            modes.pickGeneral(ShellMode.MATE); check(modes.fog)
            modes.pickGeneral(ShellMode.CLASSIC); check(!modes.fog)
            modes.enterProfile(7L, guest = true); assertEquals(ShellMode.VIZO, modes.selected)
            modes.enterProfile(8L); assertEquals(ShellMode.CLASSIC, modes.selected)
            modes.pickForProfile(7L, ShellMode.MATE); modes.enterProfile(7L, guest = true); assertEquals(ShellMode.MATE, modes.selected)
        }
    }

    /** Owner 25.12 (п.304): the portal's films from their own tile. */
    @Test fun portalTiles() {
        show { Home(true, portal = true) }
        shot("vizo-tv-8-portal")
        compose.onNode(hasText("Фильмы портала")).performClick()
        assertEquals(VizoAction.MOVIES, opened.last())
        compose.onNode(hasText("Сериалы портала")).performClick()
        assertEquals(VizoAction.SERIES, opened.last())
    }

}

/** A remote, not a finger: in touch mode nothing takes the focus. */
@Composable
private fun Remote(content: @Composable () -> Unit) = androidx.compose.runtime.CompositionLocalProvider(
    androidx.compose.ui.platform.LocalInputModeManager provides object : androidx.compose.ui.input.InputModeManager {
        override val inputMode = androidx.compose.ui.input.InputMode.Keyboard
        override fun requestInputMode(inputMode: androidx.compose.ui.input.InputMode) = true
    },
    content = content,
)
