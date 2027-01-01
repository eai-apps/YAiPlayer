// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.features.mip

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.core.mip.MipService
import tv.own.owntv.core.mip.firstLoadNotice
import tv.own.owntv.core.mip.logoutFlow
import tv.own.owntv.core.nav.MainSection
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.stageText

/**
 * miptv's «Что смотрим?» (owner 28.11) in place of YAiPlayer's «Кто смотрит?»: no account, no guest — the
 * operator's playlist, the Stalker portal and its video club, the radio, and «Выход». The playlist and the
 * portal are separate profiles, so their channels are never one mixed list.
 */
@Composable
fun MipChooser(onEnter: (profileId: Long, section: MainSection?) -> Unit, modifier: Modifier = Modifier) {
    val mip: MipService = koinInject()
    val profiles: tv.own.owntv.core.profile.ProfileManager = koinInject()
    val profileDao: tv.own.owntv.core.database.dao.ProfileDao = koinInject()
    val all by profileDao.observeAll().collectAsStateWithLifecycle(emptyList())
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var showRadio by remember { mutableStateOf(false) }
    if (showRadio) {
        tv.own.owntv.features.radio.RadioFeature.Screen(onBack = { showRadio = false })
        return
    }
    // Owner 1.01: «Настройки» instead of «Сообщение оператору», which is inside now.
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        tv.own.owntv.features.profiles.GateSettings(
            profiles = all, current = all.firstOrNull { it.id == mip.playlistProfileId } ?: all.firstOrNull(), guestId = -1L,
            onBack = { showSettings = false },
        )
        return
    }
    var showLibrary by remember { mutableStateOf(false) }
    val settings: tv.own.owntv.core.settings.SettingsRepository = koinInject()
    val lastId by settings.activeProfileId.collectAsStateWithLifecycle(initialValue = -1L)
    val session by mip.session.collectAsStateWithLifecycle()
    val playlistId = mip.playlistProfileId.takeIf { id -> all.any { it.id == id } }
    val portalId = mip.portalProfileId.takeIf { id -> all.any { it.id == id } }
    // «Продолжить» (owner 28.11): the last profile straight into its last channel; the remote lands on it first.
    val resumeId = lastId.takeIf { it >= 0 && (it == playlistId || it == portalId) }
    val first = remember { FocusRequester() }
    val resumeFocus = remember { FocusRequester() }
    LaunchedEffect(playlistId, portalId, resumeId != null) {
        kotlinx.coroutines.delay(60)
        runCatching { (if (resumeId != null) resumeFocus else first).requestFocus() }
    }

    fun enter(id: Long, section: MainSection? = null, resume: Boolean = false) = scope.launch {
        if (resume) tv.own.owntv.core.settings.ResumeRequest.request() else tv.own.owntv.core.settings.ResumeRequest.consume()
        profiles.switchTo(id)
        mip.enteredInBackground(id)
        onEnter(id, section)
        mip.firstLoadNotice(ctx, id)
    }

    Box(modifier.fillMaxSize().background(tv.own.owntv.ui.theme.LocalStagePalette.current.page), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MipLockup(markSize = 56, stacked = false)
            Spacer(Modifier.height(24.dp))
            Text(stringResource(CoreR.string.mip_choose_title), style = stageText(54, 700), color = StageColors.Text)
            // Owner 28.11: which login is in use now, in the middle, in the brand colour.
            session?.login?.takeIf { it.isNotBlank() }?.let { login ->
                Spacer(Modifier.height(14.dp))
                Text(
                    stringResource(CoreR.string.mip_signed_in_as, login),
                    style = stageText(26, 800),
                    color = androidx.compose.ui.graphics.Color(0xFFFFB86B),
                    modifier = Modifier
                        .background(androidx.compose.ui.graphics.Color(0x33FF3D9A), androidx.compose.foundation.shape.RoundedCornerShape(50))
                        .padding(horizontal = 22.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.height(36.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                var firstUsed = false
                fun focus(): Modifier = if (!firstUsed) { firstUsed = true; Modifier.focusRequester(first) } else Modifier
                if (playlistId != null) Tile(stringResource(CoreR.string.mip_source_playlist), OwnTVIcon.PLAYLIST, focus()) { enter(playlistId) }
                if (portalId != null) {
                    Tile(stringResource(CoreR.string.mip_source_portal), OwnTVIcon.LIVE_TV, focus()) { enter(portalId) }
                    Tile(stringResource(CoreR.string.mip_videoclub), OwnTVIcon.MOVIES) { showLibrary = true }
                }
                if (resumeId != null) {
                    Tile(stringResource(CoreR.string.gate_continue), OwnTVIcon.PLAY, Modifier.focusRequester(resumeFocus), yellow = true) { enter(resumeId, resume = true) }
                }
                if (tv.own.owntv.features.radio.RadioFeature.AVAILABLE) {
                    Tile(tv.own.owntv.features.radio.RadioFeature.label(), OwnTVIcon.EQ, focus()) { showRadio = true }
                }
                Tile(stringResource(CoreR.string.gate_settings), OwnTVIcon.SETTINGS, focus()) { showSettings = true }
            }
        }
        // Owner 29.11: «Выход» is a small button in the bottom-right corner, like «Проверить обновления» at the top.
        tv.own.owntv.ui.stage.StageButton(
            text = stringResource(CoreR.string.mip_logout),
            onClick = { scope.launch { mip.logoutFlow(ctx) } },
            height = 46.dp,
            textSize = 17,
            modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 40.dp, end = 48.dp),
        )
        // Owner 29.11: a QR code to download the phone app (beta build -> beta APK, main build -> main APK).
        MipPhoneQr(Modifier.align(Alignment.TopStart).padding(top = 28.dp, start = 40.dp))
        tv.own.owntv.features.profiles.GateVersionCorner(Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 48.dp))
        if (tv.own.owntv.BuildConfig.BETA) MipBetaBadge(Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp))
    }
    if (showLibrary && portalId != null) {
        VideoClubPopup(
            onFilms = { showLibrary = false; enter(portalId, MainSection.MOVIES) },
            onSeries = { showLibrary = false; enter(portalId, MainSection.SERIES) },
            onDismiss = { showLibrary = false },
        )
    }
}

