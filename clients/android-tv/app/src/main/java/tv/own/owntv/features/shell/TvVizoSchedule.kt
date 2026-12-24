package tv.own.owntv.features.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yai.shells.vizo.R as VizoR
import app.yai.shells.vizo.VizoNowPlaying
import app.yai.shells.vizo.VizoPicture
import app.yai.shells.vizo.VizoPlayerActions
import app.yai.shells.vizo.VizoPlayerPanel
import app.yai.shells.vizo.VizoProgramme
import app.yai.shells.vizo.VizoSchedule
import java.util.Date
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.features.live.LiveViewModel
import tv.own.owntv.ui.theme.mpx

@Composable
internal fun TvVizoSchedule(
    channel: ChannelEntity,
    live: LiveViewModel,
    onFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
    firstFocus: FocusRequester,
    onReplayStarted: (() -> Unit)? = null,
    /** ◀ in the list: the cursor goes back to the picture. */
    onLeave: (() -> Unit)? = null,
    hint: String? = null,
) {
    val playing by live.nowNext.collectAsStateWithLifecycle()
    val schedule by produceState(emptyList<EpgProgrammeEntity>(), channel, playing?.now?.startMs) {
        value = emptyList()
        val now = System.currentTimeMillis()
        value = live.pastProgrammes(channel, now - 2 * HOUR, now + 24 * HOUR)
    }
    val archives by produceState(emptySet<Long>(), channel, playing?.now?.startMs) {
        value = emptySet()
        if (channel.catchup) value = live.catchupProgrammes(channel).mapTo(mutableSetOf()) { it.id }
    }
    val context = LocalContext.current
    val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
    val clock by rememberClock()
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val dayFormat = remember(locale) { java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale) }
    val today = dayFormat.format(Date(clock))
    val todayLabel = stringResource(VizoR.string.vizo_today)
    val rows = schedule.map { programme ->
        val startDate = Date(programme.startMs)
        val day = dayFormat.format(startDate)
        VizoProgramme(
            id = programme.id,
            title = programme.title,
            time = stringResource(VizoR.string.vizo_time_range, timeFormat.format(startDate), timeFormat.format(Date(programme.stopMs))),
            onNow = programme.startMs <= clock && programme.stopMs > clock,
            canReplay = programme.id in archives && programme.stopMs <= clock,
            progress = (clock - programme.startMs).toFloat() / (programme.stopMs - programme.startMs).coerceAtLeast(1L),
            day = if (day == today) todayLabel else day,
            length = lengthText(programme.stopMs - programme.startMs),
        )
    }
    VizoSchedule(
        channel.name, rows, tvVizoPalette(), onFullScreen,
        onReplay = { id ->
            schedule.firstOrNull { it.id == id && it.id in archives }?.let {
                live.playCatchupProgramme(channel, it)
                onReplayStarted?.invoke()
            }
        },
        modifier = modifier,
        firstFocus = firstFocus,
        onLeave = onLeave,
        hint = hint,
    )
}

/** «1 ч 43 мин». */
@Composable
private fun lengthText(ms: Long): String {
    val minutes = ((ms + 30_000L) / 60_000L).toInt().coerceAtLeast(0)
    return when {
        minutes < 60 -> stringResource(VizoR.string.vizo_len_m, minutes)
        minutes % 60 == 0 -> stringResource(VizoR.string.vizo_len_h, minutes / 60)
        else -> stringResource(VizoR.string.vizo_len_hm, minutes / 60, minutes % 60)
    }
}

/** The time, a fresh one every half a minute: enough for a bar and «осталось». */
@Composable
private fun rememberClock() = produceState(System.currentTimeMillis()) {
    while (true) { value = System.currentTimeMillis(); kotlinx.coroutines.delay(CLOCK_STEP_MS) }
}

/**
 * Owner 24.12 (п.268–271, as in Televizo): the picture as a button on top, under it the channel, now and next, and the
 * player's buttons. The video itself is drawn by the shell below [VizoPicture].
 */
@Composable
internal fun TvVizoPlayer(
    channel: ChannelEntity,
    live: LiveViewModel,
    engine: tv.own.owntv.player.PlaybackEngine,
    favorite: Boolean,
    behindSec: () -> Int?,
    actions: VizoPlayerActions,
    pictureFocus: FocusRequester,
    fullScreenFocus: FocusRequester,
    onRight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = tvVizoPalette()
    val playing by engine.isPlaying.collectAsStateWithLifecycle()
    val guide by live.nowNext.collectAsStateWithLifecycle()
    val clock by rememberClock()
    val behind = behindSec()
    val at = clock - (behind ?: 0) * 1000L
    val now = guide?.now?.takeIf { behind == null || at >= it.startMs }
    val timeFormat = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    val state = VizoNowPlaying(
        channel = tv.own.owntv.core.live.ProviderTags.parse(channel.name).name,
        now = now?.title,
        next = guide?.next?.title.takeIf { now != null },
        about = now?.description?.takeIf { it.isNotBlank() },
        starts = now?.let { timeFormat.format(Date(it.startMs)) }.orEmpty(),
        ends = now?.let { timeFormat.format(Date(it.stopMs)) }.orEmpty(),
        left = now?.takeIf { it.stopMs > at }?.let { stringResource(VizoR.string.vizo_left, lengthText(it.stopMs - at)) },
        progress = now?.let { (at - it.startMs).toFloat() / (it.stopMs - it.startMs).coerceAtLeast(1L) } ?: 0f,
        playing = playing,
        favorite = favorite,
        behind = behind != null,
    )
    Column(modifier) {
        VizoPicture(
            palette, pictureFocus, actions.onFullScreen, onDown = { runCatching { fullScreenFocus.requestFocus() } }, onRight = onRight,
            modifier = Modifier.fillMaxWidth().weight(VIZO_PICTURE_SHARE),
        )
        VizoPlayerPanel(
            state, actions, palette, fullScreenFocus,
            onUp = { runCatching { pictureFocus.requestFocus() } }, onRight = onRight,
            modifier = Modifier.fillMaxWidth().weight(1f - VIZO_PICTURE_SHARE),
            logo = { tv.own.owntv.features.live.LivePlate(channel.displayLogoUrl, 104.mpx, 104.mpx, name = channel.name) },
        )
    }
}

/** The picture's part of the height: 16:9 at 58 % of the width, the panel under it. */
internal const val VIZO_PICTURE_SHARE = 0.6f
private const val CLOCK_STEP_MS = 30_000L
private const val HOUR = 3_600_000L
