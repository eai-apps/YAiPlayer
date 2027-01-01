// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.profiles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yai.shells.vizo.FogMode
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.R as VizoR
import app.yai.shells.vizo.ShellMode
import app.yai.shells.vizo.VizoIcon
import app.yai.shells.vizo.VizoSetting
import app.yai.shells.vizo.VizoSettingGroup
import app.yai.shells.vizo.VizoSettingsPage
import app.yai.shells.vizo.vizoBackdrop
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import tv.own.owntv.R
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.core.mip.feedbackFlow
import tv.own.owntv.core.settings.GuideRetention
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sync.DailyRefresh
import tv.own.owntv.core.sync.WeeklySchedule
import tv.own.owntv.extras.portal.PortalResyncDialog
import tv.own.owntv.extras.portal.PortalResyncOption
import tv.own.owntv.features.settings.PickerDialog
import tv.own.owntv.features.shell.ShellViewModel
import tv.own.owntv.player.SleepTimer
import tv.own.owntv.ui.stage.StageButton
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.stage.StagePopupOption
import tv.own.owntv.ui.theme.mpx

private enum class GateItem { THEME, PROFILE_THEMES, PROFILE_THEME, FOG, LIGHT, QUICK, SLEEP, PARENTAL, PARENTAL_FOR, SYNC, DAILY, HOUR, GUIDE_SOURCE, AHEAD, PAST, RADIO, ABOUT, UPDATE, NEWS, LOG, LIBRARY, MESSAGE }

/**
 * «Настройки» of the main menu (owner 25.12, п.285–297): the most important settings, set before a profile is entered.
 * Every row is the setting the app already has elsewhere — one value, two places to change it.
 */
