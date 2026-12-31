// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.extras.portal

import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import tv.own.owntv.R
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.StageButton
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.stage.StagePopupIcon
import tv.own.owntv.ui.stage.StagePopupOption
import tv.own.owntv.ui.theme.mpx

@Composable
fun PortalResyncDialog(
    source: SourceEntity?,
    onSelectOption: (PortalResyncOption) -> Unit,
    onDismiss: () -> Unit,
    /** v4.0.1: opened from the playlist's own «Удалить телепрограмму» action — straight to the confirmation. */
    startOnClear: Boolean = false,
    /** The main menu's settings: straight to «which guide», and nothing is deleted from there (a profile may have a PIN). */
    startOnGuide: Boolean = false,
    manage: Boolean = true,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } }
    val options = PortalResyncOption.availableFor(source)
    val control: tv.own.owntv.core.sync.RefreshControl = org.koin.compose.koinInject()
    val running by control.running.collectAsStateWithLifecycle(initialValue = null)
    // «Только телепрограмму» opens a second list: which guide (owner 13.11).
    var guideMenu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(startOnGuide) }
    var confirmClear by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(startOnClear) }
    // Owner 30.11 (п.144): when this playlist's channels and guide were last refreshed, under its name.
    val dialogContext = androidx.compose.ui.platform.LocalContext.current
    val stampsRefresh: tv.own.owntv.core.sync.AutoRefresh = org.koin.compose.koinInject()
    var stampLines by androidx.compose.runtime.remember(source?.id, running) { androidx.compose.runtime.mutableStateOf(emptyList<String>()) }
    LaunchedEffect(source?.id, running) {
        stampLines = source?.let { src ->
            runCatching { tv.own.owntv.core.sync.SyncStamps.lines(dialogContext, stampsRefresh.stampsOf(src), src.type == tv.own.owntv.core.model.SourceType.STALKER, withError = true) }.getOrNull()
        } ?: emptyList()
    }
    // Owner 27.11: «Ежедневное обновление» — quietly every morning (default) or offered once a day.
    val settingsRepo: tv.own.owntv.core.settings.SettingsRepository = org.koin.compose.koinInject()
    val dailyFlow = remember(settingsRepo) { tv.own.owntv.core.sync.DailyRefresh.observe(settingsRepo) }
    val daily by dailyFlow.collectAsStateWithLifecycle(initialValue = tv.own.owntv.core.sync.DailyRefresh.ALL)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var dailyMenu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    // Owner 9.12 (п.181): «Удалить плейлист» right in this menu — people did not find it in Settings → Sources.
    var confirmDelete by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val sourceDeleter: tv.own.owntv.core.repository.SourceDeleter = org.koin.compose.koinInject()
    // Owner 3.12: how many PAST days of the guide the box keeps — 3 (default), the provider's archive, 7 or 14.
    val pastDays by settingsRepo.guidePastDays.collectAsStateWithLifecycle(initialValue = tv.own.owntv.core.settings.GuideRetention.PAST_DEFAULT_DAYS)
    val serverGuide by settingsRepo.serverGuideEnabled.collectAsStateWithLifecycle(initialValue = false)
    var pastMenu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val pastEpgRepo: tv.own.owntv.core.repository.EpgRepository = org.koin.compose.koinInject()
    if (pastMenu) {
        val pFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { pFocus.requestFocus() } }
        StagePopup(
            onDismiss = { if (startOnGuide) onDismiss() else pastMenu = false },
            title = stringResource(tv.own.owntv.core.R.string.guide_past_title),
            body = stringResource(tv.own.owntv.core.R.string.guide_past_body),
            buttons = { StageButton(stringResource(R.string.common_cancel), onClick = { pastMenu = false }, height = 56.mpx, textSize = 19) },
        ) {
            pastChoices().forEach { (days, label) ->
                StagePopupOption(
                    title = stringResource(label),
                    chosen = pastDays == days,
                    onClick = {
                        scope.launch { settingsRepo.setGuidePastDays(days); pastEpgRepo.applyPastDays() }
                        if (startOnGuide) onDismiss() else pastMenu = false
                    },
                    modifier = if (pastDays == days) Modifier.focusRequester(pFocus) else Modifier,
                    leading = { StagePopupIcon(OwnTVIcon.EPG) },
                )
            }
        }
        return
    }
    // Owner 26.12 (п.346): «нет пункта в 6 утра» — the hour could be changed only in the main menu's settings.
    val dailyHour by settingsRepo.dailyRefreshHour.collectAsStateWithLifecycle(initialValue = tv.own.owntv.core.sync.WeeklySchedule.DEFAULT_HOUR)
    val hourText = stringResource(tv.own.owntv.core.R.string.daily_hour_value, dailyHour)
    val hasHour = daily != tv.own.owntv.core.sync.DailyRefresh.OFF && daily != tv.own.owntv.core.sync.DailyRefresh.OFFER
    var hourMenu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (hourMenu) {
        val hFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { hFocus.requestFocus() } }
        StagePopup(
            onDismiss = { hourMenu = false },
            title = stringResource(tv.own.owntv.core.R.string.daily_hour_title),
            body = stringResource(tv.own.owntv.core.R.string.daily_hour_hint),
            buttons = { StageButton(stringResource(R.string.common_cancel), onClick = { hourMenu = false }, height = 56.mpx, textSize = 19) },
        ) {
            (tv.own.owntv.core.sync.DailyRefresh.HOURS + dailyHour).distinct().sorted().forEach { hour ->
                StagePopupOption(
                    title = stringResource(tv.own.owntv.core.R.string.daily_hour_value, hour),
                    chosen = hour == dailyHour,
                    onClick = { scope.launch { settingsRepo.setDailyRefreshHour(hour) }; hourMenu = false },
                    modifier = if (hour == dailyHour) Modifier.focusRequester(hFocus) else Modifier,
                    leading = { StagePopupIcon(OwnTVIcon.CALENDAR) },
                )
            }
        }
        return
    }
    if (dailyMenu) {
        val dFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { dFocus.requestFocus() } }
        StagePopup(
            onDismiss = { dailyMenu = false },
            title = stringResource(tv.own.owntv.core.R.string.daily_refresh_title),
            body = null,
            buttons = { StageButton(stringResource(R.string.common_cancel), onClick = { dailyMenu = false }, height = 56.mpx, textSize = 19) },
        ) {
            tv.own.owntv.core.sync.DailyRefresh.entries.forEach { mode ->
                StagePopupOption(
                    title = stringResource(mode.label),
                    chosen = mode == daily,
                    onClick = { scope.launch { tv.own.owntv.core.sync.DailyRefresh.set(settingsRepo, mode) }; dailyMenu = false },
                    modifier = if (mode == daily) Modifier.focusRequester(dFocus) else Modifier,
                    leading = { StagePopupIcon(OwnTVIcon.CALENDAR) },
                )
            }
            if (hasHour) StagePopupOption(
                title = stringResource(tv.own.owntv.core.R.string.daily_hour_title),
                subtitle = hourText,
                onClick = { hourMenu = true },
                leading = { StagePopupIcon(OwnTVIcon.CALENDAR) },
            )
        }
        return
    }
    if (confirmClear) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val epgRepo: tv.own.owntv.core.repository.EpgRepository = org.koin.compose.koinInject()
        val cFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { cFocus.requestFocus() } }
        StagePopup(
            onDismiss = { confirmClear = false },
            title = stringResource(tv.own.owntv.core.R.string.guide_clear_all),
            body = stringResource(tv.own.owntv.core.R.string.guide_clear_all_body),
            buttons = { StageButton(stringResource(R.string.common_cancel), onClick = { confirmClear = false }, height = 56.mpx, textSize = 19) },
        ) {
            StagePopupOption(
                title = stringResource(tv.own.owntv.core.R.string.guide_clear_all),
                onClick = { epgRepo.clearAllGuidesInBackground(ctx); confirmClear = false; onDismiss() },
                modifier = Modifier.focusRequester(cFocus),
                leading = { StagePopupIcon(OwnTVIcon.TRASH) },
            )
        }
        return
    }
    if (confirmDelete && source != null) {
        val xFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { xFocus.requestFocus() } }
        StagePopup(
            onDismiss = { confirmDelete = false },
            title = stringResource(tv.own.owntv.core.R.string.settings_sources_delete_title, source.name),
            body = stringResource(tv.own.owntv.core.R.string.settings_sources_delete_message),
            buttons = { StageButton(stringResource(R.string.common_cancel), onClick = { confirmDelete = false }, height = 56.mpx, textSize = 19) },
        ) {
            StagePopupOption(
                title = stringResource(tv.own.owntv.core.R.string.portal_resync_delete),
                danger = true,
                onClick = { scope.launch { sourceDeleter.delete(source) }; confirmDelete = false; onDismiss() },
                modifier = Modifier.focusRequester(xFocus),
                leading = { StagePopupIcon(OwnTVIcon.TRASH) },
            )
        }
        return
    }
    if (guideMenu) {
        val gFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { gFocus.requestFocus() } }
        StagePopup(
            onDismiss = { if (startOnGuide) onDismiss() else guideMenu = false },
            title = stringResource(tv.own.owntv.core.R.string.guide_choice_title),
            body = source?.name ?: stringResource(R.string.content_all_playlists),
            buttons = { StageButton(stringResource(R.string.common_cancel), onClick = { if (startOnGuide) onDismiss() else guideMenu = false }, height = 56.mpx, textSize = 19) },
        ) {
            // miptv: only the operator's own guide — no reserve sources, no retention choice (owner 4.12).
            (if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) listOf(GuideChoice.OWN) else GuideChoice.entries).forEachIndexed { i, c ->
                val label = when (c) {
                    GuideChoice.OWN -> stringResource(c.ownLabel(source))
                    GuideChoice.FEED_1, GuideChoice.FEED_2, GuideChoice.FEED_3 -> stringResource(c.labelRes, c.feed)
                    GuideChoice.ALL -> stringResource(c.labelRes)
                }
                StagePopupOption(
                    title = label,
                    onClick = {
                        when (c) {
                            GuideChoice.OWN -> onSelectOption(PortalResyncOption.EPG_ONLY)
                            GuideChoice.ALL -> { onSelectOption(PortalResyncOption.EPG_ONLY); GuideChoice.runFeeds(source, listOf(1, 2, 3)) }
                            else -> GuideChoice.runFeeds(source, listOf(c.feed))
                        }
                        guideMenu = false
                        onDismiss()
                    },
                    modifier = if (i == 0) Modifier.focusRequester(gFocus) else Modifier,
                    leading = { StagePopupIcon(OwnTVIcon.EPG) },
                )
            }
            if (!tv.own.owntv.core.CoreBuildInfo.operatorEdition) {
            // Owner 3.12: how many days of the guide the box keeps (default 3).
            StagePopupOption(
                title = stringResource(tv.own.owntv.core.R.string.guide_past_row, stringResource(pastChoices().first { it.first == pastDays }.second)),
                onClick = { guideMenu = false; pastMenu = true },
                leading = { StagePopupIcon(OwnTVIcon.EPG) },
            )
            // Owner 3.12: a backup guide from our own server for channels the playlist has no programme for.
            StagePopupOption(
                title = stringResource(if (serverGuide) tv.own.owntv.core.R.string.guide_server_on else tv.own.owntv.core.R.string.guide_server_off),
                onClick = { scope.launch { settingsRepo.setServerGuideEnabled(!serverGuide) } },
                leading = { StagePopupIcon(OwnTVIcon.EPG) },
            )
            }
            // Owner 16.11: «удалить всю загруженную программу» belongs here, under the guide choices.
            if (manage) StagePopupOption(
                title = stringResource(tv.own.owntv.core.R.string.guide_clear_all),
                onClick = { guideMenu = false; confirmClear = true },
                leading = { StagePopupIcon(OwnTVIcon.TRASH) },
            )
        }
        return
    }

    StagePopup(
        onDismiss = onDismiss,
        title = stringResource(R.string.portal_resync_submenu_title),
        // Owner 12.11: say at once when an update is already running, and which step it is on.
        body = (running?.let { stringResource(R.string.sync_already_running, it.step, it.total, tv.own.owntv.core.sync.BuiltinGuide.displayName(androidx.compose.ui.platform.LocalContext.current, it.name)) }
            ?: source?.name ?: stringResource(R.string.content_all_playlists)) +
            (if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) mipStampsLine() else stampLines.joinToString(separator = "") { "\n" + it }),
        buttons = {
            StageButton(stringResource(R.string.common_cancel), onClick = onDismiss, height = 56.mpx, textSize = 19)
        },
    ) {
        if (running != null) {
            StagePopupOption(
                title = stringResource(R.string.sync_stop_running),
                onClick = { control.cancelAll(); onDismiss() },
                modifier = Modifier.focusRequester(focus),
                leading = { StagePopupIcon(OwnTVIcon.CLOSE) },
            )
        }
        options.filter { manage || it != PortalResyncOption.CLEAR_GUIDE }.forEachIndexed { index, option ->
            val icon = when (option) {
                PortalResyncOption.ALL -> OwnTVIcon.REFRESH
                PortalResyncOption.CHANNELS_ONLY -> OwnTVIcon.LIVE_TV
                PortalResyncOption.EPG_ONLY -> OwnTVIcon.EPG
                PortalResyncOption.CHANNELS_AND_EPG -> OwnTVIcon.REFRESH
                PortalResyncOption.VOD_ONLY -> OwnTVIcon.MOVIES
                PortalResyncOption.CLEAR_GUIDE -> OwnTVIcon.TRASH
            }
            StagePopupOption(
                title = stringResource(option.labelRes),
                onClick = {
                    if (option == PortalResyncOption.EPG_ONLY) { guideMenu = true; return@StagePopupOption }
                    if (option == PortalResyncOption.CLEAR_GUIDE) { confirmClear = true; return@StagePopupOption }
                    onSelectOption(option)
                    onDismiss()
                },
                modifier = if (index == 0 && running == null) Modifier.focusRequester(focus) else Modifier,
                leading = { StagePopupIcon(icon) },
            )
        }
        StagePopupOption(
            title = stringResource(tv.own.owntv.core.R.string.daily_refresh_title),
            subtitle = stringResource(daily.label) + if (hasHour) " · $hourText" else "",
            onClick = { dailyMenu = true },
            leading = { StagePopupIcon(OwnTVIcon.CALENDAR) },
        )
        if (source != null && manage && !tv.own.owntv.core.CoreBuildInfo.operatorEdition) {
            StagePopupOption(
                title = stringResource(tv.own.owntv.core.R.string.portal_resync_delete),
                danger = true,
                onClick = { confirmDelete = true },
                leading = { StagePopupIcon(OwnTVIcon.TRASH) },
            )
        }
        if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) {
            val switchOn by settingsRepo.autoRefreshOnStartup.collectAsStateWithLifecycle(initialValue = true)
            StagePopupOption(
                title = stringResource(tv.own.owntv.core.R.string.mip_startup_title),
                subtitle = stringResource(if (switchOn) tv.own.owntv.core.R.string.mip_startup_on else tv.own.owntv.core.R.string.mip_startup_off),
                onClick = { scope.launch { settingsRepo.setAutoRefreshOnStartup(!switchOn) } },
                leading = { StagePopupIcon(OwnTVIcon.REFRESH) },
            )
        }
    }
}

/** miptv (owner 28.11): «· ТВ-программа … · Видеоклуб … · Сериалы …» next to the source name in the sync dialog. */
@androidx.compose.runtime.Composable
private fun mipStampsLine(): String {
    if (!tv.own.owntv.core.CoreBuildInfo.operatorEdition) return ""
    val guide = tv.own.owntv.features.mip.rememberMipGuideStamp()
    val movies = tv.own.owntv.features.mip.rememberMipVodStamp(false)
    val series = tv.own.owntv.features.mip.rememberMipVodStamp(true)
    return listOfNotNull(guide, movies, series).joinToString(separator = "\n", prefix = "\n")
}
/** The choices for «сколько дней хранить телепрограмму» (owner 3.12): days → label; 0 = as the provider's archive. */
private fun pastChoices(): List<Pair<Int, Int>> = listOf(
    3 to tv.own.owntv.core.R.string.guide_past_3,
    tv.own.owntv.core.settings.GuideRetention.PAST_AS_PROVIDER to tv.own.owntv.core.R.string.guide_past_provider,
    7 to tv.own.owntv.core.R.string.guide_past_7,
    14 to tv.own.owntv.core.R.string.guide_past_14,
)
