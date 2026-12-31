/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import android.content.SharedPreferences
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

enum class ShellMode(val title: Int) {
    CLASSIC(R.string.shell_classic),
    VIZO(R.string.vizo_home),
    MATE(R.string.shell_mate),
}

@Stable
class ShellModes internal constructor(private val preferences: SharedPreferences, val television: Boolean, val canCheckUpdates: Boolean) {
    val available = if (television) ShellMode.entries else listOf(ShellMode.CLASSIC, ShellMode.VIZO)
    /** The theme of every profile that has none of its own. */
    var general by mutableStateOf(modeOf(preferences.getString("mode", null)) ?: ShellMode.CLASSIC)
        private set
    /** Owner 25.12 (п.292): profile id → the theme chosen for it alone. */
    var ownThemes by mutableStateOf<Map<Long, ShellMode>>(
        preferences.all.entries.mapNotNull { (key, value) ->
            val id = key.removePrefix(OWN_THEME).takeIf { key.startsWith(OWN_THEME) }?.toLongOrNull() ?: return@mapNotNull null
            modeOf(value as? String)?.let { id to it }
        }.toMap(),
    )
        private set
    private var profileId by mutableLongStateOf(-1L)
    var selected by mutableStateOf(general)
        private set

    private fun modeOf(name: String?): ShellMode? = available.firstOrNull { it.name == name }

    /** The profile in use changed: its own theme, else the general one. */
    fun enterProfile(id: Long, guest: Boolean = false) {
        if (profileId != id) mateLevel = 0
        profileId = id
        if (guest) guestId = id else if (guestId == id) guestId = -1L
        show(themeOf(id))
    }

    /** Owner 25.12 (п.303): the guest is always in Vizo, whatever the general theme — unless given a theme of its own. */
    private var guestId = -1L
    fun themeOf(id: Long, guest: Boolean = id == guestId): ShellMode = ownThemes[id] ?: if (guest && id >= 0) guestDefault else general

    /** Owner 27.12: what the guest picked on «Кто смотрит?»; VIZO until then. */
    private var guestPick by mutableStateOf(modeOf(preferences.getString(GUEST_THEME, null)))
    val guestDefault: ShellMode get() = guestPick ?: ShellMode.VIZO
    /** The theme the guest of profile [id] (-1 = not made yet) enters with. */
    fun guestTheme(id: Long): ShellMode = ownThemes[id] ?: guestDefault
    /** The card marked on «Кто смотрит?»: with an account the general theme, without one the guest's. */
    fun gateTheme(signedIn: Boolean, guest: Long): ShellMode = if (signedIn) general else guestTheme(guest)

    private fun setGuest(mode: ShellMode, id: Long) {
        guestPick = mode
        preferences.edit().putString(GUEST_THEME, mode.name).apply()
        if (id >= 0 && id in ownThemes) pickForProfile(id, null)
    }

    /** «Включить VIZO» in the guest's hint: the guest alone, the general theme stays. */
    fun useVizoForGuest(id: Long) {
        if (guestTheme(id) == ShellMode.VIZO) return
        setGuest(ShellMode.VIZO, id)
        picked = ShellMode.VIZO
        transition++
    }

    fun pickGeneral(mode: ShellMode) {
        if (mode !in available) return
        general = mode
        preferences.edit().putString("mode", mode.name).apply()
        show(themeOf(profileId))
    }

    /** [mode] null = as everywhere. */
    fun pickForProfile(id: Long, mode: ShellMode?) {
        ownThemes = if (mode == null) ownThemes - id else ownThemes + (id to mode)
        preferences.edit().apply { if (mode == null) remove(OWN_THEME + id) else putString(OWN_THEME + id, mode.name) }.apply()
        if (id == profileId) show(themeOf(id))
    }

