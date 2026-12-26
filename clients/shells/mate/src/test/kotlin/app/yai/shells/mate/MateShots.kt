/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.test.isFocused
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.ShellModeHost
import app.yai.shells.vizo.ShellModes
import app.yai.shells.vizo.VizoGlassRow
import app.yai.shells.vizo.VizoIcon
import app.yai.shells.vizo.VizoPalette
import app.yai.shells.vizo.vizoBackdrop
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ru-w960dp-h540dp-land-television-xhdpi")
class MateShots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val palette = VizoPalette(
        Color(0xFF070B0A), Color(0xFF0E1513), Color(0xFFEAF2EF), Color(0xFF9BA9A4), Color(0xFF52DBC8), Color(0xFF9FF5E8),
    )
    private lateinit var modes: ShellModes
    private val opened = mutableListOf<Any>()


    private fun shot(name: String) {
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("${System.getProperty("shots.dir")}/$name.png")
    }
    private fun back() { compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle() }
    private fun press(first: Key, second: Key? = null) = listOfNotNull(first, second).forEach { k -> compose.onNode(isRoot()).performKeyInput { pressKey(k) }; compose.waitForIdle() }

    private fun entry(name: String, icon: VizoIcon? = null, value: String? = null, selected: Boolean = false, opens: Boolean = false) =
        MateEntry(name, name, icon, value, selected, opens) { opened += name }

    private val quick = listOf(
        MateQuick(VizoIcon.PLAYLIST, "Обновить портал") { opened += "portal" }, MateQuick(VizoIcon.GUIDE, "Обновить телепрограмму (EPG)") { opened += "epg" },
        MateQuick(VizoIcon.SYNC, "Синхронизировать всё") { opened += "all" }, MateQuick(VizoIcon.BOLT, "Быстрая загрузка: вкл", on = true) {},
        MateQuick(VizoIcon.FOG, "Канал в тумане за списком", on = true) {},
    )

    @Composable private fun shell() = MateShell(
        playlist = "Мой плейлист", onPlaylist = { opened += "playlist" }, version = "6.66", profile = "Женя",
        library = listOf(entry("Фильмы портала", VizoIcon.FILM, opens = true), entry("Радио", VizoIcon.RADIO, opens = true)),
        menu = listOf(
            entry("Поиск", VizoIcon.SEARCH), MateEntry("live", "Каналы", VizoIcon.TV, selected = true) { modes.mateLevel = MateLevel.CHANNELS },
            entry("Телепрограмма", VizoIcon.GUIDE), entry("Фильмы", VizoIcon.FILM), entry("Сериалы", VizoIcon.SERIES), MateEntry("settings", "Настройки", VizoIcon.SETTINGS, opens = true) { modes.mateLevel = MateLevel.SETTINGS },
            entry("Спорт", VizoIcon.SPORT), entry("Избранное ", VizoIcon.HEART), entry("Записи и загрузки", VizoIcon.DOWNLOAD), entry("Радио ", VizoIcon.RADIO),
            entry("Сменить профиль", VizoIcon.USER),
        ),
        settings = listOf(
            MateEntry("h", "Оформление", heading = true), entry("Тема", VizoIcon.PALETTE, "YAiPlayer Mate"),
            MateEntry("frames", "Рамки плиток", VizoIcon.FRAME, if (modes.frames) "Вкл." else "Выкл.", onClick = modes::toggleFrames),
            MateEntry("fog", "Канал в тумане за списком", VizoIcon.FOG, "Без звука", onClick = modes::nextFog),
            MateEntry("h2", "Источники", heading = true), entry("Плейлисты", VizoIcon.PLAYLIST, opens = true), entry("Источники телепрограммы", VizoIcon.GUIDE, opens = true),
        ),
        quick = quick,
    )

    /** The page as the app builds it: the list, the programme and the picture on one shelf with the panels. */
    private fun show(sources: Boolean) {
        val home = FocusRequester()
        val list = FocusRequester()
        val categories = listOf(entry("Все каналы", VizoIcon.TV, "2140"), entry("Избранное", VizoIcon.HEART, "18"), entry("История", VizoIcon.CLOCK, "20"),
            MateEntry("h", "Категории", heading = true)) + (1..14).map { entry("Категория $it", VizoIcon.FOLDER, "${it * 7}", selected = it == 2) }
        compose.setContent {
            ShellModeHost(true, palette, animate = false) {
                modes = LocalShellModes.current
                Remote { MateHome(palette, sources, shell(), home, true, { opened += it }) {
                    val slide = rememberMateSlide()
                    LaunchedEffect(modes.mateLevel) { if (modes.mateLevel == 0) list.requestFocus() }
                    Column(Modifier.mateListShift(slide, 960.dp).padding(start = 22.dp, top = 60.dp).width(265.dp).focusRequester(list), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        (1..6).forEach { VizoGlassRow("Канал $it", palette, {}, Modifier.onPreviewKeyEvent { e ->
                            if (e.key == Key.DirectionLeft && e.type == KeyEventType.KeyDown) { modes.mateLevel = 1; true } else false
                        }, chevron = false) }
                    }
                    Box(Modifier.mateStageShift(slide, 960.dp).padding(start = 613.dp, top = 26.dp).width(324.dp).aspectRatio(16f / 9f).background(Color(0xFF24433D)))
                    Box(Modifier.fillMaxSize()) { MatePanels(slide, 960.dp, palette, shell(), categories, active = true) }
                } }
            }
        }
        compose.waitForIdle()
    }

    /** Owner 26.12 (п.359–363): every ◀ brings in the next panel, ▶ and Back go the way he described. */
    @Test fun panels() {
        show(true)
        // In Mate itself: Classic has a fog of its own, off by default (п.341).
        compose.runOnIdle { modes.pickGeneral(app.yai.shells.vizo.ShellMode.MATE) }
        shot("mate-tv-1-channels")
        press(Key.DirectionLeft)
        assertEquals(MateLevel.CATEGORIES, modes.mateLevel)
        compose.onNode(hasText("Категория 2") and isFocused()).assertExists()
        shot("mate-tv-2-categories")
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals("Категория 3", opened.last())
        press(Key.DirectionLeft)
        assertEquals(MateLevel.MENU, modes.mateLevel)
        compose.onNode(hasText("Каналы") and isFocused()).assertExists()
        shot("mate-tv-3-menu")
        // Back to the categories: on the row that was left.
        press(Key.DirectionRight)
        compose.onNode(hasText("Категория 3") and isFocused()).assertExists()
        back()
        repeat(4) { press(Key.DirectionDown) }
        press(Key.DirectionCenter)
        assertEquals(MateLevel.SETTINGS, modes.mateLevel)
        compose.onNode(hasText("Тема") and isFocused()).assertExists()
        shot("mate-tv-4-settings")
        val frames = modes.frames
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals(!frames, modes.frames)
        compose.onNode(hasText("Рамки плиток") and isFocused()).assertExists()
        check(modes.fog) // п.302, п.358: on until switched off
        back()
        assertEquals(MateLevel.MENU, modes.mateLevel)
        compose.onNode(hasText("Настройки") and isFocused()).assertExists()
        press(Key.DirectionUp)
        compose.onNode(hasText("Каналы")).performClick()
        compose.waitForIdle()
        assertEquals(MateLevel.CHANNELS, modes.mateLevel)
        compose.onNode(hasText("Канал 1") and isFocused()).assertExists()
    }

    /** The pane under the picture (п.249), at the size it has on the TV: 324 dp wide, 316 dp to the bottom edge. */
    @Test fun nowPane() {
        val first = FocusRequester()
        val plot = "Двое друзей отправляются через всю страну, чтобы успеть на свадьбу, и по дороге узнают друг о друге больше, " +
            "чем за двадцать лет. Дорога оказывается длиннее, чем они думали, а машина старше, чем обещал продавец."
        compose.setContent {
            ShellModeHost(true, palette, animate = false) {
                Remote {
                    Row(
                        Modifier.fillMaxSize().vizoBackdrop(palette).padding(top = 26.dp, bottom = 16.dp, start = 22.dp),
                        horizontalArrangement = Arrangement.spacedBy(110.dp),
                    ) {
                        listOf(true, false).forEach { full ->
                            Column(Modifier.width(324.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
                                MateNowPane(
                                    palette, "12  Первый канал",
                                    if (full) MateNow("Большое путешествие через всю страну", "20:30 – 22:15", "осталось 48 мин", 0.55f, plot) else null,
                                    full, quick, { m -> Box(m.background(Color(0xFF24433D))) },
                                    { opened += "watch" }, { opened += "favorite" }, { opened += "more" },
                                    if (full) first else remember { FocusRequester() },
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { first.requestFocus() }
        shot("mate-tv-7-now-pane")
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals("portal", opened.last())
        shot("mate-tv-8-now-pane-button")
        repeat(3) { press(Key.DirectionRight) }
        shot("mate-tv-8b-now-pane-fourth")
    }

    /** Without a playlist the settings are reached too, and Back returns to what can be added. */
    @Test fun empty() {
        show(false)
        shot("mate-tv-5-empty")
        compose.runOnIdle { modes.mateLevel = MateLevel.SETTINGS }
        compose.onNode(hasText("Тема") and isFocused()).assertExists()
        shot("mate-tv-9-empty-settings")
        back()
        compose.onNode(hasText("Плейлист M3U") and isFocused()).assertExists()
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
