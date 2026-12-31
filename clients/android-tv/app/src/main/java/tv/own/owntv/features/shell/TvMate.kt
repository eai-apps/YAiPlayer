package tv.own.owntv.features.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yai.shells.mate.MateEntry
import app.yai.shells.mate.MateLevel
import app.yai.shells.mate.MateQuick
import app.yai.shells.mate.MateShell
import app.yai.shells.mate.R as MateR
import app.yai.shells.vizo.FogMode
import app.yai.shells.vizo.LocalShellModes
import app.yai.shells.vizo.R as VizoR
import app.yai.shells.vizo.VizoIcon
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.R
import tv.own.owntv.core.CoreBuildInfo
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sync.QuickActionsSync
import tv.own.owntv.core.nav.MainSection
import tv.own.owntv.features.shell.components.SettingsGroup
import tv.own.owntv.features.shell.components.ShellSettingsPage

/** Where Mate's rows lead; the shell owns every one of these places. */
internal class TvMateActions(
    val open: (MainSection) -> Unit,
    val playlists: () -> Unit,
    val resume: () -> Unit,
    val radio: () -> Unit,
    val resync: () -> Unit,
    val profiles: () -> Unit,
    val settingsPage: (ShellSettingsPage) -> Unit,
    val settingsGroup: (SettingsGroup) -> Unit,
    val addSource: () -> Unit,
)

/**
 * What the app puts on Mate's sliding panels (owner 26.12, п.357–363). The panels themselves live in `shells/mate`,
 * which knows nothing of this app, so that Slyx can take them.
 */
