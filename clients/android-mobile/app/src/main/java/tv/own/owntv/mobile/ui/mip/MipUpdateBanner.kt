// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.mobile.ui.mip

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.koinInject
import tv.own.owntv.core.R as CoreR

/** Owner 29.11 (96я38): the phone shows the same «идёт обновление… лучше не нажимать» plate as the TV box. */
@Composable
fun MipUpdateBanner(modifier: Modifier = Modifier) {
    if (!tv.own.owntv.core.CoreBuildInfo.operatorEdition) return
    val catalog: tv.own.owntv.core.sync.SyncActivityTracker = koinInject()
    val epg: tv.own.owntv.core.sync.EpgActivityTracker = koinInject()
    val c by catalog.active.collectAsStateWithLifecycle()
    val e by epg.active.collectAsStateWithLifecycle()
    if (c.isEmpty() && e.isEmpty()) return
    Box(modifier.statusBarsPadding().padding(top = 8.dp, start = 16.dp, end = 16.dp), contentAlignment = Alignment.TopCenter) {
        BasicText(
            stringResource(CoreR.string.mip_updating_banner),
            style = TextStyle(color = Color(0xFFFFE08A), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center),
            maxLines = 3,
            modifier = Modifier
                .background(Color(0xFF2A1458), RoundedCornerShape(14.dp))
                .border(2.dp, Color(0xFFFFE08A), RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
