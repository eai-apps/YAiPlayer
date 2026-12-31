package tv.own.owntv.mobile.ui.screens.live

import tv.own.owntv.mobile.ui.paging.steadyKey
import tv.own.owntv.mobile.ui.paging.at
import androidx.compose.foundation.layout.widthIn
import tv.own.owntv.mobile.ui.screens.home.formatYear
import tv.own.owntv.mobile.ui.player.CatchupOptions
import tv.own.owntv.mobile.ui.player.CatchupSheet as JumpBackSheet
import androidx.activity.compose.BackHandler
import tv.own.owntv.mobile.ui.shell.LocalMiniRequested
import androidx.compose.runtime.produceState
import tv.own.owntv.core.customize.CategoryRestorePlan
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.core.parser.XtEpgEntry
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.ui.stage.PlaylistMark
import tv.own.owntv.mobile.ui.components.rememberClockTick
import tv.own.owntv.mobile.ui.screens.home.timeLeftText
import tv.own.owntv.mobile.ui.shell.ProvidePageCrumb
import tv.own.owntv.mobile.ui.shell.PageCrumb
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.overFog
import tv.own.owntv.mobile.ui.stage.StageIcon
import tv.own.owntv.mobile.ui.stage.StagePlaylistMark
import tv.own.owntv.mobile.ui.stage.StageProgress
import tv.own.owntv.mobile.ui.stage.StageRadii
import tv.own.owntv.mobile.ui.stage.StageRow
import tv.own.owntv.mobile.ui.stage.StageSearchField
import tv.own.owntv.mobile.ui.stage.StageTag
import tv.own.owntv.mobile.ui.stage.StageTool
import tv.own.owntv.mobile.ui.stage.stageAccent
import tv.own.owntv.mobile.ui.stage.stageText
import tv.own.owntv.mobile.ui.components.MobileIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import tv.own.owntv.mobile.ui.screens.guide.LiveGuideGrid
import tv.own.owntv.mobile.ui.screens.guide.LiveGuideTools
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.categorylock.SealedCategoryAction
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.screens.home.groupedCountText
import tv.own.owntv.mobile.ui.components.ChannelLogoImage
import tv.own.owntv.mobile.ui.components.TwoPane
import tv.own.owntv.mobile.ui.nav.isExpandedWidth
import tv.own.owntv.mobile.ui.screens.ObeyScrollToTop
import tv.own.owntv.mobile.ui.shell.LocalStreamOnScreen
import tv.own.owntv.mobile.ui.theme.MobileDimens

