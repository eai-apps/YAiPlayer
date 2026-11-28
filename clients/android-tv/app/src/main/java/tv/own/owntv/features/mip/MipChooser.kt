// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.features.mip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
    val playlistId = mip.playlistProfileId.takeIf { id -> all.any { it.id == id } }
    val portalId = mip.portalProfileId.takeIf { id -> all.any { it.id == id } }
    val first = remember { FocusRequester() }
    LaunchedEffect(playlistId, portalId) { kotlinx.coroutines.delay(60); runCatching { first.requestFocus() } }

    fun enter(id: Long, section: MainSection? = null) = scope.launch {
        tv.own.owntv.core.settings.ResumeRequest.consume()
        profiles.switchTo(id)
        mip.entered(id)
        onEnter(id, section)
    }

    Box(modifier.fillMaxSize().background(tv.own.owntv.ui.theme.LocalStagePalette.current.page), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MipLockup(markSize = 56, stacked = false)
            Spacer(Modifier.height(24.dp))
            Text(stringResource(CoreR.string.mip_choose_title), style = stageText(54, 700), color = StageColors.Text)
            Spacer(Modifier.height(36.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                var firstUsed = false
                fun focus(): Modifier = if (!firstUsed) { firstUsed = true; Modifier.focusRequester(first) } else Modifier
                if (playlistId != null) Tile(stringResource(CoreR.string.mip_source_playlist), OwnTVIcon.PLAYLIST, focus()) { enter(playlistId) }
                if (portalId != null) {
                    Tile(stringResource(CoreR.string.mip_source_portal), OwnTVIcon.LIVE_TV, focus()) { enter(portalId) }
                    Tile(stringResource(CoreR.string.mip_videoclub), OwnTVIcon.MOVIES) { enter(portalId, MainSection.MOVIES) }
                }
                if (tv.own.owntv.features.radio.RadioFeature.AVAILABLE) {
                    Tile(tv.own.owntv.features.radio.RadioFeature.label(), OwnTVIcon.EQ, focus()) { showRadio = true }
                }
                Tile(stringResource(CoreR.string.mip_logout), OwnTVIcon.POWER, focus()) { scope.launch { mip.logoutFlow(ctx) } }
            }
        }
        tv.own.owntv.features.profiles.GateVersionCorner(Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 48.dp))
        if (tv.own.owntv.BuildConfig.BETA) MipBetaBadge(Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp))
    }
}

@Composable
private fun Tile(label: String, icon: OwnTVIcon, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        tv.own.owntv.ui.stage.StageSurface(
            onClick = onClick,
            radius = 24.dp,
            modifier = modifier.size(150.dp),
            focusStyle = tv.own.owntv.ui.stage.StageFocus.FX,
            contentAlignment = Alignment.Center,
        ) { _ ->
            Box(
                modifier = Modifier.size(116.dp).clip(CircleShape).background(StageColors.Ink.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                OwnTVIcon(icon, tint = StageColors.Text, modifier = Modifier.size(46.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(label, style = stageText(28, 600), color = StageColors.Muted)
    }
}
