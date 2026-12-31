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
    /**
     * Mate (owner 26.12, п.356): the same programme beside the channel list. The channel changes with every step
     * there, so the days are read only once the cursor rests; until then the guide the list already has is shown.
     */
    bare: Boolean = false,
    onFocused: ((EpgProgrammeEntity) -> Unit)? = null,
    onOpen: ((EpgProgrammeEntity) -> Unit)? = null,
) {
    val playing by live.nowNext.collectAsStateWithLifecycle()
    // Owner 25.12 (п.337): the near hours first, then everything there is — the archive's days and the days ahead. While
    // it is read again the old list stays, so the cursor is not thrown out of it when a programme changes.
    val loaded by produceState(Loaded(channel.id), channel.id, playing?.now?.startMs) {
        val now = System.currentTimeMillis()
        if (value.channelId != channel.id || value.programmes.isEmpty()) {
            if (bare) kotlinx.coroutines.delay(REST_MS)
            value = Loaded(channel.id, live.pastProgrammes(channel, now - 2 * HOUR, now + 24 * HOUR))
        }
        if (bare) kotlinx.coroutines.delay(REST_MS)
        val archive = if (channel.catchup) live.catchupProgrammes(channel) else emptyList()
        val around = live.pastProgrammes(channel, now - 24 * HOUR, now + 72 * HOUR)
        value = Loaded(channel.id, (archive + around).distinctBy { it.startMs }.sortedBy { it.startMs }, archive.mapTo(HashSet()) { it.startMs })
    }
    val stored = loaded.takeIf { it.channelId == channel.id }?.programmes.orEmpty()
    // A portal's channel may have only what the portal says is on now and next.
    val schedule = if (stored.isNotEmpty() || !bare) stored else remember(playing, channel.id) {
        listOfNotNull(playing?.now, playing?.next).plus(playing?.upcoming.orEmpty()).distinctBy { it.startMs }.map {
            EpgProgrammeEntity(
                sourceId = channel.sourceId, epgChannelId = channel.epgChannelId.orEmpty(),
                startMs = it.startMs, stopMs = it.stopMs, title = it.title, description = it.description,
            )
        }
    }
    val archives = loaded.archives
    val fromArchive by live.catchupActive.collectAsStateWithLifecycle()
    val replayed by live.replayed.collectAsStateWithLifecycle()
    val replayStart = replayed?.startMs.takeIf { fromArchive }
    val context = LocalContext.current
    val clock by rememberClock()
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    // A week of programmes: their texts are made once, not at every tick of the clock.
    val texts = remember(schedule, locale) {
        val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
        val dayFormat = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale)
        schedule.map { p ->
            val start = Date(p.startMs)
            VizoProgramme(
                id = p.startMs, title = p.title,
                time = context.getString(VizoR.string.vizo_time_range, timeFormat.format(start), timeFormat.format(Date(p.stopMs))),
                onNow = false, canReplay = false, day = dayFormat.format(start), length = lengthText(context, p.stopMs - p.startMs),
            )
        } to dayFormat
    }
    val todayLabel = stringResource(VizoR.string.vizo_today)
    val rows = remember(texts, archives, clock, replayStart, todayLabel) {
        val today = texts.second.format(Date(clock))
        texts.first.mapIndexed { i, row ->
            val p = schedule[i]
            row.copy(
                onNow = p.startMs <= clock && p.stopMs > clock,
                canReplay = p.startMs in archives && p.stopMs <= clock,
                progress = (clock - p.startMs).toFloat() / (p.stopMs - p.startMs).coerceAtLeast(1L),
                day = if (row.day == today) todayLabel else row.day,
                replaying = p.startMs == replayStart,
            )
        }
    }
    VizoSchedule(
        channel.name, rows, tvVizoPalette(), onFullScreen,
        onReplay = { id ->
            schedule.firstOrNull { it.startMs == id && id in archives }?.let {
                live.playCatchupProgramme(channel, it)
                onReplayStarted?.invoke()
            }
        },
        modifier = modifier,
        firstFocus = firstFocus,
        onLeave = onLeave,
        hint = hint,
        onLive = if (fromArchive) live::goToLive else null,
        bare = bare,
        onFocused = onFocused?.let { seen -> { id -> schedule.firstOrNull { it.startMs == id }?.let(seen) } },
        onOpen = onOpen?.let { open -> { id -> schedule.firstOrNull { it.startMs == id }?.let(open) } },
    )
}

/** What was read for one channel; [archives] are the starts of those that can be replayed. */
private class Loaded(val channelId: Long, val programmes: List<EpgProgrammeEntity> = emptyList(), val archives: Set<Long> = emptySet())

/** «1 ч 43 мин». */
private fun lengthText(context: android.content.Context, ms: Long): String {
    val minutes = ((ms + 30_000L) / 60_000L).toInt().coerceAtLeast(0)
    return when {
        minutes < 60 -> context.getString(VizoR.string.vizo_len_m, minutes)
        minutes % 60 == 0 -> context.getString(VizoR.string.vizo_len_h, minutes / 60)
        else -> context.getString(VizoR.string.vizo_len_hm, minutes / 60, minutes % 60)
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
    val context = LocalContext.current
    val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
    val fromArchive by live.catchupActive.collectAsStateWithLifecycle()
    val replayed by live.replayed.collectAsStateWithLifecycle()
    val replay = replayed.takeIf { fromArchive }
    // Where the archive programme stands: read once a second, the player reports it far more often.
    val seen by produceState(0L, engine, replay) {
        while (replay != null) { value = engine.position.value; kotlinx.coroutines.delay(1_000) }
    }
    val state = if (replay != null) {
        val length = (replay.stopMs - replay.startMs).coerceAtLeast(1L)
        VizoNowPlaying(
            channel = tv.own.owntv.core.live.ProviderTags.parse(channel.name).name,
            now = replay.title,
            about = replay.description?.takeIf { it.isNotBlank() },
            starts = timeFormat.format(Date(replay.startMs)),
            ends = timeFormat.format(Date(replay.stopMs)),
            left = stringResource(VizoR.string.vizo_from_archive),
            progress = seen.toFloat() / length,
            playing = playing, favorite = favorite, behind = true,
        )
    } else VizoNowPlaying(
        channel = tv.own.owntv.core.live.ProviderTags.parse(channel.name).name,
        now = now?.title,
        next = guide?.next?.title.takeIf { now != null },
        about = now?.description?.takeIf { it.isNotBlank() },
        starts = now?.let { timeFormat.format(Date(it.startMs)) }.orEmpty(),
        ends = now?.let { timeFormat.format(Date(it.stopMs)) }.orEmpty(),
        left = now?.takeIf { it.stopMs > at }?.let { stringResource(VizoR.string.vizo_left, lengthText(context, it.stopMs - at)) },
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
private const val REST_MS = 250L