/**
 * Live TV: a strip of categories, a list of channels, and a long-press menu on each one.
 *
 * The TV app shows three panels at once — rail, list, preview — because it has the width for it and
 * a remote that moves between them. A phone has neither, so the same three things become one
 * scrolling list, a chip strip above it, and a screen you open by tapping a channel.
 *
 * A tablet has the width, so at expanded size the third panel comes back: the list on the left and
 * the channel playing beside it. It starts empty rather than tuning the first channel by itself —
 * opening Live TV is not a request to watch something.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(
    scrollToTop: SharedFlow<String>,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    vm: LiveViewModel = koinViewModel(),
    /** Vizo: the page's own «back» to the categories. */
    onBack: () -> Unit = {},
    /** Vizo: the playlist, the guide or the portal anew. */
    onResync: () -> Unit = {},
) {
    // Channels kept with "Add to Multiview" are spent by playing one. While any are waiting, a tap
    // plays rather than browses — see the tap handler below.
    val tuner: LiveTuner = koinInject()
    val multiviewSelection by tuner.multiviewSelection.collectAsStateWithLifecycle()
    val multiviewPending = multiviewSelection.isNotEmpty()

    val categories by vm.categories.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val channels = vm.channels.collectAsLazyPagingItems()
    val nowPlaying by vm.nowPlaying.collectAsStateWithLifecycle()
    val favorites by vm.favoriteIds.collectAsStateWithLifecycle()
    val marks by vm.playlistMarks.collectAsStateWithLifecycle()
    val showNumbers by vm.showChannelNumbers.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    // Owner 13.12 (п.195/199): in the Vizo theme — a sort menu and a list / tile / grid / poster view (parity with the TV).
    val vizoTheme = app.yai.shells.vizo.LocalShellModes.current.selected == app.yai.shells.vizo.ShellMode.VIZO
    val shellModes = app.yai.shells.vizo.LocalShellModes.current
    androidx.compose.runtime.remember(shellModes.fogSilentFirst) { tuner.setFogQuiet(shellModes.fogSilentFirst) }
    val viewMode = LiveViewMode.of(shellModes.liveView)
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val cellFocus = remember { HashMap<Int, androidx.compose.ui.focus.FocusRequester>() }
    var vizoSearch by remember { mutableStateOf(false) }
    var sortMenu by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val archiveOnly by vm.archiveOnly.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    // Owner 28.12 (п.410): Vizo's favourites stand under their categories, whatever the view.
    val favGrouped = vizoTheme && selected == LiveKey.Favorites && query.isBlank() && !archiveOnly &&
        vm.liveView.collectAsStateWithLifecycle().value != SettingsRepository.LiveView.GUIDE
    val gridView = vizoTheme && (viewMode != LiveViewMode.LIST || favGrouped)
    val providers by vm.providerNames.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    listState.ObeyScrollToTop(route = "live", scrollToTop = scrollToTop)

    var menuFor by remember { mutableStateOf<ChannelEntity?>(null) }
    val lock = tv.own.owntv.mobile.ui.categorylock.rememberCategoryLock(tv.own.owntv.core.model.MediaType.LIVE)
    var categoryPicker by remember { mutableStateOf(false) }
    var categoryMenuFor by remember { mutableStateOf<LiveCategory?>(null) }
    var restoreFor by remember { mutableStateOf<LiveCategory?>(null) }
    var catchupFor by remember { mutableStateOf<ChannelEntity?>(null) }
    var yesterdayFor by remember { mutableStateOf<ChannelEntity?>(null) }
    var jumpBackOpen by remember { mutableStateOf(false) }
    // Wide: the list on the left, the preview and its programme on the right — the same preview
    // the phone draws on top, so a tap plays and a second tap is full screen there too.
    val twoPane = isExpandedWidth()

    // While the pane is showing the channel, the picture is already on screen, so the shell must not
    // also put a floating window over it. Cleared on the way out, or leaving Live TV with a channel
    // open would take the mini player away on every other screen too.
    val streamOnScreen = LocalStreamOnScreen.current
    val playing by tuner.channel.collectAsStateWithLifecycle()
    val playingNowNext by tuner.nowNext.collectAsStateWithLifecycle()
    // A tap plays the channel in a preview (on top of Live TV on a phone, beside it when wide), instead
    // of opening a channel page.
    // Settings › Live TV › Live preview: off, a tap opens the channel full screen with no preview first.
    val settings = koinInject<SettingsRepository>()
    val previewOn by settings.livePreviewEnabled.collectAsStateWithLifecycle(true)
    // miptv: a tap opens a channel at once; with the fog on, the channel just watched goes on behind the list (else the
    // fog is «on» and never seen on a phone). Back stops it.
    val fogReturn = tv.own.owntv.mobile.BuildConfig.MIP && shellModes.fog
    val showPreview = playing != null
    val paneHasChannel = showPreview
    DisposableEffect(paneHasChannel) {
        streamOnScreen.value = paneHasChannel
        onDispose { streamOnScreen.value = false }
    }
    // The preview is watching, as the channel page was, so leaving Live TV stops it — except for the
    // two ways out meant to keep it: full screen, and the player's own mini-player button.
    val miniRequested = LocalMiniRequested.current
    var toFullscreen by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { if (!toFullscreen && !miniRequested.value) tuner.stop() }
    }
    // Back closes the preview first, and stops the stream with it.
    BackHandler(enabled = showPreview) { tuner.stop() }
    val openFullscreen = {
        toFullscreen = true
        // A preview becomes a watched channel only here (History, the media session).
        tuner.promote()
        onOpenPlayer()
    }

    // The header's crumb: "‹ Sky Cinema · 9 channels", a tap opens the categories. A locked
    // list (Favourites, History) is one folder already and its page names it.
    val categoryLabel = categories.firstOrNull { it.key == selected }?.label().orEmpty()
    val liveView by vm.liveView.collectAsStateWithLifecycle()
    // "Live TV opens in: Guide" draws the guide grid in place of the list.
    val guideView = liveView == SettingsRepository.LiveView.GUIDE
    // A category the PIN has not opened names no count: how many channels it holds is the lock's business.
    val countText = when {
        guideView -> stringResource(R.string.content_live_guide_view)
        categories.firstOrNull { it.key == selected }?.sealed == true -> null
        else -> groupedCountText(R.plurals.content_live_channel_count, count)
    }
    ProvidePageCrumb { owner -> PageCrumb(categoryLabel, countText, owner = owner) { categoryPicker = true } }

    // The guide is read for what is actually on screen. Watching the visible range rather than each
    // row means one batched query per scroll settle instead of one per row appearing.
    LaunchedEffect(listState, channels, gridView) {
        snapshotFlow { if (gridView) gridState.layoutInfo.visibleItemsInfo.map { it.index } else listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .distinctUntilChanged()
            .collect { indices ->
                vm.loadNowPlaying(indices.mapNotNull { channels.peek(it) })
            }
    }

    LaunchedEffect(listState, channels, gridView) {
        snapshotFlow { if (gridView) gridState.layoutInfo.visibleItemsInfo.map { it.index } else listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .distinctUntilChanged()
            .collectLatest { indices ->
                delay(400)
                if (indices.isNotEmpty() && channels.itemCount > 0) {
                    val window = tv.own.owntv.extras.epg.VisibleEpgPrefetcher.visibleWindow(
                        visibleIndices = indices,
                        totalCount = channels.itemCount,
                        buffer = 3,
                    )
                    if (!window.isEmpty()) {
                        val windowChannels = window.mapNotNull { channels.peek(it) }
                        vm.prefetchVisibleChannels(windowChannels)
                    }
                }
            }
    }

    val nowMs by rememberClockTick()
    // Each clock tick re-reads the rows whose programme has just ended.
    LaunchedEffect(nowMs) {
        vm.loadNowPlaying((if (gridView) gridState.layoutInfo.visibleItemsInfo.map { it.index } else listState.layoutInfo.visibleItemsInfo.map { it.index }).mapNotNull { if (it < channels.itemCount) channels.peek(it) else null })
    }

    // Changing category scrolls back to the top: the position of the old list means nothing in the new one.
    // Owner 28.12 (п.420): coming back from the player composes this page again — the place stays.
    var scrolledFor by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(selected.toString()) }
    LaunchedEffect(selected) {
        if (scrolledFor != selected.toString()) {
            scrolledFor = selected.toString()
            listState.scrollToItem(0); gridState.scrollToItem(0)
        }
    }

    // "Start on: Last channel · Live TV": its category, the channel in the preview, its row scrolled to
    // once loaded. With Live preview off it is only shown, not played — opening Live TV is not watching.
    LaunchedEffect(Unit) {
        val channel = vm.applyStartupSelection() ?: return@LaunchedEffect
        if (settings.livePreviewEnabled.first()) tuner.preview(channel.id)
        withTimeoutOrNull(STARTUP_ROW_WAIT_MS) {
            snapshotFlow { channels.itemSnapshotList.items.indexOfFirst { it.id == channel.id } }.first { it >= 0 }
        }?.let { if (gridView) gridState.scrollToItem(it) else listState.scrollToItem(it) }
    }

    // Owner 28.12 (п.420): back from the player, the list stands on the channel watched last (zapped to as well).
    LaunchedEffect(Unit) {
        val id = tuner.takeReturnTo() ?: return@LaunchedEffect
        if (fogReturn && tuner.channel.value == null) tuner.preview(id)
        withTimeoutOrNull(STARTUP_ROW_WAIT_MS) {
            snapshotFlow {
                val visible = if (gridView) gridState.layoutInfo.visibleItemsInfo.map { it.index } else listState.layoutInfo.visibleItemsInfo.map { it.index }
                val index = channels.itemSnapshotList.indexOfFirst { it?.id == id }
                if (visible.isEmpty() || index < 0) null else index to (index in visible)
            }.first { it != null }
        }?.let { (index, shown) -> if (!shown) { if (gridView) gridState.scrollToItem(index) else listState.scrollToItem(index) } }
    }

    // The guide grid of Guide view reads through the TV Guide's own view model (its rows, its order).
    val guideVm: tv.own.owntv.mobile.ui.screens.guide.GuideViewModel = koinViewModel()

    val listPane = @Composable {
    Column(Modifier.fillMaxSize()) {
        val current = playing
        if (gridView) {
            // Owner 24.12 (п.276–279, as on the TV): a category opens as a page of the Vizo home.
            val sealed = categories.firstOrNull { it.key == selected }?.sealed == true
            Box {
                app.yai.shells.vizo.VizoChannelsHeader(
                    title = ProviderTags.parse(categoryLabel).name,
                    count = count.takeUnless { sealed }?.toString(),
                    palette = tv.own.owntv.mobile.ui.nav.mobileVizoPalette(),
                    television = false,
                    backLabel = stringResource(app.yai.shells.vizo.R.string.vizo_back),
                    onBack = onBack,
                    actions = listOf(
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.SYNC, stringResource(app.yai.shells.vizo.R.string.vizo_sync), onClick = onResync),
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.SEARCH, stringResource(app.yai.shells.vizo.R.string.vizo_search), query.isNotBlank()) {
                            if (vizoSearch) vm.setQuery("")
                            vizoSearch = !vizoSearch
                        },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.SORT, stringResource(R.string.live_sort_title)) { sortMenu = true },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.TILES, stringResource(viewMode.label)) { shellModes.nextLiveView() },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.REWIND, stringResource(R.string.content_archive_only), archiveOnly) { vm.toggleArchiveOnly() },
                        app.yai.shells.vizo.VizoHeaderAction(app.yai.shells.vizo.VizoIcon.GUIDE, stringResource(R.string.content_live_guide_view), guideView) { if (guideView) vm.showList() else vm.showGuide() },
                    ),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    search = if (!guideView && (vizoSearch || query.isNotBlank())) ({
                        StageSearchField(
                            value = query, onValueChange = vm::setQuery,
                            placeholder = stringResource(R.string.content_search_in, categoryLabel),
                            inline = true, modifier = Modifier.fillMaxWidth(),
                        )
                    }) else null,
                )
                SortMenu(sortMenu, sort, { sortMenu = false }, vm::setSort)
            }
        }
        if (!twoPane && showPreview && current != null) {
            LivePreview(
                tuner = tuner,
                channel = current,
                nowNext = playingNowNext,
                nowMs = nowMs,
                onFullscreen = openFullscreen,
                modifier = Modifier.padding(top = PREVIEW_TOP),
            )
        } else if (guideView) {
            LiveGuideTools(
                guide = guideVm,
                onShowList = vm::showList,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = TOOLS_TOP, bottom = 12.dp),
            )
        } else if (!gridView) {
            // `.tools`: the search field takes the room, then the order tool (Provider / A–Z), then Guide view.
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = TOOLS_TOP, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StageSearchField(
                    value = query,
                    onValueChange = vm::setQuery,
                    placeholder = stringResource(R.string.content_search_in, categoryLabel),
                    inline = true,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    StageTool(
                        onClick = if (vizoTheme) ({ sortMenu = true }) else vm::toggleSort,
                        icon = MobileIcons.Sort,
                        label = stringResource(
                            when (sort) {
                                SettingsRepository.SortMode.ALPHA -> R.string.settings_sort_alpha
                                SettingsRepository.SortMode.ALPHA_DESC -> R.string.live_sort_desc
                                SettingsRepository.SortMode.WATCHED -> R.string.live_sort_watched
                                SettingsRepository.SortMode.NUMBER -> R.string.live_sort_number
                                else -> R.string.content_epg_sort_provider
                            },
                        ),
                    )
                    SortMenu(sortMenu, sort, { sortMenu = false }, vm::setSort)
                }
                if (vizoTheme) {
                    StageTool(
                        onClick = shellModes::nextLiveView,
                        icon = MobileIcons.Guide,
                        label = stringResource(viewMode.label),
                    )
                }
                StageTool(
                    onClick = vm::toggleArchiveOnly,
                    icon = MobileIcons.History,
                    label = stringResource(if (archiveOnly) R.string.content_archive_only_on else R.string.content_archive_only),
                )
                LiveViewSwitch(guide = false, onList = vm::showList, onGuide = vm::showGuide)
            }
        }
        if (categoryPicker) {
            val counts by vm.categoryCounts.collectAsStateWithLifecycle()
            val showCounts by vm.sheetCounts.collectAsStateWithLifecycle()
            LiveCategoriesSheet(
                categories = categories,
                selected = selected,
                counts = counts,
                showCounts = showCounts,
                marks = marks,
                onSelect = vm::select,
                onHold = { categoryMenuFor = it },
                onDismiss = { categoryPicker = false },
            )
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (categories.firstOrNull { it.key == selected }?.sealed == true) {
                tv.own.owntv.mobile.ui.categorylock.LockedCategoryState(onEnterPin = { lock.enterPin(selected) })
            } else if (guideView) {
                LiveGuideGrid(
                    guide = guideVm,
                    category = selected,
                    onTune = { channel -> tuner.tune(channel.id, favourites = selected == LiveKey.Favorites) },
                    onOpenPlayer = openFullscreen,
                )
            } else if (gridView && channels.itemCount == 0 && channels.loadState.refresh is androidx.paging.LoadState.Loading) {
                Box(Modifier.fillMaxSize()) // nothing is said while the list is still being read
            } else if (channels.itemCount == 0) {
                EmptyChannels(query, archiveOnly)
            } else if (favGrouped) {
                VizoFavoriteSections(favorites) { sections, byId ->
                    app.yai.shells.vizo.VizoGroupedChannels(
                        sections = sections,
                        view = viewMode.page ?: app.yai.shells.vizo.VizoChannelView.TILE,
                        single = viewMode == LiveViewMode.LIST,
                        palette = tv.own.owntv.mobile.ui.nav.mobileVizoPalette(),
                        television = false,
                        onClick = { id ->
                            byId[id]?.let { channel ->
                                when {
                                    multiviewPending -> { tuner.selectWithoutPlaying(channel); onOpenPlayer() }
                                    channel.id == playing?.id -> { tuner.rescope(shown = sections.flatMap { s -> s.channels.mapNotNull { byId[it.first] } }); openFullscreen() }
                                    // Previous/next go through the favourites in the order they are shown.
                                    else -> { tuner.tune(channel.id, shown = sections.flatMap { s -> s.channels.mapNotNull { byId[it.first] } }); openFullscreen() }
                                }
                            }
                        },
                        onLongClick = { id -> menuFor = byId[id] },
                        logo = { id, w, h ->
                            Box(Modifier.size(w, h).clip(RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                ChannelLogoImage(url = byId[id]?.displayLogoUrl, modifier = Modifier.fillMaxSize(), plateOn = LocalStagePalette.current.page,
                                    fallback = { StageIcon(MobileIcons.LiveTv, 19.dp, LocalStagePalette.current.dim) })
                            }
                        },
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    )
                }
            } else if (gridView) {
                app.yai.shells.vizo.VizoChannelGrid(
                    count = channels.itemCount,
                    key = channels.steadyKey { it.id },
                    channel = { index ->
                        channels.at(index)?.let { ch ->
                            val now = nowPlaying[ch.id]?.takeIf { it.stopMs > nowMs }
                            app.yai.shells.vizo.VizoChannel(
                                ProviderTags.parse(ch.name).name, now?.title,
                                now?.let { (nowMs - it.startMs).toFloat() / (it.stopMs - it.startMs).coerceAtLeast(1) }, ch.id in favorites,
                            )
                        }
                    },
                    view = viewMode.page ?: app.yai.shells.vizo.VizoChannelView.TILE,
                    palette = tv.own.owntv.mobile.ui.nav.mobileVizoPalette(),
                    television = false,
                    state = gridState,
                    focusOf = { index -> cellFocus.getOrPut(index) { androidx.compose.ui.focus.FocusRequester() } },
                    onFocus = {},
                    onClick = { index ->
                        channels.peekAt(index)?.let { channel ->
                            when {
                                multiviewPending -> { tuner.selectWithoutPlaying(channel); onOpenPlayer() }
                                channel.id == playing?.id -> { tuner.rescope(favourites = selected == LiveKey.Favorites); openFullscreen() }
                                // Owner 24.12 (п.265): a tile in Vizo opens the channel at once, no preview first.
                                else -> { tuner.tune(channel.id, favourites = selected == LiveKey.Favorites); openFullscreen() }
                            }
                        }
                    },
                    onLongClick = { index -> menuFor = channels.peekAt(index) },
                    onLeft = {},
                    logo = { index, w, h ->
                        Box(Modifier.size(w, h).clip(RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                            ChannelLogoImage(url = channels.peekAt(index)?.displayLogoUrl, modifier = Modifier.fillMaxSize(), plateOn = LocalStagePalette.current.page,
                                fallback = { StageIcon(MobileIcons.LiveTv, 19.dp, LocalStagePalette.current.dim) })
                        }
                    },
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    selected = { index -> showPreview && channels.peekAt(index)?.id == playing?.id },
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    items(count = channels.itemCount, key = channels.steadyKey { it.id }) { index ->
                        val channel = channels.at(index)
                        if (channel != null) {
                            LiveChannelRow(
                                channel = channel,
                                showNumber = showNumbers,
                                now = nowPlaying[channel.id]?.takeIf { it.stopMs > nowMs },
                                nowMs = nowMs,
                                mark = marks[channel.sourceId],
                                isFavorite = channel.id in favorites,
                                current = showPreview && channel.id == playing?.id,
                                // Beside the list the channel opens in the pane; on a phone it is
                                // a screen of its own, which is the same screen either way.
                                onClick = {
                                    when {
                                        // Channels are waiting to become a Multiview grid, so the
                                        // tap that says "now" must actually start playing. Sent to
                                        // the channel page instead, it took two taps to open the
                                        // grid and the first one looked like it had done nothing.
                                        multiviewPending -> {
                                            // Selected, not started: the grid is about to open and
                                            // would only have to stop it again — and losing that
                                            // race is what played a second channel under the tiles.
                                            tuner.selectWithoutPlaying(channel)
                                            onOpenPlayer()
                                        }
                                        // The second tap on the playing channel is full screen.
                                        channel.id == playing?.id -> { tuner.rescope(favourites = selected == LiveKey.Favorites); openFullscreen() }
                                        !previewOn -> { tuner.tune(channel.id, favourites = selected == LiveKey.Favorites); openFullscreen() }
                                        else -> tuner.preview(channel.id, favourites = selected == LiveKey.Favorites)
                                    }
                                },
                                onLongClick = { menuFor = channel },
                            )
                        }
                    }
                }
            }
        }
    }
    }

    // Owner 24.12 (п.250, parity with the TV): the playing channel in fog behind the list.
    val fogSource = remember { app.yai.shells.vizo.FogSource() }
    Box(modifier) {
        if (shellModes.fog) app.yai.shells.vizo.VizoFog(
            fogSource, LocalStagePalette.current.page, showPreview, Modifier.matchParentSize(),
        )
        androidx.compose.runtime.CompositionLocalProvider(
            app.yai.shells.vizo.LocalFogSource provides fogSource.takeIf { shellModes.fog },
            LocalStagePalette provides LocalStagePalette.current.let { if (shellModes.fog) it.overFog() else it },
        ) {
            if (twoPane) {
                TwoPane(
                    list = listPane,
                    detail = {
                        val current = playing
                        if (current == null) {
                            SelectAChannel()
                        } else {
                            // The video at 16:9 across the pane (210 dp sideways, 345 on a tablet), the programme
                            // under it; a short screen scrolls the pane rather than cutting the programme off.
                            LivePreview(
                                tuner = tuner,
                                channel = current,
                                nowNext = playingNowNext,
                                nowMs = nowMs,
                                onFullscreen = openFullscreen,
                                wide = true,
                                tablet = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 600,
                                modifier = Modifier.verticalScroll(rememberScrollState()).padding(top = TOOLS_TOP),
                            )
                        }
                    },
                    // Half and half (list 390 of 791 dp).
                    listShare = 0.5f,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                listPane()
            }
        }
    }

    menuFor?.let { channel ->
        ChannelMenu(
            channel = channel,
            selected = selected,
            isFavorite = channel.id in favorites,
            originName = categories.firstOrNull { it.key == selected }?.label().orEmpty(),
            providerName = providers[channel.sourceId],
            vm = vm,
            // On a phone the archive opens here, over the preview, as the channel page used to open it.
            onOpenCatchup = {
                tuner.tune(channel.id)
                catchupFor = channel
            },
            onOpenYesterday = {
                tuner.tune(channel.id)
                yesterdayFor = channel
            },
            onDismiss = { menuFor = null },
        )
    }

    categoryMenuFor?.let { category ->
        val name = remember(category) { ProviderTags.parse(category.title.orEmpty()).name }
        LiveCategoryMenu(
            title = name,
            custom = category.key is LiveKey.Custom,
            onMove = { kind -> lock.guarded(category.key, category.sealed, SealedCategoryAction.MOVE) { vm.moveCategory(category.key, kind) } },
            onHide = { lock.guarded(category.key, category.sealed, SealedCategoryAction.HIDE) { vm.hideCategory(category.key) } },
            onRestore = {
                categoryMenuFor = null
                lock.guarded(category.key, category.sealed, SealedCategoryAction.RESTORE) { restoreFor = category }
            },
            onDismiss = { categoryMenuFor = null },
            locked = tv.own.owntv.mobile.ui.categorylock.lockMenuState(category.key, category.locked),
            onToggleLock = { lock.toggleLock(category.key) },
        )
    }
    catchupFor?.let { channel ->
        CatchupSheet(
            channelName = channel.name,
            load = tuner::catchupProgrammes,
            onPick = tuner::playCatchup,
            onJumpBack = { catchupFor = null; jumpBackOpen = true },
            onDismiss = { catchupFor = null },
        )
    }
    yesterdayFor?.let { channel ->
        tv.own.owntv.extras.catchup.YesterdayOnAirSheet(
            channel = channel,
            loadProgrammes = { fromMs, toMs -> vm.pastProgrammes(channel, fromMs, toMs) },
            onPick = { prog ->
                yesterdayFor = null
                tuner.playCatchup(prog)
            },
            onDismiss = { yesterdayFor = null },
        )
    }
    if (jumpBackOpen) {
        JumpBackSheet(
            options = CatchupOptions(
                offsetsSec = tuner.jumpOptions(),
                windowSec = tuner.archiveWindowSec(),
                onPick = tuner::jumpBackTo,
                programmeStart = tuner::currentProgrammeStart,
                programmes = tuner::catchupProgrammes,
                onPickProgramme = { tuner.playCatchup(it) },
            ),
            onDismiss = { jumpBackOpen = false },
        )
    }
    restoreFor?.let { category ->
        val plan by produceState<CategoryRestorePlan?>(null, category.key) { value = vm.categoryRestorePlan(category.key) }
        CategoryRestoreConfirm(
            title = remember(category) { ProviderTags.parse(category.title.orEmpty()).name },
            custom = category.key is LiveKey.Custom,
            plan = plan,
            onRestore = { vm.restoreCategory(category.key) },
            onDismiss = { restoreFor = null },
        )
    }
}

