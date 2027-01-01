// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.mobile.ui.profiles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.FogMode
import app.yai.shells.vizo.R as VizoR
import app.yai.shells.vizo.ShellMode
import app.yai.shells.vizo.VizoIcon
import app.yai.shells.vizo.VizoSetting
import app.yai.shells.vizo.VizoSettingGroup
import app.yai.shells.vizo.VizoSettingsPage
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import tv.own.owntv.core.R
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.core.mip.feedbackFlow
import tv.own.owntv.core.settings.GuideRetention
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sync.DailyRefresh
import tv.own.owntv.core.sync.WeeklySchedule
import tv.own.owntv.extras.portal.PortalResyncOption
import tv.own.owntv.extras.portal.PortalResyncSheet
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.screens.settings.SettingsChoice
import tv.own.owntv.mobile.ui.screens.settings.SettingsChoiceSheet
import tv.own.owntv.mobile.ui.screens.settings.SettingsParentalPage
import tv.own.owntv.mobile.ui.shell.LightModeSheet
import tv.own.owntv.mobile.ui.shell.OnOffSheet
import tv.own.owntv.mobile.ui.shell.ShellViewModel
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.StageButton
import tv.own.owntv.mobile.ui.stage.stageBackground
import tv.own.owntv.mobile.ui.stage.stageText
import tv.own.owntv.player.SleepTimer

private enum class GateItem { THEME, PROFILE_THEMES, PROFILE_THEME, FOG, LIGHT, QUICK, SLEEP, PARENTAL, SYNC, DAILY, HOUR, GUIDE_SOURCE, AHEAD, PAST, RADIO, ABOUT, UPDATE, NEWS, LOG, LIBRARY, MESSAGE }

