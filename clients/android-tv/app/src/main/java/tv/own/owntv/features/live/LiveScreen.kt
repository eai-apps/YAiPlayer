package tv.own.owntv.features.live

import tv.own.owntv.core.mip.reportLater
import tv.own.owntv.ui.paging.steadyKey
import tv.own.owntv.ui.paging.at
import app.yai.shells.vizo.vizoBackdrop
import tv.own.owntv.core.parser.XtEpgEntry
import tv.own.owntv.ui.components.onDpadLeft
import tv.own.owntv.core.epg.displayLogoUrl
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.focus.FocusRequester as RowFocus
import tv.own.owntv.ui.theme.mpx
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import androidx.tv.material3.Text
import app.yai.shells.mate.MatePanels
import app.yai.shells.mate.mateListShift
import app.yai.shells.mate.mateStageShift
import tv.own.owntv.R
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import tv.own.owntv.core.customize.CustomizeKeys
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.ContentOrderEntity
import tv.own.owntv.features.categorylock.focusListAfterSheet
import tv.own.owntv.features.categorylock.rememberListPinFocus
import tv.own.owntv.features.customize.MoveToCategoryDialog
import tv.own.owntv.features.settings.SettingsViewModel
import tv.own.owntv.core.settings.PanelSection
import tv.own.owntv.features.settings.data.computePanelWidths
import tv.own.owntv.features.settings.rememberPanelShares
import tv.own.owntv.features.shell.components.RailCategoryMenu
import tv.own.owntv.ui.components.MoveOrderOverlay
import tv.own.owntv.ui.components.chNavPaging
import tv.own.owntv.ui.components.longPressMenuGuard
import tv.own.owntv.ui.components.trapAllFocusExit
import tv.own.owntv.core.model.ContentMenu
import tv.own.owntv.ui.components.MenuAction
import tv.own.owntv.ui.components.arranged
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.components.OwnTVSpinner
import tv.own.owntv.ui.components.TextInputDialog
import tv.own.owntv.ui.components.gridFocusTarget
import tv.own.owntv.ui.format.rememberBestDateFormatter
import tv.own.owntv.ui.format.rememberSystemTimeFormatter
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.core.live.ProviderTags