    private fun show(mode: ShellMode) {
        if (selected == mode) return
        mateLevel = 0
        selected = mode
    }
    internal var page by mutableStateOf<DialogPage?>(null)
    // Owner 14.12 (п.224): «Назад» из выбора темы закрывает окно сразу, если его открыли не из окна настроек Vizo.
    internal var appearanceFromSettings by mutableStateOf(false)
    internal var transition by mutableIntStateOf(0)
        private set
    /** The theme picked last: the name on the short dimming that follows a change. */
    internal var picked by mutableStateOf(ShellMode.CLASSIC)
        private set

    /** A card on «Кто смотрит?» (owner 27.12): the general theme and the guest's; other own themes stay. */
    fun pickFromGate(mode: ShellMode, guest: Long) {
        if (mode !in available || (mode == general && mode == guestTheme(guest))) return
        setGuest(mode, guest)
        pickGeneral(mode)
        picked = mode
        transition++
    }

    // Owner 23.12 (п.243): the switches of the Vizo / Mate look. Compose state, so every screen follows at once.
    /** «Рамки»: a thin edge around idle tiles and rows, or none. */
    var frames by mutableStateOf(preferences.getBoolean("frames", true))
        private set
    /** Vizo's categories as a list instead of tiles. Owner 28.12 (п.411): tiles until switched; a new key, so once for all. */
    var categoryList by mutableStateOf(preferences.getBoolean(CATEGORY_LIST, false))
        private set
    /**
     * How Live TV shows channels: `tile`, `list`, `grid` or `poster` (the app's LiveViewMode keys). Owner 24.12 (п.264):
     * tiles unless picked otherwise. A new key (23:18, п.283): the grid or list picked while the page was
     * being made does not stay — everybody starts from tiles once.
     */
    var liveView by mutableStateOf(preferences.getString(CHANNEL_VIEW, null) ?: LIVE_VIEWS.first())
        private set

    /**
     * Owner 24.12 (п.250): the playing channel behind every channel list, as if in fog; every theme. Owner 25.12
     * (п.302): on until switched off — except in light mode, which is there to save the box; a choice made is kept.
     * 23:45 (п.341): that goes for Vizo and Mate. Classic is loaded enough as it is and stuttered with the fog, so it has
     * a switch of its own, off until somebody turns it on in Classic; what was stored for all themes does not count there.
     */
    private var fogChoice by mutableStateOf(if (preferences.contains("fog")) preferences.getBoolean("fog", true) else null)
    private var classicFog by mutableStateOf(preferences.getBoolean(CLASSIC_FOG, false))
    internal var light by mutableStateOf(false)
    val fog: Boolean get() = if (selected == ShellMode.CLASSIC) classicFog else fogChoice ?: !light

    /**
     * Owner 25.12 (п.301): the channel in the fog sounds only once somebody picked «со звуком» — a view without a
     * preview window never starts to sound by itself. The switch is the app's own preview sound ([previewSound]).
     */
    var fogSoundPicked by mutableStateOf(preferences.getBoolean("fog_sound_picked", false))
        private set
    internal var previewSound by mutableStateOf(false)
    internal var onPreviewSound: (Boolean) -> Unit = {}
    /** An edition whose fog is silent until its sound is picked, a preview window and a phone included (owner 31.12). */
    internal var quietFirst by mutableStateOf(false)
    val fogSilentFirst: Boolean get() = quietFirst && fog && selected != ShellMode.CLASSIC && !fogSoundPicked
    val fogMode: FogMode get() = when {
        !fog -> FogMode.OFF
        previewSound && (fogSoundPicked || !(television || fogSilentFirst)) -> FogMode.SOUND
        else -> FogMode.SILENT
    }
    /** What a settings row says; plain «Вкл.» until the sound was chosen: a preview window keeps its own sound then. */
    val fogLabel: Int get() = if (fog && television && !fogSoundPicked && !fogSilentFirst) R.string.shell_on else fogMode.title