/** The chip's text: a translated label for the four built-in lists, the stored name otherwise. */
@Composable
internal fun LiveCategory.label(): String = when (builtIn) {
    LiveCategory.BuiltIn.ALL -> stringResource(R.string.content_category_all_channels)
    LiveCategory.BuiltIn.FAVORITES -> stringResource(R.string.content_category_favorites)
    LiveCategory.BuiltIn.HISTORY -> stringResource(R.string.content_category_recently_watched)
    LiveCategory.BuiltIn.CATCHUP -> stringResource(R.string.content_catchup)
    // A provider folder by its name alone: "DE| PRIME ᴿᴬᵂ" is "PRIME" (its tags are drawn as tags).
    null -> ProviderTags.parse(title.orEmpty()).name
}

/** The preview pane before a channel is picked — the television's own sentence for the same panel. */
@Composable
private fun SelectAChannel() {
    Box(Modifier.fillMaxSize().padding(MobileDimens.GapLarge), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.content_preview_select_channel),
            style = stageText(15f, 400),
            color = LocalStagePalette.current.muted,
            textAlign = TextAlign.Center,
        )
    }
}

/** Nothing in the open category, or nothing matching the search — the TV's two sentences. */
@Composable
private fun EmptyChannels(query: String, archiveOnly: Boolean = false) {
    Box(Modifier.fillMaxSize().padding(MobileDimens.GapLarge), contentAlignment = Alignment.Center) {
        Text(
            text = if (query.isNotBlank()) stringResource(R.string.content_no_channels_found, query.trim())
                else if (archiveOnly) stringResource(app.yai.shells.vizo.R.string.vizo_no_archive) else stringResource(R.string.content_no_channels_here),
            style = stageText(13.5f, 500),
            color = LocalStagePalette.current.muted,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * `.chrow`: 66 dp — the number (28 wide, 13 / 600 dim), the logo (52 × 38, no plate unless its ink
 * would vanish), the provider's name without its marks (14.5 / 700), "programme · time left" (12 muted)
 * and a 3 dp progress line at 70%; then the provider tags, ↺ for catch-up, ♥ when a favourite and the
 * playlist mark. [current] is the playing channel (`.fx` + `.selbar`).
 */
@Composable
internal fun LiveChannelRow(
    channel: ChannelEntity,
    showNumber: Boolean,
    now: XtEpgEntry?,
    nowMs: Long,
    mark: PlaylistMark?,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    current: Boolean = false,
) {
    val palette = LocalStagePalette.current
    val accent = stageAccent.accent
    val name = remember(channel.name) { ProviderTags.parse(channel.name) }
    StageRow(
        onClick = onClick,
        onLongClick = onLongClick,
        current = current,
        selected = current,
        height = 66.dp,
    ) {
        if (showNumber) {
            Text(
                channel.number?.takeIf { it > 0 }?.let(::formatYear).orEmpty(),
                style = stageText(13f, 600).copy(textAlign = TextAlign.End, fontFeatureSettings = "tnum"),
                color = palette.dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // 28 dp by design; a playlist with five-digit numbers widens it rather than cutting them.
                modifier = Modifier.widthIn(min = 28.dp),
            )
        }
        Box(Modifier.size(52.dp, 38.dp).clip(RoundedCornerShape(StageRadii.Plate)), contentAlignment = Alignment.Center) {
            ChannelLogoImage(
                url = channel.displayLogoUrl,
                modifier = Modifier.fillMaxSize(),
                plateOn = palette.page,
                fallback = { StageIcon(MobileIcons.LiveTv, 19.dp, palette.dim) },
            )
        }
        Column(Modifier.weight(1f)) {
            Text(name.name, style = stageText(14.5f, 700), color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (now != null) {
                val left = timeLeftText(((now.stopMs - nowMs).coerceAtLeast(0) + 59_999) / 60_000)
                Text(
                    now.title + stringResource(R.string.content_epg_bits_separator) + left,
                    style = stageText(12f, 400),
                    color = if (current) palette.body else palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
                val span = (now.stopMs - now.startMs).coerceAtLeast(1)
                StageProgress(
                    (nowMs - now.startMs).toFloat() / span,
                    Modifier.padding(top = 6.dp).fillMaxWidth(0.7f),
                    thin = true,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            name.tags.forEach { StageTag(it) }
            if (channel.catchup) StageIcon(MobileIcons.Catchup, 14.dp, palette.dim)
            if (isFavorite) StageIcon(MobileIcons.Favorite, 14.dp, accent)
            mark?.let { StagePlaylistMark(it) }
        }
    }
}

/** The room between the crumb and the tools (`.tools` at 128 under a 102 dp header). */
private val TOOLS_TOP = 26.dp

/** The room between the crumb and the preview (`.video` at 122). */
private val PREVIEW_TOP = 20.dp

/** How long the start-up channel's row is waited for before the list is left where it is. */
internal const val STARTUP_ROW_WAIT_MS = 3_000L

/** The channel at [index], or null when the list has just become shorter. */
private fun androidx.paging.compose.LazyPagingItems<ChannelEntity>.peekAt(index: Int): ChannelEntity? =
    if (index in 0 until itemCount) peek(index) else null

/** The order of the channels (Vizo). */
@Composable
private fun SortMenu(open: Boolean, sort: SettingsRepository.SortMode, onDismiss: () -> Unit, onPick: (SettingsRepository.SortMode) -> Unit) {
    androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        listOf(
            SettingsRepository.SortMode.PLAYLIST to R.string.live_sort_none,
            SettingsRepository.SortMode.WATCHED to R.string.live_sort_watched,
            SettingsRepository.SortMode.ALPHA to R.string.live_sort_asc,
            SettingsRepository.SortMode.ALPHA_DESC to R.string.live_sort_desc,
            SettingsRepository.SortMode.NUMBER to R.string.live_sort_number,
        ).forEach { (m, label) ->
            androidx.compose.material3.DropdownMenuItem(
                text = { androidx.compose.material3.Text(stringResource(label) + if (m == sort) "  ✓" else "") },
                onClick = { onPick(m); onDismiss() },
            )
        }
    }
}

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