/** Live TV: the channel list, the stage beside it and the categories as a sheet or a column. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun LiveScreen(
    onFullscreen: () -> Unit,
    onChildFocused: () -> Unit,
    previewEnabled: Boolean = true,
    restoreFocus: Boolean = false,
    onRestored: () -> Unit = {},
    modifier: Modifier = Modifier,
    /**
     * Pins the list to one folder and takes the category rail away — how More → Favourites and
     * More → History show channels without a second copy of this list existing.
     */
    lockedKey: LiveKey? = null,
    /** Guide view (Live TV tool row): opens the TV Guide until an in-place guide exists. */
    onOpenGuide: () -> Unit = {},
    /** Mate: its panels to the left of the channels (owner 26.12, п.356–364); null = another theme. */
    mate: app.yai.shells.mate.MateShell? = null,
    /**
     * Vizo (owner 24.12, п.267): the categories ARE the theme's home, so ◀ and Back go there. This screen's own
     * category grid (small tiles, no header) is opened only to edit one: [editCategory], from holding OK on the home.
     */
    onCategoriesHome: (() -> Unit)? = null,
    editCategory: LiveKey? = null,
    onEditConsumed: () -> Unit = {},
    /** Vizo (owner 25.12, п.314): the playlist, the guide or the portal anew — the same window as Classic's. */
    onResync: (() -> Unit)? = null,
) {
    val mateLayout = mate != null
    val vm: LiveViewModel = koinViewModel()
    val lockVm: tv.own.owntv.features.categorylock.CategoryLockViewModel = koinViewModel()
    // Locking and unlocking are one pair: the pin belongs to this screen's lifetime, not to the view
    // model's. On the television that view model is a single instance shared with the browse section,
    // so a pin left behind froze its category rail. `DisposableEffect` (not `LaunchedEffect`) also
    // means the pin is in place before the first frame, so the list never flashes the wrong folder.
    if (lockedKey != null) {
        val pinned = lockedKey
        DisposableEffect(pinned) {
            vm.lock(pinned)
            onDispose { vm.unlock() }
        }
    }
    val railItems by vm.railItems.collectAsStateWithLifecycle()
    val providerNames by vm.providerNames.collectAsStateWithLifecycle()
    val railFocus = remember { FocusRequester() }
    val selectedKey by vm.selectedKey.collectAsStateWithLifecycle()
    val archiveOnly by vm.archiveOnly.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val favoriteIds by vm.favoriteIds.collectAsStateWithLifecycle()
    val showChannelNumbers by vm.showChannelNumbers.collectAsStateWithLifecycle()
    val externalPlayerOn by vm.externalPlayerOn.collectAsStateWithLifecycle()
    val catchupPlayer by vm.catchupPlayer.collectAsStateWithLifecycle()
    // Owner 16.11 (speed): the channel under the cursor and the list's scroll offset change on every key
    // press and every scrolled pixel. Read at this level they recomposed the WHOLE Live TV screen each time;
    // they are now read only inside lambdas, effects (snapshotFlow) and the small scopes that show them.
    val previewChannelState = vm.previewChannel.collectAsStateWithLifecycle()
    val previewChannel by previewChannelState
    val previewArmed by vm.previewArmed.collectAsStateWithLifecycle()
    val previewBlockedSingleSession by vm.previewBlockedSingleSession.collectAsStateWithLifecycle()
    val nowNextState = vm.nowNext.collectAsStateWithLifecycle()
    val nowNext by nowNextState
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    /** The search field's keyboard is open — ◀ then moves the text cursor, not to Categories. */
    var searchEditing by remember { mutableStateOf(false) }
    val sortMode by vm.sortMode.collectAsStateWithLifecycle()
    val livePreviewSetting by vm.livePreviewEnabled.collectAsStateWithLifecycle()
    val channels = vm.channels.collectAsLazyPagingItems()
    val moveState by vm.moveState.collectAsStateWithLifecycle()
    val categoryMoveState by vm.categoryMoveState.collectAsStateWithLifecycle()

    // Current programme title for each loaded channel (id → title), against the stored guide. Drives
    // the small "now playing" subtitle on each channel row. Channels with no guide are absent from the
    // map → their row shows no second line.
    //
    // An appended page asks only about the channels it added; the view model keeps the rest. This
    // used to re-query every loaded channel on every append and again every 60 seconds, which deep
    // in a large category was a dozen chunked queries a minute to learn nothing new.
    val nowPlaying by vm.nowPlaying.collectAsStateWithLifecycle()
    val loadedChannels = channels.itemSnapshotList.items.filterNotNull()
    LaunchedEffect(loadedChannels.size, loadedChannels.firstOrNull()?.id, loadedChannels.lastOrNull()?.id) {
        vm.ensureNowPlaying(loadedChannels)
    }

    var listFirstDrawnReported by remember { mutableStateOf(false) }
    if (!listFirstDrawnReported && channels.itemCount > 0) {
        androidx.compose.runtime.SideEffect {
            listFirstDrawnReported = true
            tv.own.owntv.core.CorePerf.log { "perf_list_first_drawn items=${channels.itemCount} at=${android.os.SystemClock.elapsedRealtime()}" }
        }
    }

    // Turnover happens on the minute, so wait for the next one rather than 60s from mount — otherwise
    // rows change late and at different instants from each other.
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            kotlinx.coroutines.delay(60_000 - (now % 60_000))
            vm.refreshNowPlaying(channels.itemSnapshotList.items.filterNotNull())
        }
    }
    // Preview runs only when the player isn't busy (previewEnabled) AND the user hasn't turned it off.
    // Owner 23.12: tiles, grid and posters take the whole width, so there is no window for a preview — and none may
    // go on sounding behind them (after full screen the channel would otherwise continue as a preview).
    // With the fog on there is something to look at behind them, so the channel plays on (п.250).
    val fogOn = app.yai.shells.vizo.LocalShellModes.current.fog
    // Owner 28.12 (п.413): Vizo's favourites stand under their categories on a page of their own, whatever the view.
    val favGrouped = !mateLayout && app.yai.shells.vizo.LocalShellModes.current.selected == app.yai.shells.vizo.ShellMode.VIZO &&
        selectedKey == LiveKey.Favorites && searchQuery.isBlank() && !archiveOnly
    val noPreviewPane = !fogOn && !mateLayout && app.yai.shells.vizo.LocalShellModes.current.let {
        it.selected == app.yai.shells.vizo.ShellMode.VIZO && (LiveViewMode.of(it.liveView) != LiveViewMode.LIST || favGrouped)
    }
    val effectivePreview = previewEnabled && (livePreviewSetting || fogOn) && !noPreviewPane
    LaunchedEffect(noPreviewPane, previewEnabled) { if (noPreviewPane && previewEnabled) vm.silencePreview() }

    // NOTE: do NOT stop the player when LiveScreen leaves composition — going fullscreen disposes
    // this screen, and stopping here would abort the stream that was just started. Playback is
    // stopped on fullscreen exit (shell BackHandler) instead.

    // In-pane preview: play the focused channel after the focus settles (400ms; was 700). Disabled while the
    // fullscreen/mini player owns the surface (previewEnabled=false) to avoid two surfaces fighting.
    // «Превью активного канала» (default, owner 15.11): the preview keeps the active channel — the last one
    // watched, else the first one started here — and focus moving down the list changes only the guide.
    val previewFollowsFocus by vm.livePreviewFollowsFocus.collectAsStateWithLifecycle()
    val activePreview by vm.activePreviewChannel.collectAsStateWithLifecycle()
    val previewTargetState = remember {
        androidx.compose.runtime.derivedStateOf { if (previewFollowsFocus) previewChannel else activePreview ?: previewChannel }
    }
    LaunchedEffect(effectivePreview, previewArmed) {
        // previewArmed gates the case where the last channel was restored on startup — we don't auto-preview
        // it until the user actually focuses a channel (then it plays normally).
        if (!effectivePreview || !previewArmed) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { previewTargetState.value }
            .distinctUntilChanged { a, b -> a?.id == b?.id }
            .collectLatest { ch ->
                if (ch == null) return@collectLatest
                delay(400)
                vm.playPreview(ch)
            }
    }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val selFocus = remember { FocusRequester() }
    val firstItemFocus = remember { FocusRequester() }
    // Owner 13.12 (п.195/199): in the Vizo theme the list can be a list, tiles, a grid or posters (like Televizo).
    val vizoTheme = app.yai.shells.vizo.LocalShellModes.current.selected == app.yai.shells.vizo.ShellMode.VIZO
    val shellModes = app.yai.shells.vizo.LocalShellModes.current
    val viewMode = LiveViewMode.of(shellModes.liveView)
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var viewMenu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var vizoSearch by remember { mutableStateOf(false) }
    val gridView = vizoTheme && !mateLayout && (viewMode != LiveViewMode.LIST || favGrouped)
    // Right from the rail on an empty list: the list's search box, so a search with no results can be cleared.
    val listSearchFocus = remember { FocusRequester() }

    // CH+- key paging: shared settings + a hoisted rail state so the same modifier can page both the
    // category rail and this channel list. Channel-list pane focus is tracked separately from rail
    // focus so chNavPaging only consumes the keys for whichever pane is active.
    val settingsVm: SettingsViewModel = koinViewModel()
    val chNavEnabled by settingsVm.chNavEnabled.collectAsStateWithLifecycle()
    val chNavUpSkip by settingsVm.chNavUpSkip.collectAsStateWithLifecycle()
    val chNavDownSkip by settingsVm.chNavDownSkip.collectAsStateWithLifecycle()
    val rememberLive by settingsVm.rememberLastLive.collectAsStateWithLifecycle()

    // "Remember last item per category": ON → each category keeps its own scroll position via a per-category
    // state map (so A→B→A lands back where you were in A). OFF → reset the shared state to the top whenever
    // the category changes (fixes the cross-category scroll-leak bug).
    val perCategoryStates = remember { mutableStateMapOf<LiveKey, androidx.compose.foundation.lazy.LazyListState>() }
    val perCategoryChannelIds = remember { mutableStateMapOf<LiveKey, Long>() }
    val effectiveListState =
        if (rememberLive) perCategoryStates.getOrPut(selectedKey) { androidx.compose.foundation.lazy.LazyListState() }
        else listState
    // Owner 28.12 (п.420): only a new category starts at the top, not a page composed again.
    var scrolledFor by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(selectedKey.toString()) }
    LaunchedEffect(selectedKey, rememberLive) {
        if (!rememberLive && scrolledFor != selectedKey.toString()) runCatching { listState.scrollToItem(0) }
        scrolledFor = selectedKey.toString()
    }
    LaunchedEffect(effectiveListState, channels, gridView) {
      androidx.compose.runtime.snapshotFlow {
          listOf(
              (if (gridView) gridState.firstVisibleItemIndex else effectiveListState.firstVisibleItemIndex).toLong(),
              (if (gridView) gridState.firstVisibleItemScrollOffset else effectiveListState.firstVisibleItemScrollOffset).toLong(),
              previewChannel?.id ?: -1L,
              channels.itemCount.toLong(),
          )
      }.collectLatest {
        kotlinx.coroutines.delay(400)
        val info = if (gridView) gridState.layoutInfo.visibleItemsInfo.map { it.index } else effectiveListState.layoutInfo.visibleItemsInfo.map { it.index }
        if (info.isEmpty() || channels.itemCount <= 0) return@collectLatest
        val window = tv.own.owntv.extras.epg.VisibleEpgPrefetcher.visibleWindow(
            visibleIndices = info,
            totalCount = channels.itemCount,
            buffer = 3,
        )
        if (window.isEmpty()) return@collectLatest
        val windowChannels = window.mapNotNull { channels.peek(it) }
        vm.prefetchVisibleChannels(windowChannels)
      }
    }
    val catListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val categoryQuery by vm.categoryQuery.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var channelPaneFocused by remember { mutableStateOf(false) }
    var railPaneFocused by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ChannelEntity?>(null) }
    var matchingEpg by remember { mutableStateOf<ChannelEntity?>(null) }
    var offsettingEpg by remember { mutableStateOf<ChannelEntity?>(null) }
    var catchupChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    // The channel the "Schedule recording…" dialog is open for (#2).
    var schedulingChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    // Programme picked in the catch-up dialog, awaiting the "Watch from start / Watch channel" choice.
    // The Live picker used to start the archive straight from the pick, so the same programme opened
    // from the Guide (which asks) and from here behaved differently — this makes the two match.
    var catchupDetail by remember {
        mutableStateOf<Pair<ChannelEntity, tv.own.owntv.core.database.entity.EpgProgrammeEntity>?>(null)
    }
    var yesterdayChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var contextChannel by remember { mutableStateOf<ChannelEntity?>(null) } // long-press quick menu
    // Multiview: whether the menu offers it at all, how many tiles the grid has, and the confirmation
    // after a channel is kept (null = nothing to say).
    val liveSettings = koinInject<tv.own.owntv.core.settings.SettingsRepository>()
    val multiviewEnabled by liveSettings.multiviewEnabled.collectAsStateWithLifecycle(false)
    val multiviewTiles by liveSettings.multiviewTiles.collectAsStateWithLifecycle(
        tv.own.owntv.core.live.DEFAULT_MULTIVIEW_TILES,
    )
    // Also says where a scheduled recording landed ("Will record Sat 21:00").
    val multiviewToast = tv.own.owntv.ui.components.rememberInAppToast()
    val recordingChannelIds by vm.recordingChannelIds.collectAsStateWithLifecycle()
    // Resolved through resources rather than stringResource: the count is only known inside the click.
    val multiviewRes = androidx.compose.ui.platform.LocalContext.current.resources
    var contextCategory by remember { mutableStateOf<LiveRailItem?>(null) }
    // The rail row a category menu was opened from, kept after the menu closes so the cursor can go
    // back to that exact row. Held as a key, not an index: a Move changes the row's position.
    var contextCategoryKey by remember { mutableStateOf<LiveKey?>(null) }
    var railFocusRow by remember { mutableStateOf<Int?>(null) }
    // The channel the "Move to category…" flow is moving, with the origin captured at
    // menu-open time (the rail can't change under the modal, but capturing is still safer).
    var moveItem by remember { mutableStateOf<ChannelEntity?>(null) }
    var moveOriginKey by remember { mutableStateOf<String?>(null) }
    var moveOriginName by remember { mutableStateOf<String?>(null) }
    var creatingCategory by remember { mutableStateOf(false) }
    // When the long-press menu closes (Cancel, Favourite, Hide) WITHOUT opening another dialog, return focus
    // to the channel it was opened from — otherwise focus falls back to the nav panel.
    var contextMenuOpen by remember { mutableStateOf(false) }
    // Id of the channel the context menu was opened on, plus a dedicated requester bound to that row.
    // The previous restore was racy (delay(60) + selFocus bound to the *previewed* channel): when the
    // menu scrim disposed the focused menu button, Compose auto-restored focus and the category rail's
    // entry-redirect pinned it to the rail before selFocus.requestFocus() ran. Tracking the long-press
    // target by id and binding a dedicated requester makes the restore deterministic.
    var contextChannelId by remember { mutableStateOf<Long?>(null) }
    val contextFocus = remember { FocusRequester() }
    var enteringMoveMode by remember { mutableStateOf(false) }
    LaunchedEffect(moveState) { if (moveState != null) enteringMoveMode = false }
    // Bring row [idx] on screen only when it is not already fully there: returning focus to a row
    // that is visible must not yank the list so that row jumps to the top.
    suspend fun jumpTo(idx: Int) {
        runCatching { if (gridView) gridState.scrollToItem(idx) else effectiveListState.scrollToItem(idx) }
    }
    suspend fun revealRow(idx: Int) {
        if (gridView) {
            val grid = gridState.layoutInfo
            val cell = grid.visibleItemsInfo.firstOrNull { it.index == idx }
            val shown = cell != null && cell.offset.y >= 0 && cell.offset.y + cell.size.height <= grid.viewportEndOffset
            if (!shown) jumpTo(idx)
            return
        }
        val info = effectiveListState.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.index == idx }
        val fullyVisible = row != null && row.offset >= info.viewportStartOffset && row.offset + row.size <= info.viewportEndOffset
        if (!fullyVisible) runCatching { effectiveListState.scrollToItem(idx) }
    }
    // One requester per row position, for ▲/▼ stepping. Only composed rows are attached.
    val rowRequesters = remember { HashMap<Int, RowFocus>() }
    // The first tile of the Vizo page has one requester under both names.
    fun rowFocus(i: Int): RowFocus = if (gridView && i == 0) firstItemFocus else rowRequesters.getOrPut(i) { RowFocus() }
    // Move to row [i]: scroll just enough to show it with one row of room (the edge-scroll rule), wait for
    // it to be laid out, then focus it. Works for a held key: nothing depends on focus search.
    // The row a burst of presses is heading for: every press counts from there, not from the row that
    // still has focus, and the newest press cancels the step still in flight.
    var stepTarget by remember { mutableStateOf<Int?>(null) }
    var stepJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun stepTo(i: Int) {
        stepTarget = i
        stepJob?.cancel()
        stepJob = scope.launch {
            val info = effectiveListState.layoutInfo
            val row = info.visibleItemsInfo.firstOrNull { it.index == i }
            val step = ((info.visibleItemsInfo.firstOrNull()?.size ?: 0) + info.mainAxisItemSpacing).toFloat()
            val delta = when {
                row == null -> if (i > (info.visibleItemsInfo.lastOrNull()?.index ?: 0)) step else -step
                row.offset - step < info.viewportStartOffset -> row.offset - step - info.viewportStartOffset
                row.offset + row.size + step > info.viewportEndOffset -> row.offset + row.size + step - info.viewportEndOffset
                else -> 0f
            }
            if (delta != 0f) runCatching { effectiveListState.scrollBy(delta) }
            if (effectiveListState.layoutInfo.visibleItemsInfo.none { it.index == i }) runCatching { effectiveListState.scrollToItem(i) }
            withFrameNanos { }
            runCatching { rowFocus(i).requestFocus() }
            stepTarget = null
        }
    }
    // Land focus back on the long-pressed channel's row (or a sensible fallback if it's gone).
    suspend fun restoreToContextRow() {
        val targetId = contextChannelId
        if (targetId == null) { runCatching { selFocus.requestFocus() }; return }

        val idx = channels.itemSnapshotList.items.indexOfFirst { it.id == targetId }
        if (idx >= 0) {
            revealRow(idx)
            withFrameNanos { } // wait one frame so the row is laid out and contextFocus is attached
            runCatching { if (gridView) rowFocus(channels.itemSnapshotList.indexOfFirst { it?.id == targetId }).requestFocus() else contextFocus.requestFocus() }
        } else {
            // Row is gone (e.g. "Hide channel" removed it) — clear the anchor and land on the first row.
            contextChannelId = null
            runCatching { firstItemFocus.requestFocus() }
        }
    }
    LaunchedEffect(contextChannel) {
        val opened = contextChannel != null
        if (opened) { contextMenuOpen = true; return@LaunchedEffect }
        if (!contextMenuOpen) return@LaunchedEffect
        contextMenuOpen = false
        // A follow-up dialog (rename / match EPG / catch-up / move) grabs focus itself — only restore
        // for plain closes (Cancel, Favourite, Hide, Close). Those dialogs restore on their own close.
        if (renaming != null || matchingEpg != null || offsettingEpg != null || catchupChannel != null || schedulingChannel != null || enteringMoveMode ||
            moveItem != null || creatingCategory
        ) return@LaunchedEffect
        restoreToContextRow()
    }
    // The context menu closes before the shared Move-to-category dialog opens. Treat both the move
    // picker and its nested New-category prompt as one focus-owning flow, then restore the original
    // row only after the whole flow closes. Otherwise the menu-close effect can steal focus behind
    // the new dialog.
    var moveCategoryWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(moveItem, creatingCategory) {
        if (moveItem != null || creatingCategory) {
            moveCategoryWasOpen = true
        } else if (moveCategoryWasOpen) {
            moveCategoryWasOpen = false
            restoreToContextRow()
        }
    }
    // Rename restoration: re-assert row focus after dialog closes.
    var renameWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(renaming) {
        if (renaming != null) { renameWasOpen = true; return@LaunchedEffect }
        if (!renameWasOpen) return@LaunchedEffect
        renameWasOpen = false
        repeat(5) {
            delay(200)
            restoreToContextRow()
        }
    }
    // Catch-up restoration.
    var catchupWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(catchupChannel, catchupDetail) {
        if (catchupChannel != null || catchupDetail != null) { catchupWasOpen = true; return@LaunchedEffect }
        if (!catchupWasOpen) return@LaunchedEffect
        catchupWasOpen = false
        restoreToContextRow()
    }
    // Schedule-recording restoration.
    var schedulingWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(schedulingChannel) {
        if (schedulingChannel != null) { schedulingWasOpen = true; return@LaunchedEffect }
        if (!schedulingWasOpen) return@LaunchedEffect
        schedulingWasOpen = false
        restoreToContextRow()
    }
    // Channel reorder restoration.
    var reorderWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(moveState) {
        if (moveState != null) { reorderWasOpen = true; return@LaunchedEffect }
        if (!reorderWasOpen) return@LaunchedEffect
        reorderWasOpen = false
        restoreToContextRow()
    }
    // The Match EPG dialog grabbed focus while open — when it closes (pick/clear/dismiss), put focus
    // back on the channel it was opened for instead of letting it fall to the nav panel.
    var matchEpgWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(matchingEpg) {
        if (matchingEpg != null) { matchEpgWasOpen = true; return@LaunchedEffect }
        if (!matchEpgWasOpen) return@LaunchedEffect
        matchEpgWasOpen = false
        restoreToContextRow()
        // Picking a match rewrites customizations, which recreates the pager on its own schedule —
        // the rebuilt rows land a moment later and yank focus off the row we just restored, and the
        // exact timing varies with list size. Re-assert the target row briefly instead of racing a
        // single load-state transition.
        repeat(5) {
            delay(200)
            restoreToContextRow()
        }
    }
    // Same for the EPG-offset dialog: it owns focus while open, so hand it back to the channel row.
    var epgOffsetWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(offsettingEpg) {
        if (offsettingEpg != null) { epgOffsetWasOpen = true; return@LaunchedEffect }
        if (!epgOffsetWasOpen) return@LaunchedEffect
        epgOffsetWasOpen = false
        restoreToContextRow()
    }
    // Category rail focus restoration.
    var contextCategoryWasOpen by remember { mutableStateOf(false) }
    var categoryMoveWasOpen by remember { mutableStateOf(false) }
    // Land on the row the menu was opened from; fall back to the column if that row is gone (Hide).
    fun restoreToContextCategory() {
        val row = contextCategoryKey?.let { k -> railItems.indexOfFirst { it.key == k } }?.takeIf { it >= 0 }
        contextCategoryKey = null
        if (row != null && !mateLayout) railFocusRow = row else runCatching { railFocus.requestFocus() }
    }
    LaunchedEffect(contextCategory, categoryMoveState) {
        if (contextCategory != null) contextCategoryWasOpen = true
        if (categoryMoveState != null) categoryMoveWasOpen = true

        if (contextCategory == null && contextCategoryWasOpen && categoryMoveState == null) {
            contextCategoryWasOpen = false
            if (!categoryMoveWasOpen) {
                kotlinx.coroutines.delay(60)
                restoreToContextCategory()
            }
        }
        if (categoryMoveState == null && categoryMoveWasOpen) {
            categoryMoveWasOpen = false
            kotlinx.coroutines.delay(60)
            restoreToContextCategory()
        }
    }
    // Returning from fullscreen: scroll to and focus the channel you were watching (waits for the list to load).
    // Also used by "Startup → Live · Favorites": there's no remembered channel yet, so land on the first row
    // (not the nav panel).
    // Owner 15.11: after «Продолжить» the screen is composed fresh with the list at its top. The shell no
    // longer moves focus to the rail when the player closes over Live TV, so ONE successful focus is enough:
    // beta-22 kept re-asserting it (and re-scrolling) for several frames, which fought the remote and made
    // the menu feel frozen (owner 15.11 23:58). Stops at the first success, at a category change, or ~1.5 s.
    LaunchedEffect(restoreFocus, channels.itemCount > 0) {
        if (!restoreFocus || channels.itemCount == 0) return@LaunchedEffect
        val ch = previewChannel
        if (ch == null) {
            withFrameNanos { }
            runCatching { firstItemFocus.requestFocus() }
            onRestored()
            return@LaunchedEffect
        }
        val startKey = selectedKey
        var askedReveal = false
        var focused = false
        var lastIdx = -1
        for (attempt in 0 until RESTORE_ATTEMPTS) {
            if (selectedKey != startKey) { focused = true; break } // the user moved on
            if (vm.reveal.value != null) { focused = true; break } // the reveal path owns it now
            val idx = channels.itemSnapshotList.indexOfFirst { it?.id == ch.id }
            lastIdx = idx
            if (idx >= 0) {
                if (attempt == 0 || !focused) revealRow(idx)
                withFrameNanos { }
                focused = runCatching { selFocus.requestFocus() }.getOrDefault(false) ||
                    runCatching { rowFocus(idx).requestFocus() }.getOrDefault(false)
                if (focused) break
            } else if (!askedReveal && vm.positionInSelected(ch.id) == null) {
                // The channel is not in this category at all (another one was just opened): its first row, at once.
                break
            } else if (!askedReveal) {
                // Not among the rows loaded yet (deep in a long category): find its place and scroll there.
                askedReveal = true
                vm.revealInSelected(ch.id)
            }
            delay(100)
        }
        if (!focused) {
            tv.own.owntv.player.LiveDiagnosticsLog.event(
                "focus-restore miss: channel=${ch.id} key=$selectedKey loadedIdx=$lastIdx rows=${channels.itemCount} reveal=$askedReveal",
            )
            runCatching { firstItemFocus.requestFocus() }
        }
        onRestored()
    }
    // Owner 20.11: Live TV → Settings (error log…) → back to Live TV: the channel kept playing in the preview,
    // but the list opened at its top («Кинозалы»), not at that channel. Coming back from the player was right
    // (restoreFocus); arriving from another section was not. The list now scrolls to the playing channel —
    // focus stays where it is (the rail), and → lands on that row (focusChannelList finds it loaded).
    LaunchedEffect(Unit) {
        if (restoreFocus) return@LaunchedEffect
        val ch = previewChannel ?: return@LaunchedEffect
        repeat(30) {
            if (vm.reveal.value != null) return@LaunchedEffect
            if (channels.itemCount > 0) {
                val idx = channels.itemSnapshotList.indexOfFirst { it?.id == ch.id }
                if (idx >= 0) { revealRow(idx); return@LaunchedEffect }
                val pos = vm.positionInSelected(ch.id) ?: return@LaunchedEffect
                jumpTo(pos.coerceAtMost(channels.itemCount - 1))
            }
            delay(100)
        }
    }
    // Search's "Go to channel": scroll to where the channel sits so that part of the list loads, find
    // its row by id and focus it. The list can still be the old category's for a moment, so focus is
    // re-asserted for a short while; nothing found after ~5 s lands on the first row.
    val reveal by vm.reveal.collectAsStateWithLifecycle()
    LaunchedEffect(reveal, selectedKey) {
        val r = reveal ?: return@LaunchedEffect
        if (selectedKey != r.key) return@LaunchedEffect
        if (rememberLive) perCategoryChannelIds[selectedKey] = r.id
        var found = false
        for (attempt in 0 until 50) {
            if (channels.itemCount > 0) {
                val idx = channels.itemSnapshotList.indexOfFirst { it?.id == r.id }
                if (idx >= 0) {
                    revealRow(idx)
                    withFrameNanos { }
                    if (runCatching { selFocus.requestFocus() }.getOrDefault(false) ||
                        runCatching { rowFocus(idx).requestFocus() }.getOrDefault(false)) found = true
                    // A short hold only (was 8 tries): longer, it fought the remote.
                    if (found && attempt >= 3) break
                } else {
                    jumpTo(r.position.coerceAtMost(channels.itemCount - 1))
                }
            }
            delay(100)
        }
        if (!found) {
            tv.own.owntv.player.LiveDiagnosticsLog.event("focus-reveal miss: channel=${r.id} key=${r.key} position=${r.position} rows=${channels.itemCount}")
            runCatching { firstItemFocus.requestFocus() }
        }
        vm.revealDone()
    }

    val selectedIndex = railItems.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
    val selectedItem = railItems.getOrNull(selectedIndex)
    val selectedLabel = selectedItem?.displayLabel() ?: stringResource(R.string.content_category_all_channels)

    val liveLayout by vm.liveLayout.collectAsStateWithLifecycle()
    val nowProgrammes by vm.nowProgrammes.collectAsStateWithLifecycle()
    val playlistMarks by vm.playlistMarks.collectAsStateWithLifecycle()
    // Separate panels keeps the categories on screen; the Stage layout opens them as a sheet on Left.
    val separate = !mateLayout && !gridView && liveLayout == tv.own.owntv.core.settings.SettingsRepository.LiveLayout.SEPARATE && lockedKey == null
    var categoriesOpen by remember { mutableStateOf(false) }
    var sheetHadFocus by remember { mutableStateOf(false) }
    // The current channel's row. After a long-press that row carries contextFocus instead of selFocus
    // (gridFocusTarget prefers it), so both are tried before falling back to the first row.
    fun focusCurrentRow(): Boolean = if (favGrouped) {
        runCatching { firstItemFocus.requestFocus() }.getOrDefault(false)
    } else if (gridView) {
        // The Vizo page's tiles keep one requester each, by place: swapping them under the cursor made it stumble.
        val target = if (rememberLive) perCategoryChannelIds[selectedKey] ?: previewChannel?.id else previewChannel?.id
        val at = channels.itemSnapshotList.indexOfFirst { it != null && it.id == target }
        (at >= 0 && runCatching { rowFocus(at).requestFocus() }.getOrDefault(false)) ||
            runCatching { rowFocus(gridState.firstVisibleItemIndex).requestFocus() }.getOrDefault(false)
    } else
        runCatching { selFocus.requestFocus() }.getOrDefault(false) ||
            runCatching { contextFocus.requestFocus() }.getOrDefault(false) ||
            runCatching { firstItemFocus.requestFocus() }.getOrDefault(false)
    val categoriesVisible = lockedKey == null && (separate || categoriesOpen || (mateLayout && shellModes.mateLevel > 0))
    val railCounts by (if (categoriesVisible) vm.railCounts else remember { kotlinx.coroutines.flow.MutableStateFlow(emptyMap<LiveKey, Int>()) })
        .collectAsStateWithLifecycle()
    val scheduleFocus = remember { FocusRequester() }
    val mateFooterFocus = remember { FocusRequester() }
    val fogSource = remember { app.yai.shells.vizo.FogSource() }
    var openProgramme by remember { mutableStateOf<Pair<ChannelEntity, tv.own.owntv.core.parser.XtEpgEntry>?>(null) }
    LaunchedEffect(categoriesOpen) {
        if (categoriesOpen) { withFrameNanos { }; runCatching { railFocus.requestFocus() } }
        // However the sheet closed (Back, a pick, ◀ to the rail), the next one starts fresh.
        else sheetHadFocus = false
    }

    // Focus from the categories to the channel list: the remembered channel, else the first row (a
    // locked category's Enter PIN button holds its requester), else the search field.
    fun focusChannelList() {
        val targetId = if (rememberLive) perCategoryChannelIds[selectedKey] ?: previewChannel?.id else previewChannel?.id
        scope.launch {
            if (channels.itemCount > 0) {
                val loadedIdx = if (targetId != null) channels.itemSnapshotList.indexOfFirst { it?.id == targetId } else -1
                if (targetId != null && loadedIdx < 0) { vm.revealInSelected(targetId); return@launch }
                val targetIdx = loadedIdx.takeIf { it >= 0 } ?: 0
                revealRow(targetIdx)
                withFrameNanos { }
                repeat(3) {
                    if (targetId != null && focusCurrentRow()) return@launch
                    if (runCatching { firstItemFocus.requestFocus() }.getOrDefault(false)) return@launch
                    withFrameNanos { }
                }
            } else if (!runCatching { firstItemFocus.requestFocus() }.getOrDefault(false)) {
                runCatching { listSearchFocus.requestFocus() }
            }
        }
    }
    // Mate: whichever way the panels closed (▶, a pick, «ТВ» in the menu), the cursor returns to the channels.
    if (mateLayout) {
        val backToList by androidx.compose.runtime.rememberUpdatedState<() -> Unit> { focusChannelList() }
        LaunchedEffect(Unit) {
            // A search typed into another theme's category sheet would hide categories here.
            vm.setCategoryQuery("")
            var was = shellModes.mateLevel
            androidx.compose.runtime.snapshotFlow { shellModes.mateLevel }.collect { level ->
                if (level == 0 && was > 0) { withFrameNanos { }; backToList() }
                was = level
            }
        }
    }
    val listPin = rememberListPinFocus(channels.itemCount, firstItemFocus, { revealRow(0) }) { focusChannelList() }
    // Back closes the sheet: one level out, to the current row (or the list's way in when a lock emptied it).
    LaunchedEffect(editCategory, railItems.isNotEmpty()) {
        val item = editCategory?.let { k -> railItems.firstOrNull { it.key == k } } ?: return@LaunchedEffect
        categoriesOpen = true
        contextCategory = item
        contextCategoryKey = item.key
        onEditConsumed()
    }
    BackHandler(enabled = categoriesOpen && onCategoriesHome != null) { onCategoriesHome?.invoke() }
    BackHandler(enabled = categoriesOpen && onCategoriesHome == null) { categoriesOpen = false; focusListAfterSheet(scope, ::focusCurrentRow, { channelPaneFocused }, ::focusChannelList) }
    // ◀ Categories, from a row, the search field or a locked category's Enter PIN: the sheet (Stage) or the column (Separate).
    fun openCategories() { if (mateLayout) shellModes.mateLevel = app.yai.shells.mate.MateLevel.CATEGORIES else if (onCategoriesHome != null) onCategoriesHome() else if (separate) runCatching { railFocus.requestFocus() } else categoriesOpen = true }

    val (categoryEntries, groupsHeading) = liveCategoryEntries(railItems, railCounts)
    val headerLabel = if (selectedItem?.key is LiveKey.Folder || selectedItem?.key is LiveKey.Custom) ProviderTags.parse(selectedLabel).name else selectedLabel

    // CH± in the categories moves the highlight only; OK picks.
    var catFocusIndex by remember { mutableStateOf<Int?>(null) }
    // Browsing the categories (or the search field) keeps the preview playing, like a TV: only picking
    // another channel or leaving Live TV changes it.
    val categoriesModifier = Modifier
        .onFocusChanged {
            railPaneFocused = it.hasFocus
            // The sheet closes when focus leaves it (◀ to the rail) — not while its own menus are open,
            // and not on the "unfocused" report every node gets when it first attaches.
            if (it.hasFocus) sheetHadFocus = true
            else if (sheetHadFocus && categoriesOpen && contextCategory == null && categoryMoveState == null && !lockVm.prompting) {
                sheetHadFocus = false
                categoriesOpen = false
            }
        }
        .chNavPaging(
            enabled = chNavEnabled,
            upSkip = chNavUpSkip,
            downSkip = chNavDownSkip,
            isFocused = { railPaneFocused },
            lastIndex = { railItems.size - 1 },
            currentTargetIndex = { catFocusIndex ?: selectedIndex },
            onJumpToIndex = { idx -> catFocusIndex = idx; railFocusRow = idx },
        )
    val onCategorySelect: (Int) -> Unit = { idx ->
        val item = railItems.getOrNull(idx)
        item?.let { vm.select(it.key) }
        if (item?.sealed == true) lockVm.open(tv.own.owntv.core.model.MediaType.LIVE, item.key)
        else if (mateLayout) shellModes.mateLevel = app.yai.shells.mate.MateLevel.CHANNELS
        else if (categoriesOpen) { categoriesOpen = false; focusChannelList() }
    }
    val onCategoryLongSelect: (Int) -> Unit = { idx ->
        railItems.getOrNull(idx)?.let { item ->
            if (item.key is LiveKey.Folder || item.key is LiveKey.Custom) {
                contextCategory = item
                contextCategoryKey = item.key
            }
        }
    }

    // Manual panel widths (Settings → Layout → Panel widths), mapped onto Stage: Category = the sheet
    // (Stage) or the column (Separate), List and Preview split the rest; Preview 0% = full-width list.
    val panelShares = rememberPanelShares(PanelSection.LIVE, settingsVm)
    // The Stage layout has its own set: the sheet on its own scale, list + preview = 100.
    val panelOn by settingsVm.panelWidthEnabled.getValue(PanelSection.LIVE).collectAsStateWithLifecycle()
    val stageSaved by settingsVm.liveStageWidths.collectAsStateWithLifecycle()
    val stageWidths = stageSaved.takeIf { panelOn && !separate && !mateLayout }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onFocusChanged { if (it.hasFocus) onChildFocused() },
    ) {
        // Horizontal geometry is a fraction of the 1920 design width, so every zoom reflows.
        val screenW = maxWidth
        fun fx(px: Int) = screenW * (px / 1920f)
        val margin = fx(if (mateLayout) 45 else 64)
        val row = screenW - margin * 2
        val previewShown = !gridView && if (separate) panelShares?.preview != 0 else stageWidths?.preview != 0
        val liveHints = listOf(
            stringResource(R.string.common_ok) to stringResource(R.string.content_key_watch),
            "◀" to stringResource(R.string.content_category_browser_title),
            "▶" to stringResource(R.string.content_key_schedule),
            stringResource(R.string.content_key_hold_ok) to stringResource(R.string.content_key_options),
        )
        val gapCat = fx(26)
        val gapStage = fx(when { mateLayout -> 60; separate -> 30; else -> 34 })
        val colW: Dp
        val listW: Dp
        val stageW: Dp
        val sheetW: Dp
        if (separate && panelShares != null) {
            val p = computePanelWidths(panelShares, row, gapCat + if (previewShown) gapStage else 0.dp)
            colW = p.category; listW = p.list; stageW = p.preview; sheetW = 0.dp
        } else if (!separate && stageWidths != null) {
            // The sheet is a share of the screen; the row between the margins is list + preview.
            val rest = (row - if (previewShown) gapStage else 0.dp).coerceAtLeast(1.dp)
            colW = 0.dp
            sheetW = screenW * (stageWidths.sheet / 100f)
            listW = rest * (stageWidths.list / 100f)
            stageW = rest - listW
        } else {
            // The design's geometry.
            colW = fx(350); sheetW = fx(450)
            listW = when { mateLayout -> fx(531); separate -> fx(620); else -> fx(846) }
            stageW = when { mateLayout -> row - gapStage - listW; separate -> fx(766); else -> fx(912) }
        }
        val listX = if (separate) margin + colW + gapCat else margin
        val slide = if (mateLayout) app.yai.shells.mate.rememberMateSlide() else null
        // Mate's fog has no sound either until one is picked (owner 26.12, п.358).
        val quietFog = fogOn && (mateLayout || !previewShown) && !app.yai.shells.vizo.LocalShellModes.current.fogSoundPicked ||
            app.yai.shells.vizo.LocalShellModes.current.fogSilentFirst
        LaunchedEffect(quietFog) { vm.setFogQuiet(quietFog) }
        if (fogOn) LiveFog(fogSource, vm.previewEngine, show = effectivePreview, ownSurface = !previewShown)
        val listWidth = if (previewShown) listW else row - (listX - margin)

        if (separate) {
            LiveCategories(
                entries = categoryEntries,
                selectedIndex = selectedIndex,
                groupsHeading = groupsHeading,
                sheet = false,
                listState = catListState,
                onSelect = onCategorySelect,
                onLongSelect = onCategoryLongSelect,
                onNavigateRight = { focusChannelList() },
                focusRequester = railFocus,
                focusRowIndex = railFocusRow,
                onRowFocused = { railFocusRow = null },
                onRowFocus = { catFocusIndex = it },
                searchQuery = categoryQuery,
                onSearchQueryChange = vm::setCategoryQuery,
                modifier = categoriesModifier
                    .padding(start = margin, top = 128.mpx, bottom = 24.mpx)
                    .width(colW)
                    .fillMaxHeight(),
            )
        }

        val targetChannelIdState = remember {
            androidx.compose.runtime.derivedStateOf {
                if (rememberLive) perCategoryChannelIds[selectedKey] ?: previewChannel?.id else previewChannel?.id
            }
        }
        val targetChannelId by targetChannelIdState

        // The keys and focus rules of the pane with the channels, the same for the list and the Vizo page.
        val paneKeys = Modifier
            .onFocusChanged { channelPaneFocused = it.hasFocus }
            .chNavPaging(
                enabled = chNavEnabled,
                upSkip = chNavUpSkip,
                downSkip = chNavDownSkip,
                isFocused = { channelPaneFocused },
                longPressEnabled = { selectedKey != LiveKey.All },
                lastIndex = { channels.itemCount - 1 },
                currentTargetIndex = {
                    val pc = previewChannel
                    if (pc != null) {
                        val idx = channels.itemSnapshotList.items.indexOfFirst { it.id == pc.id }
                        if (idx >= 0) idx else effectiveListState.firstVisibleItemIndex
                    } else {
                        effectiveListState.firstVisibleItemIndex
                    }
                },
                onJumpToIndex = { idx ->
                    val target = channels.itemSnapshotList.items.getOrNull(idx)?.id
                    scope.launch {
                        jumpTo(idx)
                        withFrameNanos { }
                        if (target != null) {
                            val item = channels.itemSnapshotList.items.firstOrNull { it.id == target }
                            if (item != null) {
                                // The remembered channel is the focus target, so it moves with the jump;
                                // focus by row number, which holds whatever the row's other requesters are.
                                vm.onChannelFocused(item)
                                if (rememberLive) perCategoryChannelIds[selectedKey] = item.id
                                withFrameNanos { }
                                runCatching { rowFocus(idx).requestFocus() }
                            }
                        } else {
                            runCatching { firstItemFocus.requestFocus() }
                        }
                    }
                },
            )
            // Entering this pane lands on a channel row, never the search field.
            .focusProperties {
                onEnter = {
                    if (targetChannelId == null || !focusCurrentRow()) runCatching { firstItemFocus.requestFocus() }
                }
            }
            // Held Up/Down never escape the list; pinned (More) keeps Up for its tabs.
            .focusProperties {
                onExit = {
                    when (requestedFocusDirection) {
                        // The rows handle ◀ and ▶ themselves; from the tool row neither leaves the pane.
                        FocusDirection.Left, FocusDirection.Right -> cancelFocusChange()
                        FocusDirection.Up, FocusDirection.Down -> if (lockedKey == null) cancelFocusChange()
                        else -> Unit
                    }
                }
            }

        val page = viewMode.page
        if (gridView && (page != null || favGrouped)) {
            // Owner 24.12 (п.276–279): in Vizo a category opens as a page of the theme's own home.
            val glass = tv.own.owntv.features.shell.tvVizoPalette()
            Column(
                Modifier.fillMaxSize()
                    .then(if (fogOn) Modifier else Modifier.vizoBackdrop(glass))
                    .padding(start = 32.dp, end = 32.dp, top = 22.dp)
                    .then(paneKeys)
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val shut = selectedItem?.sealed == true
                app.yai.shells.vizo.VizoChannelsHeader(
                    title = headerLabel,
                    count = count.takeUnless { shut }?.toString(),
                    palette = glass,
                    television = true,
                    backLabel = stringResource(app.yai.shells.vizo.R.string.vizo_back),
                    onBack = { openCategories() },
                    actions = listOfNotNull(
                        onResync?.let { app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.SYNC, stringResource(app.yai.shells.vizo.R.string.vizo_sync), onClick = it) },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.SEARCH, stringResource(app.yai.shells.vizo.R.string.vizo_search), searchQuery.isNotBlank()) {
                            if (vizoSearch) vm.setSearchQuery("")
                            vizoSearch = !vizoSearch
                            if (vizoSearch) scope.launch { withFrameNanos { }; runCatching { listSearchFocus.requestFocus() } }
                        },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.SORT, stringResource(tv.own.owntv.core.R.string.live_sort_title)) { sortMenu = true },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.TILES, stringResource(tv.own.owntv.core.R.string.live_view_title)) { viewMenu = true },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.REWIND, stringResource(R.string.content_archive_only), archiveOnly) { vm.toggleArchiveOnly() },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.GUIDE, stringResource(R.string.content_live_guide_view)) { onOpenGuide() },
                    ),
                    search = if (vizoSearch || searchQuery.isNotBlank()) ({
                        tv.own.owntv.ui.stage.StageSearchField(
                            query = searchQuery,
                            onQueryChange = vm::setSearchQuery,
                            onEditingChange = { searchEditing = it },
                            placeholder = stringResource(R.string.content_search_in, headerLabel),
                            modifier = Modifier.width(fx(420)).focusRequester(listSearchFocus),
                        )
                    }) else null,
                )
                if (favGrouped && channels.itemCount > 0) {
                    VizoFavoriteSections(favoriteIds) { sections, byId ->
                        app.yai.shells.vizo.VizoGroupedChannels(
                            sections = sections,
                            view = page ?: app.yai.shells.vizo.VizoChannelView.TILE,
                            single = false,
                            palette = glass,
                            television = true,
                            onClick = { id ->
                                byId[id]?.let { channel ->
                                    vm.onChannelFocused(channel)
                                    if (rememberLive) perCategoryChannelIds[selectedKey] = id
                                    // CH+/CH- go through the favourites in the order they are shown.
                                    vm.watchFullscreen(channel, sections.flatMap { s -> s.channels.mapNotNull { byId[it.first] } })
                                    if (!externalPlayerOn) onFullscreen()
                                }
                            },
                            onLongClick = { id -> byId[id]?.let { contextChannel = it; contextChannelId = it.id } },
                            logo = { id, w, h -> byId[id]?.let { LivePlate(it.displayLogoUrl, w, h, radius = 10.dp, name = it.name) } },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            first = firstItemFocus,
                            target = perCategoryChannelIds[selectedKey] ?: previewChannel?.id,
                            onLeft = { if (lockedKey == null) openCategories() },
                        )
                    }
                } else if (channels.itemCount == 0) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        // Nothing is said while the list is still being read.
                        if (shut || channels.loadState.refresh !is androidx.paging.LoadState.Loading) tv.own.owntv.features.categorylock.CategoryEmptyState(
                            if (shut) stringResource(R.string.content_category_locked_placeholder) else if (searchQuery.isNotBlank()) stringResource(R.string.content_no_channels_found, searchQuery.trim()) else if (archiveOnly) stringResource(app.yai.shells.vizo.R.string.vizo_no_archive) else stringResource(R.string.content_no_channels_here),
                            sealed = shut, pinFocus = firstItemFocus, horizontalAlignment = Alignment.CenterHorizontally,
                            onEnterPin = { selectedItem?.let { listPin.askedFromList(); lockVm.open(tv.own.owntv.core.model.MediaType.LIVE, it.key) } },
                            onNavigateLeft = { openCategories() }.takeIf { lockedKey == null },
                        )
                    }
                } else {
                    app.yai.shells.vizo.VizoChannelGrid(
                        count = channels.itemCount,
                        key = channels.steadyKey { it.id },
                        channel = { index ->
                            channels.at(index)?.let { ch ->
                                val now = nowProgrammes[ch.id]
                                app.yai.shells.vizo.VizoChannel(
                                    ProviderTags.parse(ch.name).name, now?.title ?: nowPlaying[ch.id], now?.let(::progressOf), ch.id in favoriteIds,
                                )
                            }
                        },
                        view = page ?: app.yai.shells.vizo.VizoChannelView.TILE,
                        palette = glass,
                        television = true,
                        state = gridState,
                        focusOf = { index -> rowFocus(index) },
                        onFocus = { index ->
                            channels.peekAt(index)?.let { channel ->
                                vm.onChannelFocused(channel)
                                if (rememberLive) perCategoryChannelIds[selectedKey] = channel.id
                            }
                        },
                        onClick = { index ->
                            channels.peekAt(index)?.let { channel ->
                                vm.watchFullscreen(channel, channels.itemSnapshotList.items.filterNotNull())
                                if (!externalPlayerOn) onFullscreen()
                            }
                        },
                        onLongClick = { index -> channels.peekAt(index)?.let { contextChannel = it; contextChannelId = it.id } },
                        onLeft = { if (lockedKey == null) openCategories() },
                        logo = { index, w, h -> channels.peekAt(index)?.let { LivePlate(it.displayLogoUrl, w, h, radius = 10.dp, name = it.name) } },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        } else
        // The list side, dimmed to 40% while the sheet is over it.
        Box(
            (if (slide != null) Modifier.mateListShift(slide, screenW) else Modifier)
                .fillMaxSize()
                .then(if (categoriesOpen) Modifier.graphicsLayer { alpha = 0.4f } else Modifier),
        ) {
            LiveHeader(
                category = headerLabel,
                count = count.takeUnless { selectedItem?.sealed == true },
                showChevron = !separate && lockedKey == null,
                modifier = Modifier.padding(start = fx(84), top = 52.mpx).width(listX - fx(84) + listWidth),
            )
            // Header tools + channel list: one focus group.
            Column(
                modifier = Modifier
                    .padding(start = listX, top = 118.mpx)
                    .width(listWidth)
                    .fillMaxHeight()
                    .then(paneKeys)
                    .focusGroup(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.mpx),
                    modifier = Modifier.padding(start = 4.mpx).focusGroup(),
                ) {
                    tv.own.owntv.ui.stage.StageSearchField(
                        query = searchQuery,
                        onQueryChange = vm::setSearchQuery,
                        onEditingChange = { searchEditing = it },
                        placeholder = if (separate) stringResource(R.string.common_search) else stringResource(R.string.content_search_in, headerLabel),
                        // The design's share of the list width, but never more than the two tools leave:
                        // a narrow custom list shrinks the field, not "Guide view".
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .width(if (separate) listWidth * (230f / 620f) else listWidth * (456f / 846f))
                            .focusRequester(listSearchFocus)
                            // ◀ Categories from the search field too, as from the rows (not while typing — a search that found nothing here may be in another category).
                            .onDpadLeft({ !searchEditing && lockedKey == null }) { openCategories() },
                    )
                    tv.own.owntv.ui.stage.StageTool(
                        text = null,
                        icon = OwnTVIcon.SORT,
                        value = if (mateLayout) null else when (sortMode) {
                            tv.own.owntv.core.settings.SettingsRepository.SortMode.ALPHA -> stringResource(R.string.settings_sort_alpha)
                            tv.own.owntv.core.settings.SettingsRepository.SortMode.ALPHA_DESC -> stringResource(R.string.live_sort_desc)
                            tv.own.owntv.core.settings.SettingsRepository.SortMode.WATCHED -> stringResource(R.string.live_sort_watched)
                            tv.own.owntv.core.settings.SettingsRepository.SortMode.NUMBER -> stringResource(R.string.live_sort_number)
                            else -> stringResource(R.string.content_epg_sort_provider)
                        },
                        // Mate's list is narrow: icons only there, so nothing runs past its edge.
                        onClick = if (vizoTheme || mateLayout) ({ sortMenu = true }) else vm::toggleSort,
                    )
                    if (vizoTheme && !mateLayout) {
                        tv.own.owntv.ui.stage.StageTool(
                            text = null,
                            icon = OwnTVIcon.GRID,
                            value = stringResource(viewMode.label),
                            onClick = { viewMenu = true },
                        )
                    }
                    tv.own.owntv.ui.stage.StageTool(
                        text = if (mateLayout) null else stringResource(if (archiveOnly) R.string.content_archive_only_on else R.string.content_archive_only),
                        icon = OwnTVIcon.REWIND,
                        boxed = mateLayout && archiveOnly,
                        onClick = vm::toggleArchiveOnly,
                    )
                    tv.own.owntv.ui.stage.StageTool(
                        text = if (mateLayout) null else stringResource(R.string.content_live_guide_view),
                        icon = OwnTVIcon.GRID,
                        onClick = onOpenGuide,
                    )
                    if (mateLayout) tv.own.owntv.ui.stage.StageTool(text = null, icon = OwnTVIcon.SETTINGS, onClick = { shellModes.mateLevel = app.yai.shells.mate.MateLevel.SETTINGS })
                }
                Spacer(Modifier.height(20.mpx))
                if (channels.itemCount == 0) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        tv.own.owntv.features.categorylock.CategoryEmptyState(
                            if (selectedItem?.sealed == true) stringResource(R.string.content_category_locked_placeholder) else if (searchQuery.isNotBlank()) stringResource(R.string.content_no_channels_found, searchQuery.trim()) else stringResource(R.string.content_no_channels_here),
                            sealed = selectedItem?.sealed == true, pinFocus = firstItemFocus, horizontalAlignment = Alignment.CenterHorizontally,
                            onEnterPin = { selectedItem?.let { listPin.askedFromList(); lockVm.open(tv.own.owntv.core.model.MediaType.LIVE, it.key) } },
                            onNavigateLeft = { openCategories() }.takeIf { lockedKey == null },
                        )
                    }
                } else {
                    // The list clips whatever is drawn outside it, which cut the focused row's 44 px glow.
                    // It is laid out [glowRoom] wider at each side and padded back by the same amount,
                    // so the rows sit exactly where they did and the glow has room to show.
                    val glowRoom = 24.mpx
                    // Scroll only as far as the focused row needs to be on screen, as Home does: the TV
                    // default pins focus a third of the way down, so each ▼ moved the highlight a row
                    // and then slid the whole list back under it — a double step.
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides edgeScrollSpec) {
                    LazyColumn(
                        state = effectiveListState,
                        verticalArrangement = Arrangement.spacedBy(if (mateLayout) 20.mpx else 8.mpx),
                        modifier = Modifier.fillMaxWidth().weight(1f).layout { measurable, constraints ->
                            val extra = glowRoom.roundToPx()
                            val placeable = measurable.measure(
                                constraints.copy(
                                    minWidth = constraints.minWidth + extra * 2, maxWidth = constraints.maxWidth + extra * 2,
                                ),
                            )
                            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-extra, 0) }
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = glowRoom, end = glowRoom, bottom = 16.mpx),
                    ) {
                        items(
                            count = channels.itemCount,
                            key = channels.steadyKey { it.id },
                            contentType = channels.itemContentType { "channel" },
                        ) { index ->
                            val channel = channels.at(index)
                            if (channel != null) {
                                val isPreviewed by remember(channel.id) {
                                    androidx.compose.runtime.derivedStateOf { previewChannel?.id == channel.id }
                                }
                                val isTarget by remember(channel.id) {
                                    androidx.compose.runtime.derivedStateOf { targetChannelIdState.value == channel.id }
                                }
                                val parsed = remember(channel.name) { ProviderTags.parse(channel.name) }
                                LiveStageRow(
                                    mateLayout = mateLayout,
                                    channel = channel,
                                    name = parsed,
                                    // The channel under the cursor answers from the preview itself, so the row
                                    // and the stage beside it can never disagree.
                                    now = if (isPreviewed) nowNext?.now ?: nowProgrammes[channel.id] else nowProgrammes[channel.id],
                                    nowTitle = nowPlaying[channel.id],
                                    isFavorite = favoriteIds.contains(channel.id),
                                    showNumber = showChannelNumbers,
                                    mark = playlistMarks[channel.sourceId],
                                    modifier = Modifier.gridFocusTarget(
                                        itemId = channel.id, index = index,
                                        contextId = contextChannelId, contextFocus = contextFocus,
                                        selectedId = if (isTarget) channel.id else null, selectedFocus = selFocus,
                                        firstItemFocus = firstItemFocus,
                                    ).focusRequester(rowFocus(index)).onPreviewKeyEvent { e ->
                                        if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        when (e.key) {
                                            // The remote's Menu key opens the same menu as holding OK.
                                            androidx.compose.ui.input.key.Key.Menu -> { contextChannel = channel; contextChannelId = channel.id; true }
                                            // ◀ Categories: the sheet (Stage) or the column (Separate); pinned lists have none.
                                            androidx.compose.ui.input.key.Key.DirectionLeft -> when {
                                                lockedKey != null -> false
                                                else -> { openCategories(); true }
                                            }
                                            // ▶ Schedule: next / later under the stage; nothing else to the right.
                                            androidx.compose.ui.input.key.Key.DirectionRight -> {
                                                if (!runCatching { scheduleFocus.requestFocus() }.getOrDefault(false) && mateLayout) runCatching { mateFooterFocus.requestFocus() }
                                                true
                                            }
                                            // ▲/▼ step by row number, not by focus search: a held key outran the
                                            // lazy list at the edge or a page boundary and stopped.
                                            androidx.compose.ui.input.key.Key.DirectionDown -> (stepTarget ?: index).let { from -> from + 1 < channels.itemCount && run { stepTo(from + 1); true } }
                                            androidx.compose.ui.input.key.Key.DirectionUp -> (stepTarget ?: index).let { from -> from > 0 && run { stepTo(from - 1); true } }
                                            else -> false
                                        }
                                    },
                                    onFocus = {
                                        vm.onChannelFocused(channel)
                                        if (rememberLive) perCategoryChannelIds[selectedKey] = channel.id
                                    },
                                    onClick = {
                                        vm.watchFullscreen(channel, channels.itemSnapshotList.items.filterNotNull())
                                        if (!externalPlayerOn) onFullscreen()
                                    },
                                    onLongClick = { contextChannel = channel; contextChannelId = channel.id },
                                )
                            }
                        }
                    }
                    }
                }
                // With the preview off the hints stay under the list, where there is nothing else to hold them.
                if (lockedKey == null && !previewShown) {
                    tv.own.owntv.ui.stage.StageKeyHints(
                        liveHints,
                        // A clear gap under the list, and 40 from the bottom rather than the design's 26:
                        // TV panels overscan the very edge away.
                        modifier = Modifier.padding(start = 16.mpx, top = 22.mpx, bottom = 40.mpx),
                    )
                }
            }

            // Under the preview, bottom right, so the list runs down to the bottom edge.
            if (lockedKey == null && previewShown && !mateLayout) {
                tv.own.owntv.ui.stage.StageKeyHints(
                    liveHints,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = margin, bottom = 40.mpx),
                )
            }
        }

        // The preview sits outside the dimmed list side: a video surface under a translucent layer goes
        // black, and the show keeps playing while the categories are open.
        if (previewShown) {
            StagePaneScope(previewChannelState, previewTargetState, nowNextState) { pc, target, nn ->
            androidx.compose.runtime.CompositionLocalProvider(app.yai.shells.vizo.LocalFogSource provides fogSource.takeIf { fogOn }) {
            LiveStagePane(
                fog = fogOn,
                mateFooter = { programme ->
                    if (pc != null) MateFooter(
                        vm = vm, channel = pc, programme = programme, onAir = programme != null && programme.startMs == nn?.now?.startMs,
                        favorite = pc.id in favoriteIds, focus = mateFooterFocus,
                        quick = mate?.quick.orEmpty(),
                        onWatch = {
                            vm.watchFullscreen(pc, channels.itemSnapshotList.items.filterNotNull())
                            if (!externalPlayerOn) onFullscreen()
                        },
                        onMore = { contextChannel = pc; contextChannelId = pc.id },
                    )
                },
                channel = pc,
                mateFade = if (slide != null) Modifier.graphicsLayer { alpha = app.yai.shells.mate.mateScheduleAlpha(slide) } else Modifier,
                mateSchedule = { place, inspect ->
                    if (pc != null) tv.own.owntv.features.shell.TvVizoSchedule(
                        channel = pc, live = vm, firstFocus = scheduleFocus, bare = true, modifier = place,
                        onFullScreen = {
                            vm.watchFullscreen(pc, channels.itemSnapshotList.items.filterNotNull())
                            if (!externalPlayerOn) onFullscreen()
                        },
                        onReplayStarted = { if (!externalPlayerOn) onFullscreen() },
                        onLeave = { focusCurrentRow() },
                        onFocused = { inspect(XtEpgEntry(it.title, it.description, it.startMs, it.stopMs)) },
                        onOpen = { openProgramme = pc to XtEpgEntry(it.title, it.description, it.startMs, it.stopMs) },
                    )
                },
                videoChannel = target,
                channelName = remember(pc?.name) { pc?.let { ProviderTags.parse(it.name).name } },
                nowNext = nn,
                previewEngine = vm.previewEngine,
                showVideo = effectivePreview,
                singleSessionBlocked = previewBlockedSingleSession,
                scheduleFocus = scheduleFocus,
                mateLayout = mateLayout,
                onOpenProgramme = { p -> previewChannel?.let { openProgramme = it to p } },
                onBackToList = { focusCurrentRow() },
                modifier = (if (slide != null) Modifier.mateStageShift(slide, screenW) else Modifier)
                    .padding(start = screenW - margin - stageW, top = if (mateLayout) 52.mpx else 120.mpx)
                    .width(stageW)
                    // Stops above the key hints (bottom right) so the text never runs under them.
                    .fillMaxHeight()
                    .padding(bottom = if (mateLayout) 32.mpx else 100.mpx),
            )
            }
            }
        }

        if (mate != null && slide != null) MatePanels(
            slide = slide, screen = screenW, palette = tv.own.owntv.features.shell.tvVizoPalette(), shell = mate,
            categories = mateCategories(categoryEntries, selectedIndex, onCategorySelect, onCategoryLongSelect),
            active = !tv.own.owntv.features.shell.LocalBrowseHidden.current, categoriesFocus = railFocus,
        )

        if (categoriesOpen && vizoTheme && !mateLayout) {
            Box(Modifier.fillMaxSize().vizoBackdrop(tv.own.owntv.features.shell.tvVizoPalette())) {
                VizoCategoryGrid(
                    entries = categoryEntries,
                    selectedIndex = selectedIndex,
                    focusRequester = railFocus,
                    onSelect = onCategorySelect,
                    onLongSelect = onCategoryLongSelect,
                    modifier = categoriesModifier.fillMaxSize().padding(start = fx(46), end = fx(46), top = 40.mpx),
                )
            }
        } else if (categoriesOpen) {
            LiveCategories(
                entries = categoryEntries,
                selectedIndex = selectedIndex,
                groupsHeading = groupsHeading,
                sheet = true,
                listState = catListState,
                onSelect = onCategorySelect,
                onLongSelect = onCategoryLongSelect,
                onNavigateRight = { categoriesOpen = false; focusChannelList() },
                focusRequester = railFocus,
                focusRowIndex = railFocusRow,
                onRowFocused = { railFocusRow = null },
                onRowFocus = { catFocusIndex = it },
                searchQuery = categoryQuery,
                onSearchQueryChange = vm::setCategoryQuery,
                modifier = categoriesModifier
                    .padding(start = fx(24), top = 24.mpx, bottom = 24.mpx)
                    .width(sheetW)
                    .fillMaxHeight(),
            )
        }
    }

    // A next / later programme opened from the schedule under the stage (▶ Schedule): the TV Guide's
    // programme menu, acting through the guide's view model so both screens do the same thing.
    openProgramme?.let { (ch, xt) ->
        val epgVm: tv.own.owntv.features.epg.EpgViewModel = koinViewModel()
        val leadMinutes by epgVm.reminderLeadMinutes.collectAsStateWithLifecycle()
        val p = remember(ch.id, xt.startMs) {
            tv.own.owntv.core.database.entity.EpgProgrammeEntity(
                sourceId = ch.sourceId, epgChannelId = ch.epgChannelId.orEmpty(),
                startMs = xt.startMs, stopMs = xt.stopMs, title = xt.title, description = xt.description,
            )
        }
        val formatTime = rememberSystemTimeFormatter()
        tv.own.owntv.features.epg.GuideProgrammeMenu(
            title = p.title,
            subtitle = listOf(
                stringResource(R.string.content_live_time_range_plain, formatTime(p.startMs), formatTime(p.stopMs)),
                listOfNotNull(ch.number?.toString(), ProviderTags.parse(ch.name).name).joinToString(" "),
            ).joinToString(" · "),
            actions = tv.own.owntv.features.epg.guideProgrammeActions(
                epgVm, ch, p, System.currentTimeMillis(),
                onWatch = { vm.watchFullscreen(ch, emptyList()); if (!externalPlayerOn) onFullscreen() },
                onPlayFromStart = { vm.playCatchupProgramme(ch, p); if (!externalPlayerOn) onFullscreen() },
                onPickEpg = { contextChannelId = ch.id; matchingEpg = ch },
                onEpgOffset = { contextChannelId = ch.id; offsettingEpg = ch },
                autoMatch = false,
            ),
            leadMinutes = leadMinutes,
            onDismiss = { openProgramme = null; runCatching { scheduleFocus.requestFocus() } },
        )
    }
    catchupChannel?.let { ch ->
        CatchupDialog(
            channelName = ch.name,
            loadProgrammes = { vm.catchupProgrammes(ch) },
            onPick = { prog -> catchupChannel = null; catchupDetail = ch to prog },
            jumpOffsetsSec = remember(ch.id) { vm.catchupJumpOptions(ch) },
            jumpWindowSec = remember(ch.id) { vm.catchupWindowOf(ch) },
            onJump = { offset ->
                catchupChannel = null
                vm.playCatchupAt(ch, offset)
                if (!externalPlayerOn) onFullscreen()
            },
            onDismiss = { catchupChannel = null },
        )
    }

    yesterdayChannel?.let { ch ->
        tv.own.owntv.extras.catchup.YesterdayOnAirDialog(
            channel = ch,
            loadProgrammes = { fromMs, toMs -> vm.pastProgrammes(ch, fromMs, toMs) },
            onPick = { prog ->
                yesterdayChannel = null
                vm.playCatchupProgramme(ch, prog)
                if (!externalPlayerOn) onFullscreen()
            },
            onDismiss = { yesterdayChannel = null },
        )
    }

    // Same dialog the Guide shows for a programme, so both routes offer the identical choice:
    // replay from the start, tune the channel live, favourite it, or back out.
    catchupDetail?.let { (ch, prog) ->
        tv.own.owntv.features.epg.ProgrammeDetailDialog(
            channelName = ch.name,
            programme = prog,
            loadDescription = { vm.programmeDescription(it) },
            canCatchup = true, // only reachable from the catch-up picker, which already gated on this
            isFavorite = favoriteIds.contains(ch.id),
            onToggleFavorite = { vm.toggleFavorite(ch) },
            onWatch = { catchupDetail = null; vm.watchFullscreen(ch, emptyList()); if (!externalPlayerOn) onFullscreen() },
            onPlayCatchup = { catchupDetail = null; vm.playCatchupProgramme(ch, prog); onFullscreen() },
            // External: the archive went to another app, so don't mount the fullscreen player over it.
            onPlayCatchupExternal = { catchupDetail = null; vm.playCatchupExternal(ch, prog) },
            catchupPlayer = catchupPlayer,
            onDismiss = { catchupDetail = null },
            compact = true,
        )
    }

    renaming?.let { ch ->
        TextInputDialog(
            title = stringResource(R.string.content_rename_channel),
            initial = ch.name,
            hint = stringResource(R.string.content_rename_hint),
            onConfirm = { vm.renameChannel(ch, it.takeIf { t -> t.isNotBlank() }); renaming = null },
            onDismiss = { renaming = null },
        )
    }

    matchingEpg?.let { ch ->
        EpgMatchDialog(
            channelName = ch.name,
            currentMatch = vm.currentEpgMatch(ch),
            loadChannels = { q -> vm.availableEpgChannels(ch.name, q) },
            onPick = { epgId -> vm.setEpgMatch(ch, epgId); matchingEpg = null },
            onClear = { vm.setEpgMatch(ch, null); matchingEpg = null },
            onDismiss = { matchingEpg = null },
        )
    }

    offsettingEpg?.let { ch ->
        EpgOffsetDialog(
            channelName = ch.name,
            currentMinutes = vm.currentEpgShift(ch),
            globalMinutes = vm.globalEpgShift(),
            onSet = { vm.setEpgShift(ch, it) },
            onDismiss = { offsettingEpg = null },
        )
    }

    // Long-press a channel → quick actions.
    if (sortMenu) {
        val sFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { sFocus.requestFocus() } }
        tv.own.owntv.ui.stage.StagePopup(
            onDismiss = { sortMenu = false },
            title = stringResource(tv.own.owntv.core.R.string.live_sort_title),
            body = null,
            buttons = { tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_cancel), onClick = { sortMenu = false }, height = 56.mpx, textSize = 19) },
        ) {
            listOf(
                tv.own.owntv.core.settings.SettingsRepository.SortMode.PLAYLIST to tv.own.owntv.core.R.string.live_sort_none,
                tv.own.owntv.core.settings.SettingsRepository.SortMode.WATCHED to tv.own.owntv.core.R.string.live_sort_watched,
                tv.own.owntv.core.settings.SettingsRepository.SortMode.ALPHA to tv.own.owntv.core.R.string.live_sort_asc,
                tv.own.owntv.core.settings.SettingsRepository.SortMode.ALPHA_DESC to tv.own.owntv.core.R.string.live_sort_desc,
                tv.own.owntv.core.settings.SettingsRepository.SortMode.NUMBER to tv.own.owntv.core.R.string.live_sort_number,
            ).forEach { (m, label) ->
                tv.own.owntv.ui.stage.StagePopupOption(
                    title = stringResource(label),
                    chosen = m == sortMode,
                    onClick = { vm.setSort(m); sortMenu = false; scope.launch { delay(250); focusChannelList() } },
                    modifier = if (m == sortMode) Modifier.focusRequester(sFocus) else Modifier,
                )
            }
        }
    }
    if (viewMenu) {
        val vFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { vFocus.requestFocus() } }
        tv.own.owntv.ui.stage.StagePopup(
            onDismiss = { viewMenu = false },
            title = stringResource(tv.own.owntv.core.R.string.live_view_title),
            body = null,
            buttons = { tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_cancel), onClick = { viewMenu = false }, height = 56.mpx, textSize = 19) },
        ) {
            LiveViewMode.entries.forEach { m ->
                tv.own.owntv.ui.stage.StagePopupOption(
                    title = stringResource(m.label),
                    chosen = m == viewMode,
                    onClick = {
                        shellModes.pickLiveView(m.key)
                        viewMenu = false
                        // The new view keeps the cursor on the same channel.
                        scope.launch { delay(150); focusChannelList() }
                    },
                    modifier = if (m == viewMode) Modifier.focusRequester(vFocus) else Modifier,
                )
            }
        }
    }
    contextChannel?.let { ch ->
        ChannelContextMenu(
            channel = ch,
            title = ch.name,
            subtitle = listOfNotNull(headerLabel, vm.sourceNameOf(ch.sourceId)).joinToString(" · "),
            isFavorite = favoriteIds.contains(ch.id),
            epgMatchManual = vm.currentEpgMatch(ch) != null,
            epgShiftMinutes = vm.currentEpgShift(ch),
            canMove = selectedKey is LiveKey.Folder || selectedKey is LiveKey.Custom || selectedKey == LiveKey.Favorites,
            isHistory = selectedKey == LiveKey.History,
            onToggleFavorite = { vm.toggleFavorite(ch); contextChannel = null },
            onRename = { renaming = ch; contextChannel = null },
            onHide = { vm.hideChannel(ch); contextChannel = null },
            onMatchEpg = { matchingEpg = ch; contextChannel = null },
            onEpgOffset = { offsettingEpg = ch; contextChannel = null },
            onRefreshListEpg = { vm.refreshListEpg(); contextChannel = null },
            onCatchup = { catchupChannel = ch; contextChannel = null },
            onYesterdayOnAir = { yesterdayChannel = ch; contextChannel = null },
            isRecording = ch.id in recordingChannelIds,
            onRecord = { if (ch.id in recordingChannelIds) vm.stopRecordingOn(ch) else vm.recordNow(ch); contextChannel = null },
            onScheduleRecord = { schedulingChannel = ch; contextChannel = null },
            onPlayExternal = { vm.playExternal(ch); contextChannel = null },
            // Only offered once Multiview is switched on. Adding is silent apart from the toast: the
            // grid opens when the user plays a channel, which is the gesture that says "now".
            onAddToMultiview = if (multiviewEnabled) {
                {
                    vm.addToMultiview(ch, multiviewTiles)
                    multiviewToast.show(
                        multiviewRes.getString(
                            R.string.multiview_added,
                            vm.multiviewSelection.value.size,
                            multiviewTiles,
                        ),
                    )
                    contextChannel = null
                }
            } else {
                null
            },
            onMove = { contextChannel = null; enteringMoveMode = true; vm.enterMoveMode(ch, selectedKey) },
            onMoveToCategory = {
                moveOriginKey = when (val k = selectedKey) {
                    is LiveKey.Folder -> vm.folderKey(k.id)
                    is LiveKey.Custom -> k.id
                    LiveKey.Favorites -> ContentOrderEntity.FAV_CONTEXT
                    else -> null
                }
                moveOriginName = railItems.firstOrNull { it.key == selectedKey }?.title
                moveItem = ch
                contextChannel = null
            },
            onRemoveFromHistory = { vm.removeFromHistory(ch.id); contextChannel = null },
            onRemoveFromCategory = (selectedKey as? LiveKey.Custom)?.let { k -> { vm.removeFromCustomCategory(ch, k); contextChannel = null } },
            onDismiss = { contextChannel = null },
        )
    }

    val scheduledDay = tv.own.owntv.ui.format.rememberBestDateFormatter("EEEMMMd")
    val scheduledTime = tv.own.owntv.ui.format.rememberSystemTimeFormatter()
    schedulingChannel?.let { ch ->
        ScheduleRecordingDialog(
            channelName = ch.name,
            clashesFor = { start, stop -> vm.recordingClashes(ch, start, stop) },
            onSchedule = { start, stop ->
                schedulingChannel = null
                vm.scheduleRecording(ch, start, stop) { at ->
                    multiviewToast.show(multiviewRes.getString(R.string.recording_scheduled_for, scheduledDay(at) + " " + scheduledTime(at)))
                }
            },
            onDismiss = { schedulingChannel = null },
        )
    }

    tv.own.owntv.ui.components.InAppToast(multiviewToast)

    // Move to… a combined category, incl. the "＋ New category…" name prompt.
    val moveTargets by vm.moveTargets.collectAsStateWithLifecycle()
    if (creatingCategory) {
        TextInputDialog(
            title = stringResource(R.string.settings_customize_new_category_title),
            hint = stringResource(R.string.settings_customize_new_category_description),
            confirmLabel = stringResource(R.string.common_create),
            allowBlank = false,
            onConfirm = { vm.createCustomCategory(it); creatingCategory = false },
            onDismiss = { creatingCategory = false },
        )
    } else {
        moveItem?.let { ch ->
            val originKey = moveOriginKey
            if (originKey != null) {
                MoveToCategoryDialog(
                    moveTargets = moveTargets.filterNot { it.id == originKey },
                    originName = moveOriginName ?: stringResource(R.string.settings_customize_this_category),
                    onNewCategory = { creatingCategory = true },
                    onMove = { targetId, keepInOrigin ->
                        vm.moveToCategory(CustomizeKeys.channel(ch), ch.id, originKey, targetId, keepInOrigin)
                        moveItem = null
                    },
                    onDismiss = { moveItem = null },
                )
            }
        }
    }

    // Move mode overlay — intercepts D-pad Up/Down/OK/Back while reordering.
    moveState?.let { ms ->
        MoveOrderOverlay(
            title = stringResource(R.string.content_reorder_channel),
            itemNames = ms.items.map { it.name },
            activeIndex = ms.activeIndex,
            onMove = vm::move,
            onCommit = vm::commitMove,
            onCancel = vm::cancelMove,
        )
    }

    // Category Move mode overlay — intercepts D-pad Up/Down/OK/Back while reordering.
    categoryMoveState?.let { ms ->
        MoveOrderOverlay(
            title = stringResource(R.string.content_move),
            itemNames = ms.items,
            activeIndex = ms.activeIndex,
            onMove = vm::moveCategory,
            onCommit = vm::commitCategoryMove,
            onCancel = vm::cancelCategoryMove,
        )
    }

    // Gone in the same frame the move list opens, so two popups never hold focus at once.
    LaunchedEffect(categoryMoveState != null) { if (categoryMoveState != null) contextCategory = null }
    contextCategory?.takeIf { categoryMoveState == null }?.let { item ->
        RailCategoryMenu(
            item, item.displayLabel(), vm::categoryRestorePlan,
            onHide = vm::hideCategory, onMove = vm::enterCategoryMoveMode, onRestore = vm::restoreCategory,
            onToggleLock = { lockVm.toggleLock(tv.own.owntv.core.model.MediaType.LIVE, it) },
            onSealedAction = { key, action -> lockVm.open(tv.own.owntv.core.model.MediaType.LIVE, key, action) },
            onClose = { contextCategory = null },
        )
    }
    tv.own.owntv.features.categorylock.CategoryLockPrompts(
        tv.own.owntv.core.model.MediaType.LIVE,
        onAction = { key, action -> action.run(key, vm::hideCategory, vm::enterCategoryMoveMode, vm::restoreCategory) },
    ) { key, opened ->
        if (listPin.takeClose(opened)) Unit
        else if (opened && categoriesOpen) { categoriesOpen = false; focusChannelList(); listPin.openedFromCategories() }
        else if (mateLayout) {
            if (opened) shellModes.mateLevel = app.yai.shells.mate.MateLevel.CHANNELS else runCatching { railFocus.requestFocus() }
        }
        else railFocusRow = railItems.indexOfFirst { it.key == key }.takeIf { it >= 0 }
    }
}