    fun pickFog(mode: FogMode) {
        val on = mode != FogMode.OFF
        if (selected == ShellMode.CLASSIC) classicFog = on else fogChoice = on
        preferences.edit().putBoolean(if (selected == ShellMode.CLASSIC) CLASSIC_FOG else "fog", on).apply()
        if (mode == FogMode.OFF) return
        fogSoundPicked = true
        preferences.edit().putBoolean("fog_sound_picked", true).apply()
        previewSound = mode == FogMode.SOUND
        onPreviewSound(previewSound)
    }

    fun nextFog() = pickFog(if (fogLabel == R.string.shell_on) FogMode.SILENT else FogMode.entries[(fogMode.ordinal + 1) % FogMode.entries.size])
    /** Owner 25.12 (п.317): the radio in every theme, or only in «Ваш аккаунт». */
    var radioInThemes by mutableStateOf(preferences.getBoolean("radio_in_themes", true))
        private set
    /** The build has the radio and somebody is signed in (п.318). */
    var radioAllowed by mutableStateOf(false)
        internal set
    /** Whether the themes show the way to the radio. */
    val radioShown: Boolean get() = radioAllowed && radioInThemes
    var animate by mutableStateOf(true)
        internal set
    fun toggleRadio() { radioInThemes = !radioInThemes; preferences.edit().putBoolean("radio_in_themes", radioInThemes).apply() }
    fun toggleFrames() { frames = !frames; preferences.edit().putBoolean("frames", frames).apply() }
    fun toggleCategoryList() { categoryList = !categoryList; preferences.edit().putBoolean(CATEGORY_LIST, categoryList).apply() }
    fun pickLiveView(key: String) { liveView = key; preferences.edit().putString(CHANNEL_VIEW, key).apply() }
    fun nextLiveView() = pickLiveView(LIVE_VIEWS[(LIVE_VIEWS.indexOf(liveView) + 1) % LIVE_VIEWS.size])

    /** Where the person was, for the way back: the category opened last, its place in the list. */
    var lastCategory by mutableStateOf<String?>(null)
    var homeScroll = 0
    /** Mate: how far to the left the panels are out (`MateLevel`): channels, categories, menu, settings. */
    var mateLevel: Int
        get() = mateLevelState
        set(value) {
            if (value == 0) mateRows.clear()
            mateLevelState = value
        }
    private var mateLevelState by mutableIntStateOf(0)
    /** Mate: the row each panel's cursor was on, until the person is back at the channels. */
    val mateRows = HashMap<Int, String>()

    /** «Своя тема для этого профиля» in the theme chooser; null while no profile is entered. */
    val ownThemeHere: Boolean? get() = if (profileId < 0) null else profileId in ownThemes
    fun toggleOwnTheme() {
        if (profileId >= 0) pickForProfile(profileId, if (profileId in ownThemes) null else selected)
    }

    fun openSettings() { page = DialogPage.SETTINGS }
    fun openAppearance() { appearanceFromSettings = false; page = DialogPage.APPEARANCE }
    internal fun openAppearanceFromSettings() { appearanceFromSettings = true; page = DialogPage.APPEARANCE }
    fun checkUpdates() { if (canCheckUpdates) page = DialogPage.UPDATE }

    internal fun select(mode: ShellMode) {
        if (mode !in available) return
        page = null
        mateLevel = 0
        if (selected == mode) return
        // Inside a profile with a theme of its own the choice is that profile's.
        if (profileId in ownThemes || profileId == guestId) pickForProfile(profileId, mode) else pickGeneral(mode)
        picked = mode
        transition++
    }
}

/** The channel behind the lists: none, a silent picture, a picture with its sound. */
enum class FogMode(val title: Int) { OFF(R.string.shell_off), SILENT(R.string.shell_fog_silent), SOUND(R.string.shell_fog_sound) }

private const val CLASSIC_FOG = "fog_classic"
private const val OWN_THEME = "mode_profile_"
private const val GUEST_THEME = "mode_guest"
private const val CHANNEL_VIEW = "channel_view_2"
private const val CATEGORY_LIST = "category_list_2"
internal val LIVE_VIEWS = listOf("tile", "list", "grid", "poster")

