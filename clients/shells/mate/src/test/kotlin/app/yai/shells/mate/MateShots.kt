/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.mate

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.ShellModeHost
import app.yai.shells.vizo.ShellModes
import app.yai.shells.vizo.VizoPalette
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