/**
 * ☰ Channel options: the Stage options menu, 540 wide over the stage, above the scrim. Header
 * = the logo plate, "256 · Sky Cinema Premieren" and "category · playlist"; the actions in the groups
 * WATCH · CHANNEL · GUIDE DATA · ORGANISE with their values (Catch-up "7 days", Match EPG "Auto",
 * EPG time offset "Global"). The order and visibility are the user's (Settings › Long-press menus ›
 * Live TV); in the shipped order a group label is drawn wherever the group changes, in the user's own
 * order there are none.
 */
@Composable
private fun ChannelContextMenu(
    channel: ChannelEntity,
    title: String,
    subtitle: String?,
    isFavorite: Boolean,
    canMove: Boolean,
    isHistory: Boolean,
    epgMatchManual: Boolean,
    epgShiftMinutes: Int?,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onHide: () -> Unit,
    onMatchEpg: () -> Unit,
    onEpgOffset: () -> Unit,
    onRefreshListEpg: () -> Unit,
    onCatchup: () -> Unit,
    onYesterdayOnAir: () -> Unit,
    // A recording of this channel is running: Record becomes Stop recording.
    isRecording: Boolean,
    onRecord: () -> Unit,
    onScheduleRecord: () -> Unit,
    onPlayExternal: () -> Unit,
    // Null unless Multiview is switched on: keep this channel for the grid.
    onAddToMultiview: (() -> Unit)?,
    onMove: () -> Unit,
    // "Move to category…": send this channel into a user's combined category.
    onMoveToCategory: () -> Unit,
    onRemoveFromHistory: () -> Unit,
    // Only inside a custom category: take the channel out of that category alone.
    onRemoveFromCategory: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    androidx.activity.compose.BackHandler { onDismiss() }
    val catchupValue = channel.catchupDays.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.settings_epg_guide_days_value, it, it) }
    val matchValue = if (epgMatchManual) stringResource(R.string.settings_manual) else stringResource(R.string.settings_auto)
    val offsetValue = epgShiftMinutes?.let { liveEpgShiftLabel(it) } ?: stringResource(R.string.content_epg_offset_global_short)
    // Group ids = the four groups, in their order.
    val watch = 0; val chan = 1; val guide = 2; val organise = 3
    val actions = buildList {
        if (channel.catchup) {
            add(MenuAction("catchup", stringResource(R.string.content_catchup), OwnTVIcon.REWIND, group = watch, onClick = onCatchup))
            add(MenuAction("yesterday_on_air", stringResource(R.string.yesterday_on_air), OwnTVIcon.CALENDAR, group = watch, onClick = onYesterdayOnAir))
        }
        // Record this channel from now. The guide's Record needs a programme, so a channel
        // the provider publishes no guide for can only be recorded from here. While it records, the
        // same row stops it — pressing Record again would start a second copy on another connection.
        add(MenuAction("record", stringResource(if (isRecording) R.string.recording_stop else R.string.recording_record), OwnTVIcon.REC, group = watch, onClick = onRecord))
        add(MenuAction("schedule_record", stringResource(R.string.recording_schedule), OwnTVIcon.CLOCK, group = watch, onClick = onScheduleRecord))
        if (onAddToMultiview != null) {
            add(MenuAction("add_to_multiview", stringResource(R.string.multiview_add_to), OwnTVIcon.MULTIVIEW, group = watch, onClick = onAddToMultiview))
        }
        // Always offered, regardless of the Live TV external-player default — this is the per-channel
        // escape hatch for a stream neither in-app engine can open (same as Movies/Series/Downloads).
        add(MenuAction("play_external", stringResource(R.string.content_play_external_short), OwnTVIcon.EXTERNAL, group = watch, onClick = onPlayExternal))
        add(MenuAction("favourite", if (isFavorite) stringResource(R.string.content_remove_favourite) else stringResource(R.string.content_add_favourite), OwnTVIcon.FAVORITE, group = chan, onClick = onToggleFavorite))
        add(MenuAction("rename", stringResource(R.string.content_rename), OwnTVIcon.PENCIL, group = chan, onClick = onRename))
        add(MenuAction("hide", stringResource(R.string.content_hide_channel), OwnTVIcon.EYE_OFF, group = chan, onClick = onHide))
        if (isHistory) add(MenuAction("remove_history", stringResource(R.string.content_remove_history), OwnTVIcon.HISTORY, group = chan, onClick = onRemoveFromHistory))
        add(MenuAction("match_epg", stringResource(R.string.content_match_epg), OwnTVIcon.EPG, group = guide, onClick = onMatchEpg))
        add(MenuAction("check_epg", stringResource(R.string.guide_check_action), OwnTVIcon.EPG, group = guide, onClick = {
            runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.sync.ChannelGuideCheck>().check(channel) }
            onDismiss()
        }))
        add(MenuAction("epg_offset", stringResource(R.string.content_epg_time_offset), OwnTVIcon.CLOCK, group = guide, onClick = onEpgOffset))
        add(MenuAction("refresh_list_epg", stringResource(R.string.refresh_list_epg), OwnTVIcon.REFRESH, group = guide, onClick = onRefreshListEpg))
        if (canMove) {
            add(MenuAction("move", stringResource(R.string.content_move), OwnTVIcon.MOVE, group = organise, onClick = onMove))
            add(MenuAction("move_to_category", stringResource(R.string.content_move_to_category), OwnTVIcon.FOLDER, group = organise, onClick = onMoveToCategory))
        }
        if (onRemoveFromCategory != null) {
            add(MenuAction("remove_from_category", stringResource(R.string.content_remove_from_category), OwnTVIcon.CLOSE, group = organise, onClick = onRemoveFromCategory))
        }
    }
    val values = mapOf("catchup" to catchupValue, "match_epg" to matchValue, "epg_offset" to offsetValue)
    val groupLabels = listOf(
        stringResource(R.string.content_menu_group_watch),
        stringResource(R.string.content_menu_group_channel),
        stringResource(R.string.content_menu_group_guide_data),
        stringResource(R.string.content_menu_group_organise),
    ).map { it.uppercase(androidx.compose.ui.text.intl.Locale.current.platformLocale) }
    tv.own.owntv.ui.components.OwnTVPopup(onDismissRequest = onDismiss, stageLayout = true) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(tv.own.owntv.ui.theme.StageColors.Scrim).longPressMenuGuard(),
        ) {
            val w = maxWidth
            tv.own.owntv.ui.stage.StageMenu(
                Modifier
                    .padding(start = w * (930f / 1920f), top = 118.mpx, bottom = 24.mpx)
                    .width(540.mpx)
                    .verticalScroll(rememberScrollState())
                    .trapAllFocusExit()
                    .focusGroup(),
            ) {
                tv.own.owntv.ui.stage.StageMenuHeader(
                    title = listOfNotNull(channel.number?.toString(), ProviderTags.parse(channel.name).name).joinToString(" · "),
                    subtitle = subtitle,
                    leading = {
                        LivePlate(channel.displayLogoUrl, 70.mpx, 50.mpx, name = channel.name)
                    },
                )
                var previousGroup: Int? = null
                val menu = arranged(ContentMenu.LIVE, actions)
                // miptv (owner 28.11): holding OK on a channel tells the operator it does not work or the sound is bad —
                // first in the menu; the device log goes along by itself.
                val mipCtx = androidx.compose.ui.platform.LocalContext.current
                val mipActions = if (tv.own.owntv.BuildConfig.MIP) {
                    val mip: tv.own.owntv.core.mip.MipService = org.koin.compose.koinInject()
                    val name = ProviderTags.parse(channel.name).name
                    listOf(
                        MenuAction("mip_dead", stringResource(tv.own.owntv.core.R.string.mip_fb_channel_dead), OwnTVIcon.WARNING, group = watch, onClick = {
                            onDismiss(); mip.reportLater(mipCtx, "channel", name)
                        }),
                        MenuAction("mip_sound", stringResource(tv.own.owntv.core.R.string.mip_fb_channel_sound), OwnTVIcon.AUDIO, group = watch, onClick = {
                            onDismiss(); mip.reportLater(mipCtx, "sound", name)
                        }),
                    )
                } else emptyList()
                (mipActions + menu.actions).forEachIndexed { index, action ->
                    if (menu.headings && action.group != previousGroup) tv.own.owntv.ui.stage.StageGroupLabel(groupLabels[action.group])
                    previousGroup = action.group
                    tv.own.owntv.ui.stage.StageMenuItem(
                        text = action.label,
                        icon = action.icon,
                        iconFilled = action.icon == OwnTVIcon.REC,
                        value = values[action.key],
                        onClick = action.onClick,
                        modifier = if (index == 0) Modifier.focusRequester(focus) else Modifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun formatCatchupTime(
    startMs: Long,
    stopMs: Long,
    formatTime: (Long) -> String,
): String {
    val formatDay = rememberBestDateFormatter("EEE")
    val day = formatDay(startMs)
    return stringResource(R.string.content_live_day_time_range, day, formatTime(startMs), formatTime(stopMs))
}

/** Live TV catch-up: pick a recent (already-aired) programme on a catch-up channel to replay from start. */
@Composable
private fun CatchupDialog(
    channelName: String,
    loadProgrammes: suspend () -> List<tv.own.owntv.core.database.entity.EpgProgrammeEntity>,
    onPick: (tv.own.owntv.core.database.entity.EpgProgrammeEntity) -> Unit,
    // Fallback for a channel with an archive but no guide: there are no programmes to name, but the
    // archive is still there, so offer times instead of a dead-end "go match your EPG" message.
    jumpOffsetsSec: List<Int>,
    jumpWindowSec: Int,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val formatTime = rememberSystemTimeFormatter()
    val list by androidx.compose.runtime.produceState<List<tv.own.owntv.core.database.entity.EpgProgrammeEntity>?>(initialValue = null) {
        value = runCatching { loadProgrammes() }.getOrDefault(emptyList())
    }
    // "Choose exact time…" opens on top of this dialog, same as the player's route into it.
    var manualTime by remember { mutableStateOf(false) }
    if (manualTime) {
        CatchupManualTimeDialog(
            windowSec = jumpWindowSec,
            onPick = { manualTime = false; onJump(it) },
            onDismiss = { manualTime = false },
        )
    }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(list) {
        // Still loading, or nothing focusable at all (no programmes AND no archive to jump into).
        if (list == null || (list!!.isEmpty() && jumpOffsetsSec.isEmpty())) return@LaunchedEffect
        kotlinx.coroutines.delay(60); runCatching { firstFocus.requestFocus() }
    }
    val noGuide = list?.isEmpty() == true && jumpOffsetsSec.isNotEmpty()
    // A Stage popup: its own window, so nothing behind can take focus (as EpgMatchDialog / the menus).
    tv.own.owntv.ui.stage.StagePopup(
        onDismiss = onDismiss,
        title = stringResource(R.string.content_catchup_title, channelName),
        body = stringResource(if (noGuide) R.string.content_catchup_jump_prompt else R.string.content_catchup_prompt),
        eyebrow = null,
        scroll = false,
        buttons = { tv.own.owntv.ui.stage.StageButton(stringResource(R.string.content_close), onClick = onDismiss, height = 56.mpx, textSize = 19) },
    ) {
        when (val progs = list) {
            null -> Box(Modifier.fillMaxWidth().height(100.mpx), contentAlignment = Alignment.Center) { OwnTVSpinner(sizeDp = 28) }
            else -> if (progs.isEmpty()) {
                // No guide for this channel. The archive still exists, so offer times to jump to; only
                // fall back to the "match your EPG" note when there is no archive window either.
                if (jumpOffsetsSec.isNotEmpty()) {
                    CatchupJumpRows(
                        offsetsSec = jumpOffsetsSec,
                        firstFocus = firstFocus,
                        onPick = onJump,
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                        onChooseExact = { manualTime = true },
                    )
                } else {
                    Text(stringResource(R.string.content_catchup_empty), style = tv.own.owntv.ui.theme.stageText(18, 500), color = tv.own.owntv.ui.theme.StageColors.Muted)
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.mpx)) {
                    items(progs, key = { it.id }) { p ->
                        tv.own.owntv.ui.stage.StagePopupOption(
                            title = p.title, subtitle = formatCatchupTime(p.startMs, p.stopMs, formatTime), onClick = { onPick(p) },
                            modifier = if (p == progs.first()) Modifier.focusRequester(firstFocus) else Modifier,
                            leading = { tv.own.owntv.ui.stage.StagePopupIcon(tv.own.owntv.ui.components.OwnTVIcon.CATCHUP) },
                        )
                    }
                }
            }
        }
    }
}

/** Manual EPG matching: pick which guide channel this channel uses (search across all EPG feeds).
 *  Shared with the Guide screen (long-press a channel → Match EPG). */
@Composable
internal fun EpgMatchDialog(
    channelName: String,
    currentMatch: String?,
    loadChannels: suspend (String) -> List<tv.own.owntv.core.epg.GuideCandidate>,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val results by androidx.compose.runtime.produceState<List<tv.own.owntv.core.epg.GuideCandidate>?>(initialValue = null, query) {
        kotlinx.coroutines.delay(250)
        value = runCatching { loadChannels(query) }.getOrDefault(emptyList())
    }
    androidx.activity.compose.BackHandler { onDismiss() }

    // Pull focus into the dialog once the list first arrives (first result, else the search bar).
    // One-shot, so later search-driven reloads don't steal focus from the field while typing.
    val firstItemFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    var didInitialFocus by remember { mutableStateOf(false) }
    LaunchedEffect(results) {
        if (didInitialFocus || results == null) return@LaunchedEffect
        didInitialFocus = true
        kotlinx.coroutines.delay(60)
        if (results!!.isNotEmpty()) runCatching { firstItemFocus.requestFocus() }
        else runCatching { searchFocus.requestFocus() }
    }

    // The Stage picker: a menu panel over the scrim, focus trapped inside, the list capped so Close stays reachable.
    tv.own.owntv.ui.components.OwnTVPopup(onDismissRequest = onDismiss, stageLayout = true) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize().background(tv.own.owntv.ui.theme.StageColors.Scrim),
            contentAlignment = Alignment.Center,
        ) {
            tv.own.owntv.ui.stage.StageMenu(Modifier.width(640.mpx).trapAllFocusExit().focusGroup()) {
                tv.own.owntv.ui.stage.StageMenuHeader(
                    title = stringResource(R.string.content_match_epg),
                    subtitle = if (currentMatch != null) {
                        stringResource(R.string.content_epg_match_prompt_current, channelName, currentMatch)
                    } else {
                        stringResource(R.string.content_epg_match_prompt, channelName)
                    },
                )
                tv.own.owntv.ui.stage.StageSearchField(
                    query = query, onQueryChange = { query = it },
                    placeholder = stringResource(R.string.content_search_guide_channels).trimEnd('…'),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.mpx).focusRequester(searchFocus),
                )
                Spacer(Modifier.height(12.mpx))
                val list = results
                when {
                    list == null -> androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(120.mpx), contentAlignment = Alignment.Center) { OwnTVSpinner(sizeDp = 24) }
                    list.isEmpty() -> Text(
                        if (query.isBlank()) stringResource(R.string.content_no_epg_data) else stringResource(R.string.content_no_guide_channels, query),
                        style = tv.own.owntv.ui.theme.stageText(18, 500), color = tv.own.owntv.ui.theme.StageColors.Muted,
                        modifier = Modifier.padding(horizontal = 14.mpx, vertical = 12.mpx),
                    )
                    else -> LazyColumn(Modifier.fillMaxWidth().height(400.mpx)) {
                        items(list, key = { it.epgChannelId }) { epg ->
                            tv.own.owntv.ui.stage.StageMenuItem(
                                text = epg.displayName ?: epg.epgChannelId,
                                value = epg.epgChannelId.takeIf { epg.displayName != null },
                                checked = epg.epgChannelId == currentMatch,
                                onClick = { onPick(epg.epgChannelId) },
                                modifier = if (epg == list.first()) Modifier.focusRequester(firstItemFocus) else Modifier,
                            )
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.mpx),
                    horizontalArrangement = Arrangement.spacedBy(12.mpx, Alignment.End),
                ) {
                    if (currentMatch != null) tv.own.owntv.ui.stage.StageButton(stringResource(R.string.content_clear_match), onClick = onClear, height = 56.mpx, textSize = 19)
                    tv.own.owntv.ui.stage.StageButton(stringResource(R.string.content_close), onClick = onDismiss, height = 56.mpx, textSize = 19, tinted = true)
                }
            }
        }
    }
}