@Composable
internal fun GateSettings(profiles: List<ProfileEntity>, current: ProfileEntity?, guestId: Long, onBack: () -> Unit) {
    val modes = LocalShellModes.current
    // miptv (owner 1.01): these are the quick settings behind «Настройки» on «Что смотрим?». No account, no guest, no
    // themes per profile and no guide choices there; the video library's schedule and «Сообщение оператору» instead.
    val mip = tv.own.owntv.core.CoreBuildInfo.operatorEdition
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var library by remember { mutableStateOf(tv.own.owntv.core.mip.MipLibrary.mode(appContext)) }
    val mipService: tv.own.owntv.core.mip.MipService? = if (mip) koinInject() else null
    // «signedIn» = the theme picked here is the general one.
    val signedIn = mip || (tv.own.owntv.core.account.AccountConfig.ENABLED && accountSignedIn())
    val settings: SettingsRepository = koinInject()
    val shellVm: ShellViewModel = koinViewModel()
    val quick: tv.own.owntv.core.sync.QuickActionsSync = koinInject()
    val epg: tv.own.owntv.core.repository.EpgRepository = koinInject()
    val scope = rememberCoroutineScope()
    val playlists by shellVm.playlists.collectAsStateWithLifecycle()
    val activePlaylistId by shellVm.activePlaylistId.collectAsStateWithLifecycle()
    val source = playlists.firstOrNull { it.id == activePlaylistId } ?: playlists.firstOrNull()
    val light by settings.lightModeEnabled.collectAsStateWithLifecycle(false)
    val quickFlow = remember(current?.id) { current?.let { settings.quickStart(it.id) } ?: kotlinx.coroutines.flow.flowOf(false) }
    val quickStart by quickFlow.collectAsStateWithLifecycle(false)
    val sleep by settings.sleepAfterMinutes.collectAsStateWithLifecycle(0)
    val dailyFlow = remember(settings) { DailyRefresh.observe(settings) }
    val daily by dailyFlow.collectAsStateWithLifecycle(DailyRefresh.ALL)
    val hour by settings.dailyRefreshHour.collectAsStateWithLifecycle(WeeklySchedule.DEFAULT_HOUR)
    val ahead by settings.guideDaysToKeep.collectAsStateWithLifecycle(GuideRetention.DEFAULT_DAYS)
    val past by settings.guidePastDays.collectAsStateWithLifecycle(GuideRetention.PAST_DEFAULT_DAYS)
    var open by remember { mutableStateOf<GateItem?>(null) }
    var target by remember { mutableStateOf<ProfileEntity?>(null) }
    var last by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    // The same pages as in «Ещё», before any profile is entered.
    if (open == GateItem.ABOUT || open == GateItem.LOG) {
        val entry = remember { FocusRequester() }
        var enter by remember { mutableStateOf<(() -> Boolean)?>(null) }
        BackHandler { open = null }
        LaunchedEffect(Unit) { repeat(12) { kotlinx.coroutines.delay(60); if (enter?.invoke() ?: runCatching { entry.requestFocus() }.getOrDefault(false)) return@LaunchedEffect } }
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize().vizoBackdrop(tv.own.owntv.features.shell.tvVizoPalette()).padding(horizontal = 96.mpx, vertical = 60.mpx),
        ) {
            if (open == GateItem.ABOUT) tv.own.owntv.features.more.AboutPage(vm = koinViewModel(), entry = entry, onOpenLanguage = null)
            else tv.own.owntv.features.more.ErrorLogPage(setEntry = { enter = it }, onCountChanged = {})
        }
        return
    }
    LaunchedEffect(open == null) { if (open == null) { kotlinx.coroutines.delay(60); runCatching { first.requestFocus() } } }
    BackHandler(onBack = onBack)

    val on = stringResource(R.string.common_on)
    val off = stringResource(R.string.common_off)
    fun row(item: GateItem, icon: VizoIcon, text: String, value: String?, about: String, selected: Boolean = false) =
        VizoSetting(item.name, icon, text, value, about, selected) { last = item.name; open = item }

    val groups = listOf(
        VizoSettingGroup(stringResource(CoreR.string.gate_group_look), listOfNotNull(
            // The accent: this is the line people come here for (п.294).
            row(GateItem.THEME, VizoIcon.PALETTE, stringResource(VizoR.string.shell_appearance), stringResource(modes.gateTheme(signedIn, guestId).title), stringResource(CoreR.string.gate_about_theme), selected = true),
            if (mip) null else row(GateItem.PROFILE_THEMES, VizoIcon.USER, stringResource(CoreR.string.gate_theme_profiles),
                profiles.count { it.id in modes.ownThemes }.takeIf { it > 0 }?.let { stringResource(CoreR.string.gate_theme_own_count, it) }, stringResource(CoreR.string.gate_about_profile_themes)),
            row(GateItem.FOG, VizoIcon.FOG, stringResource(CoreR.string.gate_fog), stringResource(modes.fogLabel), stringResource(CoreR.string.gate_about_fog)),
            row(GateItem.LIGHT, VizoIcon.BOLT, stringResource(R.string.light_mode_title), if (light) on else off, stringResource(CoreR.string.gate_about_light)),
            if (modes.radioAllowed) row(GateItem.RADIO, VizoIcon.RADIO, stringResource(VizoR.string.vizo_radio_in_themes), if (modes.radioInThemes) on else off, stringResource(VizoR.string.vizo_radio_in_themes_about)) else null,
        )),
        VizoSettingGroup(stringResource(CoreR.string.gate_group_start), listOf(
            row(GateItem.QUICK, VizoIcon.PLAY, stringResource(R.string.quick_start_title), if (quickStart) on else off, stringResource(if (mip) CoreR.string.mip_quick_about else CoreR.string.gate_about_quick)),
            row(GateItem.SLEEP, VizoIcon.MOON, stringResource(CoreR.string.gate_sleep), if (sleep > 0) stringResource(R.string.player_duration_minutes, sleep) else off, stringResource(CoreR.string.gate_about_sleep)),
            row(GateItem.PARENTAL, VizoIcon.LOCK, stringResource(CoreR.string.parental_title), null, stringResource(CoreR.string.gate_about_parental)),
        )),
        VizoSettingGroup(stringResource(CoreR.string.gate_group_refresh), listOfNotNull(
            row(GateItem.SYNC, VizoIcon.SYNC, stringResource(CoreR.string.gate_sync), source?.name?.take(18) ?: "—", stringResource(CoreR.string.gate_about_sync)),
            row(GateItem.DAILY, VizoIcon.UPDATE, stringResource(CoreR.string.daily_refresh_title), stringResource(daily.label), stringResource(CoreR.string.gate_about_daily)),
            row(GateItem.HOUR, VizoIcon.CLOCK, stringResource(CoreR.string.daily_hour_title), stringResource(CoreR.string.daily_hour_value, hour), stringResource(CoreR.string.gate_about_hour)),
            if (mip) row(GateItem.LIBRARY, VizoIcon.FILM, stringResource(CoreR.string.mip_library_title), stringResource(library.label), stringResource(CoreR.string.mip_library_about)) else null,
            if (mip) null else row(GateItem.GUIDE_SOURCE, VizoIcon.GUIDE, stringResource(CoreR.string.gate_guide_source), null, stringResource(CoreR.string.gate_about_guide_source)),
            row(GateItem.AHEAD, VizoIcon.STEP_FORWARD, stringResource(CoreR.string.gate_guide_ahead), pluralStringResource(R.plurals.settings_epg_guide_days_value, ahead, ahead), stringResource(CoreR.string.gate_about_ahead)),
            if (mip) null else row(GateItem.PAST, VizoIcon.REWIND, stringResource(CoreR.string.gate_guide_past), stringResource(pastLabel(past)), stringResource(CoreR.string.gate_about_past)),
        )),
        // Owner 25.12 (п.319–322): the version, the updates and the error log without entering a profile.
        VizoSettingGroup(stringResource(CoreR.string.gate_group_app), listOfNotNull(
            if (mip) row(GateItem.MESSAGE, VizoIcon.INFO, stringResource(CoreR.string.mip_fb_title), null, stringResource(CoreR.string.mip_fb_about)) else null,
            row(GateItem.ABOUT, VizoIcon.INFO, stringResource(R.string.settings_about), tv.own.owntv.core.CoreBuildInfo.displayVersion, stringResource(CoreR.string.gate_about_app)),
            if (tv.own.owntv.BuildConfig.SELF_UPDATE) row(GateItem.UPDATE, VizoIcon.DOWNLOAD, stringResource(R.string.settings_check_updates), null, stringResource(CoreR.string.gate_about_update)) else null,
            if (tv.own.owntv.BuildConfig.SELF_UPDATE) row(GateItem.NEWS, VizoIcon.NEWS, stringResource(R.string.update_whats_new), null, stringResource(CoreR.string.gate_about_news)) else null,
            row(GateItem.LOG, VizoIcon.LIST, stringResource(R.string.settings_playback_error_log), null, stringResource(CoreR.string.gate_about_log)),
        )),
    )
    VizoSettingsPage(
        title = stringResource(CoreR.string.gate_settings), hint = current?.takeIf { !mip }?.let { stringResource(CoreR.string.gate_settings_hint, it.name) }, groups = groups,
        palette = tv.own.owntv.features.shell.tvVizoPalette(), television = true, backLabel = stringResource(R.string.common_back),
        changeHint = stringResource(VizoR.string.vizo_settings_change), onBack = onBack, focus = first, focusId = last,
    )

    val close = { open = null }
    @Composable fun <T> pick(title: String, hint: String?, options: List<Pair<T, String>>, chosen: T, onPick: (T) -> Unit) = PickerDialog(
        title = title, options = options.map { it.first.toString() to it.second }, selected = chosen.toString(), subtitle = hint,
        onSelect = { key -> options.firstOrNull { it.first.toString() == key }?.let { onPick(it.first) }; close() }, onDismiss = close,
    )
    val themes = ShellMode.entries.filter { it in modes.available }.map { it to stringResource(it.title) }
    when (open) {
        null -> Unit
        GateItem.THEME -> app.yai.shells.vizo.GateThemeDialog(tv.own.owntv.features.shell.tvVizoPalette(), signedIn, guestId, close)
        GateItem.PROFILE_THEMES -> ProfileList(stringResource(CoreR.string.gate_theme_profiles), stringResource(CoreR.string.gate_theme_profiles_hint), profiles, target, close,
            value = { stringResource(modes.themeOf(it.id, it.id == guestId).title) }) { target = it; open = GateItem.PROFILE_THEME }
        GateItem.PROFILE_THEME -> target?.let { p ->
            // The guest's default is VIZO, not the general theme (п.303).
            val general = if (p.id == guestId) stringResource(CoreR.string.gate_theme_default, stringResource(modes.guestDefault.title))
                else stringResource(CoreR.string.gate_theme_as_general, stringResource(modes.general.title))
            PickerDialog(
                title = p.name, options = listOf("" to general) + themes.map { it.first.name to it.second }, selected = modes.ownThemes[p.id]?.name.orEmpty(),
                onSelect = { key -> modes.pickForProfile(p.id, ShellMode.entries.firstOrNull { it.name == key }); open = GateItem.PROFILE_THEMES },
                onDismiss = { open = GateItem.PROFILE_THEMES },
            )
        }
        GateItem.RADIO -> tv.own.owntv.features.shell.components.OnOffDialog(
            title = stringResource(VizoR.string.vizo_radio_in_themes), body = stringResource(VizoR.string.vizo_radio_in_themes_about), enabled = modes.radioInThemes,
            onSet = { if (it != modes.radioInThemes) modes.toggleRadio() }, onDismiss = close,
        )
        GateItem.UPDATE, GateItem.NEWS -> tv.own.owntv.features.update.UpdateDialog(onDismiss = close, checkOnOpen = true)
        GateItem.ABOUT, GateItem.LOG -> Unit // pages of their own, above
        GateItem.LIBRARY -> pick(stringResource(CoreR.string.mip_library_title), stringResource(CoreR.string.mip_library_about),
            tv.own.owntv.core.mip.MipLibraryMode.entries.map { it to stringResource(it.label) }, library,
        ) { v -> tv.own.owntv.core.mip.MipLibrary.set(appContext, v); library = v }
        GateItem.MESSAGE -> LaunchedEffect(Unit) {
            open = null
            scope.launch { runCatching { mipService?.feedbackFlow(appContext) } }
        }
        GateItem.FOG -> pick(stringResource(CoreR.string.gate_fog), stringResource(CoreR.string.gate_about_fog),
            FogMode.entries.map { it to stringResource(it.title) }, modes.fogMode, modes::pickFog)
        GateItem.LIGHT -> tv.own.owntv.features.shell.components.LightModeDialog(light, { v -> scope.launch { settings.setLightModeEnabled(v) } }, close)
        // «The profile used last»: whichever it will be, so the switch is for all of them. A PIN is still asked.
        GateItem.QUICK -> tv.own.owntv.features.shell.components.OnOffDialog(
            title = stringResource(R.string.quick_start_title), body = if (mip) stringResource(CoreR.string.mip_quick_about) else stringResource(R.string.quick_start_hint), enabled = quickStart,
            onSet = { v -> scope.launch { profiles.forEach { settings.setQuickStart(it.id, v) } } }, onDismiss = close,
        )
        GateItem.SLEEP -> pick(stringResource(CoreR.string.gate_sleep), stringResource(CoreR.string.gate_sleep_hint),
            listOf(0 to off) + SleepTimer.AUTO_CHOICES_MINUTES.map { it to stringResource(R.string.player_duration_minutes, it) }, sleep,
        ) { v -> scope.launch { settings.setSleepAfterMinutes(v) } }
        GateItem.PARENTAL -> if (profiles.size > 1) {
            ProfileList(stringResource(CoreR.string.gate_which_profile), null, profiles, current, close) { target = it; open = GateItem.PARENTAL_FOR }
        } else tv.own.owntv.features.more.ParentalControlDialog(onDismiss = close)
        GateItem.PARENTAL_FOR -> tv.own.owntv.features.more.ParentalControlDialog(onDismiss = close, forProfile = target?.id)
        GateItem.SYNC, GateItem.GUIDE_SOURCE -> if (source == null) StagePopup(
            onDismiss = close, title = stringResource(CoreR.string.gate_no_playlists),
            buttons = { StageButton(stringResource(R.string.common_back), onClick = close, height = 56.mpx, textSize = 19) },
        ) else PortalResyncDialog(
            source = source, startOnGuide = open == GateItem.GUIDE_SOURCE, manage = false, onDismiss = close,
            onSelectOption = { option ->
                when (option) {
                    PortalResyncOption.ALL -> quick.refreshAll(source)
                    PortalResyncOption.CHANNELS_ONLY -> quick.refreshChannelsOnly(source)
                    PortalResyncOption.EPG_ONLY -> quick.refreshEpg(source)
                    PortalResyncOption.CHANNELS_AND_EPG -> quick.refreshChannelsAndEpg(source)
                    PortalResyncOption.VOD_ONLY -> quick.refreshVod(source)
                    PortalResyncOption.CLEAR_GUIDE -> Unit
                }
            },
        )
        GateItem.DAILY -> pick(stringResource(CoreR.string.daily_refresh_title), null, DailyRefresh.entries.map { it to stringResource(it.label) }, daily) { v ->
            scope.launch { DailyRefresh.set(settings, v) }
        }
        GateItem.HOUR -> pick(stringResource(CoreR.string.daily_hour_title), stringResource(CoreR.string.daily_hour_hint),
            (DailyRefresh.HOURS + hour).distinct().sorted().map { it to stringResource(CoreR.string.daily_hour_value, it) }, hour,
        ) { v -> scope.launch { settings.setDailyRefreshHour(v) } }
        GateItem.AHEAD -> pick(stringResource(CoreR.string.gate_guide_ahead), stringResource(CoreR.string.guide_past_body),
            (GuideRetention.PRESET_DAYS + ahead).distinct().sorted().map { it to pluralStringResource(R.plurals.settings_epg_guide_days_value, it, it) }, ahead,
        ) { v -> scope.launch { settings.setGuideDaysToKeep(v) } }
        GateItem.PAST -> pick(stringResource(CoreR.string.guide_past_title), stringResource(CoreR.string.guide_past_body),
            GuideRetention.PAST_CHOICES.map { it to stringResource(pastLabel(it)) }, past,
        ) { v -> scope.launch { settings.setGuidePastDays(v); epg.applyPastDays() } }
    }
}

private fun pastLabel(days: Int): Int = when (days) {
    GuideRetention.PAST_AS_PROVIDER -> CoreR.string.guide_past_provider
    7 -> CoreR.string.guide_past_7
    14 -> CoreR.string.guide_past_14
    else -> CoreR.string.guide_past_3
}

/** One of the profiles, with what is set for each. */
@Composable
private fun ProfileList(
    title: String, body: String?, profiles: List<ProfileEntity>, start: ProfileEntity?, onDismiss: () -> Unit,
    value: @Composable (ProfileEntity) -> String? = { null }, onPick: (ProfileEntity) -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } }
    val at = profiles.indexOfFirst { it.id == start?.id }.coerceAtLeast(0)
    StagePopup(onDismiss = onDismiss, title = title, body = body, width = 760.mpx) {
        profiles.forEachIndexed { i, p ->
            StagePopupOption(title = p.name, value = value(p), onClick = { onPick(p) }, modifier = if (i == at) Modifier.focusRequester(focus) else Modifier)
        }
    }
}
