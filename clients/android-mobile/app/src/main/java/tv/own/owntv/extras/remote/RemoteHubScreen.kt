// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.extras.remote

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import tv.own.owntv.extras.atvremote.SystemRemoteScreen
import tv.own.owntv.mobile.ui.stage.stageBackground

/**
 * Entry of «Пульт ДУ»: the whole TV box over the Android TV Remote protocol (default), or the older remote that
 * talks only to YAiPlayer running on the TV.
 */
@Composable
fun RemoteHubScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    var showSpeedUp by rememberSaveable { mutableStateOf(false) }
    var screenHost by rememberSaveable { mutableStateOf<String?>(null) }
    var showScreen by rememberSaveable { mutableStateOf(false) }
    if (showSpeedUp) {
        androidx.activity.compose.BackHandler { showSpeedUp = false }
        tv.own.owntv.extras.tvoptimizer.TvOptimizerScreen(onDismiss = { showSpeedUp = false }, modifier = modifier.stageBackground())
        return
    }
    if (showScreen) {
        androidx.activity.compose.BackHandler { showScreen = false }
        tv.own.owntv.extras.tvoptimizer.TvScreenPeekScreen(host = screenHost, onBack = { showScreen = false })
        return
    }
    // Owner 9.12 (п.186): the «Только плеер» remote is postponed (its TLS key never worked on Android 10+). The menu
    // keeps only the whole-box remote; [RemoteScreen] stays in the code for when the player-only mode returns.
    SystemRemoteScreen(
        onBack = onBack,
        modifier = modifier.stageBackground(),
        header = {},
        onSpeedUp = { showSpeedUp = true },
        onScreen = { host -> screenHost = host; showScreen = true },
    )
}
