// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.mobile.ui.profiles

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.own.owntv.core.account.AccountConfig
import tv.own.owntv.mobile.ui.stage.StageButton
import tv.own.owntv.mobile.ui.stage.StageButtonStyle

/** «Register on the website», under «register to add more» (п.503). */
@Composable
fun GuestSiteButton() {
    val uri = LocalUriHandler.current
    StageButton(
        onClick = { runCatching { uri.openUri(AccountConfig.SITE_URL) } },
        text = stringResource(tv.own.owntv.core.R.string.guest_limit_site),
        style = StageButtonStyle.PRIMARY,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    )
}