/**
 * Per-channel EPG time offset. Providers often hang both the East and the West stream of a network
 * off ONE guide, so one of them runs hours out; this moves that channel's guide only. Shared with the
 * Guide screen (long-press a channel → EPG offset). The change is written on "Done", so stepping
 * through a few hours is a single edit.
 */
@Composable
internal fun EpgOffsetDialog(
    channelName: String,
    currentMinutes: Int?,
    globalMinutes: Int,
    onSet: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var minutes by remember { mutableStateOf(currentMinutes ?: globalMinutes) }
    val valueFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { valueFocus.requestFocus() } }
    tv.own.owntv.ui.stage.StagePopup(
        onDismiss = onDismiss,
        title = stringResource(R.string.content_epg_time_offset),
        body = stringResource(R.string.content_epg_offset_channel_description, channelName),
        eyebrow = null,
        width = 760.mpx,
        buttons = {
            if (currentMinutes != null) tv.own.owntv.ui.stage.StageButton(stringResource(R.string.content_epg_offset_use_global), onClick = { onSet(null); onDismiss() }, height = 56.mpx, textSize = 19)
            tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_cancel), onClick = onDismiss, height = 56.mpx, textSize = 19)
            tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_done), onClick = { onSet(minutes); onDismiss() }, height = 56.mpx, textSize = 19, tinted = true)
        },
    ) {
        // ◀ ▶ shift by half an hour, -12 h … +14 h; Done keeps it.
        tv.own.owntv.ui.stage.StageSurface(
            onClick = { onSet(minutes); onDismiss() },
            radius = 18.mpx,
            focusStyle = tv.own.owntv.ui.stage.StageFocus.FX,
            modifier = Modifier.fillMaxWidth().height(84.mpx).focusRequester(valueFocus).onPreviewKeyEvent { e ->
                val d = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
                if (d != 0 && e.type == KeyEventType.KeyDown) minutes = (minutes + d * 30).coerceIn(-12 * 60, 14 * 60)
                d != 0
            },
            contentAlignment = Alignment.Center,
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.mpx), verticalAlignment = Alignment.CenterVertically) {
                tv.own.owntv.ui.components.OwnTVIcon(tv.own.owntv.ui.components.OwnTVIcon.CHEVRON, tv.own.owntv.ui.theme.StageColors.Muted, Modifier.size(26.mpx).graphicsLayer { rotationZ = 180f })
                Text(liveEpgShiftLabel(minutes), style = tv.own.owntv.ui.theme.stageText(36, 800), color = tv.own.owntv.ui.theme.stageAccent.accent, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
                tv.own.owntv.ui.components.OwnTVIcon(tv.own.owntv.ui.components.OwnTVIcon.CHEVRON, tv.own.owntv.ui.theme.StageColors.Muted, Modifier.size(26.mpx))
            }
        }
        Text(
            stringResource(if (currentMinutes == null) R.string.content_epg_offset_following_global else R.string.content_epg_offset_channel_only, liveEpgShiftLabel(globalMinutes)),
            style = tv.own.owntv.ui.theme.stageText(15, 500), color = tv.own.owntv.ui.theme.StageColors.Muted, modifier = Modifier.padding(top = 12.mpx),
        )
    }
}

