// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.profiles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.tv.material3.Text
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.ShellMode
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import tv.own.owntv.R
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.core.settings.GuideRetention
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sync.DailyRefresh
import tv.own.owntv.core.sync.WeeklySchedule
import tv.own.owntv.extras.portal.PortalResyncDialog
import tv.own.owntv.extras.portal.PortalResyncOption
import tv.own.owntv.features.settings.PickerDialog
import tv.own.owntv.features.shell.ShellViewModel
import tv.own.owntv.player.SleepTimer
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.StageButton
import tv.own.owntv.ui.stage.StageGroupItem
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.stage.StagePopupOption
import tv.own.owntv.ui.theme.LocalStagePalette
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

private enum class GateItem { THEME, PROFILE_THEMES, PROFILE_THEME, FOG, LIGHT, QUICK, SLEEP, PARENTAL, PARENTAL_FOR, SYNC, DAILY, HOUR, GUIDE_SOURCE, AHEAD, PAST }

/**
 * «Настройки» of the main menu (owner 25.12, п.285–297): the most important settings, set before a profile is entered.
 * Every row is the setting the app already has elsewhere — one value, two places to change it.
 */
@Composable
internal fun GateSettings(profiles: List<ProfileEntity>, current: ProfileEntity?, onBack: () -> Unit) {
    val modes = LocalShellModes.current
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
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { first.requestFocus() } }
    BackHandler(onBack = onBack)

    val on = stringResource(R.string.common_on)
    val off = stringResource(R.string.common_off)
    @Composable fun row(item: GateItem, icon: OwnTVIcon, text: String, value: String?, modifier: Modifier = Modifier, selected: Boolean = false) =
        StageGroupItem(text = text, icon = icon, value = value, selected = selected, onClick = { open = item }, modifier = modifier)

    Column(
        Modifier.fillMaxSize().background(LocalStagePalette.current.page).padding(start = 96.mpx, end = 96.mpx, top = 60.mpx),
    ) {
        Text(stringResource(CoreR.string.gate_settings), style = stageText(48, 700), color = StageColors.Text)
        if (current != null) {
            Spacer(Modifier.height(6.mpx))
            Text(stringResource(CoreR.string.gate_settings_hint, current.name), style = stageText(20, 500), color = StageColors.Muted)
        }
        Spacer(Modifier.height(28.mpx))
        Row(Modifier.fillMaxWidth().weight(1f).focusGroup(), horizontalArrangement = Arrangement.spacedBy(56.mpx)) {
            Side(Modifier.weight(1f)) {
                Head(stringResource(CoreR.string.gate_group_look))
                // The accent bar: this is the row people come here for (п.294).
                row(GateItem.THEME, OwnTVIcon.THEME, stringResource(app.yai.shells.vizo.R.string.shell_appearance), stringResource(modes.general.title),
                    Modifier.focusRequester(first), selected = true)
                row(GateItem.PROFILE_THEMES, OwnTVIcon.PERSON, stringResource(CoreR.string.gate_theme_profiles),
                    profiles.count { it.id in modes.ownThemes }.takeIf { it > 0 }?.let { stringResource(CoreR.string.gate_theme_own_count, it) })
                row(GateItem.FOG, OwnTVIcon.LAYERS, stringResource(CoreR.string.gate_fog), if (modes.fog) on else off)
                row(GateItem.LIGHT, OwnTVIcon.MOTION, stringResource(R.string.light_mode_title), if (light) on else off)
                Head(stringResource(CoreR.string.gate_group_start))
                row(GateItem.QUICK, OwnTVIcon.PLAY_CIRCLE, stringResource(R.string.quick_start_title), if (quickStart) on else off)
                row(GateItem.SLEEP, OwnTVIcon.BEDTIME, stringResource(CoreR.string.gate_sleep), if (sleep > 0) stringResource(R.string.player_duration_minutes, sleep) else off)
                row(GateItem.PARENTAL, OwnTVIcon.LOCK, stringResource(CoreR.string.parental_title), null)
            }
            Side(Modifier.weight(1f)) {
                Head(stringResource(CoreR.string.gate_group_refresh))
                row(GateItem.SYNC, OwnTVIcon.REFRESH, stringResource(CoreR.string.gate_sync), source?.name?.take(18) ?: "—")
                row(GateItem.DAILY, OwnTVIcon.CALENDAR, stringResource(CoreR.string.daily_refresh_title), stringResource(daily.label))
                row(GateItem.HOUR, OwnTVIcon.CLOCK, stringResource(CoreR.string.daily_hour_title), stringResource(CoreR.string.daily_hour_value, hour))
                row(GateItem.GUIDE_SOURCE, OwnTVIcon.EPG, stringResource(CoreR.string.gate_guide_source), null)
                row(GateItem.AHEAD, OwnTVIcon.EPG, stringResource(CoreR.string.gate_guide_ahead), pluralStringResource(R.plurals.settings_epg_guide_days_value, ahead, ahead))
                row(GateItem.PAST, OwnTVIcon.HISTORY, stringResource(CoreR.string.gate_guide_past), stringResource(pastLabel(past)))
            }
        }
    }

    val close = { open = null }
    @Composable fun <T> pick(title: String, hint: String?, options: List<Pair<T, String>>, chosen: T, onPick: (T) -> Unit) = PickerDialog(
        title = title, options = options.map { it.first.toString() to it.second }, selected = chosen.toString(), subtitle = hint,
        onSelect = { key -> options.firstOrNull { it.first.toString() == key }?.let { onPick(it.first) }; close() }, onDismiss = close,
    )
    val themes = ShellMode.entries.filter { it in modes.available }.map { it to stringResource(it.title) }
    when (open) {
        null -> Unit
        GateItem.THEME -> pick(stringResource(app.yai.shells.vizo.R.string.shell_appearance), null, themes, modes.general, modes::pickGeneral)
        GateItem.PROFILE_THEMES -> ProfileList(stringResource(CoreR.string.gate_theme_profiles), stringResource(CoreR.string.gate_theme_profiles_hint), profiles, target, close,
            value = { stringResource((modes.ownThemes[it.id] ?: modes.general).title) }) { target = it; open = GateItem.PROFILE_THEME }
        GateItem.PROFILE_THEME -> target?.let { p ->
            val general = stringResource(CoreR.string.gate_theme_as_general, stringResource(modes.general.title))
            PickerDialog(
                title = p.name, options = listOf("" to general) + themes.map { it.first.name to it.second }, selected = modes.ownThemes[p.id]?.name.orEmpty(),
                onSelect = { key -> modes.pickForProfile(p.id, ShellMode.entries.firstOrNull { it.name == key }); open = GateItem.PROFILE_THEMES },
                onDismiss = { open = GateItem.PROFILE_THEMES },
            )
        }
        GateItem.FOG -> tv.own.owntv.features.shell.components.OnOffDialog(
            title = stringResource(CoreR.string.gate_fog), body = stringResource(CoreR.string.gate_fog_hint), enabled = modes.fog,
            onSet = { if (it != modes.fog) modes.toggleFog() }, onDismiss = close,
        )
        GateItem.LIGHT -> tv.own.owntv.features.shell.components.LightModeDialog(light, { v -> scope.launch { settings.setLightModeEnabled(v) } }, close)
        // «The profile used last»: whichever it will be, so the switch is for all of them. A PIN is still asked.
        GateItem.QUICK -> tv.own.owntv.features.shell.components.OnOffDialog(
            title = stringResource(R.string.quick_start_title), body = stringResource(R.string.quick_start_hint), enabled = quickStart,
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

@Composable
private fun Side(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.verticalScroll(rememberScrollState()).padding(bottom = 48.mpx), verticalArrangement = Arrangement.spacedBy(4.mpx), content = content,
)

@Composable
private fun Head(text: String) = Text(
    text, style = stageText(18, 700), color = StageColors.Muted, modifier = Modifier.padding(start = 16.mpx, top = 14.mpx, bottom = 8.mpx),
)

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
