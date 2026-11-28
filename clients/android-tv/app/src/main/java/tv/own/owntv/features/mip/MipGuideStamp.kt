// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.features.mip

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import org.koin.compose.koinInject
import tv.own.owntv.core.R as CoreR

/** «ТВ-программа обновлена 28.11, 14:57» for the active profile, or «загружается» while it has never loaded. */
@Composable
fun rememberMipGuideStamp(): String? {
    val mip: tv.own.owntv.core.mip.MipService = koinInject()
    val settings: tv.own.owntv.core.settings.SettingsRepository = koinInject()
    val pid by settings.activeProfileId.collectAsState(initial = -1L)
    val at by produceState<Long?>(null, pid) {
        while (true) {
            value = runCatching { mip.guideUpdatedAt(pid) }.getOrNull()
            kotlinx.coroutines.delay(60_000L)
        }
    }
    if (pid < 0 || !mip.ownsProfile(pid)) return null
    val time = at ?: return stringResource(CoreR.string.mip_guide_loading)
    val text = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(time))
    return stringResource(CoreR.string.mip_guide_updated, text)
}