/** Remind me's value: "5 min before", or "At the start" when the reminder comes at the start. */
@Composable
internal fun reminderLeadText(minutes: Int): String =
    if (minutes == 0) stringResource(R.string.settings_reminder_at_start)
    else stringResource(R.string.content_remind_before, stringResource(R.string.player_duration_minutes, minutes))

@Composable
internal fun liveEpgShiftLabel(minutes: Int): String {
    if (minutes == 0) return stringResource(R.string.common_off)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0] ?: java.util.Locale.US
    val number = java.text.NumberFormat.getIntegerInstance(locale)
    val sign = if (minutes < 0) "−" else "+"
    val absolute = kotlin.math.abs(minutes)
    val hours = absolute / 60
    val remainder = absolute % 60
    return when {
        hours == 0 -> stringResource(R.string.content_epg_shift_minutes, sign, number.format(remainder))
        remainder == 0 -> stringResource(R.string.content_epg_shift_hours, sign, number.format(hours))
        else -> stringResource(
            R.string.content_epg_shift_hours_minutes,
            sign,
            number.format(hours),
            number.format(remainder),
        )
    }
}

private const val RESTORE_ATTEMPTS = 15

/**
 * Reads the per-keypress values in a scope of their own, so moving the cursor recomposes the stage pane and
 * not the whole Live TV screen around it (owner 16.11: fast scrolling froze the box).
 */
