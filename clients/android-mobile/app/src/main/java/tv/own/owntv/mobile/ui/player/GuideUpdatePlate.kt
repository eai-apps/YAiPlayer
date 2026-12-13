// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.mobile.ui.player

import androidx.compose.foundation.background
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
    // Owner 13.12 23:31 (п.201): one small line at the top, shown only together with the player's buttons.
    val line = buildList {
        if (catalog.isNotEmpty()) add(stringResource(R.string.guide_plate_channels))
        if (guide != null) {
            val pct = guide.percent
            add(if (pct != null) stringResource(R.string.guide_plate_guide_pct, pct) else stringResource(R.string.guide_plate_guide))
        }
    }.joinToString("  ")
    Text(
        line, color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp, maxLines = 1,
        modifier = modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
