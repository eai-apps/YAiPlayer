package tv.own.owntv.features.live

import tv.own.owntv.ui.theme.stageTone
import tv.own.owntv.ui.theme.stageShadow
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.foundation.layout.offset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import tv.own.owntv.R
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.live.EpgNowNext
import tv.own.owntv.core.live.ProviderName
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.core.parser.EpgDetails
import tv.own.owntv.core.parser.XtEpgEntry
import tv.own.owntv.features.home.timeLeftText
import tv.own.owntv.ui.components.ChannelLogoTile
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.components.OwnTVSpinner
import tv.own.owntv.ui.components.trapVerticalFocusExit
import tv.own.owntv.ui.format.rememberSystemTimeFormatter
import tv.own.owntv.ui.stage.shownColor
import tv.own.owntv.ui.stage.PlaylistMark
import tv.own.owntv.ui.stage.StageGroupLabel
import tv.own.owntv.ui.stage.StageLiveBadge
import tv.own.owntv.ui.stage.StagePlaylistMark
import tv.own.owntv.ui.stage.StageProgress
import tv.own.owntv.ui.stage.StageRow
import tv.own.owntv.ui.stage.StageSearchField
import tv.own.owntv.ui.stage.StageSheetItem
import tv.own.owntv.ui.stage.StageSpecChip
import tv.own.owntv.ui.stage.StageSurface
import tv.own.owntv.ui.stage.StageTag
import tv.own.owntv.ui.stage.drawBoxShadow
import tv.own.owntv.ui.stage.drawInnerRing
import tv.own.owntv.ui.stage.stageGlass
import tv.own.owntv.ui.stage.stageSelectedBar
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.StageRadii
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.mpxSp
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText

/*
 * Live TV in the Stage design: the header, the channel rows, the stage on the right,
 * and the category list as a sheet (Stage layout) or a column (Separate panels). LiveScreen owns the
 * state and the focus plumbing; these only draw.
 */

private val Tabular = "tnum"