/** «Настройки» of the main menu on the phone (owner 25.12, п.285–297): the television's rows, as sheets. */
@Composable
internal fun GateSettings(profiles: List<ProfileEntity>, current: ProfileEntity?, guestId: Long, onBack: () -> Unit) {
    var parentalFor by remember { mutableStateOf<ProfileEntity?>(null) }
    parentalFor?.let { p ->
        // Registered before the page: leaving its PIN goes through the same Back.
        BackHandler { parentalFor = null }
        Page(p.name, null, { parentalFor = null }) { SettingsParentalPage(forProfile = p.id) }
        return
    }
    var page by remember { mutableStateOf<GateItem?>(null) }
    page?.let { shown ->
        BackHandler { page = null }
        Page(stringResource(if (shown == GateItem.ABOUT) R.string.settings_about else R.string.settings_playback_error_log), null, { page = null }) {
            if (shown == GateItem.ABOUT) tv.own.owntv.mobile.ui.screens.settings.AboutPage(onOpenLanguage = null)
            else tv.own.owntv.mobile.ui.screens.settings.SettingsErrorLogPage()
        }
        return
    }
    BackHandler(onBack = onBack)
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
    val on = stringResource(R.string.common_on)
    val off = stringResource(R.string.common_off)

    fun row(item: GateItem, icon: VizoIcon, text: String, value: String?, about: String, selected: Boolean = false) =
        VizoSetting(item.name, icon, text, value, about, selected) { if (item == GateItem.ABOUT || item == GateItem.LOG) page = item else open = item }

    val groups = listOf(
        VizoSettingGroup(stringResource(R.string.gate_group_look), listOfNotNull(
            // The accent: this is the line people come here for (п.294).
            row(GateItem.THEME, VizoIcon.PALETTE, stringResource(VizoR.string.shell_appearance), stringResource(modes.gateTheme(signedIn, guestId).title), stringResource(R.string.gate_about_theme), selected = true),
            if (mip) null else row(GateItem.PROFILE_THEMES, VizoIcon.USER, stringResource(R.string.gate_theme_profiles),
                profiles.count { it.id in modes.ownThemes }.takeIf { it > 0 }?.let { stringResource(R.string.gate_theme_own_count, it) }, stringResource(R.string.gate_about_profile_themes)),
            row(GateItem.FOG, VizoIcon.FOG, stringResource(R.string.gate_fog), stringResource(modes.fogLabel), stringResource(R.string.gate_about_fog)),
            row(GateItem.LIGHT, VizoIcon.BOLT, stringResource(R.string.light_mode_title), if (light) on else off, stringResource(R.string.gate_about_light)),
            if (modes.radioAllowed) row(GateItem.RADIO, VizoIcon.RADIO, stringResource(VizoR.string.vizo_radio_in_themes), if (modes.radioInThemes) on else off, stringResource(VizoR.string.vizo_radio_in_themes_about)) else null,
        )),
        VizoSettingGroup(stringResource(R.string.gate_group_start), listOf(
            row(GateItem.QUICK, VizoIcon.PLAY, stringResource(R.string.quick_start_title), if (quickStart) on else off, stringResource(if (mip) R.string.mip_quick_about else R.string.gate_about_quick)),
            row(GateItem.SLEEP, VizoIcon.MOON, stringResource(R.string.gate_sleep), if (sleep > 0) stringResource(R.string.player_duration_minutes, sleep) else off, stringResource(R.string.gate_about_sleep)),
            row(GateItem.PARENTAL, VizoIcon.LOCK, stringResource(R.string.parental_title), null, stringResource(R.string.gate_about_parental)),
        )),
        VizoSettingGroup(stringResource(R.string.gate_group_refresh), listOfNotNull(
            row(GateItem.SYNC, VizoIcon.SYNC, stringResource(R.string.gate_sync), source?.name?.take(24) ?: "—", stringResource(R.string.gate_about_sync)),
            row(GateItem.DAILY, VizoIcon.UPDATE, stringResource(R.string.daily_refresh_title), stringResource(daily.label), stringResource(R.string.gate_about_daily)),
            row(GateItem.HOUR, VizoIcon.CLOCK, stringResource(R.string.daily_hour_title), stringResource(R.string.daily_hour_value, hour), stringResource(R.string.gate_about_hour)),
            if (mip) row(GateItem.LIBRARY, VizoIcon.FILM, stringResource(R.string.mip_library_title), stringResource(library.label), stringResource(R.string.mip_library_about)) else null,
            if (mip) null else row(GateItem.GUIDE_SOURCE, VizoIcon.GUIDE, stringResource(R.string.gate_guide_source), null, stringResource(R.string.gate_about_guide_source)),
            row(GateItem.AHEAD, VizoIcon.STEP_FORWARD, stringResource(R.string.gate_guide_ahead), pluralStringResource(R.plurals.settings_epg_guide_days_value, ahead, ahead), stringResource(R.string.gate_about_ahead)),
            if (mip) null else row(GateItem.PAST, VizoIcon.REWIND, stringResource(R.string.gate_guide_past), stringResource(pastLabel(past)), stringResource(R.string.gate_about_past)),
        )),
        // Owner 25.12 (п.319–322): the version, the updates and the error log without entering a profile.
        VizoSettingGroup(stringResource(R.string.gate_group_app), listOfNotNull(
            if (mip) row(GateItem.MESSAGE, VizoIcon.INFO, stringResource(R.string.mip_fb_title), null, stringResource(R.string.mip_fb_about)) else null,
            row(GateItem.ABOUT, VizoIcon.INFO, stringResource(R.string.settings_about), tv.own.owntv.core.CoreBuildInfo.displayVersion, stringResource(R.string.gate_about_app)),
            if (tv.own.owntv.mobile.BuildConfig.SELF_UPDATE) row(GateItem.UPDATE, VizoIcon.DOWNLOAD, stringResource(R.string.settings_check_updates), null, stringResource(R.string.gate_about_update)) else null,
            if (tv.own.owntv.mobile.BuildConfig.SELF_UPDATE) row(GateItem.NEWS, VizoIcon.NEWS, stringResource(R.string.update_whats_new), null, stringResource(R.string.gate_about_news)) else null,
            row(GateItem.LOG, VizoIcon.LIST, stringResource(R.string.settings_playback_error_log), null, stringResource(R.string.gate_about_log)),
        )),
    )
    VizoSettingsPage(
        modifier = Modifier.statusBarsPadding(),
        title = stringResource(R.string.gate_settings), hint = current?.takeIf { !mip }?.let { stringResource(R.string.gate_settings_hint, it.name) }, groups = groups,
        palette = tv.own.owntv.mobile.ui.nav.mobileVizoPalette(), television = false, backLabel = stringResource(R.string.common_back),
        changeHint = stringResource(VizoR.string.vizo_settings_change), onBack = onBack,
    )

    val close = { open = null }
    val themes = ShellMode.entries.filter { it in modes.available }.map { SettingsChoice<ShellMode?>(it, stringResource(it.title)) }
    when (open) {
        null -> Unit
        GateItem.THEME -> app.yai.shells.vizo.GateThemeDialog(tv.own.owntv.mobile.ui.nav.mobileVizoPalette(), signedIn, guestId, close)
        GateItem.PROFILE_THEMES -> SettingsChoiceSheet(
            title = stringResource(R.string.gate_theme_profiles), description = stringResource(R.string.gate_theme_profiles_hint),
            choices = profiles.map { SettingsChoice<ProfileEntity?>(it, it.name, stringResource(modes.themeOf(it.id, it.id == guestId).title)) }, selected = null,
            // The sheet closes itself after a choice, so the next one opens from its closing.
            onSelect = { target = it }, onDismiss = { open = if (target != null) GateItem.PROFILE_THEME else null },
        )
        GateItem.PROFILE_THEME -> target?.let { p ->
            SettingsChoiceSheet(
                title = p.name,
                choices = listOf(SettingsChoice<ShellMode?>(null, if (p.id == guestId) stringResource(R.string.gate_theme_default, stringResource(modes.guestDefault.title))
                    else stringResource(R.string.gate_theme_as_general, stringResource(modes.general.title)))) + themes,
                selected = modes.ownThemes[p.id], onSelect = { modes.pickForProfile(p.id, it) }, onDismiss = { target = null; open = null },
            )
        }
        GateItem.RADIO -> OnOffSheet(
            title = stringResource(VizoR.string.vizo_radio_in_themes), description = stringResource(VizoR.string.vizo_radio_in_themes_about), enabled = modes.radioInThemes,
            onSet = { if (it != modes.radioInThemes) modes.toggleRadio() }, onDismiss = close,
        )
        GateItem.UPDATE, GateItem.NEWS -> tv.own.owntv.mobile.ui.screens.settings.UpdateSheet(onDismiss = close, checkOnOpen = true)
        GateItem.ABOUT, GateItem.LOG -> Unit // pages of their own, above
        GateItem.LIBRARY -> SettingsChoiceSheet(
            title = stringResource(R.string.mip_library_title), description = stringResource(R.string.mip_library_about),
            choices = tv.own.owntv.core.mip.MipLibraryMode.entries.map { SettingsChoice(it, stringResource(it.label)) }, selected = library,
            onSelect = { v -> tv.own.owntv.core.mip.MipLibrary.set(appContext, v); library = v }, onDismiss = close,
        )
        GateItem.MESSAGE -> androidx.compose.runtime.LaunchedEffect(Unit) {
            open = null
            scope.launch { runCatching { mipService?.feedbackFlow(appContext) } }
        }
        GateItem.FOG -> SettingsChoiceSheet(
            title = stringResource(R.string.gate_fog), description = stringResource(R.string.gate_about_fog),
            choices = FogMode.entries.map { SettingsChoice(it, stringResource(it.title)) }, selected = modes.fogMode, onSelect = modes::pickFog, onDismiss = close,
        )
        GateItem.LIGHT -> LightModeSheet(enabled = light, onSet = { v -> scope.launch { settings.setLightModeEnabled(v) } }, onDismiss = close)
        GateItem.QUICK -> OnOffSheet(
            title = stringResource(R.string.quick_start_title), description = stringResource(if (mip) R.string.mip_quick_about else R.string.quick_start_hint), enabled = quickStart,
            onSet = { v -> scope.launch { profiles.forEach { settings.setQuickStart(it.id, v) } } }, onDismiss = close,
        )
        GateItem.SLEEP -> SettingsChoiceSheet(
            title = stringResource(R.string.gate_sleep), description = stringResource(R.string.gate_sleep_hint),
            choices = listOf(SettingsChoice(0, off)) + SleepTimer.AUTO_CHOICES_MINUTES.map { SettingsChoice(it, stringResource(R.string.player_duration_minutes, it)) },
            selected = sleep, onSelect = { v -> scope.launch { settings.setSleepAfterMinutes(v) } }, onDismiss = close,
        )
        GateItem.PARENTAL -> SettingsChoiceSheet(
            title = stringResource(R.string.gate_which_profile), choices = profiles.map { SettingsChoice<ProfileEntity?>(it, it.name) }, selected = null,
            onSelect = { target = it }, onDismiss = { parentalFor = target; target = null; open = null },
        )
        GateItem.SYNC, GateItem.GUIDE_SOURCE -> if (source == null) SettingsChoiceSheet(
            title = stringResource(R.string.gate_no_playlists), choices = listOf(SettingsChoice(0, stringResource(R.string.common_back))), selected = -1, onSelect = {}, onDismiss = close,
        ) else PortalResyncSheet(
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
        GateItem.DAILY -> SettingsChoiceSheet(
            title = stringResource(R.string.daily_refresh_title), choices = DailyRefresh.entries.map { SettingsChoice(it, stringResource(it.label)) }, selected = daily,
            onSelect = { v -> scope.launch { DailyRefresh.set(settings, v) } }, onDismiss = close,
        )
        GateItem.HOUR -> SettingsChoiceSheet(
            title = stringResource(R.string.daily_hour_title), description = stringResource(R.string.daily_hour_hint),
            choices = (DailyRefresh.HOURS + hour).distinct().sorted().map { SettingsChoice(it, stringResource(R.string.daily_hour_value, it)) }, selected = hour,
            onSelect = { v -> scope.launch { settings.setDailyRefreshHour(v) } }, onDismiss = close,
        )
        GateItem.AHEAD -> SettingsChoiceSheet(
            title = stringResource(R.string.gate_guide_ahead), description = stringResource(R.string.guide_past_body),
            choices = (GuideRetention.PRESET_DAYS + ahead).distinct().sorted().map { SettingsChoice(it, pluralStringResource(R.plurals.settings_epg_guide_days_value, it, it)) },
            selected = ahead, onSelect = { v -> scope.launch { settings.setGuideDaysToKeep(v) } }, onDismiss = close,
        )
        GateItem.PAST -> SettingsChoiceSheet(
            title = stringResource(R.string.guide_past_title), description = stringResource(R.string.guide_past_body),
            choices = GuideRetention.PAST_CHOICES.map { SettingsChoice(it, stringResource(pastLabel(it))) }, selected = past,
            onSelect = { v -> scope.launch { settings.setGuidePastDays(v); epg.applyPastDays() } }, onDismiss = close,
        )
    }
}

private fun pastLabel(days: Int): Int = when (days) {
    GuideRetention.PAST_AS_PROVIDER -> R.string.guide_past_provider
    7 -> R.string.guide_past_7
    14 -> R.string.guide_past_14
    else -> R.string.guide_past_3
}

@Composable
private fun Page(title: String, hint: String?, onBack: () -> Unit, content: @Composable () -> Unit) {
    val palette = LocalStagePalette.current
    Column(Modifier.fillMaxSize().stageBackground().statusBarsPadding()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StageButton(text = stringResource(R.string.common_back), onClick = onBack, icon = MobileIcons.ArrowBack, small = true)
            Text(title, style = stageText(26f, 800), color = palette.text)
            if (hint != null) Text(hint, style = stageText(12.5f, 500), color = palette.muted)
        }
        content()
    }
}