/** The name of a [ShellModes.liveView] value. */
internal fun liveViewLabel(key: String): Int = when (key) {
    "tile" -> R.string.shell_view_tile
    "grid" -> R.string.shell_view_grid
    "poster" -> R.string.shell_view_poster
    else -> R.string.shell_view_list
}

internal enum class DialogPage { SETTINGS, APPEARANCE, UPDATE }
val LocalShellModes = staticCompositionLocalOf<ShellModes> { error("ShellModeHost is required") }

@Composable
fun ShellModeHost(
    television: Boolean,
    palette: VizoPalette,
    animate: Boolean = true,
    /** The profile in use; null while it is not known yet. */
    profileId: Long? = null,
    guest: Boolean = false,
    /** The app's «sound of the preview», which the fog's «со звуком» switches as well. */
    previewSound: Boolean = false,
    onPreviewSound: (Boolean) -> Unit = {},
    /** The app's light mode: the fog is then off until switched on. */
    light: Boolean = false,
    /** The fog has no sound anywhere until «со звуком» is picked. */
    quietFog: Boolean = false,
    /** The radio is in this build and an account is signed in on the device. */
    radio: Boolean = false,
    updateContent: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val canCheckUpdates = updateContent != null
    val modes = remember(app, television, canCheckUpdates) {
        ShellModes(app.getSharedPreferences("yai_shell_appearance", 0), television, canCheckUpdates)
    }
    // In the composition, not in an effect: the profile's first frame is already in its own theme.
    remember(modes, profileId, guest) { if (profileId != null) modes.enterProfile(profileId, guest); profileId }
    remember(modes, previewSound, light, radio, animate, quietFog) {
        modes.previewSound = previewSound
        modes.light = light
        modes.quietFirst = quietFog
        modes.radioAllowed = radio
        modes.animate = animate && !light
    }
    modes.onPreviewSound = onPreviewSound
    val flash = remember { Animatable(0f) }
    // Owner 27.12: dimmed for about 0.4 s with the theme's name, then open. Not with less motion or in light mode.
    var flashed by remember { mutableIntStateOf(0) }
    LaunchedEffect(modes.transition) {
        if (modes.transition > 0 && modes.animate) {
            flash.snapTo(1f)
            flashed = modes.transition
            delay(150)
            flash.animateTo(0f, tween(260))
        } else flashed = modes.transition
    }
    // Already dark in the frame that draws the new theme for the first time.
    val veil = if (modes.animate && flashed != modes.transition) 1f else flash.value
    CompositionLocalProvider(LocalShellModes provides modes, LocalShellNeon provides (modes.selected != ShellMode.CLASSIC)) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (veil > 0f) Box(
                Modifier.matchParentSize().graphicsLayer { alpha = veil }
                    .background(palette.background.copy(alpha = 0.92f)),
                contentAlignment = Alignment.Center,
            ) {
                VizoText(stringResource(modes.picked.title), palette.text, size = if (television) 42 else 30, strong = true, font = palette.font, centered = true)
            }
        }
        val page = modes.page
        if (page == DialogPage.UPDATE) {
            updateContent?.invoke { modes.page = DialogPage.SETTINGS }
        } else if (page != null) {
            ShellModeDialog(modes, page, palette)
        }
    }
}

