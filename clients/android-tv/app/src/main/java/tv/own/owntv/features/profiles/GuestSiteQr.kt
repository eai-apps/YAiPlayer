// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.profiles

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import tv.own.owntv.core.account.AccountConfig
import tv.own.owntv.core.companion.CompanionLink
import tv.own.owntv.ui.theme.mpx

/** The site as a code to scan, under «register to add more» (п.503): a television has no browser to open. */
@Composable
fun GuestSiteQr() {
    val qr = remember { CompanionLink.renderQr(AccountConfig.SITE_URL, 360)?.asImageBitmap() } ?: return
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(qr, contentDescription = null,
            modifier = Modifier.size(260.mpx).background(Color.White, RoundedCornerShape(12.mpx)).padding(8.mpx))
    }
}
