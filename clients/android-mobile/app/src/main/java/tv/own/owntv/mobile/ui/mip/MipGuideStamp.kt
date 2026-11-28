// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.mobile.ui.mip

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.koin.compose.koinInject
import tv.own.owntv.core.R as CoreR

/** «Плейлист · ТВ-программа обновлена 28.11, 14:57» for the active profile (owner 28.11). */
@Composable
fun MipGuideStampLine(modifier: Modifier = Modifier) {
    val mip: tv.own.owntv.core.mip.MipService = koinInject()
    val settings: tv.own.owntv.core.settings.SettingsRepository = koinInject()
    val profileDao: tv.own.owntv.core.database.dao.ProfileDao = koinInject()
    val pid by settings.activeProfileId.collectAsState(initial = -1L)
    val name by produceState<String?>(null, pid) { value = runCatching { profileDao.getById(pid)?.name }.getOrNull() }
    val at by produceState<Long?>(null, pid) {
        while (true) {
            value = runCatching { mip.guideUpdatedAt(pid) }.getOrNull()
            kotlinx.coroutines.delay(60_000L)
        }
    }
    if (pid < 0 || !mip.ownsProfile(pid)) return
    val stamp = at?.let {
        stringResource(CoreR.string.mip_guide_updated, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(it)))
    } ?: stringResource(CoreR.string.mip_guide_loading)
    androidx.compose.foundation.layout.Column(modifier) {
        name?.let { BasicText(it, style = TextStyle(color = Color(0xFFFFB86B), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)) }
        BasicText(stamp, style = TextStyle(color = Color(0xFF7DD3FC), fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
    }
}
