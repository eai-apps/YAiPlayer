// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.mobile.ui.mip

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.core.mip.MipService
import tv.own.owntv.core.mip.firstLoadNotice
import tv.own.owntv.core.mip.logoutFlow
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.stageText

/** What the person picked on «Что смотрим?»: the profile, and the video club opens on Movies. */
enum class MipPick { PLAYLIST, PORTAL, VIDEOCLUB, SERIES }

/**
 * miptv's «Что смотрим?» (owner 28.11) in place of YAiPlayer's «Кто смотрит?»: no account, no guest — the
 * operator's playlist, the Stalker portal and its video club, the radio, and «Выход».
 */
@Composable
fun MipChooser(onEnter: (profileId: Long, pick: MipPick) -> Unit, modifier: Modifier = Modifier) {
    val mip: MipService = koinInject()
    val profiles: tv.own.owntv.core.profile.ProfileManager = koinInject()
    val profileDao: tv.own.owntv.core.database.dao.ProfileDao = koinInject()
    val all by profileDao.observeAll().collectAsStateWithLifecycle(emptyList())
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalStagePalette.current
    var showRadio by remember { mutableStateOf(false) }
    if (showRadio) {
        tv.own.owntv.extras.radio.RadioFeature.Screen(onBack = { showRadio = false })
        return
    }
    // Remote for the TV box (found in miptv, YAiPlayer item 178): a tile after the radio, as on YAiPlayer's profile screen.
    var showRemote by remember { mutableStateOf(false) }
    if (showRemote) {
        tv.own.owntv.extras.remote.RemoteHubScreen(onBack = { showRemote = false })
        return
    }
    // Owner 1.01: «Настройки» instead of «Сообщение оператору», which is inside now.
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        tv.own.owntv.mobile.ui.profiles.GateSettings(
            profiles = all, current = all.firstOrNull { it.id == mip.playlistProfileId } ?: all.firstOrNull(), guestId = -1L,
            onBack = { showSettings = false },
        )
        return
    }
    var showLibrary by remember { mutableStateOf(false) }
    val sources: tv.own.owntv.core.database.dao.SourceDao = koinInject()
    val quick: tv.own.owntv.core.sync.QuickActionsSync = koinInject()
    val settings: tv.own.owntv.core.settings.SettingsRepository = koinInject()
    val lastId by settings.activeProfileId.collectAsStateWithLifecycle(initialValue = -1L)
    val session by mip.session.collectAsStateWithLifecycle()
    val playlistId = mip.playlistProfileId.takeIf { id -> all.any { it.id == id } }
    val portalId = mip.portalProfileId.takeIf { id -> all.any { it.id == id } }

    val resumeId = lastId.takeIf { it >= 0 && (it == playlistId || it == portalId) }
    fun enter(id: Long, pick: MipPick, resume: Boolean = false) = scope.launch {
        if (resume) tv.own.owntv.core.settings.ResumeRequest.request() else tv.own.owntv.core.settings.ResumeRequest.consume()
        profiles.switchTo(id)
        mip.enteredInBackground(id)
        onEnter(id, pick)
        mip.firstLoadNotice(ctx, id)
    }

    Column(
        modifier.fillMaxSize().background(palette.page).statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 28.dp, end = 28.dp, top = 16.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        tv.own.owntv.mobile.ui.profiles.GateVersionLine(Modifier.align(Alignment.End).padding(bottom = 18.dp))
        MipLockup(markSize = 44, stacked = false)
        if (tv.own.owntv.mobile.BuildConfig.BETA) MipBetaBadge(Modifier.padding(top = 14.dp))
        Text(stringResource(CoreR.string.mip_choose_title), style = stageText(28f, 800), color = palette.text, modifier = Modifier.padding(top = 36.dp, bottom = 12.dp))
        // Owner 28.11: which login is in use now, in the brand colour.
        session?.login?.takeIf { it.isNotBlank() }?.let { login ->
            Text(
                stringResource(CoreR.string.mip_signed_in_as, login),
                style = stageText(16f, 800),
                color = androidx.compose.ui.graphics.Color(0xFFFFB86B),
                modifier = Modifier.background(androidx.compose.ui.graphics.Color(0x33FF3D9A), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 5.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (playlistId != null) PickRow(stringResource(CoreR.string.mip_source_playlist), MobileIcons.PlaylistPlay) { enter(playlistId, MipPick.PLAYLIST) }
            if (portalId != null) {
                PickRow(stringResource(CoreR.string.mip_source_portal), MobileIcons.LiveTv) { enter(portalId, MipPick.PORTAL) }
                PickRow(stringResource(CoreR.string.mip_videoclub), MobileIcons.Movie) { showLibrary = true }
            }
            if (resumeId != null) {
                PickRow(stringResource(CoreR.string.gate_continue), MobileIcons.PlayArrow, yellow = true) {
                    enter(resumeId, if (resumeId == playlistId) MipPick.PLAYLIST else MipPick.PORTAL, resume = true)
                }
            }
            if (tv.own.owntv.extras.radio.RadioFeature.AVAILABLE) PickRow(tv.own.owntv.extras.radio.RadioFeature.label(), MobileIcons.MusicNote) { showRadio = true }
            PickRow(stringResource(tv.own.owntv.core.R.string.remote_tile), MobileIcons.Tv) { showRemote = true }
            Spacer(Modifier.height(8.dp))
            PickRow(stringResource(CoreR.string.gate_settings), MobileIcons.Settings) { showSettings = true }
            PickRow(stringResource(CoreR.string.mip_logout), MobileIcons.Close) { scope.launch { mip.logoutFlow(ctx) } }
        }
    }
    // «Видеоклуб» (owner 1.01): films, series, and fetching what is new on the portal.
    if (showLibrary && portalId != null) {
        tv.own.owntv.mobile.ui.screens.settings.SettingsChoiceSheet(
            title = stringResource(CoreR.string.mip_videoclub),
            choices = listOf(
                tv.own.owntv.mobile.ui.screens.settings.SettingsChoice(1, stringResource(CoreR.string.common_nav_movies)),
                tv.own.owntv.mobile.ui.screens.settings.SettingsChoice(2, stringResource(CoreR.string.common_nav_series)),
                tv.own.owntv.mobile.ui.screens.settings.SettingsChoice(3, stringResource(CoreR.string.mip_library_refresh), stringResource(CoreR.string.mip_library_refresh_sub)),
            ),
            selected = 0,
            onSelect = {
                when (it) {
                    1 -> enter(portalId, MipPick.VIDEOCLUB)
                    2 -> enter(portalId, MipPick.SERIES)
                    // The whole portal: only a full pass moves the «updated» date.
                    else -> scope.launch { runCatching { sources.getById(mip.portalSourceId) }.getOrNull()?.let(quick::refreshPlaylist) }
                }
            },
            onDismiss = { showLibrary = false },
        )
    }
}

@Composable
private fun PickRow(label: String, icon: ImageVector, yellow: Boolean = false, onClick: () -> Unit) {
    val palette = LocalStagePalette.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(palette.text.copy(alpha = 0.07f)).clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val yellowFill = androidx.compose.ui.graphics.Color(0xFFFFC83D)
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(if (yellow) yellowFill else palette.text.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            tv.own.owntv.mobile.ui.stage.StageIcon(icon, 24.dp, if (yellow) androidx.compose.ui.graphics.Color(0xFF1A1030) else palette.text)
        }
        Text(label, style = stageText(18f, 700), color = palette.text)
    }
}