/** "Live TV" 46/800, then the crumb: "‹ **Sky Cinema** · 9 channels" (no ‹ when the column is on screen). */
@Composable
internal fun LiveHeader(category: String, count: Int?, showChevron: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(22.mpx), verticalAlignment = Alignment.Bottom) {
        Text(stringResource(R.string.common_nav_live_tv), style = stageText(46, 800, (-1).mpxSp), color = StageColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(
            Modifier.padding(bottom = 3.mpx),
            horizontalArrangement = Arrangement.spacedBy(12.mpx),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showChevron) OwnTVIcon(OwnTVIcon.CHEVRON_LEFT, StageColors.Muted, Modifier.size(20.mpx))
            Text(
                category, style = stageText(20, 700), color = stageAccent.accent,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            if (count != null) Text(
                "· " + pluralStringResource(R.plurals.content_live_channel_count, count, count),
                style = stageText(20, 500), color = StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * `.chrow`: 84 high, 20 padding, 18 gap — number (50, right-aligned, 20/600 dim), white logo plate
 * 76×54, name 22/700, "programme · time left" 17 muted (the time part at 60%), a 300×4 progress line;
 * then the provider tags, ↺ for catch-up, ♥ when a favourite, and the playlist mark. Focused = FX.
 * [trailing] replaces that end group (the player's History sheet shows when each was watched).
 */
@Composable
internal fun LiveStageRow(
    channel: ChannelEntity,
    name: ProviderName,
    now: XtEpgEntry?,
    nowTitle: String?,
    isFavorite: Boolean,
    showNumber: Boolean,
    mark: PlaylistMark?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    mateLayout: Boolean = false,
) {
    StageRow(
        onClick = onClick,
        onLongClick = onLongClick,
        height = if (mateLayout) 108.mpx else 84.mpx,
        modifier = modifier.fillMaxWidth().onFocusChanged { if (it.hasFocus) onFocus() },
    ) { focused ->
        if (showNumber && !mateLayout) {
            Text(
                channel.number?.toString().orEmpty(),
                style = stageText(20, 600).copy(textAlign = TextAlign.End, fontFeatureSettings = Tabular),
                color = if (focused) stageTone(Color(0xFFE6F2EE), StageColors.FxLine) else StageColors.Dim,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(50.mpx),
            )
        }
        LivePlate(channel.displayLogoUrl, if (mateLayout) 84.mpx else 76.mpx, if (mateLayout) 84.mpx else 54.mpx, name = channel.name)
        Column(Modifier.weight(1f)) {
            if (mateLayout && showNumber) {
                channel.number?.let {
                    Text(it.toString(), style = stageText(17, 600), color = if (focused) StageColors.FxLine else StageColors.Muted,
                        maxLines = 1)
                }
            }
            Text(name.name, style = stageText(if (mateLayout) 26 else 22, 700), color = if (focused) StageColors.FxText else StageColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val title = now?.title ?: nowTitle
            if (title != null) {
                val left = now?.let { timeLeftText(minutesLeft(it)) }
                Spacer(Modifier.height(2.mpx))
                Text(
                    buildAnnotatedString {
                        append(title)
                        if (left != null) withStyle(SpanStyle(color = (if (focused) StageColors.FxLine else StageColors.Muted).copy(alpha = 0.6f))) { append(" · $left") }
                    },
                    style = stageText(if (mateLayout) 21 else 17, 400), color = if (focused) StageColors.FxLine else StageColors.Muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (now != null && !mateLayout) {
                Spacer(Modifier.height(8.mpx))
                StageProgress(progressOf(now), Modifier.width(300.mpx), flat = true)
            }
        }
        if (trailing != null) trailing()
        else Row(horizontalArrangement = Arrangement.spacedBy(8.mpx), verticalAlignment = Alignment.CenterVertically) {
            name.tags.forEach { StageTag(it) }
            if (channel.catchup) OwnTVIcon(OwnTVIcon.REWIND, StageColors.Dim, Modifier.size(22.mpx))
            if (isFavorite) OwnTVIcon(OwnTVIcon.FAVORITE, stageAccent.accent, Modifier.size(22.mpx), filled = true)
            mark?.let { StagePlaylistMark(it) }
        }
    }
}

/**
 * `.plate`: the logo, radius 12 (the guide's 10). Transparent logos keep their transparency; only one
 * that would be unreadable on the dark UI gets a plate ([ChannelLogoTile]). A white plate under every
 * logo made white-ink logos (Sky) vanish.
 */
@Composable
internal fun LivePlate(
    logoUrl: String?,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    radius: androidx.compose.ui.unit.Dp = StageRadii.Plate,
    name: String = "",
) {
    Box(Modifier.size(width, height).clip(RoundedCornerShape(radius))) {
        ChannelLogoTile(logoUrl = logoUrl, modifier = Modifier.fillMaxSize(), fill = StageColors.ControlFill) {
            if (name.isBlank()) OwnTVIcon(OwnTVIcon.LIVE_TV, tint = StageColors.Dim, modifier = Modifier.align(Alignment.Center).size(height * 0.5f))
            else tv.own.owntv.ui.components.ChannelInitials(name, size = (height.value * 0.42f).toInt().coerceAtLeast(12))
        }
    }
}

internal fun minutesLeft(p: XtEpgEntry): Long = ((p.stopMs - System.currentTimeMillis()).coerceAtLeast(0) + 59_999) / 60_000

internal fun progressOf(p: XtEpgEntry): Float {
    val span = (p.stopMs - p.startMs).coerceAtLeast(1)
    return ((System.currentTimeMillis() - p.startMs).toFloat() / span).coerceIn(0f, 1f)
}

/** "18:45 – 20:30 · Horror · 2026 · FSK 16": the time range, then only the details the feed carries. */
@Composable
private fun detailsLine(now: XtEpgEntry, details: EpgDetails?): String {
    val formatTime = rememberSystemTimeFormatter()
    val length = details?.lengthMin?.let { stringResource(R.string.player_duration_minutes, it) }
    return (
        listOf(stringResource(R.string.content_live_time_range_plain, formatTime(now.startMs), formatTime(now.stopMs))) +
            details?.categoryList.orEmpty() +
            listOfNotNull(details?.year?.toString(), details?.rating, length)
        ).joinToString(" · ")
}

/**
 * The stage (`cLiveStage`): the preview video (16:9, radius 28) with the LIVE badge, the stream facts
 * and the channel in the lower corner; below it the programme title 42/800, the details line, the
 * progress and time left, the synopsis, and what is on next (accent time) and later. ▶ from the list
 * enters next / later ([scheduleFocus]); OK on one opens it through [onOpenProgramme].
 */
@Composable
internal fun LiveStagePane(
    channel: ChannelEntity?,
    /** The channel in the video window; differs from [channel] (whose guide shows) in active-channel preview. */
    videoChannel: ChannelEntity? = channel,
    channelName: String?,
    nowNext: EpgNowNext?,
    previewEngine: tv.own.owntv.player.LivePreviewEngine,
    showVideo: Boolean,
    singleSessionBlocked: Boolean,
    scheduleFocus: FocusRequester,
    onOpenProgramme: (XtEpgEntry) -> Unit,
    onBackToList: () -> Unit,
    modifier: Modifier = Modifier,
    mateLayout: Boolean = false,
    archive: List<XtEpgEntry> = emptyList(),
) {
    val previewState by previewEngine.state.collectAsStateWithLifecycle()
    val streamChips by previewEngine.streamChips.collectAsStateWithLifecycle()
    val playing = showVideo && previewState != tv.own.owntv.player.LivePreviewEngine.State.ERROR &&
        previewState != tv.own.owntv.player.LivePreviewEngine.State.IDLE
    val loading = showVideo && previewState == tv.own.owntv.player.LivePreviewEngine.State.LOADING
    val videoR = if (mateLayout) 16.mpx else 28.mpx
    val videoShadow = tv.own.owntv.ui.theme.stageShadow(0.55f)
    val video: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .drawBehind {
                    drawBoxShadow(videoShadow, 80.mpx.toPx(), videoR.toPx(), dy = 30.mpx.toPx())
                }
                .clip(RoundedCornerShape(videoR))
                // A SurfaceView sits behind the window: an opaque black behind it would hide the picture.
                .background(if (tv.own.owntv.player.PreviewOnSurfaceView && playing) Color.Transparent else Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (videoChannel != null) {
                ChannelLogoTile(
                    logoUrl = videoChannel.displayLogoUrl,
                    modifier = Modifier.size(288.mpx),
                    fill = Color.Transparent,
                ) { tv.own.owntv.ui.components.ChannelInitials(videoChannel.name, size = 64) }
            }
            if (playing && !tv.own.owntv.features.shell.LocalBrowseHidden.current) tv.own.owntv.player.ExoPreviewSurface(
            engine = previewEngine, modifier = Modifier.fillMaxSize(),
            // Owner 16.11: on this Android 10 box every SurfaceView taken off screen forces a garbage
            // collection on the main thread (~0.9 s, SurfaceView.releaseSurfaces). The pane comes and goes
            // on every channel opened and closed; a TextureView leaves without that. Full screen keeps the
            // SurfaceView (hardware video plane).
            useTextureView = !tv.own.owntv.player.PreviewOnSurfaceView,
        )
            if (loading) OwnTVSpinner(sizeDp = 28)
            if (!mateLayout) {
                // `.shade`: black 72% at the bottom, clear by 42% up — a video-sized gradient, one pass.
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.58f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f))))
                Box(Modifier.fillMaxSize().drawBehind { drawInnerRing(Color.White.copy(alpha = 0.08f), 1.mpx.toPx(), videoR.toPx()) })
            }
            if (!mateLayout && videoChannel != null) {
                Box(Modifier.align(Alignment.TopStart).padding(start = 24.mpx, top = 22.mpx)) { StageLiveBadge(stringResource(R.string.player_live)) }
                if (playing && streamChips.isNotEmpty()) {
                    Row(Modifier.align(Alignment.TopEnd).padding(end = 22.mpx, top = 22.mpx), horizontalArrangement = Arrangement.spacedBy(6.mpx)) {
                        // Three facts — quality, frame rate, sound: the
                        // engine's aspect ratio ("16:9") and declared bitrate ("4.2 Mbps") are left out.
                        streamChips.filterNot { it.contains(':') || it.endsWith("Mbps") }.forEach { StageSpecChip(it) }
                    }
                }
                Row(
                    Modifier.align(Alignment.BottomStart).padding(start = 26.mpx, bottom = 22.mpx),
                    horizontalArrangement = Arrangement.spacedBy(14.mpx),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LivePlate(videoChannel.displayLogoUrl, 64.mpx, 46.mpx, name = videoChannel.name)
                    Column {
                        videoChannel.number?.let { Text(it.toString(), style = stageText(15, 600), color = Color(0xFFCFD8D4), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Text(if (videoChannel.id == channel?.id) channelName.orEmpty() else tv.own.owntv.core.live.ProviderTags.parse(videoChannel.name).name, style = stageText(22, 700), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (singleSessionBlocked && !playing) {
                Text(
                    stringResource(R.string.content_preview_single_stream),
                    style = stageText(15, 700), color = Color.White,
                    modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.mpx)).padding(horizontal = 12.mpx, vertical = 6.mpx),
                )
            }
        }
    }
    val now = nowNext?.now
    var inspectedProgramme by remember(channel?.id) { mutableStateOf<XtEpgEntry?>(null) }
    fun programmeFocus(programme: XtEpgEntry) = Modifier.onFocusChanged {
        if (mateLayout && it.isFocused) inspectedProgramme = programme
    }.onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft) {
            inspectedProgramme = null
            onBackToList()
            true
        } else false
    }
    val scheduleScroll = rememberScrollState()
    LaunchedEffect(channel?.id) { scheduleScroll.scrollTo(0) }
    val programmeList: @Composable (Modifier) -> Unit = { pane ->
        Column(
            pane
                .fillMaxWidth()
                .clipToBounds()
                .padding(start = 4.mpx, end = 4.mpx, top = 34.mpx)
                .verticalScroll(scheduleScroll),
        ) {
            archive.forEachIndexed { index, programme ->
                val row = if (now == null && index == 0) Modifier.focusRequester(scheduleFocus) else Modifier
                LiveScheduleItem(programme, accentTime = false, onClick = { onOpenProgramme(programme) },
                    modifier = row.then(programmeFocus(programme)),
                    mateLayout = true, status = app.yai.shells.vizo.R.string.vizo_archive)
            }
            if (now != null) {
                if (mateLayout) {
                    LiveScheduleItem(now, accentTime = true, onClick = { onOpenProgramme(now) },
                        modifier = Modifier.focusRequester(scheduleFocus).then(programmeFocus(now)),
                        mateLayout = true, status = R.string.player_live)
                } else {
                    Text(now.title, style = stageText(42, 800, (-0.5).mpxSp), color = StageColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        detailsLine(now, nowNext.nowDetails),
                        style = stageText(19, 400), color = StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.mpx, bottom = 16.mpx),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.mpx)) {
                        StageProgress(progressOf(now), Modifier.weight(1f))
                        Text(timeLeftText(minutesLeft(now)), style = stageText(17, 400).copy(fontFeatureSettings = Tabular), color = StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // Owner 20.11: how far ahead this channel's guide is stored — «ещё на 5 дней (до пт, 27.11)».
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    tv.own.owntv.core.live.GuideAheadText.of(ctx, nowNext.guideUntilMs)?.let {
                        Text(it, style = stageText(15, 500), color = StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.mpx))
                    }
                    now.description?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it, style = stageText(19, 400).copy(lineHeight = (19 * 1.55f).mpxSp), color = stageTone(Color(0xFFCCD6D2), StageColors.Body),
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 14.mpx),
                        )
                    }
                }
            }
            val next = nowNext?.next
            val later = nowNext?.upcoming.orEmpty()
            if (next != null) {
                Column(
                    Modifier
                        .padding(top = 18.mpx)
                        .offset(x = (-12).mpx)
                        .focusGroup(),
                ) {
                    // ◀ from next goes back to the channel it belongs to, not to whatever lies to the left.
                    LiveScheduleItem(
                        next, accentTime = true, onClick = { onOpenProgramme(next) },
                        modifier = (if (!mateLayout || (now == null && archive.isEmpty())) {
                            Modifier.focusRequester(scheduleFocus)
                        } else Modifier).then(programmeFocus(next)),
                        mateLayout = mateLayout,
                    )
                    // Up to ten more lines of the guide: the pane has room for what is coming after "next".
                    later.forEach { p ->
                        LiveScheduleItem(
                            p, accentTime = false, onClick = { onOpenProgramme(p) },
                            modifier = programmeFocus(p),
                            mateLayout = mateLayout,
                        )
                    }
                }
            }
        }
    }
    if (mateLayout) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(48.mpx)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                val clock by androidx.compose.runtime.produceState(System.currentTimeMillis()) {
                    while (true) {
                        kotlinx.coroutines.delay(60_000L - value % 60_000L)
                        value = System.currentTimeMillis()
                    }
                }
                val time = rememberSystemTimeFormatter()
                val date = tv.own.owntv.ui.format.rememberBestDateFormatter("EEEdMMM")
                Row(Modifier.padding(start = 16.mpx, top = 16.mpx), horizontalArrangement = Arrangement.spacedBy(8.mpx)) {
                    Text(time(clock), style = stageText(26, 700), color = StageColors.Text)
                    Text(date(clock), style = stageText(25, 400), color = StageColors.Muted)
                }
                programmeList(Modifier.weight(1f))
            }
            Column(
                Modifier.weight(432f / 362f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(18.mpx),
            ) {
                video()
                val programme = inspectedProgramme ?: now
                val title = programme?.title ?: channelName
                if (!title.isNullOrBlank()) {
                    Text(title, style = stageText(26, 750), color = StageColors.Text, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
                programme?.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = stageText(25, 400), color = StageColors.Muted)
                }
            }
        }
    } else {
        Column(modifier) {
            video()
            programmeList(Modifier.weight(1f, fill = false))
        }
    }

}

