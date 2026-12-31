// miptv (operator edition): what the Vizo and Mate themes get in place of «own playlists» — see docs/MIP_PLAYER.md.
package tv.own.owntv.mobile.ui.mip

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.yai.shells.vizo.VizoExtra
import app.yai.shells.vizo.VizoIcon
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.core.CoreBuildInfo
import tv.own.owntv.core.R as CoreR
import tv.own.owntv.core.mip.MipService
import tv.own.owntv.core.mip.feedbackFlow
import tv.own.owntv.core.mip.logoutFlow

/** [menu]: «Сообщение оператору»; [settings]: the same and «Выход». */
class MipExtras(val menu: List<VizoExtra>, val settings: List<VizoExtra>)

/** Null in every other build: the themes then keep their own lines. */
@Composable
fun rememberMipExtras(): MipExtras? {
    if (!CoreBuildInfo.operatorEdition) return null
    val mip: MipService = koinInject()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val message = VizoExtra(stringResource(CoreR.string.mip_fb_title), VizoIcon.INFO) { scope.launch { runCatching { mip.feedbackFlow(context) } } }
    val logout = VizoExtra(stringResource(CoreR.string.mip_logout), VizoIcon.STOP) { scope.launch { runCatching { mip.logoutFlow(context) } } }
    return MipExtras(listOf(message), listOf(message, logout))
}