@Composable
private fun StagePaneScope(
    channel: androidx.compose.runtime.State<ChannelEntity?>,
    target: androidx.compose.runtime.State<ChannelEntity?>,
    nowNext: androidx.compose.runtime.State<tv.own.owntv.core.live.EpgNowNext?>,
    content: @Composable (ChannelEntity?, ChannelEntity?, tv.own.owntv.core.live.EpgNowNext?) -> Unit,
) {
    content(channel.value, target.value, nowNext.value)
}

/** The channel at [index], or null when the list has just become shorter. */
private fun androidx.paging.compose.LazyPagingItems<ChannelEntity>.peekAt(index: Int): ChannelEntity? =
    if (index in 0 until itemCount) peek(index) else null

/** The favourites sorted into their categories, by the same rules as the favourites page. */
@Composable
private fun VizoFavoriteSections(
    favorites: Set<Long>,
    content: @Composable (List<app.yai.shells.vizo.VizoChannelSection>, Map<Long, ChannelEntity>) -> Unit,
) {
    val hub: tv.own.owntv.extras.favoriteshub.FavoritesHubViewModel = koinViewModel()
    val state by hub.state.collectAsStateWithLifecycle()
    val none = stringResource(app.yai.shells.vizo.R.string.vizo_no_category)
    LaunchedEffect(favorites) { hub.refresh(none) }
    val byId = state.allFavorites.associate { it.channel.id to it.channel }
    val sections = state.categoryRows.map { row ->
        app.yai.shells.vizo.VizoChannelSection(
            ProviderTags.parse(row.categoryName.ifBlank { none }).name,
            row.channels.map { item ->
                item.channel.id to app.yai.shells.vizo.VizoChannel(
                    ProviderTags.parse(item.channel.name).name, item.programme?.title,
                    item.programme?.let { item.progress }, item.channel.id in favorites,
                )
            }.distinctBy { it.first },
        )
    }
    content(sections, byId)
}