/**
 * One "20:30  Kingdom of the Planet of the Apes" entry under the stage, 18 px. Next has the accent
 * time and full-colour title, later is muted. Focused = FILLED.
 */
@Composable
private fun LiveScheduleItem(
    p: XtEpgEntry,
    accentTime: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    mateLayout: Boolean = false,
    status: Int? = null,
) {
    val formatTime = rememberSystemTimeFormatter()
    val a = stageAccent
    StageSurface(onClick = onClick, radius = 12.mpx, modifier = modifier) { focused ->
        if (mateLayout) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = 108.mpx).padding(horizontal = 12.mpx, vertical = 10.mpx),
                verticalArrangement = Arrangement.spacedBy(3.mpx, Alignment.CenterVertically),
            ) {
                val live = status == R.string.player_live
                if (live) {
                    Text(stringResource(R.string.player_live), style = stageText(17, 700),
                        color = if (focused) a.onAccent else StageColors.Muted)
                }
                Text(p.title, style = stageText(26, 700), color = if (focused) a.onAccent else StageColors.Text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (live) {
                    StageProgress(progressOf(p), Modifier.fillMaxWidth().padding(top = 8.mpx))
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.mpx)) {
                        Text(formatTime(p.startMs), style = stageText(21, 500),
                            color = if (focused) a.onAccent else StageColors.Muted)
                        if (status != null) {
                            Text(stringResource(status), style = stageText(17, 700),
                                color = if (focused) a.onAccent else a.accent)
                        }
                    }
                }
            }
        } else Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontFeatureSettings = Tabular, color = if (focused) a.onAccent else if (accentTime) a.accent else StageColors.Muted)) {
                    append(formatTime(p.startMs))
                }
                append("  ")
                append(p.title)
            },
            style = stageText(18, 400), color = if (focused) a.onAccent else if (accentTime) StageColors.Text else StageColors.Muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.mpx, vertical = 6.mpx),
        )
    }
}

