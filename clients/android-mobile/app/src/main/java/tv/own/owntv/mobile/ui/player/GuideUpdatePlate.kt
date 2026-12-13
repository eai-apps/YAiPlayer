// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.mobile.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.koinInject
import tv.own.owntv.core.R
import tv.own.owntv.core.sync.EpgActivityTracker
import tv.own.owntv.core.sync.SyncActivityTracker

/**
 * Owner 13.12 (п.194): the channels / guide update is visible while a channel plays — the status pill is hidden in the
 * player. A small plate with the percent, not focusable; nothing is drawn when nothing is updating.
 */
@Composable
fun GuideUpdatePlate(modifier: Modifier = Modifier) {
    val epg by koinInject<EpgActivityTracker>().active.collectAsStateWithLifecycle()
    val catalog by koinInject<SyncActivityTracker>().active.collectAsStateWithLifecycle()
    val guide = epg.values.filter { !it.clearing }.sortedBy { it.sourceId }.firstOrNull()
    if (guide == null && catalog.isEmpty()) return
    Column(
        modifier.background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (catalog.isNotEmpty()) Text(stringResource(R.string.guide_plate_channels), color = Color.White, fontSize = 13.sp)
        if (guide != null) {
            val pct = guide.percent
            Text(
                if (pct != null) stringResource(R.string.guide_plate_guide_pct, pct) else stringResource(R.string.guide_plate_guide),
                color = Color.White, fontSize = 13.sp,
            )
        }
    }
}
