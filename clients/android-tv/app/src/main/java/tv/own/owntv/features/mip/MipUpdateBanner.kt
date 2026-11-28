// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.features.mip

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import org.koin.compose.koinInject
import tv.own.owntv.ui.theme.stageText
import tv.own.owntv.core.R as CoreR

/**
 * Owner 28.11: while the channels, the guide or the video club are being updated in the background (a few minutes on a
 * big list) a line says so, and asks not to press buttons meanwhile — the box is busy and the menu answers slowly.
 */
@Composable
fun MipUpdateBanner(modifier: Modifier = Modifier) {
    if (!tv.own.owntv.core.CoreBuildInfo.operatorEdition) return
    val catalog: tv.own.owntv.core.sync.SyncActivityTracker = koinInject()
    val epg: tv.own.owntv.core.sync.EpgActivityTracker = koinInject()
    val c by catalog.active.collectAsStateWithLifecycle()
    val e by epg.active.collectAsStateWithLifecycle()
    if (c.isEmpty() && e.isEmpty()) return
    // Owner 28.11 (96я54): bigger and clearer — a solid plate, large bold text, a bright frame; two lines if it must.
    Box(modifier.padding(top = 36.dp, start = 48.dp, end = 48.dp), contentAlignment = Alignment.TopCenter) {
        Text(
            stringResource(CoreR.string.mip_updating_banner),
            style = stageText(26, 800),
            color = Color(0xFFFFE08A),
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier
                .widthIn(max = 1100.dp)
                .background(Color(0xFF2A1458), RoundedCornerShape(20.dp))
                .border(2.dp, Color(0xFFFFE08A), RoundedCornerShape(20.dp))
                .padding(horizontal = 32.dp, vertical = 14.dp),
        )
    }
}