/** «Видеоклуб» (owner 1.01): films, series, and fetching what is new on the portal. */
@Composable
private fun VideoClubPopup(onFilms: () -> Unit, onSeries: () -> Unit, onDismiss: () -> Unit) {
    val mip: MipService = koinInject()
    val sources: tv.own.owntv.core.database.dao.SourceDao = koinInject()
    val quick: tv.own.owntv.core.sync.QuickActionsSync = koinInject()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { first.requestFocus() } }
    val updated by androidx.compose.runtime.produceState<Long?>(null) { value = runCatching { mip.libraryUpdatedAt(mip.portalProfileId) }.getOrNull() }
    tv.own.owntv.ui.stage.StagePopup(onDismiss = onDismiss, title = stringResource(CoreR.string.mip_videoclub)) {
        tv.own.owntv.ui.stage.StagePopupOption(
            title = stringResource(CoreR.string.common_nav_movies), onClick = onFilms, modifier = Modifier.focusRequester(first),
            leading = { tv.own.owntv.ui.stage.StagePopupIcon(OwnTVIcon.MOVIES) },
        )
        tv.own.owntv.ui.stage.StagePopupOption(
            title = stringResource(CoreR.string.common_nav_series), onClick = onSeries,
            leading = { tv.own.owntv.ui.stage.StagePopupIcon(OwnTVIcon.SERIES) },
        )
        tv.own.owntv.ui.stage.StagePopupOption(
            title = stringResource(CoreR.string.mip_library_refresh),
            subtitle = updated?.let {
                stringResource(CoreR.string.mip_movies_updated, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(it)))
            } ?: stringResource(CoreR.string.mip_library_refresh_sub),
            onClick = {
                // The whole portal: only a full pass moves the date shown above.
                scope.launch { runCatching { sources.getById(mip.portalSourceId) }.getOrNull()?.let(quick::refreshPlaylist) }
                onDismiss()
            },
            leading = { tv.own.owntv.ui.stage.StagePopupIcon(OwnTVIcon.REFRESH) },
        )
    }
}

@Composable
private fun Tile(label: String, icon: OwnTVIcon, modifier: Modifier = Modifier, yellow: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        tv.own.owntv.ui.stage.StageSurface(
            onClick = onClick,
            radius = 24.dp,
            modifier = modifier.size(150.dp),
            focusStyle = tv.own.owntv.ui.stage.StageFocus.FX,
            contentAlignment = Alignment.Center,
        ) { _ ->
            Box(
                modifier = Modifier.size(116.dp).clip(CircleShape)
                    .background(if (yellow) androidx.compose.ui.graphics.Color(0xFFFFC83D) else StageColors.Ink.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                OwnTVIcon(icon, tint = if (yellow) androidx.compose.ui.graphics.Color(0xFF1A1030) else StageColors.Text, modifier = Modifier.size(46.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(label, style = stageText(28, 600), color = StageColors.Muted)
    }
}

@Composable
private fun MipPhoneQr(modifier: Modifier = Modifier) {
    val url = if (tv.own.owntv.BuildConfig.BETA) "https://github.com/mlist-bid/miptv/releases/download/mip-beta/miptv-Mobile-beta.apk"
        else "https://github.com/mlist-bid/miptv/releases/download/mip-release/miptv-Mobile.apk"
    val qr = remember(url) { tv.own.owntv.core.companion.CompanionLink.renderQr(url, 360) }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    Row(
        modifier
            .widthIn(max = 340.dp)
            .clip(shape)
            .background(Color(0x1FFFFFFF))
            .border(1.dp, Color(0x33FFFFFF), shape)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (qr != null) androidx.compose.foundation.Image(
            bitmap = qr.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(96.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(CoreR.string.mip_phone_qr), style = stageText(20, 800), color = StageColors.Text)
            Text(stringResource(CoreR.string.mip_phone_qr_sub), style = stageText(14, 500), color = StageColors.Muted)
        }
    }
}
