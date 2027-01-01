/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.yai.shells.vizo.*
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures for the site: the real screens filled with made-up channels (no third-party logos). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ru-w960dp-h540dp-land-television-xhdpi")
class MatePromoShots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val palette = VizoPalette(
        Color(0xFF070B0A), Color(0xFF0E1513), Color(0xFFEAF2EF), Color(0xFF9BA9A4), Color(0xFF52DBC8), Color(0xFF9FF5E8),
    )
    private lateinit var modes: ShellModes

    private fun art(name: String): ImageBitmap = javaClass.classLoader!!.getResourceAsStream("promo/$name.png")!!
        .use { android.graphics.BitmapFactory.decodeStream(it).asImageBitmap() }

    private fun entry(name: String, icon: VizoIcon? = null, value: String? = null, selected: Boolean = false, opens: Boolean = false) =
        MateEntry(name, name, icon, value, selected, opens) {}

    private val quick = listOf(
        MateQuick(VizoIcon.PLAYLIST, "Обновить портал") {}, MateQuick(VizoIcon.GUIDE, "Обновить телепрограмму (EPG)") {},
        MateQuick(VizoIcon.SYNC, "Синхронизировать всё") {}, MateQuick(VizoIcon.BOLT, "Быстрая загрузка: вкл", on = true) {},
        MateQuick(VizoIcon.FOG, "Канал в тумане за списком", on = true) {},
    )

    private fun shell() = MateShell(
        playlist = "Мой плейлист", onPlaylist = {}, version = "6.85", profile = "Гостиная",
        library = listOf(entry("Фильмы портала", VizoIcon.FILM, opens = true), entry("Радио", VizoIcon.RADIO, opens = true)),
        menu = listOf(
            entry("Поиск", VizoIcon.SEARCH), MateEntry("live", "Каналы", VizoIcon.TV, selected = true) {},
            entry("Телепрограмма", VizoIcon.GUIDE), entry("Фильмы", VizoIcon.FILM), entry("Сериалы", VizoIcon.SERIES),
            MateEntry("settings", "Настройки", VizoIcon.SETTINGS, opens = true) {}, entry("Спорт", VizoIcon.SPORT), entry("Избранное ", VizoIcon.HEART),
            entry("Записи и загрузки", VizoIcon.DOWNLOAD),
        ),
        settings = emptyList(), quick = quick,
    )

    private val channels = listOf("Орион Кино" to "Дальний берег", "Горизонт HD" to "Тихая гавань", "Атлас Природа" to "Планета гор",
        "Кадр Премьера" to "Ночной рейс", "Орбита Наука" to "Загадки космоса", "Маяк Комедия" to "Семейный ужин")

    private fun screen(level: Int, name: String) {
        val home = FocusRequester(); val list = FocusRequester(); val guide = FocusRequester(); val now = FocusRequester()
        val logos = List(6) { art("logo_$it") }
        val frame = art("frame_lake")
        val categories = listOf(entry("Все каналы", VizoIcon.TV, "2140"), entry("Избранное", VizoIcon.HEART, "18"), entry("История", VizoIcon.CLOCK, "20"),
            MateEntry("h", "Категории", heading = true)) +
            listOf("Фильмы и сериалы" to 296, "Развлекательные" to 210, "Познавательные" to 195, "Детские" to 121, "Спорт" to 163, "Музыка" to 97, "Новости" to 74)
                .mapIndexed { i, (t, n) -> entry(t, VizoIcon.FOLDER, "$n", selected = i == 0) }
        val today = "Сегодня"
        val rows = listOf(
            VizoProgramme(2, "Планета гор", "18:45 – 20:00", false, true, day = today, length = "1 ч 15 мин"),
            VizoProgramme(3, "Дальний берег", "20:00 – 21:50", true, false, 0.42f, today, "1 ч 50 мин"),
            VizoProgramme(4, "Прогноз недели", "21:50 – 22:00", false, false, day = today, length = "10 мин"),
            VizoProgramme(5, "Ночной рейс", "22:00 – 00:30", false, false, day = today, length = "2 ч 30 мин"),
            VizoProgramme(6, "Загадки космоса", "00:30 – 02:00", false, false, day = today, length = "1 ч 30 мин"),
            VizoProgramme(7, "Вокруг света", "02:00 – 04:00", false, false, day = today, length = "2 ч"),
        )
        compose.setContent {
            ShellModeHost(true, palette, animate = false) {
                modes = LocalShellModes.current
                androidx.compose.runtime.CompositionLocalProvider(LocalInputModeManager provides object : InputModeManager {
                    override val inputMode = InputMode.Keyboard
                    override fun requestInputMode(inputMode: InputMode) = true
                }) {
                    MateHome(palette, true, shell(), home, true, {}) {
                        val slide = rememberMateSlide()
                        LaunchedEffect(Unit) { modes.mateLevel = level }
                        Column(Modifier.mateListShift(slide, 960.dp).padding(start = 22.dp, top = 26.dp).width(270.dp).focusRequester(list), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            VizoText("Прямой эфир", palette.text, size = 20)
                            channels.forEachIndexed { i, (channel, show) ->
                                Row(Modifier.fillMaxWidth().vizoGlass(palette, 14.dp, lit = i == 0).padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Image(logos[i], null, Modifier.size(56.dp, 36.dp))
                                    Column {
                                        VizoText(channel, palette.text, size = 14)
                                        VizoText(show, palette.muted, size = 12)
                                    }
                                }
                            }
                        }
                        VizoSchedule("Орион Кино", rows, palette, {}, {}, Modifier.mateStageShift(slide, 960.dp).padding(start = 300.dp).width(305.dp).fillMaxHeight(),
                            guide, onLeave = {})
                        Column(Modifier.mateStageShift(slide, 960.dp).padding(start = 613.dp, top = 26.dp).width(324.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Image(frame, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                            MateNowPane(palette, "12  Орион Кино",
                                MateNow("Дальний берег", "20:00 – 21:50", "осталось 1 ч 4 мин", 0.42f,
                                    "Двое друзей отправляются через всю страну, чтобы успеть на свадьбу, и по дороге узнают друг о друге больше, чем за двадцать лет."),
                                true, quick, { m -> Image(logos[0], null, m) }, {}, {}, {}, now)
                        }
                        Box(Modifier.fillMaxSize()) { MatePanels(slide, 960.dp, palette, shell(), categories, active = true) }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("${System.getProperty("shots.dir")}/$name.png")
    }

    @Test fun guide() = screen(MateLevel.CHANNELS, "promo-mate-guide")

    @Test fun menu() = screen(MateLevel.MENU, "promo-mate-menu")
}
