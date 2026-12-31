// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.extras.portal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.stage.StageMenuItem
import tv.own.owntv.mobile.ui.stage.StageSheetHeader

@Composable
fun PortalResyncSheet(
    source: SourceEntity?,
    onSelectOption: (PortalResyncOption) -> Unit,
    onDismiss: () -> Unit,
    /** The main menu's settings: straight to «which guide», and nothing is deleted from there. */
    startOnGuide: Boolean = false,
    manage: Boolean = true,
) {
    val options = PortalResyncOption.availableFor(source)
    val title = stringResource(R.string.portal_resync_submenu_title)
    val subtitle = source?.name ?: stringResource(R.string.content_all_playlists)

    // Owner 9.12 (п.181): «Удалить плейлист» right in this menu — people did not find it in Settings.
    var confirmDelete by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val deleteScope = androidx.compose.runtime.rememberCoroutineScope()
    val sourceDeleter: tv.own.owntv.core.repository.SourceDeleter = org.koin.compose.koinInject()
    if (confirmDelete && source != null) {
        tv.own.owntv.mobile.ui.screens.settings.StageConfirmSheet(
            title = stringResource(tv.own.owntv.core.R.string.settings_sources_delete_title, source.name),
            text = stringResource(tv.own.owntv.core.R.string.settings_sources_delete_message),
            confirm = stringResource(R.string.common_delete),
            confirmIcon = MobileIcons.Delete,
            danger = true,
            onConfirm = { deleteScope.launch { sourceDeleter.delete(source) }; confirmDelete = false; onDismiss() },
            onDismiss = { confirmDelete = false },
        )
        return
    }
    var confirmClear by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (confirmClear) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val epgRepo: tv.own.owntv.core.repository.EpgRepository = org.koin.compose.koinInject()
        tv.own.owntv.mobile.ui.screens.settings.StageConfirmSheet(
            title = stringResource(tv.own.owntv.core.R.string.guide_clear_all),
            text = stringResource(tv.own.owntv.core.R.string.guide_clear_all_body),
            confirm = stringResource(R.string.common_delete),
            confirmIcon = MobileIcons.Delete,
            danger = true,
            onConfirm = { epgRepo.clearAllGuidesInBackground(ctx); confirmClear = false; onDismiss() },
            onDismiss = { confirmClear = false },
        )
        return
    }
    // Owner 3.12: how many PAST days of the guide the phone keeps — 3 (default), the provider's archive, 7 or 14.
    val settingsRepo: tv.own.owntv.core.settings.SettingsRepository = org.koin.compose.koinInject()
    val pastEpgRepo: tv.own.owntv.core.repository.EpgRepository = org.koin.compose.koinInject()
    val pastDays by settingsRepo.guidePastDays.collectAsState(initial = tv.own.owntv.core.settings.GuideRetention.PAST_DEFAULT_DAYS)
    val pastScope = androidx.compose.runtime.rememberCoroutineScope()
    val pastChoices = listOf(
        3 to tv.own.owntv.core.R.string.guide_past_3,
        tv.own.owntv.core.settings.GuideRetention.PAST_AS_PROVIDER to tv.own.owntv.core.R.string.guide_past_provider,
        7 to tv.own.owntv.core.R.string.guide_past_7,
        14 to tv.own.owntv.core.R.string.guide_past_14,
    )
    val serverGuide by settingsRepo.serverGuideEnabled.collectAsState(initial = false)
    var pastMenu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (pastMenu) {
        val pTitle = stringResource(tv.own.owntv.core.R.string.guide_past_title)
        MobileBottomSheet(onDismissRequest = onDismiss, title = pTitle) {
            StageSheetHeader(title = pTitle, subtitle = stringResource(tv.own.owntv.core.R.string.guide_past_body))
            pastChoices.forEach { (days, label) ->
                StageMenuItem(
                    label = stringResource(label),
                    onClick = {
                        pastScope.launch { settingsRepo.setGuidePastDays(days); pastEpgRepo.applyPastDays() }
                        pastMenu = false
                        onDismiss()
                    },
                    icon = if (pastDays == days) MobileIcons.Check else MobileIcons.Guide,
                )
            }
        }
        return
    }
    var guideMenu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(startOnGuide) }
    if (guideMenu) {
        val gTitle = stringResource(tv.own.owntv.core.R.string.guide_choice_title)
        MobileBottomSheet(onDismissRequest = onDismiss, title = gTitle) {
            StageSheetHeader(title = gTitle, subtitle = subtitle)
            // miptv: only the operator's own guide — no reserve sources, no retention choice (owner 4.12).
            (if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) listOf(GuideChoice.OWN) else GuideChoice.entries).forEach { c ->
                val label = when (c) {
                    GuideChoice.OWN -> stringResource(c.ownLabel(source))
                    GuideChoice.FEED_1, GuideChoice.FEED_2, GuideChoice.FEED_3 -> stringResource(c.labelRes, c.feed)
                    GuideChoice.ALL -> stringResource(c.labelRes)
                }
                StageMenuItem(
                    label = label,
                    onClick = {
                        when (c) {
                            GuideChoice.OWN -> onSelectOption(PortalResyncOption.EPG_ONLY)
                            GuideChoice.ALL -> { onSelectOption(PortalResyncOption.EPG_ONLY); GuideChoice.runFeeds(source, listOf(1, 2, 3)) }
                            else -> GuideChoice.runFeeds(source, listOf(c.feed))
                        }
                        onDismiss()
                    },
                    icon = MobileIcons.Guide,
                )
            }
            if (!tv.own.owntv.core.CoreBuildInfo.operatorEdition) {
            StageMenuItem(
                label = stringResource(tv.own.owntv.core.R.string.guide_past_row, stringResource(pastChoices.first { it.first == pastDays }.second)),
                onClick = { guideMenu = false; pastMenu = true },
                icon = MobileIcons.Guide,
            )
            StageMenuItem(
                label = stringResource(if (serverGuide) tv.own.owntv.core.R.string.guide_server_on else tv.own.owntv.core.R.string.guide_server_off),
                onClick = { pastScope.launch { settingsRepo.setServerGuideEnabled(!serverGuide) } },
                icon = if (serverGuide) MobileIcons.Check else MobileIcons.Guide,
            )
            }
            if (manage) StageMenuItem(
                label = stringResource(tv.own.owntv.core.R.string.guide_clear_all),
                onClick = { guideMenu = false; confirmClear = true },
                icon = MobileIcons.Delete,
            )
        }
        return
    }
    // Owner 26.12 (п.346): «Ежедневное обновление» and its hour, as on TV; the phone had them only in the main menu.
    val dailyFlow = androidx.compose.runtime.remember(settingsRepo) { tv.own.owntv.core.sync.DailyRefresh.observe(settingsRepo) }
    val daily by dailyFlow.collectAsState(initial = tv.own.owntv.core.sync.DailyRefresh.ALL)
    val dailyHour by settingsRepo.dailyRefreshHour.collectAsState(initial = tv.own.owntv.core.sync.WeeklySchedule.DEFAULT_HOUR)
    val hourText = stringResource(tv.own.owntv.core.R.string.daily_hour_value, dailyHour)
    val hasHour = daily != tv.own.owntv.core.sync.DailyRefresh.OFF && daily != tv.own.owntv.core.sync.DailyRefresh.OFFER
    var dailyMenu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    var hourMenu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (hourMenu) {
        val hTitle = stringResource(tv.own.owntv.core.R.string.daily_hour_title)
        MobileBottomSheet(onDismissRequest = onDismiss, title = hTitle) {
            StageSheetHeader(title = hTitle, subtitle = stringResource(tv.own.owntv.core.R.string.daily_hour_hint))
            (tv.own.owntv.core.sync.DailyRefresh.HOURS + dailyHour).distinct().sorted().forEach { hour ->
                StageMenuItem(
                    label = stringResource(tv.own.owntv.core.R.string.daily_hour_value, hour),
                    onClick = { pastScope.launch { settingsRepo.setDailyRefreshHour(hour) }; hourMenu = false },
                    icon = if (hour == dailyHour) MobileIcons.Check else MobileIcons.Refresh,
                )
            }
        }
        return
    }
    if (dailyMenu) {
        val dTitle = stringResource(tv.own.owntv.core.R.string.daily_refresh_title)
        MobileBottomSheet(onDismissRequest = onDismiss, title = dTitle) {
            StageSheetHeader(title = dTitle, subtitle = subtitle)
            tv.own.owntv.core.sync.DailyRefresh.entries.forEach { mode ->
                StageMenuItem(
                    label = stringResource(mode.label),
                    onClick = { pastScope.launch { tv.own.owntv.core.sync.DailyRefresh.set(settingsRepo, mode) }; dailyMenu = false },
                    icon = if (mode == daily) MobileIcons.Check else MobileIcons.Refresh,
                )
            }
            if (hasHour) StageMenuItem(
                label = stringResource(tv.own.owntv.core.R.string.daily_hour_title) + ": " + hourText,
                onClick = { hourMenu = true },
                icon = MobileIcons.Refresh,
            )
        }
        return
    }
    // As on TV (п.144, 345): when the channels and the guide came last, and why the last try failed.
    val sheetContext = androidx.compose.ui.platform.LocalContext.current
    val refresh: tv.own.owntv.core.sync.AutoRefresh = org.koin.compose.koinInject()
    val stampLines by androidx.compose.runtime.produceState(emptyList<String>(), source?.id) {
        value = source?.let { src ->
            runCatching {
                tv.own.owntv.core.sync.SyncStamps.lines(sheetContext, refresh.stampsOf(src), src.type == tv.own.owntv.core.model.SourceType.STALKER, withError = true)
            }.getOrNull()
        }.orEmpty()
    }
    MobileBottomSheet(onDismissRequest = onDismiss, title = title) {
        StageSheetHeader(title = title, subtitle = (listOf(subtitle) + stampLines).joinToString("\n"))
        options.filter { manage || it != PortalResyncOption.CLEAR_GUIDE }.forEach { option ->
            val icon = when (option) {
                PortalResyncOption.ALL -> MobileIcons.Refresh
                PortalResyncOption.CHANNELS_ONLY -> MobileIcons.LiveTv
                PortalResyncOption.EPG_ONLY -> MobileIcons.Guide
                PortalResyncOption.CHANNELS_AND_EPG -> MobileIcons.Refresh
                PortalResyncOption.VOD_ONLY -> MobileIcons.Movie
                PortalResyncOption.CLEAR_GUIDE -> MobileIcons.Delete
            }
            StageMenuItem(
                label = stringResource(option.labelRes),
                onClick = {
                    // «Только телепрограмму» → which guide (owner 13.11)
                    if (option == PortalResyncOption.EPG_ONLY) { guideMenu = true; return@StageMenuItem }
                    if (option == PortalResyncOption.CLEAR_GUIDE) { confirmClear = true; return@StageMenuItem }
                    onSelectOption(option)
                    onDismiss()
                },
                icon = icon,
            )
        }
        StageMenuItem(
            label = stringResource(tv.own.owntv.core.R.string.daily_refresh_title) + if (hasHour) " · $hourText" else "",
            onClick = { dailyMenu = true },
            icon = MobileIcons.Refresh,
        )
        if (source != null && manage && !tv.own.owntv.core.CoreBuildInfo.operatorEdition) {
            StageMenuItem(
                label = stringResource(tv.own.owntv.core.R.string.portal_resync_delete),
                onClick = { confirmDelete = true },
                icon = MobileIcons.Delete,
            )
        }
        if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) {
            val switchOn by settingsRepo.autoRefreshOnStartup.collectAsState(initial = true)
            StageMenuItem(
                label = stringResource(tv.own.owntv.core.R.string.mip_startup_title) + ": " +
                    stringResource(if (switchOn) tv.own.owntv.core.R.string.mip_startup_on else tv.own.owntv.core.R.string.mip_startup_off),
                onClick = { pastScope.launch { settingsRepo.setAutoRefreshOnStartup(!switchOn) } },
                icon = if (switchOn) MobileIcons.Check else MobileIcons.Refresh,
            )
        }
    }
}
