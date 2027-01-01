package tv.own.owntv.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.androidx.compose.koinViewModel
import tv.own.owntv.R
import tv.own.owntv.core.epg.EpgSource
import tv.own.owntv.core.settings.EpgRefresh
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.core.sync.work.EpgSyncState

/**
 * Settings → EPG Sources: standalone XMLTV feeds that fill the guide, independent of playlists.
 * Add (auto-syncs) / Edit / Re-sync / Delete. [startOnAdd] opens the add form immediately (deep-link
 * from the Guide's "Add EPG" button).
 */
@Composable
fun EpgSourcesScreen(onBack: () -> Unit, modifier: Modifier = Modifier, startOnAdd: Boolean = false) {
    val vm: EpgSourcesViewModel = koinViewModel()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val autoRefreshMap by vm.autoRefresh.collectAsStateWithLifecycle()
    val useLogosIds by vm.useLogos.collectAsStateWithLifecycle()
    val deletingIds by vm.deletingIds.collectAsStateWithLifecycle()
    val stalkerCatchupEnabled by vm.stalkerCatchupEnabled.collectAsStateWithLifecycle()
    val builtinOn by vm.builtinEnabled.collectAsStateWithLifecycle()
    // miptv: the operator's guide only, the built-in sources are not shown (owner 31.12).
    val builtinEnabled = builtinOn && !tv.own.owntv.BuildConfig.MIP
    val portalGuide by vm.portalGuide.collectAsStateWithLifecycle()
    val portalExtraGuide by vm.portalExtraGuide.collectAsStateWithLifecycle()
    val builtinStatus by vm.builtinStatus.collectAsStateWithLifecycle()
    val builtinSchedule by vm.builtinSchedule.collectAsStateWithLifecycle()
    val builtinFeeds by vm.builtinFeeds.collectAsStateWithLifecycle()
    val autoRefreshOnStartup by vm.autoRefreshOnStartup.collectAsStateWithLifecycle()
    val backgroundResyncEnabled by vm.backgroundResyncEnabled.collectAsStateWithLifecycle()
    val syncHiddenCategories by vm.syncHiddenCategories.collectAsStateWithLifecycle()
    val backgroundResyncHours by vm.backgroundResyncHours.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<EpgSource?>(null) }
    var adding by remember { mutableStateOf(startOnAdd) }
    var remoteAdding by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<EpgSource?>(null) }
    var confirmClearAll by remember { mutableStateOf(false) }
    val addFocus = remember { FocusRequester() }

    // Per-row focus restore (mirrors ManageSourcesScreen / MoviesScreen): track the row the user is
    // acting on so edit/re-sync/delete returns focus INSIDE the list — same row if it survived, else
    // the nearest neighbour, else the first row, else "Add EPG". Without this the old code always
    // refocused the "Add EPG" button, which is why focus escaped the menu.
    var contextId by remember { mutableStateOf<Long?>(null) }
    var contextIndex by remember { mutableStateOf(-1) }
    val contextFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }

    // Grab focus inside the list (not on "Add EPG") whenever the list view is showing.
    LaunchedEffect(adding, editing, confirmDelete) {
        if (adding || editing != null || confirmDelete != null) return@LaunchedEffect
        kotlinx.coroutines.delay(80)
        val targetId = contextId
        if (targetId != null && sources.any { it.id == targetId }) {
            runCatching { contextFocus.requestFocus() }
        } else if (sources.isNotEmpty()) {
            runCatching { firstRowFocus.requestFocus() }
        } else {
            runCatching { addFocus.requestFocus() }
        }
    }

    // When the deleted row vanishes from `sources`, move focus to the nearest surviving neighbour
    // (same index slot, else new last row) instead of letting it escape the menu.
    LaunchedEffect(sources) {
        val targetId = contextId ?: return@LaunchedEffect
        if (sources.any { it.id == targetId }) return@LaunchedEffect
        withFrameNanos { }
        if (sources.isEmpty()) {
            contextId = null; contextIndex = -1
            runCatching { addFocus.requestFocus() }
            return@LaunchedEffect
        }
        val neighbor = sources.getOrNull(contextIndex.coerceAtLeast(0)) ?: sources.last()
        contextId = neighbor.id
        contextIndex = sources.indexOfFirst { it.id == neighbor.id }
        withFrameNanos { }
        runCatching { contextFocus.requestFocus() }
    }

    // Add / edit form.
    if (adding || editing != null) {
        EpgSourceForm(
            initial = editing,
            initialAutoRefresh = editing?.let { autoRefreshMap[it.id] } ?: EpgRefresh.OFF,
            initialUseLogos = editing?.let { it.id in useLogosIds } ?: false,
            loadPlaylistOptions = { vm.playlistEpgOptions() },
            onSave = { name, url, ua, autoRefresh, useLogos ->
                val e = editing
                if (e == null) vm.add(name, url, ua, autoRefresh, useLogos)
                else { vm.update(e, name, url, ua); vm.setAutoRefresh(e, autoRefresh); vm.setUseLogos(e, useLogos) }
                adding = false; editing = null
            },
            onCancel = { adding = false; editing = null },
            modifier = modifier,
        )
        return
    }

    if (remoteAdding) {
        val remoteState by vm.remoteState.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { vm.startRemoteEpg(tv.own.owntv.core.companion.CompanionLink.DEFAULT_PORT) }
        LaunchedEffect(Unit) {
            vm.remoteEpgConfigs.collect { cfg ->
                val url = cfg.serverUrl
                if (url.isNotBlank()) {
                    val host = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()
                    vm.add(cfg.username.ifBlank { host.ifBlank { url } }, url)
                    remoteAdding = false
                }
            }
        }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.stopRemoteEpg() } }
        val restartRemote = { vm.startRemoteEpg(tv.own.owntv.core.companion.CompanionLink.DEFAULT_PORT) }
        tv.own.owntv.ui.stage.StagePopup(
            onDismiss = { remoteAdding = false },
            title = stringResource(R.string.companion_epg_title),
            body = stringResource(R.string.companion_epg_description),
            width = 820.mpx,
            buttons = {
                when (remoteState) {
                    is tv.own.owntv.core.companion.CompanionServerState.Failed,
                    tv.own.owntv.core.companion.CompanionServerState.Locked ->
                        tv.own.owntv.ui.stage.StageButton(stringResource(R.string.setup_try_again), onClick = restartRemote, height = 56.mpx, textSize = 19)
                    else -> Unit
                }
                tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_cancel), onClick = { remoteAdding = false }, height = 56.mpx, textSize = 19)
            },
        ) {
            tv.own.owntv.ui.components.StageCompanionStatus(remoteState)
        }
    }

    // The guides as rows; the focused one's Re-sync / Edit / Delete in the panel.
    val actionsFocus = remember { FocusRequester() }
    StageFullPage(
        parents = listOf(stringResource(R.string.settings_group_sources)),
        title = stringResource(R.string.settings_epg_sources_title),
        count = "",
        onBack = onBack,
        modifier = modifier,
        toolbar = {
            // miptv (owner 1.01): the operator's guide is built in; nothing is added by hand.
            if (!tv.own.owntv.core.CoreBuildInfo.operatorEdition) {
            tv.own.owntv.ui.stage.StageTool(
                stringResource(R.string.content_epg_add), onClick = { adding = true },
                icon = OwnTVIcon.ADD, boxed = true, modifier = Modifier.focusRequester(addFocus),
            )
            tv.own.owntv.ui.stage.StageTool(
                stringResource(R.string.setup_from_phone), onClick = { remoteAdding = true },
                icon = OwnTVIcon.PHONE, boxed = true,
            )
            }
        },
    ) {
        if (sources.isEmpty()) StageSettingsNote(stringResource(R.string.settings_epg_sources_empty), null)
        sources.forEachIndexed { index, source ->
            // Keyed: Move up / Move down reorder the rows, and the moved guide keeps its panel.
            key(source.id) {
                val syncState by remember(source.id) { vm.observeSync(source.id) }
                    .collectAsStateWithLifecycle(EpgSyncState.Idle)
                EpgRow(
                    source = source,
                    autoRefresh = autoRefreshMap[source.id] ?: EpgRefresh.OFF,
                    counts = { vm.counts(source.id) },
                    syncState = syncState,
                    deleting = source.id in deletingIds,
                    // Bind contextFocus to the acted-on row (restore target), firstRowFocus to row 0.
                    rowFocus = when {
                        source.id == contextId -> contextFocus
                        index == 0 -> firstRowFocus
                        else -> null
                    },
                    actionsFocus = actionsFocus,
                    keepPanel = source.id == contextId,
                    priority = epgSourcePriorityLine(index, sources.size),
                    orderActions = epgSourceOrderActions(sources.size) { up ->
                        contextId = source.id; contextIndex = index; vm.move(source, up)
                    },
                    onFocused = { contextId = source.id; contextIndex = index },
                    onResync = { contextId = source.id; contextIndex = index; vm.resync(source) },
                    onCancelSync = { contextId = source.id; contextIndex = index; vm.cancelSync(source) },
                    onEdit = { contextId = source.id; contextIndex = index; editing = source },
                    onDelete = { contextId = source.id; contextIndex = index; confirmDelete = source },
                )
            }
        }
        // The app's own hidden guides (programme + logos for playlists and portals): one switch, one refresh.
        val ok = stringResource(R.string.common_ok)
        val back = stringResource(R.string.common_back)
        val parent = stringResource(R.string.settings_group_sources)
        val builtinTitle = stringResource(R.string.settings_epg_builtin)
        val builtinDesc = stringResource(R.string.settings_epg_builtin_description)
        val portalTitle = stringResource(R.string.settings_epg_portal_guide)
        val portalDesc = stringResource(R.string.settings_epg_portal_guide_desc)
        StageSettingRow(
            icon = OwnTVIcon.EPG,
            title = portalTitle,
            desc = portalDesc,
            value = SettingValue.Switch(portalGuide),
            onClick = { vm.setPortalGuide(!portalGuide) },
            help = SettingHelp(portalTitle, portalDesc, hints = listOf(ok to stringResource(R.string.settings_key_switch), back to parent)),
        )
        val extraTitle = stringResource(R.string.settings_epg_portal_extra)
        val extraDesc = stringResource(R.string.settings_epg_portal_extra_desc)
        if (!tv.own.owntv.BuildConfig.MIP) StageSettingRow(
            icon = OwnTVIcon.EPG,
            title = extraTitle,
            desc = extraDesc,
            value = SettingValue.Switch(portalExtraGuide),
            onClick = { vm.setPortalExtraGuide(!portalExtraGuide) },
            help = SettingHelp(extraTitle, extraDesc, hints = listOf(ok to stringResource(R.string.settings_key_switch), back to parent)),
        )
        if (!tv.own.owntv.BuildConfig.MIP) StageSettingRow(
            icon = OwnTVIcon.EPG,
            title = builtinTitle,
            desc = builtinDesc,
            value = SettingValue.Switch(builtinEnabled),
            onClick = { vm.setBuiltinEnabled(!builtinEnabled) },
            help = SettingHelp(builtinTitle, builtinDesc, hints = listOf(ok to stringResource(R.string.settings_key_switch), back to parent)),
        )
        StageSettingRow(
            icon = OwnTVIcon.REFRESH,
            title = stringResource(R.string.settings_epg_stalker_catchup),
            desc = stringResource(R.string.settings_epg_stalker_catchup_desc),
            value = SettingValue.Switch(stalkerCatchupEnabled),
            onClick = { vm.setStalkerCatchupEnabled(!stalkerCatchupEnabled) },
        )
        val startupRefreshTitle = stringResource(R.string.settings_epg_startup_refresh)
        val startupRefreshDesc = stringResource(R.string.settings_epg_startup_refresh_desc)
        StageSettingRow(
            icon = OwnTVIcon.REFRESH,
            title = startupRefreshTitle,
            desc = startupRefreshDesc,
            value = SettingValue.Switch(autoRefreshOnStartup),
            onClick = { vm.setAutoRefreshOnStartup(!autoRefreshOnStartup) },
            help = SettingHelp(startupRefreshTitle, startupRefreshDesc, hints = listOf(ok to stringResource(R.string.settings_key_switch), back to parent)),
        )
        val bgResyncTitle = stringResource(R.string.settings_epg_background_resync)
        val bgResyncDesc = stringResource(R.string.settings_epg_background_resync_desc)
        StageSettingRow(
            icon = OwnTVIcon.REFRESH,
            title = bgResyncTitle,
            desc = bgResyncDesc,
            value = SettingValue.Switch(backgroundResyncEnabled),
            onClick = { vm.setBackgroundResyncEnabled(!backgroundResyncEnabled) },
            help = SettingHelp(bgResyncTitle, bgResyncDesc, hints = listOf(ok to stringResource(R.string.settings_key_switch), back to parent)),
        )
        val hiddenTitle = stringResource(R.string.settings_sync_hidden_categories)
        val hiddenDesc = stringResource(R.string.settings_sync_hidden_categories_desc)
        StageSettingRow(
            icon = OwnTVIcon.REFRESH,
            title = hiddenTitle,
            desc = hiddenDesc,
            value = SettingValue.Switch(syncHiddenCategories),
            onClick = { vm.setSyncHiddenCategories(!syncHiddenCategories) },
            help = SettingHelp(hiddenTitle, hiddenDesc, hints = listOf(ok to stringResource(R.string.settings_key_switch), back to parent)),
        )
        if (backgroundResyncEnabled) {
            val thresholdTitle = stringResource(R.string.settings_epg_background_resync_threshold)
            val thresholdText = when (backgroundResyncHours) {
                12 -> stringResource(R.string.settings_epg_background_resync_12h)
                48 -> stringResource(R.string.settings_epg_background_resync_48h)
                72 -> stringResource(R.string.settings_epg_background_resync_72h)
                else -> stringResource(R.string.settings_epg_background_resync_24h)
            }
            StageSettingRow(
                icon = OwnTVIcon.REFRESH,
                title = thresholdTitle,
                desc = null,
                value = SettingValue.Choice(thresholdText),
                onClick = { vm.cycleBackgroundResyncHours() },
                help = SettingHelp(thresholdTitle, bgResyncDesc, hints = listOf(ok to thresholdTitle, back to parent)),
            )
        }
        if (builtinEnabled) {
            val scheduleTitle = stringResource(R.string.settings_epg_builtin_schedule)
            StageSettingRow(
                icon = OwnTVIcon.REFRESH,
                title = scheduleTitle,
                desc = null,
                value = SettingValue.Choice(
                    stringResource(
                        when (builtinSchedule) {
                            tv.own.owntv.core.sync.BuiltinGuide.Schedule.WEEKLY -> R.string.settings_epg_builtin_schedule_weekly
                            tv.own.owntv.core.sync.BuiltinGuide.Schedule.DAILY -> R.string.settings_epg_builtin_schedule_daily
                            tv.own.owntv.core.sync.BuiltinGuide.Schedule.MANUAL_ONLY -> R.string.settings_epg_builtin_schedule_manual
                        },
                    ),
                ),
                onClick = { vm.cycleBuiltinSchedule() },
                help = SettingHelp(scheduleTitle, builtinDesc, hints = listOf(ok to scheduleTitle, back to parent)),
            )
            val refreshTitle = stringResource(R.string.settings_epg_builtin_refresh)
            StageSettingRow(
                icon = OwnTVIcon.REFRESH,
                title = refreshTitle,
                desc = null,
                value = SettingValue.Opens(null),
                onClick = { vm.refreshBuiltin() },
                help = SettingHelp(refreshTitle, builtinDesc, hints = listOf(ok to refreshTitle, back to parent)),
            )
            builtinFeeds.forEach { feed ->
                val feedTitle = stringResource(R.string.settings_epg_builtin_feed, feed.number)
                val status = stringResource(
                    when {
                        feed.syncing -> R.string.settings_epg_builtin_feed_syncing
                        feed.failed -> R.string.settings_epg_builtin_feed_failed
                        else -> R.string.settings_epg_builtin_feed_channels
                    },
                    feed.channels,
                )
                // Feed 1 refreshes on OK; feeds 2 and 3 are switches (playlists only, off by default).
                val extra = feed.number > 1
                StageSettingRow(
                    icon = OwnTVIcon.REFRESH,
                    title = feedTitle,
                    desc = if (extra && !feed.enabled) stringResource(R.string.settings_epg_builtin_feed_extra_desc) else status,
                    value = if (extra) SettingValue.Switch(feed.enabled) else SettingValue.Opens(null),
                    onClick = { if (extra) vm.setBuiltinFeedEnabled(feed, !feed.enabled) else vm.refreshBuiltinFeed(feed.id) },
                    help = SettingHelp(feedTitle, builtinDesc, hints = listOf(ok to feedTitle, back to parent)),
                )
            }
            val at = builtinStatus.lastSyncAt
            val statusText = when {
                builtinStatus.syncing -> stringResource(R.string.settings_epg_builtin_syncing)
                builtinStatus.failed -> stringResource(R.string.settings_epg_builtin_failed)
                at != null -> stringResource(
                    R.string.settings_epg_builtin_done,
                    android.text.format.DateUtils.formatDateTime(
                        androidx.compose.ui.platform.LocalContext.current, at,
                        android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_SHOW_DATE,
                    ),
                )
                else -> null
            }
            if (statusText != null) StageSettingsNote(statusText, null)
        }
        // Owner 16.11: start the guide over — every programme goes, own guides load again on entry.
        val clearTitle = stringResource(tv.own.owntv.core.R.string.guide_clear_all)
        StageSettingRow(
            icon = OwnTVIcon.TRASH,
            title = clearTitle,
            desc = stringResource(tv.own.owntv.core.R.string.guide_clear_all_body),
            value = SettingValue.Opens(null),
            onClick = { confirmClearAll = true },
        )
    }

    if (confirmClearAll) {
        val cleared = stringResource(tv.own.owntv.core.R.string.guide_cleared)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        ConfirmDialog(
            title = stringResource(tv.own.owntv.core.R.string.guide_clear_all),
            message = stringResource(tv.own.owntv.core.R.string.guide_clear_all_body),
            onConfirm = {
                confirmClearAll = false
                vm.clearAllGuides { android.widget.Toast.makeText(ctx, cleared, android.widget.Toast.LENGTH_LONG).show() }
            },
            onDismiss = { confirmClearAll = false },
        )
    }

    confirmDelete?.let { s ->
        ConfirmDialog(
            title = stringResource(R.string.settings_epg_sources_delete_title, s.name),
            message = stringResource(R.string.settings_epg_sources_delete_message),
            onConfirm = { vm.delete(s); confirmDelete = null },
            onDismiss = { confirmDelete = null },
        )
    }
}
