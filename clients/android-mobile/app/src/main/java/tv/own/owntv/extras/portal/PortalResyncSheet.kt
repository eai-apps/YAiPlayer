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
            GuideChoice.entries.forEach { c ->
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
            if (manage) StageMenuItem(
                label = stringResource(tv.own.owntv.core.R.string.guide_clear_all),
                onClick = { guideMenu = false; confirmClear = true },
                icon = MobileIcons.Delete,
            )
        }
        return
    }
    MobileBottomSheet(onDismissRequest = onDismiss, title = title) {
        StageSheetHeader(title = title, subtitle = subtitle)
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
        if (source != null && manage) {
            StageMenuItem(
                label = stringResource(tv.own.owntv.core.R.string.portal_resync_delete),
                onClick = { confirmDelete = true },
                icon = MobileIcons.Delete,
            )
        }
    }
}
