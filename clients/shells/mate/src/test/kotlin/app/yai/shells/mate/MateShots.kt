/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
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
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.ShellModeHost
import app.yai.shells.vizo.ShellModes
import app.yai.shells.vizo.VizoPalette
import app.yai.shells.vizo.vizoBackdrop
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    private fun show(sources: Boolean) {
        val home = FocusRequester()
        compose.setContent {
            ShellModeHost(true, palette, animate = false) {
                modes = LocalShellModes.current
                Remote { MateHome(palette, sources, true, MateAction.entries.toSet(), home, true, { opened += "guide" }, { opened += it }, { opened += it }) {
                    Box(Modifier.fillMaxSize().focusable())
                } }
            }
        }
        compose.waitForIdle()
    }

    @Test fun menu() {
        show(true)
        back()
        assertTrue(modes.mateMenuOpen)
        shot("mate-tv-1-menu")
        press(Key.DirectionRight, Key.DirectionRight)
        shot("mate-tv-2-library")
        compose.onNode(hasText("Фильмы")).performClick()
        assertEquals(MateAction.MOVIES, opened.last())
        compose.onNode(hasText("Настройки")).performClick()
        shot("mate-tv-3-settings")
        val frames = modes.frames
        compose.onNode(hasText("Рамки плиток")).performClick()
        compose.runOnIdle { assertEquals(!frames, modes.frames) }
        shot("mate-tv-4-settings-no-frames")
        back()
        compose.onNode(hasText("Каналы")).performClick()
        compose.runOnIdle { assertFalse(modes.mateMenuOpen) }
    }

    /** Owner 24.12 (п.248): settings in one press from the channels, and Back returns to the channels. */
    @Test fun settingsFromChannels() {
        show(true)
        // In Mate itself: Classic has a fog of its own, off by default (п.341).
        compose.runOnIdle { modes.pickGeneral(app.yai.shells.vizo.ShellMode.MATE); modes.openMateSettings() }
        compose.onNode(hasText("Рамки плиток")).assertExists()
        check(modes.fog) // п.302: on until switched off
        compose.onNode(hasText("Канал в тумане за списком")).performClick()
        compose.runOnIdle { assertEquals(app.yai.shells.vizo.FogMode.SILENT, modes.fogMode) }
        compose.onNode(hasText("Канал в тумане за списком")).performClick()
        compose.runOnIdle { assertEquals(app.yai.shells.vizo.FogMode.SOUND, modes.fogMode) }
        compose.onNode(hasText("Канал в тумане за списком")).performClick()
        compose.runOnIdle { assertFalse(modes.fog) }
        shot("mate-tv-6-settings-direct")
        back()
        compose.runOnIdle { assertFalse(modes.mateMenuOpen); assertEquals(0, modes.matePage) }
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
                                    full, if (full) listOf(1L to "Россия 1", 2L to "Матч ТВ", 3L to "Культура", 4L to "Кинозал") else (1L..7L).map { it to "Канал $it" },
                                    { m -> Box(m.background(Color(0xFF24433D))) }, { _, m -> Box(m.background(Color(0xFF24433D))) },
                                    { opened += "watch" }, { opened += "favorite" }, { opened += "more" }, { opened += it },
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
        assertTrue(opened.last() is Long)
        shot("mate-tv-8-now-pane-recent")
    }

    @Test fun empty() { show(false); shot("mate-tv-5-empty") }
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
