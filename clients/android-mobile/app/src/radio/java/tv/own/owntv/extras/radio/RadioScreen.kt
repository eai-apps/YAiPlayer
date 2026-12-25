// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.extras.radio

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.nav.mobileVizoPalette
import tv.own.owntv.mobile.ui.stage.StageSearchField
import tv.own.owntv.mobile.ui.theme.LocalMobileMotion
import tv.own.owntv.radio.RadioGlass
import tv.own.owntv.radio.RadioSong
import tv.own.owntv.radio.RadioTexts
import tv.own.owntv.radio.RadioViewModel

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
 * Radio on the phone (owner 25.12, п.307–310): the screen itself is [RadioGlass], one for both apps. Leaving it keeps
 * the station playing in the background (notification); a channel takes the sound and pauses it.
 */
@Composable
fun RadioScreen(onBack: () -> Unit, vm: RadioViewModel = viewModel()) {
    val context = LocalContext.current
    val hint = stringResource(R.string.radio_search_hint)
    RadioGlass(
        vm, mobileVizoPalette(), television = false, animate = LocalMobileMotion.current.enabled, texts = radioTexts(),
        genreName = { genreName(it) }, genreNote = { genreDescription(it) }, onBack = onBack, account = { RadioAccountPanel(vm) },
        modifier = Modifier.statusBarsPadding().navigationBarsPadding(),
        search = { text, onText -> StageSearchField(value = text, onValueChange = onText, placeholder = hint, modifier = Modifier) },
        onMessage = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
        onClip = { artist, title ->
            // YouTube takes the sound; the radio waits paused, as after any other app.
            RadioSong.openClip(context, artist, title).also { if (it) vm.player.setPlaying(false) }
        },
    )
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
