/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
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
class VizoPromoShots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var modes: ShellModes

    private fun art(name: String): ImageBitmap = javaClass.classLoader!!.getResourceAsStream("promo/$name.png")!!
        .use { android.graphics.BitmapFactory.decodeStream(it).asImageBitmap() }

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("${System.getProperty("shots.dir")}/$name.png")
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        ShellModeHost(true, SHOT_PALETTE, animate = false) {
            modes = LocalShellModes.current
            androidx.compose.runtime.CompositionLocalProvider(
                LocalInputModeManager provides object : InputModeManager {
                    override val inputMode = InputMode.Keyboard
                    override fun requestInputMode(inputMode: InputMode) = true
                },
                content = content,
            )
        }
    }

    @Composable private fun Home() = VizoHome(
        SHOT_PALETTE, true, SHOT_CATEGORIES, true, true, VizoAction.entries.toSet(), portalLibrary = false,
        onAppearance = {}, onCategory = {}, onAction = {}, onAddSource = {},
    )

    @Test fun home() { show { Home() }; shot("promo-vizo-home") }

    private val names = listOf("Орион Кино", "Горизонт HD", "Атлас Природа", "Комета Детям", "Пульс Спорт", "Волна Музыка", "Кадр Премьера", "Север 24",
        "Орбита Наука", "Маяк Комедия", "Квант HD", "Рубин Сериал", "Алмаз Кино", "Лазурь Путешествия", "Искра Боевик", "Вектор Новости")
    private val shows = listOf("Дальний берег", "Тихая гавань", "Планета гор", "Весёлая ферма", "Финал сезона", "Лучшие клипы", "Ночной рейс", "Главное за день",
        "Загадки космоса", "Семейный ужин", "Код времени", "Старый маяк", "Письма с юга", "Вокруг света", "Горячий след", "Прогноз недели")

    @Test fun grid() {
        val cells = List(16) { FocusRequester() }
        val logos = List(16) { art("logo_$it") }
        show {
            Column(Modifier.fillMaxSize().vizoBackdrop(SHOT_PALETTE).padding(start = 32.dp, end = 32.dp, top = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                VizoChannelsHeader("Фильмы и сериалы", "296", SHOT_PALETTE, true, "Назад", {},
                    listOf(VizoIcon.SEARCH, VizoIcon.SORT, VizoIcon.TILES, VizoIcon.REWIND, VizoIcon.GUIDE).map { VizoHeaderAction(it, it.name) {} })
                VizoChannelGrid(
                    16, { it }, { i -> VizoChannel(names[i], shows[i], (i * 37 % 90 + 8) / 100f, i % 7 == 2) },
                    VizoChannelView.POSTER, SHOT_PALETTE, true, androidx.compose.foundation.lazy.grid.rememberLazyGridState(), { cells[it] }, {}, {}, {}, {},
                    { i, w, h -> Image(logos[i], null, Modifier.size(w, h), contentScale = ContentScale.Fit) },
                    Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
        compose.runOnIdle { cells[0].requestFocus() }
        shot("promo-vizo-grid")
    }

    @Test fun play() {
        val guide = FocusRequester(); val picture = FocusRequester(); val full = FocusRequester()
        val frame = art("frame_sunset")
        val logo = art("logo_0")
        val today = "Сегодня"; val next = "Завтра"
        val rows = listOf(
            VizoProgramme(1, "Вечерние новости", "18:00 – 18:45", false, true, day = today, length = "45 мин"),
            VizoProgramme(2, "Планета гор", "18:45 – 20:00", false, true, day = today, length = "1 ч 15 мин"),
            VizoProgramme(3, "Дальний берег", "20:00 – 21:50", true, false, 0.42f, today, "1 ч 50 мин"),
            VizoProgramme(4, "Прогноз недели", "21:50 – 22:00", false, false, day = today, length = "10 мин"),
            VizoProgramme(5, "Ночной рейс", "22:00 – 00:30", false, false, day = today, length = "2 ч 30 мин"),
            VizoProgramme(6, "Загадки космоса", "06:00 – 09:00", false, false, day = next, length = "3 ч"),
            VizoProgramme(7, "Вокруг света", "09:00 – 11:00", false, false, day = next, length = "2 ч"),
        )
        show {
            Row(Modifier.fillMaxSize().background(SHOT_PALETTE.background)) {
                Column(Modifier.weight(0.58f).fillMaxHeight()) {
                    Box(Modifier.fillMaxWidth().weight(0.6f)) {
                        Image(frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        VizoPicture(SHOT_PALETTE, picture, {}, {}, { guide.requestFocus() }, Modifier.fillMaxSize())
                    }
                    VizoPlayerPanel(
                        VizoNowPlaying("Орион Кино", "Дальний берег", "Прогноз недели", "", "20:00", "21:50", "осталось 1 ч 4 мин", 0.42f, favorite = true),
                        VizoPlayerActions({}, {}, {}, {}, {}, {}, {}, {}),
                        SHOT_PALETTE, full, { picture.requestFocus() }, { guide.requestFocus() }, Modifier.fillMaxWidth().weight(0.4f),
                        logo = { Image(logo, null, Modifier.size(70.dp, 44.dp)) },
                    )
                }
                VizoSchedule("Орион Кино", rows, SHOT_PALETTE, {}, {}, Modifier.weight(0.42f).fillMaxHeight(), guide, onLeave = { picture.requestFocus() },
                    hint = androidx.compose.ui.res.stringResource(R.string.vizo_split_hint))
            }
        }
        compose.runOnIdle { full.requestFocus() }
        shot("promo-vizo-play")
    }

    @Test fun themes() {
        val first = FocusRequester()
        show {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Home()
                Box(Modifier.fillMaxSize().background(Color(0xD9050908)))
                Column(
                    Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(28.dp)).background(SHOT_PALETTE.surface).padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    VizoText("Тема оформления", SHOT_PALETTE.text, size = 24)
                    ThemeCards(modes, SHOT_PALETTE, ShellMode.VIZO, {}, first = first)
                }
            }
        }
        compose.runOnIdle { first.requestFocus() }
        shot("promo-themes")
    }
}