@Composable
internal fun rememberTvMateShell(
    playlist: String,
    profile: String,
    source: SourceEntity?,
    profileId: Long,
    sections: Collection<MainSection>,
    canContinue: Boolean,
    actions: TvMateActions,
): MateShell {
    val modes = LocalShellModes.current
    val settings: SettingsRepository = koinInject()
    val sync: QuickActionsSync = koinInject()
    val scope = rememberCoroutineScope()
    val fastFlow = remember(profileId) { if (profileId >= 0L) settings.quickStart(profileId) else flowOf(false) }
    val fast by fastFlow.collectAsStateWithLifecycle(false)
    val portal = source?.type == SourceType.STALKER
    val operator = tv.own.owntv.features.mip.rememberMipExtras()

    val on = stringResource(VizoR.string.shell_on)
    val off = stringResource(VizoR.string.shell_off)
    val films = stringResource(MateR.string.mate_movies)
    val series = stringResource(MateR.string.mate_series)
    val radio = stringResource(VizoR.string.vizo_radio)

    val library = buildList {
        if (portal && MainSection.MOVIES in sections) add(MateEntry("films", films, VizoIcon.FILM, opens = true) { actions.open(MainSection.MOVIES) })
        if (portal && MainSection.SERIES in sections) add(MateEntry("series", series, VizoIcon.SERIES, opens = true) { actions.open(MainSection.SERIES) })
        if (modes.radioShown) add(MateEntry("radio", radio, VizoIcon.RADIO, opens = true, onClick = actions.radio))
    }

    val menu = buildList {
        add(MateEntry("search", stringResource(VizoR.string.vizo_search), VizoIcon.SEARCH) { actions.open(MainSection.SEARCH) })
        if (canContinue) add(MateEntry("continue", stringResource(VizoR.string.vizo_continue), VizoIcon.PLAY, onClick = actions.resume))
        add(MateEntry("live", stringResource(MateR.string.mate_live), VizoIcon.TV, selected = true) { modes.mateLevel = MateLevel.CHANNELS })
        add(MateEntry("guide", stringResource(VizoR.string.vizo_guide), VizoIcon.GUIDE) { actions.open(MainSection.EPG) })
        if (MainSection.MOVIES in sections) add(MateEntry("films", films, VizoIcon.FILM) { actions.open(MainSection.MOVIES) })
        if (MainSection.SERIES in sections) add(MateEntry("series", series, VizoIcon.SERIES) { actions.open(MainSection.SERIES) })
        // In sight without scrolling: the sections below are opened less often.
        add(MateEntry("settings", stringResource(VizoR.string.vizo_settings), VizoIcon.SETTINGS, opens = true) { modes.mateLevel = MateLevel.SETTINGS })
        if (MainSection.SPORTS in sections) add(MateEntry("sport", stringResource(VizoR.string.vizo_sport), VizoIcon.SPORT) { actions.open(MainSection.SPORTS) })
        add(MateEntry("favorites", stringResource(VizoR.string.vizo_favorites), VizoIcon.HEART) { actions.open(MainSection.FAVORITES) })
        add(MateEntry("recordings", stringResource(MateR.string.mate_downloads), VizoIcon.DOWNLOAD) { actions.open(MainSection.DOWNLOADS) })
        if (modes.radioShown) add(MateEntry("radio", radio, VizoIcon.RADIO, onClick = actions.radio))
        operator?.menu?.forEachIndexed { i, e -> add(MateEntry("operator_$i", e.title, e.icon, onClick = e.onClick)) }
        add(MateEntry("profile", stringResource(VizoR.string.vizo_account), VizoIcon.USER, onClick = actions.profiles))
    }

    @Composable
    fun group(group: SettingsGroup, icon: VizoIcon) =
        MateEntry("group_${group.name}", stringResource(group.titleRes), icon, opens = true) { actions.settingsGroup(group) }
    val rows = buildList {
        add(MateEntry("h_look", stringResource(VizoR.string.shell_appearance), heading = true))
        add(MateEntry("theme", stringResource(R.string.settings_theme), VizoIcon.PALETTE, stringResource(modes.selected.title), onClick = modes::openAppearance))
        add(MateEntry("fog", stringResource(VizoR.string.shell_fog), VizoIcon.FOG, stringResource(modes.fogLabel), onClick = modes::nextFog))
        add(MateEntry("frames", stringResource(VizoR.string.shell_frames), VizoIcon.FRAME, if (modes.frames) on else off, onClick = modes::toggleFrames))
        if (modes.radioAllowed) add(MateEntry("radio", stringResource(VizoR.string.vizo_radio_in_themes), VizoIcon.RADIO, if (modes.radioInThemes) on else off, onClick = modes::toggleRadio))
        add(MateEntry("h_sources", stringResource(VizoR.string.vizo_sources), heading = true))
        if (operator == null) add(MateEntry("add", stringResource(VizoR.string.vizo_add), VizoIcon.PLUS, opens = true, onClick = actions.addSource))
        if (operator == null) add(MateEntry("playlists", stringResource(VizoR.string.vizo_playlists), VizoIcon.PLAYLIST, opens = true) { actions.settingsPage(ShellSettingsPage.SOURCES) })
        add(MateEntry("epg", stringResource(VizoR.string.vizo_epg), VizoIcon.GUIDE, opens = true) { actions.settingsPage(ShellSettingsPage.GUIDE) })
        if (source != null) add(MateEntry("sync", stringResource(VizoR.string.vizo_sync), VizoIcon.SYNC, onClick = actions.resync))
        add(MateEntry("h_player", stringResource(MateR.string.mate_playback), heading = true))
        add(group(SettingsGroup.PLAYER, VizoIcon.PLAY))
        add(group(SettingsGroup.PICTURE, VizoIcon.TV))
        add(group(SettingsGroup.SOUND, VizoIcon.SOUND))
        add(group(SettingsGroup.LIVE, VizoIcon.LIVE))
        add(group(SettingsGroup.WATCHING, VizoIcon.DOWNLOAD))
        add(MateEntry("h_app", stringResource(SettingsGroup.APP.titleRes), heading = true))
        add(MateEntry("remote", stringResource(VizoR.string.vizo_remote), VizoIcon.REMOTE, opens = true) { actions.settingsPage(ShellSettingsPage.REMOTE) })
        add(MateEntry("keys", stringResource(MateR.string.mate_controls), VizoIcon.REMOTE, opens = true) { actions.settingsPage(ShellSettingsPage.SHORTCUTS) })
        add(MateEntry("parental", stringResource(MateR.string.mate_parental), VizoIcon.LOCK, opens = true) { actions.settingsGroup(SettingsGroup.PROFILE) })
        if (modes.canCheckUpdates) add(MateEntry("updates", stringResource(VizoR.string.shell_check_updates), VizoIcon.UPDATE, onClick = modes::checkUpdates))
        add(MateEntry("all", stringResource(VizoR.string.vizo_full_settings), VizoIcon.SETTINGS, opens = true) { actions.settingsGroup(SettingsGroup.QUICK) })
        operator?.settings?.forEachIndexed { i, e -> add(MateEntry("operator_$i", e.title, e.icon, onClick = e.onClick)) }
    }

    val quick = buildList {
        if (source != null) {
            add(MateQuick(VizoIcon.PLAYLIST, stringResource(if (portal) R.string.quick_refresh_portal else R.string.quick_refresh_playlist)) { sync.refreshChannelsOnly(source) })
            add(MateQuick(VizoIcon.GUIDE, stringResource(R.string.quick_refresh_epg)) { sync.refreshEpg(source) })
            add(MateQuick(VizoIcon.SYNC, stringResource(R.string.portal_resync_all)) { sync.refreshAll(source) })
        }
        if (profileId >= 0L) add(MateQuick(VizoIcon.BOLT, stringResource(if (fast) R.string.quick_start_on else R.string.quick_start_off), fast) {
            scope.launch { settings.setQuickStart(profileId, !fast) }
        })
        add(MateQuick(VizoIcon.FOG, stringResource(VizoR.string.shell_fog), modes.fog) { modes.pickFog(if (modes.fog) FogMode.OFF else FogMode.SILENT) })
    }

    return MateShell(playlist, actions.playlists, CoreBuildInfo.displayVersion, profile, library, menu, rows, quick)
}