/** Scroll only as far as the focused item, plus one row of room, needs (the TV default pins it a third down). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal val edgeScrollSpec = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        // One row of room kept ahead of the highlight, so the next row is already laid out: a held
        // ▲/▼ otherwise outran the list at the edge and stopped.
        val room = size.coerceAtMost((containerSize - size).coerceAtLeast(0f) / 2f)
        val lead = offset - room
        val trailing = offset + size + room - containerSize
        return when {
            lead >= 0f && trailing <= 0f -> 0f
            lead < 0f || size > containerSize -> lead
            else -> trailing
        }
    }
}

/** A category as the Stage sheet / column shows it: the rail item, its parsed name and its count. */
internal data class LiveCategoryEntry(
    val item: LiveRailItem,
    val label: String,
    val name: ProviderName?,
    val icon: OwnTVIcon?,
    val count: Int?,
    val mark: PlaylistMark?,
)

/**
 * Live TV's category list as the sheet and column draw it — the fixed entries with their icons, the
 * provider groups parsed into name and tags — and the "GROUPS · DE" heading above the groups. The TV
 * Guide's category sheet is this same list.
 */
@Composable
internal fun liveCategoryEntries(railItems: List<LiveRailItem>, railCounts: Map<tv.own.owntv.core.live.LiveKey, Int>): Pair<List<LiveCategoryEntry>, String> {
    val recentLabel = stringResource(R.string.content_category_recently_watched)
    val entries = railItems.map { item ->
        val label = if (item.key == tv.own.owntv.core.live.LiveKey.History) recentLabel else item.displayLabel()
        val parsed = if (item.key is tv.own.owntv.core.live.LiveKey.Folder || item.key is tv.own.owntv.core.live.LiveKey.Custom) ProviderTags.parse(label) else null
        LiveCategoryEntry(
            item = item,
            label = parsed?.name ?: label,
            name = parsed,
            icon = when (item.key) {
                tv.own.owntv.core.live.LiveKey.Favorites -> OwnTVIcon.FAVORITE
                tv.own.owntv.core.live.LiveKey.History -> OwnTVIcon.HISTORY
                tv.own.owntv.core.live.LiveKey.Catchup -> OwnTVIcon.REWIND
                tv.own.owntv.core.live.LiveKey.All -> OwnTVIcon.LIVE_TV
                else -> if (item.locked) OwnTVIcon.LOCK else null
            },
            count = if (item.sealed) null else railCounts[item.key],
            mark = null,
        )
    }
    val groupCountry = ProviderTags.sharedCountry(entries.mapNotNull { it.name })
    // A group keeps its "UK|" unless the heading below says it for every group.
    val labelled = entries.map { e -> e.name?.let { e.copy(label = ProviderTags.groupLabel(it, groupCountry)) } ?: e }
    val heading = (if (groupCountry != null) stringResource(R.string.content_live_groups_country, groupCountry) else stringResource(R.string.content_live_groups))
        .uppercase(androidx.compose.ui.text.intl.Locale.current.platformLocale)
    return labelled to heading
}

