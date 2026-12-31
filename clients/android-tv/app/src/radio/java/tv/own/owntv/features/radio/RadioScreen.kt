// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.features.radio

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import tv.own.owntv.R
import tv.own.owntv.features.shell.tvVizoPalette
import tv.own.owntv.radio.RadioGlass
import tv.own.owntv.radio.RadioPlayer
import tv.own.owntv.radio.RadioSong
import tv.own.owntv.radio.RadioTexts
import tv.own.owntv.radio.RadioViewModel
import tv.own.owntv.ui.theme.animationsOn

@SuppressLint("DiscouragedApi", "LocalContextResourcesRead")
@Composable
internal fun genreName(id: String): String {
    val context = LocalContext.current
    val res = context.resources.getIdentifier("radio_genre_$id", "string", context.packageName)
    return if (res != 0) stringResource(res) else id
}

/** One line under the genre's name on its cover (as on the site); null when there is none. */
@SuppressLint("DiscouragedApi", "LocalContextResourcesRead")
@Composable
internal fun genreDescription(id: String): String? {
    val context = LocalContext.current
    val res = context.resources.getIdentifier("radio_genre_${id}_desc", "string", context.packageName)
    return if (res != 0) stringResource(res) else null
}

/**
 * Radio on the TV (owner 25.12, п.307–310): the screen itself is [RadioGlass], one for both apps. Here is what only a
 * television has: the remote's Play / Pause keys, and the rule that the radio never plays on in the background.
 */
@Composable
fun RadioScreen(onBack: () -> Unit, vm: RadioViewModel = viewModel()) {
    val current by vm.player.current.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var resume by remember { mutableStateOf(false) }
    // Leaving the screen, the Home button or the TV going to sleep stops it (owner 12.11).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        RadioPlayer.backgroundService = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> if (vm.player.current.value != null) vm.player.hush()
                // Back from the clip on YouTube: the station goes on by itself.
                Lifecycle.Event.ON_START -> if (resume) { resume = false; vm.player.setPlaying(true) }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            vm.player.stop()
        }
    }
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || current == null) return@onPreviewKeyEvent false
            when (e.key) {
                Key.MediaPlayPause -> { vm.player.toggle(); true }
                Key.MediaPlay -> { vm.player.setPlaying(true); true }
                Key.MediaPause -> { vm.player.setPlaying(false); true }
                Key.MediaStop -> { vm.player.stop(); true }
                else -> false
            }
        },
    ) {
        RadioGlass(
            vm, tvVizoPalette(), television = true, animate = animationsOn, texts = radioTexts(),
            genreName = { genreName(it) }, genreNote = { genreDescription(it) }, onBack = onBack, account = { RadioAccountPanel(vm) },
            onMessage = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
            onClip = { artist, title ->
                resume = vm.player.status.value == RadioPlayer.Status.PLAYING
                RadioSong.openClip(context, artist, title).also { if (!it) resume = false }
            },
        )
    }
}

/** The radio's words from this app's strings. */
@Composable
private fun radioTexts(): RadioTexts {
    val resources = LocalResources.current
    return RadioTexts(
        title = stringResource(R.string.radio_title), lucky = stringResource(R.string.radio_lucky), luckyNote = stringResource(R.string.radio_lucky_desc),
        luckyFailed = stringResource(R.string.radio_lucky_failed), myCountry = stringResource(R.string.radio_my_country),
        myCountryNote = stringResource(R.string.radio_my_country_desc), favorites = stringResource(R.string.radio_favorites),
        favoritesEmpty = stringResource(R.string.radio_favorites_empty), collections = stringResource(R.string.radio_collections),
        account = stringResource(R.string.radio_account), failed = stringResource(R.string.radio_failed), retry = stringResource(R.string.radio_retry),
        empty = stringResource(R.string.radio_empty), back = stringResource(R.string.radio_back), stop = stringResource(R.string.radio_stop),
        playPause = stringResource(R.string.radio_play_pause), favorite = stringResource(R.string.radio_fav_add),
        open = stringResource(app.yai.shells.vizo.R.string.vizo_fullscreen), clip = stringResource(app.yai.shells.vizo.R.string.vizo_radio_clip),
        clipNone = stringResource(app.yai.shells.vizo.R.string.vizo_radio_clip_none), buffering = stringResource(R.string.radio_buffering),
        error = stringResource(R.string.radio_error), tiles = stringResource(R.string.radio_view_tiles), list = stringResource(R.string.radio_view_list),
        kbps = { resources.getString(R.string.radio_kbps, it) },
    )
}