@Composable
private fun ShellModeDialog(modes: ShellModes, page: DialogPage, palette: VizoPalette) {
    val first = remember { FocusRequester() }
    fun back() {
        modes.page = if (page == DialogPage.APPEARANCE && modes.appearanceFromSettings) DialogPage.SETTINGS else null
    }
    val cards = page == DialogPage.APPEARANCE
    ShellDialog(modes, palette, ::back, if (cards) 540 else if (modes.television) 420 else 360, cards) {
        val title = if (cards) R.string.shell_appearance else R.string.vizo_settings
        VizoText(stringResource(title), palette.text, size = 23, strong = true)
        if (cards) {
            ThemeCards(modes, palette, modes.selected, modes::select, first = first)
            modes.ownThemeHere?.let { own ->
                val state = stringResource(if (own) R.string.shell_on else R.string.shell_off)
                VizoButton(stringResource(R.string.shell_own_theme, state), palette, modes::toggleOwnTheme, Modifier.fillMaxWidth(), accent = own)
            }
        } else {
            VizoButton(stringResource(R.string.shell_appearance), palette, modes::openAppearanceFromSettings,
                Modifier.fillMaxWidth().focusRequester(first), accent = true)
            VizoText(stringResource(modes.selected.title), palette.muted)
            if (modes.canCheckUpdates) {
                VizoButton(stringResource(R.string.shell_check_updates), palette, modes::checkUpdates, Modifier.fillMaxWidth())
            }
        }
        VizoButton(stringResource(R.string.vizo_back), palette, ::back, Modifier.fillMaxWidth())
        LaunchedEffect(page, modes.television) {
            if (modes.television) {
                withFrameNanos { }
                runCatching { first.requestFocus() }
            }
        }
    }
}

@Composable
private fun ShellDialog(
    modes: ShellModes, palette: VizoPalette, onDismiss: () -> Unit, width: Int, tight: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // The cards need the width of a narrow phone, so their dialog stands closer to the edges.
        val edge = if (tight && !modes.television) 10.dp else 24.dp
        Column(
            Modifier.padding(edge).widthIn(max = width.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).vizoBackdrop(palette)
                .verticalScroll(rememberScrollState()).padding(if (tight && !modes.television) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
            content = content,
        )
    }
}

/** The theme chooser of «Настройки» on «Кто смотрит?»: the same cards, for the general theme. */
@Composable
fun GateThemeDialog(palette: VizoPalette, signedIn: Boolean, guest: Long, onDismiss: () -> Unit) {
    val modes = LocalShellModes.current
    val first = remember { FocusRequester() }
    ShellDialog(modes, palette, onDismiss, 540, true) {
        VizoText(stringResource(R.string.shell_appearance), palette.text, size = 23, strong = true)
        ThemeCards(modes, palette, modes.gateTheme(signedIn, guest), { modes.pickFromGate(it, guest); onDismiss() }, first = first)
        VizoButton(stringResource(R.string.vizo_back), palette, onDismiss, Modifier.fillMaxWidth())
        LaunchedEffect(Unit) {
            if (modes.television) {
                withFrameNanos { }
                runCatching { first.requestFocus() }
            }
        }
    }
}

/**
 * Owner 27.12: entering as the guest with another theme than VIZO — the advice to take VIZO, which is the
 * easiest to set up. [onContinue] enters either way; Back stays on «Кто смотрит?».
 */
@Composable
fun GuestThemeDialog(palette: VizoPalette, guest: Long, onContinue: () -> Unit, onDismiss: () -> Unit) {
    val modes = LocalShellModes.current
    val first = remember { FocusRequester() }
    // Read once: the button that turns VIZO on must not change the words while the window closes.
    val current = stringResource(remember { modes.guestTheme(guest) }.shortName)
    ShellDialog(modes, palette, onDismiss, if (modes.television) 440 else 360, false) {
        VizoText(stringResource(R.string.guest_theme_title), palette.text, size = 21, strong = true)
        VizoText(stringResource(R.string.guest_theme_body, current), palette.muted, maxLines = 6)
        VizoButton(stringResource(R.string.guest_theme_vizo), palette, { modes.useVizoForGuest(guest); onContinue() },
            Modifier.fillMaxWidth().focusRequester(first), accent = true)
        VizoButton(stringResource(R.string.guest_theme_keep, current), palette, onContinue, Modifier.fillMaxWidth())
        LaunchedEffect(Unit) {
            if (modes.television) {
                withFrameNanos { }
                runCatching { first.requestFocus() }
            }
        }
    }
}