/**
 * The categories: the glass sheet (450 wide, radius 32, "Categories · Live TV") or the flat
 * column (the Movies column). Search, the fixed entries with icons and counts, then
 * "GROUPS · DE" and the provider groups with their tags, counts and playlist marks. The selected
 * category is accent text plus the dot (sheet) or the 4 px bar (column).
 *
 * Focus rules: entering lands on the open category, never a row only browsed;
 * vertical exits are trapped; Right hands focus to the channel list ([onNavigateRight]).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun LiveCategories(
    entries: List<LiveCategoryEntry>,
    selectedIndex: Int,
    groupsHeading: String,
    sheet: Boolean,
    listState: LazyListState,
    onSelect: (Int) -> Unit,
    onLongSelect: (Int) -> Unit,
    onNavigateRight: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    focusRowIndex: Int? = null,
    onRowFocused: () -> Unit = {},
    /** Which row has focus as the user moves (Movies / Series: CH± steps from it without selecting). */
    onRowFocus: (Int) -> Unit = {},
    /** The sheet's heading and the line beside it; the TV Guide says "Guide category · Same list as Live TV". */
    sheetTitle: String = stringResource(R.string.content_category_browser_title),
    sheetHint: String = stringResource(R.string.common_nav_live_tv),
    /** The category search, held by the screen's view model so it survives the player (issue: a
     *  search for one of 100 categories was gone on return). Null = kept here, for this composition. */
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    /** The category search is being typed in (the player's sheet then leaves ◀ to the text cursor). */
    onSearchEditingChange: (Boolean) -> Unit = {},
) {
    var localQuery by remember { mutableStateOf("") }
    val query = searchQuery ?: localQuery
    val setQuery: (String) -> Unit = onSearchQueryChange ?: { localQuery = it }
    val visible = remember(entries, query) {
        val q = query.trim()
        if (q.isEmpty()) entries.indices.toList() else entries.indices.filter { entries[it].label.contains(q, ignoreCase = true) }
    }
    val rowFocusers = remember(visible.size) { List(visible.size) { FocusRequester() } }
    val searchFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    // CH+/− in the categories changes the selection; the highlight follows it there.
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(selectedIndex) {
        val pos = visible.indexOf(selectedIndex)
        if (!hasFocus || pos < 0) return@LaunchedEffect
        runCatching { listState.scrollToItem(pos + 1) } // +1: the search field is item 0
        withFrameNanos { }
        runCatching { rowFocusers[pos].requestFocus() }
    }
    LaunchedEffect(focusRowIndex, visible) {
        val target = focusRowIndex ?: return@LaunchedEffect
        visible.indexOf(target).takeIf { it >= 0 }?.let { pos ->
            // A row further than the screen (a CH± jump) is not composed yet: scroll to it first.
            if (!runCatching { rowFocusers[pos].requestFocus() }.getOrDefault(false)) {
                runCatching { listState.scrollToItem(pos + 1) } // +1: the search field is item 0
                withFrameNanos { }
                runCatching { rowFocusers[pos].requestFocus() }
            }
        }
        onRowFocused()
    }
    // The search stays until it is cleared: Back inside the list clears it and returns to the field,
    // so a long filtered list is one press from the top. With no search, Back does what it always did.
    androidx.activity.compose.BackHandler(enabled = hasFocus && query.isNotEmpty()) {
        setQuery("")
        scope.launch {
            runCatching { listState.scrollToItem(0) }
            withFrameNanos { }
            runCatching { searchFocus.requestFocus() }
        }
    }
    // Where the fixed entries end and the provider groups begin (the "GROUPS · DE" heading).
    val firstGroup = entries.indexOfFirst { it.item.key is tv.own.owntv.core.live.LiveKey.Folder || it.item.key is tv.own.owntv.core.live.LiveKey.Custom }
    val rightKey = Modifier.onPreviewKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { onNavigateRight(); true } else false
    }
    val a = stageAccent
    Column(
        modifier
            .then(if (sheet) Modifier.stageGlass(StageRadii.Sheet, overContent = true).padding(horizontal = 16.mpx, vertical = 26.mpx) else Modifier),
    ) {
        if (sheet) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.mpx, end = 14.mpx, bottom = 16.mpx),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(sheetTitle, style = stageText(26, 800), color = StageColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(sheetHint, style = stageText(17, 400), color = StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.mpx))
            }
        }
        // Edge-only scrolling, as the channel list (no double step on ▼).
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides edgeScrollSpec) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged { hasFocus = it.hasFocus }
                .focusProperties {
                    onEnter = {
                        val pos = visible.indexOf(selectedIndex)
                        val target = if (pos in rowFocusers.indices) rowFocusers[pos] else searchFocus
                        if (!runCatching { target.requestFocus() }.getOrDefault(false)) {
                            scope.launch {
                                runCatching { listState.scrollToItem(if (pos >= 0) pos + 1 else 0) }
                                withFrameNanos { }
                                runCatching { target.requestFocus() }
                            }
                        }
                    }
                }
                .trapVerticalFocusExit()
                .focusGroup(),
            // Room for the 2 px outer focus ring, which the list would otherwise clip.
            contentPadding = PaddingValues(start = 4.mpx, end = 4.mpx, top = 4.mpx, bottom = 8.mpx),
        ) {
            item(key = "__search__") {
                StageSearchField(
                    query = query,
                    onQueryChange = setQuery,
                    placeholder = stringResource(R.string.content_search_categories).trimEnd('…'),
                    onEditingChange = onSearchEditingChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (sheet) 8.mpx else 0.mpx, end = if (sheet) 8.mpx else 0.mpx, bottom = if (sheet) 14.mpx else 16.mpx)
                        .focusRequester(searchFocus)
                        .then(if (query.isEmpty()) rightKey else Modifier),
                    height = if (sheet) 54.mpx else 48.mpx,
                    radius = if (sheet) 16.mpx else 15.mpx,
                    horizontalPadding = if (sheet) 16.mpx else 18.mpx,
                )
            }
            visible.forEachIndexed { pos, index ->
                val entry = entries[index]
                if (index == firstGroup && query.isBlank()) {
                    item(key = "__groups__") {
                        if (sheet) StageGroupLabel(groupsHeading, sheet = true)
                        else Text(
                            groupsHeading, style = stageText(12.5f, 800, 0.13.em), color = StageColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 14.mpx, top = 8.mpx, bottom = 8.mpx),
                        )
                    }
                }
                item(key = entry.item.key.toString()) {
                    val rowModifier = Modifier.focusRequester(rowFocusers[pos]).then(rightKey)
                        .onFocusChanged { if (it.hasFocus) onRowFocus(index) }
                    val selected = index == selectedIndex
                    if (sheet) {
                        StageSheetItem(
                            text = entry.label,
                            onClick = { onSelect(index) },
                            icon = entry.icon,
                            count = entry.count?.let { tv.own.owntv.ui.components.formatCount(it) },
                            selected = selected,
                            maxLines = 2,
                            tags = if (entry.name?.tags.isNullOrEmpty()) null else { focused ->
                                entry.name.tags.forEach { StageTag(it, onAccent = if (focused) a.onAccent else null) }
                            },
                            trailing = entry.mark?.let { m -> { _ -> StagePlaylistMark(m) } },
                            onLongClick = { onLongSelect(index) },
                            modifier = rowModifier,
                        )
                    } else {
                        LiveColumnItem(entry, selected, onClick = { onSelect(index) }, onLongClick = { onLongSelect(index) }, modifier = rowModifier)
                    }
                }
            }
        }
        }
    }
}

/**
 * `.fcat` (the Separate column): 52 high, radius 15, 18.5/600, gap 12, 2 px between rows; the
 * selected one is accent text with the 4 px glowing bar at its left edge; one tag, the count 15/700
 * dim, and the playlist's 7 px dot. Focused = FILLED.
 */
@Composable
private fun LiveColumnItem(
    entry: LiveCategoryEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val a = stageAccent
    StageSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        radius = 15.mpx,
        modifier = modifier.fillMaxWidth().padding(bottom = 2.mpx).heightIn(min = 52.mpx)
            .then(if (selected) Modifier.stageSelectedBar(a.accent, 14.mpx) else Modifier),
    ) { focused ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.mpx, vertical = 7.mpx),
            horizontalArrangement = Arrangement.spacedBy(12.mpx),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val on = if (focused) a.onAccent else null
            entry.icon?.let { OwnTVIcon(it, on ?: StageColors.Muted, Modifier.size(20.mpx)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.mpx)) {
                Text(
                    entry.label, style = stageText(18.5f, 600),
                    color = on ?: if (selected) a.accent else stageTone(Color(0xFFCDD7D3), StageColors.ItemText),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                // Tags on their own line, so a long name is never cut for them.
                val tags = entry.name?.tags.orEmpty()
                if (tags.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.mpx)) { tags.forEach { StageTag(it, onAccent = on) } }
            }
            entry.count?.let { Text(tv.own.owntv.ui.components.formatCount(it), style = stageText(15, 700), color = on ?: StageColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            entry.mark?.let { m -> Box(Modifier.size(7.mpx).background(m.shownColor, RoundedCornerShape(50))) }
        }
    }
}
