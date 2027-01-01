package tv.own.owntv.mobile.ui.screens.home

import tv.own.owntv.mobile.ui.stage.StagePill
import androidx.compose.ui.graphics.Color
import tv.own.owntv.mobile.ui.stage.stageGlass
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.SharedFlow
import org.koin.androidx.compose.koinViewModel
import tv.own.owntv.core.database.dao.TrendingDao
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.home.GuideSliceState
import tv.own.owntv.core.home.HeroItem
import tv.own.owntv.core.home.HomeFeed
import tv.own.owntv.core.home.TrendingHomeItem
import tv.own.owntv.core.home.homeKey
import tv.own.owntv.core.launcher.LauncherContinuationItem
import tv.own.owntv.core.model.HomeLiveRowMode
import tv.own.owntv.core.model.HomeRow
import tv.own.owntv.core.model.HomeTrendingStyle
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.ChannelLogoImage
import tv.own.owntv.mobile.ui.components.ContentActionsMenu
import tv.own.owntv.mobile.ui.components.ContentTarget
import tv.own.owntv.mobile.ui.components.MobileIcons
import androidx.compose.material3.Icon
import tv.own.owntv.core.home.OnAirGenre
import tv.own.owntv.core.home.OnAirItem
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.mobile.ui.stage.stageAccent
import tv.own.owntv.mobile.ui.screens.live.LiveTuner
import tv.own.owntv.mobile.ui.components.rememberClockTick
import tv.own.owntv.mobile.ui.player.rememberResumeGate
import tv.own.owntv.mobile.ui.screens.ObeyScrollToTop
import tv.own.owntv.mobile.ui.shell.HomeHeading
import tv.own.owntv.mobile.ui.shell.HomeResume
import tv.own.owntv.mobile.ui.shell.LocalHomeChrome
import tv.own.owntv.mobile.ui.stage.LocalStagePalette
import tv.own.owntv.mobile.ui.stage.StageButton
import tv.own.owntv.mobile.ui.stage.StageButtonStyle
import tv.own.owntv.mobile.ui.stage.StageIcon
import tv.own.owntv.mobile.ui.stage.StagePoster
import tv.own.owntv.mobile.ui.stage.StageProgress
import tv.own.owntv.mobile.ui.stage.StageRadii
import tv.own.owntv.mobile.ui.stage.StageStill
import tv.own.owntv.mobile.ui.stage.stageAccent
import tv.own.owntv.mobile.ui.stage.stageClickable
import tv.own.owntv.mobile.ui.stage.stageText

/**
 * Home, Stage. The same rows as the television, in the same order, hidden by the same choices. With
 * Trending first and drawn as the hero, the top of the page is that title over its backdrop (the shell
 * draws the picture behind the header) and Keep watching sits under it in 16:9 stills; scrolled, the header
 * carries the hero's eyebrow and title instead. A tap resumes rather than opens: a film goes
 * straight to the picture, a channel to its own screen. A long press is the item's sheet.
 */
@Composable
fun HomeScreen(
    scrollToTop: SharedFlow<String>,
    onOpenChannel: (Long) -> Unit,
    onOpenFavorite: (Long, List<tv.own.owntv.core.database.entity.ChannelEntity>) -> Unit,
    onOpenMovie: (Long) -> Unit,
    onOpenSeries: (Long) -> Unit,
    onPlayerOpened: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenMatch: (tv.own.owntv.core.sports.model.Match) -> Unit,
    onAddSource: (() -> Unit)? = null,
    onOpenFavorites: (() -> Unit)? = null,
    /** Owner 14.12 (п.214): a category tile opens Live TV on that category. */
    onOpenLiveCategory: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
    vm: HomeViewModel = koinViewModel(),
    sportsVm: tv.own.owntv.mobile.ui.screens.sports.SportsViewModel = koinViewModel(),
    guideVm: tv.own.owntv.mobile.ui.screens.guide.GuideViewModel = koinViewModel(),
) {
    val feed by vm.feed.collectAsStateWithLifecycle()
    val favoriteChannels by vm.favoriteChannels.collectAsStateWithLifecycle()
    val favoriteMovies by vm.favoriteMovies.collectAsStateWithLifecycle()
    val favoriteSeries by vm.favoriteSeries.collectAsStateWithLifecycle()
    val trendingExtras by vm.trendingExtras.collectAsStateWithLifecycle()
    val heroBackdrops by vm.heroBackdrops.collectAsStateWithLifecycle()
    val movieProgress by vm.movieProgress.collectAsStateWithLifecycle()
    val seriesProgress by vm.seriesProgress.collectAsStateWithLifecycle()
    val resume by vm.resume.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val density = LocalDensity.current
    val homeChrome = LocalHomeChrome.current

    var menuFor by remember { mutableStateOf<ContentTarget?>(null) }
    var trendingMenu by remember { mutableStateOf<TrendingHomeItem?>(null) }
    var bulkDownload by remember { mutableStateOf<tv.own.owntv.mobile.ui.components.BulkDownloadAsk?>(null) }
    val downloadsAllowed by org.koin.compose.koinInject<tv.own.owntv.core.settings.SettingsRepository>().activeDownloadsAllowed
        .collectAsStateWithLifecycle(true)
    // A show downloads every episode, so it asks first with the count; a film starts at once.
    fun download(type: MediaType, id: Long) {
        if (type == MediaType.SERIES) vm.countEpisodes(id) { n -> bulkDownload = tv.own.owntv.mobile.ui.components.BulkDownloadAsk(n) { vm.download(type, id) } }
        else vm.download(type, id)
    }
    var infoFor by remember { mutableStateOf<TrendingHomeItem?>(null) }
    var unavailable by remember { mutableStateOf(false) }

    // Continue watching and the hero both start something part-watched, so both go through the
    // Resume playback setting rather than silently jumping to where the user left off.
    val resumeGate = rememberResumeGate()

    // Coming back from a film is exactly when "continue watching" is out of date.
    LaunchedEffect(Unit) { vm.refresh() }

    // What Home lent the shell goes back when Home goes.
    DisposableEffect(homeChrome) {
        onDispose {
            homeChrome?.backdropUrl = null
            homeChrome?.heading = null
            homeChrome?.resume = null
        }
    }
    val resumeTarget = resume
    val resumeChip = remember(resumeTarget) {
        resumeTarget?.let { target ->
            HomeResume(target.name) {
                when (target.type) {
                    MediaType.MOVIE -> resumeGate(target.positionMs) { vm.playMovie(target.itemId, it, onPlayerOpened) }
                    MediaType.EPISODE -> resumeGate(target.positionMs) { vm.playEpisode(target.itemId, it, onPlayerOpened) }
                    else -> onOpenChannel(target.itemId)
                }
            }
        }
    }

    val listState = rememberLazyListState()
    listState.ObeyScrollToTop(route = MobileHomeRoute, scrollToTop = scrollToTop)

    // Where the content starts on screen: the hero's text is placed from the top of the screen, as drawn,
    // whatever the status bar and the header take.
    val estimatedTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 48.dp
    var contentTop by remember { mutableStateOf<Dp?>(null) }

    // Nothing of the hero's stays in the shell unless this pass puts it back (an emptied Home has none).
    SideEffect {
        homeChrome?.backdropUrl = null
        homeChrome?.heading = null
        homeChrome?.resume = null
    }

    // Null is the feed still being read, not an empty one: a spinner, not a false empty state.
    val state = feed ?: run {
        HomeSkeleton(modifier)
        return
    }
    // Computed once per feed: hasContent walks each row's loaded items.
    // The Sports row's matches, asked for only while the row is switched on (no request otherwise).
    val sportsCards = if (HomeRow.LIVE_SPORTS in state.config.visibleOrder) sportsVm.homeRow.collectAsStateWithLifecycle().value else emptyList()
    val sportsConfig by sportsVm.sportsConfig.collectAsStateWithLifecycle()
    val rows = remember(state, sportsCards.isEmpty()) {
        state.config.visibleOrder.filter { if (it == HomeRow.LIVE_SPORTS) sportsCards.isNotEmpty() else state.hasContent(it) }
    }

    // The television's three states, in its order. None offers "add a playlist": a user with none is in
    // setup, not here.
    if (state.config.visibleOrder.isEmpty()) {
        HomeMessage(stringResource(R.string.home_no_rows), stringResource(R.string.home_enable_rows), modifier)
        return
    }
    // While a large playlist keeps loading after setup, a short or empty Home says so rather than
    // reading as broken. Trending is promised only while its row is switched on.
    val loadingTitles by vm.libraryLoadingTitles.collectAsStateWithLifecycle()
    val loadingNote: (@Composable () -> Unit)? = if (loadingTitles > 0 && state.trendingItems.size < TrendingDao.MIN_ELIGIBLE_ITEMS) {
        { LibraryLoadingNote(loadingTitles, trendingOn = HomeRow.TRENDING in state.config.visibleOrder) }
    } else {
        null
    }
    if (rows.isEmpty()) {
        Column(
            modifier = modifier.fillMaxSize().padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            loadingNote?.invoke()
            EmptyHomeQuickAddCard(onAddSource = onAddSource)
        }
        return
    }

    val isGuest by vm.isGuest.collectAsStateWithLifecycle()
    val showGuestHook by vm.showGuestHook.collectAsStateWithLifecycle()
    var showLimitSheet by remember { mutableStateOf(false) }

    val trending = state.trendingItems
    val trendingFirst = rows.firstOrNull() == HomeRow.TRENDING
    val fullBleed = trendingFirst && state.config.trendingStyle == HomeTrendingStyle.HERO
    val posterHero = trendingFirst && state.config.trendingStyle == HomeTrendingStyle.POSTERS
    var activeIndex by rememberSaveable(trending.size) { mutableIntStateOf(0) }
    var posterShown by remember { mutableIntStateOf(0) }
    LaunchedEffect(activeIndex) { unavailable = false }
    val shownTrending = when {
        fullBleed -> trending.getOrNull(activeIndex)
        posterHero -> trending.getOrNull(posterShown)
        else -> null
    }
    LaunchedEffect(shownTrending) { shownTrending?.let(vm::resolveTrendingExtras) }

    val topGap = ((if (posterHero) PostersTop else HeroTop) - (contentTop ?: estimatedTop)).coerceAtLeast(0.dp)
    val headingAfterPx = with(density) { (topGap + 100.dp).roundToPx() }
    val heroScrolled by remember(headingAfterPx) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > headingAfterPx }
    }
    val heading = shownTrending?.takeIf { heroScrolled }?.let { HomeHeading(trendingRank(it), it.snapshot.localizedTitle) }
    SideEffect {
        homeChrome?.backdropUrl = shownTrending?.let(::trendingBackdrop)
        homeChrome?.backdropHeight = if (posterHero) 300.dp else 470.dp
        homeChrome?.heading = heading
        // The Resume pill belongs to the full hero; the posters layout has none.
        homeChrome?.resume = resumeChip.takeIf { fullBleed }
    }
    // The picture fades as the hero scrolls up, so the rows never sit over it. Written straight
    // to the shell's draw phase: scrolling never recomposes Home for it.
    val fadePx = with(density) { 360.dp.toPx() }
    LaunchedEffect(homeChrome, listState) {
        snapshotFlow {
            if (listState.firstVisibleItemIndex > 0) 0f else 1f - listState.firstVisibleItemScrollOffset / fadePx
        }.collect { homeChrome?.backdropAlpha = it.coerceIn(0f, 1f) }
    }

    val activate: (TrendingHomeItem) -> Unit = { item ->
        vm.activateTrending(item, onPlayerOpened, onOpenSeries) {
            if (fullBleed) unavailable = true
            else Toast.makeText(context, R.string.home_trending_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
    fun isFavourite(item: TrendingHomeItem) = when (item) {
        is TrendingHomeItem.Movie -> item.movie.id in favoriteMovies
        is TrendingHomeItem.Series -> item.series.id in favoriteSeries
    }
    fun TrendingHomeItem.typeAndId() = when (this) {
        is TrendingHomeItem.Movie -> MediaType.MOVIE to movie.id
        is TrendingHomeItem.Series -> MediaType.SERIES to series.id
    }
    val now by rememberClockTick()

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                // Only at rest at the top: the first frame can come before the header has its height,
                // and a scrolled page has the header sliding away.
                if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
                    contentTop = with(density) { coords.positionInWindow().y.toDp() }
                }
            },
        contentPadding = PaddingValues(top = if (trendingFirst) 0.dp else 8.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        if (!trendingFirst) item("brand-badge") {
            androidx.compose.foundation.layout.Column {
                tv.own.owntv.mobile.ui.YaiBadge(Modifier.padding(horizontal = 16.dp))
                // miptv (owner 28.11): which source is on and when its TV guide was last updated.
                if (tv.own.owntv.mobile.BuildConfig.MIP) tv.own.owntv.mobile.ui.mip.MipGuideStampLine(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
            }
        }
        loadingNote?.let { note -> item("library-loading") { note() } }
        if (onOpenFavorites != null) item {
            FavoritesQuickTile(
                onClick = onOpenFavorites,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (showGuestHook) item("guest_hook") {
            GuestHookCard(
                onClick = { showLimitSheet = true },
                onDismiss = { vm.dismissGuestHook() },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        rows.forEach { row ->
            // Channel categories are one rail per category, each its own list item.
            if (row == HomeRow.LIVE_CATEGORIES) {
                // Owner 14.12 (п.214, parity with the TV): the categories are tiles; a tap opens Live TV on one.
                if (state.liveCategoryRails.isNotEmpty()) item(row.name) {
                    CategoryTiles(
                        title = stringResource(tv.own.owntv.core.R.string.home_row_live_categories),
                        categories = state.liveCategoryRails,
                        onOpen = onOpenLiveCategory,
                        expandHere = state.config.categoryTap == tv.own.owntv.core.model.HomeCategoryTap.EXPAND_HERE,
                        loadChannels = { id -> vm.channelsOfCategory(id) },
                        loadGuide = { list -> vm.guideOfChannels(list) },
                        onToggleTap = { expanding -> vm.setCategoryTap(if (expanding) tv.own.owntv.core.model.HomeCategoryTap.OPEN_LIVE else tv.own.owntv.core.model.HomeCategoryTap.EXPAND_HERE) },
                        onPlayChannel = onOpenChannel,
                    )
                }
                return@forEach
            }
            item(row.name) {
                when (row) {
                    HomeRow.TRENDING -> when {
                        fullBleed -> {
                            val item = trending[activeIndex.coerceIn(0, trending.lastIndex)]
                            TrendingHero(
                                items = trending,
                                activeIndex = activeIndex.coerceIn(0, trending.lastIndex),
                                onIndexChange = { activeIndex = it },
                                extras = trendingExtras[item.stableKey] ?: HomeViewModel.TrendingExtras(),
                                seasonCount = (item as? TrendingHomeItem.Series)?.let { state.trendingSeasonCounts[it.series.id] },
                                favourite = isFavourite(item),
                                unavailable = unavailable,
                                paused = trendingMenu != null || infoFor != null || menuFor != null,
                                topGap = topGap,
                                onPlay = { activate(item) },
                                onVersions = { onOpenSearch(item.snapshot.canonicalTitle) },
                                onInfo = { infoFor = item },
                                onFavourite = { item.typeAndId().let { (t, id) -> vm.toggleFavorite(t, id) } },
                                onMenu = { trendingMenu = item },
                            )
                        }
                        else -> TrendingPosters(
                            items = trending,
                            topGap = if (posterHero) topGap else 0.dp,
                            withTitle = posterHero,
                            onShown = { posterShown = it },
                            onActivate = activate,
                            onMenu = { trendingMenu = it },
                        )
                    }
                    HomeRow.HERO -> KeepWatchingRow(
                        title = stringResource(R.string.home_row_keep_watching),
                        items = state.heroItems,
                        backdrops = heroBackdrops,
                        nowMs = now,
                        onPlay = { item ->
                            when (item) {
                                is HeroItem.LiveHero -> onOpenChannel(item.channel.id)
                                is HeroItem.MovieHero -> resumeGate(item.seekToMs) { vm.playMovie(item.movie.id, it, onPlayerOpened) }
                                is HeroItem.SeriesHero -> resumeGate(item.seekToMs) { vm.playEpisode(item.episode.id, it, onPlayerOpened) }
                            }
                        },
                        onMenu = { menuFor = it.menuTarget() },
                    )
                    HomeRow.RECENT_CHANNELS -> LiveRow(
                        title = stringResource(R.string.home_row_recent_channels),
                        channels = state.recentLive,
                        guide = state.recentGuide,
                        mode = vm.modeOf(row, state),
                        onToggleMode = { vm.toggleLiveMode(row) },
                        onOpenChannel = onOpenChannel,
                        onMenu = { menuFor = it },
                    )
                    HomeRow.FAVORITE_CHANNELS -> LiveRow(
                        title = stringResource(R.string.home_row_favorite_channels),
                        channels = state.favoriteLive,
                        guide = state.favoriteGuide,
                        mode = vm.modeOf(row, state),
                        onToggleMode = { vm.toggleLiveMode(row) },
                        onOpenChannel = { id -> onOpenFavorite(id, state.favoriteLive) },
                        onMenu = { menuFor = it },
                    )
                    HomeRow.FAVORITE_MOVIES -> PosterRow(
                        title = stringResource(R.string.home_row_favorite_movies),
                        posters = state.favoriteMovies.map { m ->
                            HomePoster(ContentTarget(MediaType.MOVIE, m.id, m.name, m.posterUrl), m.posterUrl, m.rating, progress = movieProgress[m.id])
                        },
                        onOpen = { onOpenMovie(it.id) },
                        onMenu = { menuFor = it },
                    )
                    HomeRow.FAVORITE_SERIES -> PosterRow(
                        title = stringResource(R.string.home_row_favorite_series),
                        posters = state.favoriteSeries.map { s ->
                            HomePoster(ContentTarget(MediaType.SERIES, s.id, s.name, s.posterUrl), s.posterUrl, s.rating, progress = seriesProgress[s.id])
                        },
                        onOpen = { onOpenSeries(it.id) },
                        onMenu = { menuFor = it },
                    )
                    HomeRow.LIVE_CATEGORIES -> Unit
                    HomeRow.ALL_CHANNELS -> ChannelRail(
                        title = stringResource(R.string.home_row_all_channels),
                        channels = state.allChannels,
                        onOpenChannel = onOpenChannel,
                        onMenu = { menuFor = it },
                    )
                    HomeRow.NEW_CHANNELS -> ChannelRail(
                        title = stringResource(tv.own.owntv.core.R.string.home_row_new_channels),
                        channels = state.newChannels,
                        onOpenChannel = onOpenChannel,
                        onMenu = { menuFor = it },
                    )
                    HomeRow.RECENT_MOVIES -> PosterRow(
                        title = stringResource(R.string.home_row_recent_movies),
                        posters = state.recentMovies.map { m ->
                            HomePoster(ContentTarget(MediaType.MOVIE, m.id, m.name, m.posterUrl), m.posterUrl, m.rating, progress = movieProgress[m.id])
                        },
                        onOpen = { onOpenMovie(it.id) },
                        onMenu = { menuFor = it },
                    )
                    HomeRow.CONTINUE_MOVIES -> ContinueRow(
                        title = stringResource(R.string.home_row_continue_movies),
                        items = state.continueMovies,
                        type = MediaType.MOVIE,
                        onPlay = { item -> resumeGate(item.positionMs) { vm.playMovie(item.sourceItemId, it, onPlayerOpened) } },
                        onMenu = { menuFor = it },
                    )
                    HomeRow.CONTINUE_SERIES -> ContinueRow(
                        title = stringResource(R.string.home_row_continue_series),
                        items = state.continueSeries,
                        type = MediaType.SERIES,
                        onPlay = { item -> resumeGate(item.positionMs) { vm.playEpisode(item.targetItemId, it, onPlayerOpened) } },
                        onMenu = { menuFor = it },
                    )
                    // Sports: followed matches live or within the hour, in the user's
                    // order; a tap opens the match, where its channels are found.
                    HomeRow.NOW_ON_AIR -> OnAirSection(
                        items = state.onAirItems,
                        onOpenChannel = onOpenChannel,
                        onWatchFromStart = { ch, prog ->
                            guideVm.playCatchup(ch, prog)
                            onOpenChannel(ch.id)
                        },
                    )
                    HomeRow.LIVE_SPORTS -> Column {
                        Text(
                            stringResource(R.string.sports_title), style = stageText(17f, 800), color = LocalStagePalette.current.text,
                            modifier = Modifier.padding(start = 14.dp, bottom = 8.dp),
                        )
                        LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(sportsCards, key = { it.key }) { m ->
                                tv.own.owntv.mobile.ui.screens.sports.MatchCard(
                                    m, featured = false, config = sportsConfig, reminded = false,
                                    onClick = { onOpenMatch(m) }, onLongClick = { onOpenMatch(m) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (isGuest) item("guest_footnote") {
            val footnoteInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.guest_mode_footnote),
                    style = stageText(12f, 500),
                    color = LocalStagePalette.current.muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .stageClickable(footnoteInteraction, { showLimitSheet = true }, null)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }

    trendingMenu?.let { item ->
        val (type, id) = item.typeAndId()
        TrendingMenuSheet(
            item = item,
            versions = trendingExtras[item.stableKey]?.versions ?: 1,
            favourite = isFavourite(item),
            onPlay = { activate(item) },
            onVersions = { onOpenSearch(item.snapshot.canonicalTitle) },
            onFavourite = { vm.toggleFavorite(type, id) },
            onDownload = if (downloadsAllowed) ({ download(type, id) }) else null,
            onInfo = { infoFor = item },
            onDismiss = { trendingMenu = null },
        )
    }
    infoFor?.let { item ->
        LaunchedEffect(item) { vm.resolveTrendingExtras(item) }
        TrendingInfoSheet(
            item = item,
            genres = trendingExtras[item.stableKey]?.genres.orEmpty(),
            seasonCount = (item as? TrendingHomeItem.Series)?.let { state.trendingSeasonCounts[it.series.id] },
            preferredLanguage = state.trendingPreferredLanguage,
            resolveDetails = vm::resolveTrendingDetails,
            onDismiss = { infoFor = null },
        )
    }
    menuFor?.let { target ->
        ContentActionsMenu(
            target = target,
            isFavorite = target.id in when (target.type) {
                MediaType.LIVE -> favoriteChannels
                MediaType.MOVIE -> favoriteMovies
                else -> favoriteSeries
            },
            onToggleFavorite = { vm.toggleFavorite(target.type, target.id) },
            onDownload = { download(target.type, target.id) },
            onHide = { vm.hide(target.type, target.id) },
            onDismiss = { menuFor = null },
        )
    }
    bulkDownload?.let { tv.own.owntv.mobile.ui.components.BulkDownloadConfirm(it) { bulkDownload = null } }

    if (showLimitSheet) {
        GuestLimitSheet(onDismiss = { showLimitSheet = false })
    }
}

@Composable
private fun GuestLimitSheet(onDismiss: () -> Unit) {
    MobileBottomSheet(onDismissRequest = onDismiss, title = stringResource(R.string.guest_mode_title)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(
                text = stringResource(R.string.guest_limit_message),
                style = stageText(15f, 500, lineHeight = 1.4f),
                color = LocalStagePalette.current.text,
            )
            Spacer(Modifier.height(20.dp))
            StageButton(
                onClick = onDismiss,
                text = stringResource(R.string.common_ok),
                style = StageButtonStyle.PRIMARY,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun GuestHookCard(
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStagePalette.current
    val accent = stageAccent.accent
    val shape = RoundedCornerShape(16.dp)
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .stageGlass(shape)
            .clip(shape)
            .stageClickable(interaction, onClick, null)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color(0xFFF59E0B).copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            StageIcon(MobileIcons.Phone, 20.dp, Color(0xFFF59E0B))
        }
        Text(
            text = stringResource(R.string.guest_hook_title),
            style = stageText(13.5f, 600, lineHeight = 1.35f),
            color = palette.text,
            modifier = Modifier.weight(1f),
        )
        StagePill(
            onClick = onDismiss,
            icon = MobileIcons.Close,
            contentDescription = stringResource(R.string.guest_hook_dismiss),
        )
    }
}

/** A row with nothing in it is not drawn at all — an empty heading is worse than one row fewer. */
private fun HomeFeed.hasContent(row: HomeRow): Boolean = when (row) {
    // The television's own `rowHasData`, rule for rule. Trending needs enough titles to be worth a row,
    // and the two live rows in On now mode are decided by the guide, not the card list.
    HomeRow.TRENDING -> trendingItems.size >= TrendingDao.MIN_ELIGIBLE_ITEMS
    HomeRow.NOW_ON_AIR -> onAirItems.isNotEmpty()
    HomeRow.HERO -> heroItems.isNotEmpty()
    HomeRow.RECENT_CHANNELS -> when (config.recentLiveMode) {
        HomeLiveRowMode.CARDS -> recentLive.isNotEmpty()
        HomeLiveRowMode.ON_NOW -> recentGuide.hasContent
    }
    HomeRow.FAVORITE_CHANNELS -> when (config.favoriteLiveMode) {
        HomeLiveRowMode.CARDS -> favoriteLive.isNotEmpty()
        HomeLiveRowMode.ON_NOW -> favoriteGuide.hasContent
    }
    HomeRow.FAVORITE_MOVIES -> favoriteMovies.isNotEmpty()
    HomeRow.FAVORITE_SERIES -> favoriteSeries.isNotEmpty()
    HomeRow.CONTINUE_MOVIES -> continueMovies.isNotEmpty()
    HomeRow.CONTINUE_SERIES -> continueSeries.isNotEmpty()
    HomeRow.LIVE_CATEGORIES -> liveCategoryRails.isNotEmpty()
    HomeRow.ALL_CHANNELS -> allChannels.isNotEmpty()
    HomeRow.NEW_CHANNELS -> newChannels.isNotEmpty()
    HomeRow.RECENT_MOVIES -> recentMovies.isNotEmpty()
    // Decided by the Sports row's own matches, in HomeScreen.
    HomeRow.LIVE_SPORTS -> false
}

/** A half-watched episode's menu is its show's: the show is what can be favourited or hidden. */
private fun HeroItem.menuTarget(): ContentTarget = when (this) {
    is HeroItem.MovieHero -> ContentTarget(MediaType.MOVIE, movie.id, movie.name, movie.posterUrl)
    is HeroItem.SeriesHero -> ContentTarget(MediaType.SERIES, series.id, series.name, series.posterUrl)
    is HeroItem.LiveHero -> ContentTarget(MediaType.LIVE, channel.id, channel.name, channel.displayLogoUrl)
}

/**
 * A row's heading (`17 / 800`), with the dim word after it — the count ("Keep watching 5") or the live
 * rows' mode ("On now", 12 / 700), which switches the mode when tapped.
 */
@Composable
private fun RowHeading(title: String, count: Int? = null, mode: String? = null, onMode: (() -> Unit)? = null) {
    val palette = LocalStagePalette.current
    val interaction = remember { MutableInteractionSource() }
    Row(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = stageText(17f, 800), color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alignByBaseline().weight(1f, fill = false))
        count?.let { Text(formatCount(it), style = stageText(13f, 800), color = palette.dim, modifier = Modifier.alignByBaseline()) }
        mode?.let {
            Text(it, style = stageText(12f, 700), color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alignByBaseline().stageClickable(interaction, onMode, null))
        }
    }
}

/**
 * Keep watching: 190 dp 16:9 stills with the watch progress, the title (12.5 / 700) and its
 * line. The still is the best picture there is; a channel is its logo on the dark card, no white tile.
 */
@Composable
private fun KeepWatchingRow(
    title: String,
    items: List<HeroItem>,
    backdrops: Map<String, String>,
    nowMs: Long,
    onPlay: (HeroItem) -> Unit,
    onMenu: (HeroItem) -> Unit,
) {
    val palette = LocalStagePalette.current
    Column {
        RowHeading(title, count = items.size)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 18.dp)) {
            items(items, key = { it.homeKey }) { item ->
                val interaction = remember { MutableInteractionSource() }
                Column(Modifier.width(190.dp).stageClickable(interaction, { onPlay(item) }, { onMenu(item) })) {
                    val progress = item.durationMs.takeIf { it > 0 && item.positionMs > 0 }?.let { item.positionMs.toFloat() / it }
                    when (item) {
                        is HeroItem.LiveHero -> StageStill(imageUrl = null) {
                            ChannelLogoImage(
                                url = item.channel.displayLogoUrl,
                                fallback = { StageIcon(MobileIcons.LiveTv, 28.dp, palette.dim) },
                                modifier = Modifier.align(Alignment.Center).fillMaxHeight(0.52f).fillMaxWidth(0.6f),
                            )
                        }
                        is HeroItem.MovieHero -> StageStill(
                            imageUrl = backdrops[item.homeKey] ?: item.movie.backdropUrl?.takeIf { it.isNotBlank() } ?: item.movie.posterUrl,
                            progress = progress,
                        )
                        is HeroItem.SeriesHero -> StageStill(
                            imageUrl = backdrops[item.homeKey] ?: item.series.backdropUrl?.takeIf { it.isNotBlank() } ?: item.series.posterUrl,
                            progress = progress,
                        )
                    }
                    Text(
                        when (item) {
                            is HeroItem.MovieHero -> item.item.title
                            is HeroItem.SeriesHero -> tv.own.owntv.core.content.SeasonRecordTitle.label(item.series.name)
                            is HeroItem.LiveHero -> item.channel.name
                        },
                        style = stageText(12.5f, 700),
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    keepWatchingLine(item, nowMs)?.let {
                        Text(it, style = stageText(11f, 500), color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** A poster on a Home row: what it is, its picture and rating, and how far in (0..1) it has been watched. */
private data class HomePoster(val target: ContentTarget, val posterUrl: String?, val rating: Double?, val progress: Float?)

/**
 * Favourite films or shows: 104 dp posters with the rating, the watch progress and ✓ once watched
 * to the end (for a show, the episode watched last). A tap opens the title's page.
 */
@Composable
private fun PosterRow(
    title: String,
    posters: List<HomePoster>,
    onOpen: (ContentTarget) -> Unit,
    onMenu: (ContentTarget) -> Unit,
) {
    Column {
        RowHeading(title, count = posters.size)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 18.dp)) {
            items(posters, key = { it.target.id }) { poster ->
                val watched = (poster.progress ?: 0f) >= WATCHED_FRACTION
                StagePoster(
                    imageUrl = poster.posterUrl,
                    title = poster.target.title,
                    rating = poster.rating?.takeIf { it > 0 }?.let { formatRating(it) },
                    watched = watched,
                    progress = poster.progress?.takeIf { it > 0f && !watched },
                    onClick = { onOpen(poster.target) },
                    onLongClick = { onMenu(poster.target) },
                    modifier = Modifier.width(PosterWidth),
                )
            }
        }
    }
}

/** Films or episodes left half-watched: posters with the bar showing how far in. A tap resumes. */
@Composable
private fun ContinueRow(
    title: String,
    items: List<LauncherContinuationItem>,
    type: MediaType,
    onPlay: (LauncherContinuationItem) -> Unit,
    onMenu: (ContentTarget) -> Unit,
) {
    Column {
        RowHeading(title, count = items.size)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 18.dp)) {
            items(items, key = { it.stableKey }) { item ->
                StagePoster(
                    imageUrl = item.posterUrl,
                    title = item.title,
                    subtitle = item.subtitle,
                    progress = item.durationMs.takeIf { it > 0 && item.positionMs > 0 }?.let { item.positionMs.toFloat() / it },
                    onClick = { onPlay(item) },
                    // The menu is about the film or the show, so a half-watched episode names its series.
                    onLongClick = { onMenu(ContentTarget(type, item.sourceItemId, item.containerTitle ?: item.title, item.posterUrl)) },
                    modifier = Modifier.width(PosterWidth),
                )
            }
        }
    }
}

/**
 * A channel row in either of the setting's two shapes: what is on now (cards) or the logos to
 * pick from. The dim word after the heading names the shape and switches it — stored where the TV reads it.
 */
@Composable
private fun LiveRow(
    title: String,
    channels: List<ChannelEntity>,
    guide: GuideSliceState,
    mode: HomeLiveRowMode,
    onToggleMode: () -> Unit,
    onOpenChannel: (Long) -> Unit,
    onMenu: (ContentTarget) -> Unit,
) {
    Column {
        RowHeading(
            title,
            mode = stringResource(if (mode == HomeLiveRowMode.ON_NOW) R.string.home_row_on_now else R.string.home_row_cards),
            onMode = onToggleMode,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 18.dp)) {
            items(channels, key = { it.id }, contentType = { mode }) { channel ->
                val menu = { onMenu(ContentTarget(MediaType.LIVE, channel.id, channel.name, channel.displayLogoUrl)) }
                if (mode == HomeLiveRowMode.ON_NOW) {
                    OnNowCard(channel, guide, onClick = { onOpenChannel(channel.id) }, onLongClick = menu)
                } else {
                    ChannelCard(channel, onClick = { onOpenChannel(channel.id) }, onLongClick = menu)
                }
            }
        }
    }
}

/** A plain channel rail (a category, All channels): the heading, then channel cards; a tap plays. */
@Composable
private fun ChannelRail(
    title: String,
    channels: List<ChannelEntity>,
    onOpenChannel: (Long) -> Unit,
    onMenu: (ContentTarget) -> Unit,
) {
    Column {
        RowHeading(title, count = channels.size)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 18.dp)) {
            items(channels, key = { it.id }) { channel ->
                ChannelCard(
                    channel,
                    onClick = { onOpenChannel(channel.id) },
                    onLongClick = { onMenu(ContentTarget(MediaType.LIVE, channel.id, channel.name, channel.displayLogoUrl)) },
                )
            }
        }
    }
}

/**
 * Owner 14.12 (п.214, п.222): the channel categories as cards like «Продолжить просмотр» — a 190 dp 16:9 still with the
 * name set large on a soft gradient. Owner 31.12 (п.470, parity with the TV): only the channel count under the tile, long words are not
 * broken, and a wide screen (landscape, tablet) gets more than two across.
 */
@Composable
private fun CategoryTiles(
    title: String,
    categories: List<tv.own.owntv.core.home.ChannelRail>,
    onOpen: (Long) -> Unit,
    expandHere: Boolean = false,
    loadChannels: suspend (Long) -> List<ChannelEntity> = { emptyList() },
    loadGuide: suspend (List<ChannelEntity>) -> GuideSliceState = { GuideSliceState() },
    onToggleTap: (Boolean) -> Unit = {},
    onPlayChannel: (Long) -> Unit = {},
) {
    val palette = LocalStagePalette.current
    // Owner 18.12 (п.232–233, parity with the TV): a grid that scrolls down with the page, two across; with «Expand here»
    // on, a tap opens that category's channels under its row of tiles, and a second tap closes them.
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    val openId = if (expandHere) expanded else null
    val opened by androidx.compose.runtime.produceState<Pair<List<ChannelEntity>, GuideSliceState>>(emptyList<ChannelEntity>() to GuideSliceState(), openId) {
        value = emptyList<ChannelEntity>() to GuideSliceState()
        value = openId?.let { id -> loadChannels(id).let { it to loadGuide(it) } } ?: value
    }
    // Owner 18.12 (parity with the TV): ten rows first, «Загрузить ещё» adds ten more; «Перейти в прямой эфир» opens Live TV.
    var visibleRows by rememberSaveable(openId) { mutableStateOf(10) }
    val channels = opened.first
    val openGuide = opened.second
    androidx.compose.foundation.layout.BoxWithConstraints {
    val columns = ((maxWidth - 26.dp) / 210.dp).toInt().coerceAtLeast(2)
    val tileWidth = (maxWidth - 36.dp - 10.dp * (columns - 1)) / columns
    Column {
        // Owner 18.12 (parity with the TV): a tappable label beside the heading switches what a tap on a category does.
        RowHeading(
            title, count = categories.size,
            mode = stringResource(if (expandHere) tv.own.owntv.core.R.string.home_category_tap_expand else tv.own.owntv.core.R.string.home_category_tap_open),
            onMode = { onToggleTap(expandHere) },
        )
        categories.chunked(columns).forEach { pair ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEach { rail ->
                    val interaction = remember { MutableInteractionSource() }
                    val name = tv.own.owntv.core.live.ProviderTags.parse(rail.title).name.ifBlank { rail.title }
                    val hue = ((rail.categoryId * 47L) % 360L).toFloat().let { if (it < 0f) it + 360f else it }
                    Column(
                        Modifier.weight(1f).stageClickable(
                            interaction,
                            { if (expandHere) expanded = if (expanded == rail.categoryId) null else rail.categoryId else onOpen(rail.categoryId) },
                            null,
                        ),
                    ) {
                        StageStill(imageUrl = null) {
                            Box(
                                Modifier.matchParentSize().background(
                                    androidx.compose.ui.graphics.Brush.linearGradient(
                                        listOf(Color.hsv(hue, 0.55f, 0.46f), Color.hsv((hue + 40f) % 360f, 0.6f, 0.2f), palette.cardSolid),
                                    ),
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    name,
                                    style = fitLongestWord(name, stageText(19f, 800), tileWidth - 24.dp),
                                    color = Color.White,
                                    textAlign = TextAlign.Center,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                )
                            }
                        }
                        if (rail.count > 0) Text(
                            pluralStringResource(R.plurals.content_live_channel_count, rail.count, rail.count),
                            style = stageText(11f, 500), color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                repeat(columns - pair.size) { Spacer(Modifier.weight(1f)) }
            }
            if (openId != null && pair.any { it.categoryId == openId }) {
                channels.take(visibleRows).forEach { channel ->
                    val interaction = remember(channel.id) { MutableInteractionSource() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(StageRadii.Row))
                            .background(palette.ink.copy(alpha = 0.045f))
                            .stageClickable(interaction, { onPlayChannel(channel.id) }, null)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ChannelLogoImage(
                            url = channel.displayLogoUrl,
                            fallback = { StageIcon(MobileIcons.LiveTv, 20.dp, palette.dim) },
                            modifier = Modifier.size(46.dp, 34.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                tv.own.owntv.core.live.ProviderTags.parse(channel.name).name.ifBlank { channel.name },
                                style = stageText(14f, 700), color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            openGuide.programmes[channel.id]?.firstOrNull { openGuide.now in it.startMs until it.stopMs }?.let { p ->
                                Text(p.title, style = stageText(12f, 500), color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (channels.size > visibleRows) {
                        val more = remember { MutableInteractionSource() }
                        Text(
                            stringResource(tv.own.owntv.core.R.string.home_category_load_more),
                            style = stageText(14f, 700), color = palette.ink, textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(StageRadii.Row)).background(palette.ink.copy(alpha = 0.08f))
                                .stageClickable(more, { visibleRows += 10 }, null).padding(vertical = 12.dp),
                        )
                    }
                    val live = remember { MutableInteractionSource() }
                    Text(
                        stringResource(tv.own.owntv.core.R.string.home_category_all_channels),
                        style = stageText(14f, 700), color = palette.ink, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(StageRadii.Row)).background(palette.ink.copy(alpha = 0.08f))
                            .stageClickable(live, { onOpen(openId) }, null).padding(vertical = 12.dp),
                    )
                }
            }
        }
    }
    }
}

/** [style], made smaller only as far as the longest word of [name] needs to stay on one line. */
@Composable
private fun fitLongestWord(name: String, style: androidx.compose.ui.text.TextStyle, room: androidx.compose.ui.unit.Dp): androidx.compose.ui.text.TextStyle {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    return remember(name, style, room, density) {
        val longest = name.split(' ', '-').maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0
        val fit = with(density) { room.toPx() } * 0.97f
        if (longest <= fit) {
            style
        } else {
            val scale = (fit / longest).coerceAtLeast(0.45f)
            style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale)
        }
    }
}

/** On now: 206 dp, the logo (46 × 34, no tile), the name, the programme and its progress. */
@Composable
private fun OnNowCard(channel: ChannelEntity, guide: GuideSliceState, onClick: () -> Unit, onLongClick: () -> Unit) {
    val palette = LocalStagePalette.current
    // The scan runs once per guide tick, not once per card per recomposition.
    val programmes = guide.programmes[channel.id]
    val nowMs = guide.now
    val now = remember(programmes, nowMs) { programmes?.firstOrNull { nowMs in it.startMs until it.stopMs } }
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .width(206.dp)
            .clip(RoundedCornerShape(StageRadii.Row))
            .background(palette.ink.copy(alpha = 0.045f))
            .stageClickable(interaction, onClick, onLongClick)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogoImage(
            url = channel.displayLogoUrl,
            fallback = { StageIcon(MobileIcons.LiveTv, 20.dp, palette.dim) },
            modifier = Modifier.size(46.dp, 34.dp),
        )
        Column(Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(channel.name, style = stageText(12.5f, 700), color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (channel.catchup) {
                    Spacer(Modifier.width(4.dp))
                    tv.own.owntv.extras.favoriteshub.ArchiveBadgeMobile(catchupDays = channel.catchupDays)
                }
            }
            Text(
                now?.title ?: stringResource(R.string.content_no_epg),
                style = stageText(11f, 500),
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (now != null && now.stopMs > now.startMs) {
                StageProgress(
                    fraction = (nowMs - now.startMs).toFloat() / (now.stopMs - now.startMs),
                    thin = true,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
        }
    }
}

/** Cards: the logo on a 96 dp dark card, the name under it. */
@Composable
private fun ChannelCard(channel: ChannelEntity, onClick: () -> Unit, onLongClick: () -> Unit) {
    val palette = LocalStagePalette.current
    val interaction = remember { MutableInteractionSource() }
    Column(Modifier.width(96.dp).stageClickable(interaction, onClick, onLongClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(StageRadii.Still)).background(palette.cardSolid),
            contentAlignment = Alignment.Center,
        ) {
            ChannelLogoImage(
                url = channel.displayLogoUrl,
                // No logo from the playlist or the guide: the channel's name, not its number (11.11).
                fallback = {
                    Text(
                        channel.name,
                        style = stageText(11f, 800), color = palette.text, maxLines = 3,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    )
                },
                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
            )
        }
        Text(
            channel.name,
            style = stageText(11.5f, 600),
            color = palette.muted,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

/** Empty Home state: large card prompting the user to add a playlist or portal. */
@Composable
private fun EmptyHomeQuickAddCard(onAddSource: (() -> Unit)?, modifier: Modifier = Modifier) {
    val palette = LocalStagePalette.current
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.ink.copy(alpha = 0.045f))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StageIcon(MobileIcons.Add, 48.dp, palette.text)
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_add_playlist_or_portal),
            style = stageText(20f, 800),
            color = palette.text,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.home_add_playlist_or_portal_description),
            style = stageText(14f, 500),
            color = palette.muted,
            textAlign = TextAlign.Center,
        )
        if (onAddSource != null) {
            Spacer(Modifier.height(20.dp))
            StageButton(
                onClick = onAddSource,
                text = stringResource(R.string.setup_add_source),
                icon = MobileIcons.Add,
                style = StageButtonStyle.PRIMARY,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Home with nothing on it: a headline and a line saying what would fill it. */
@Composable
private fun HomeMessage(title: String, body: String, modifier: Modifier = Modifier) {
    val palette = LocalStagePalette.current
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = stageText(20f, 800), color = palette.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, style = stageText(13.5f, 500), color = palette.muted, textAlign = TextAlign.Center)
    }
}

/** "Loading your library · N titles so far", and — [trendingOn] — when Now Trending will show. */
@Composable
private fun LibraryLoadingNote(titles: Int, trendingOn: Boolean) {
    val palette = LocalStagePalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(
            pluralStringResource(R.plurals.home_library_loading, titles, formatCount(titles)),
            style = stageText(13.5f, 700), color = palette.text,
        )
        if (trendingOn) {
            Text(stringResource(R.string.home_library_loading_trending), style = stageText(12f, 500), color = palette.muted)
        }
    }
}

/** The feed still being read. A quiet spinner, not a blank screen that jumps into a full Home. */
@Composable
private fun HomeSkeleton(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = stageAccent.accent)
    }
}

/** The route this screen answers a "scroll back to the top" tap for. */
private const val MobileHomeRoute = "home"

/** Where the hero's eyebrow sits from the top of the screen, and the posters layout's. */
private val HeroTop = 262.dp
private val PostersTop = 170.dp

/** The Library's rule: watched to 95% is watched. */
private const val WATCHED_FRACTION = 0.95f

@Composable
private fun OnAirSection(
    items: List<OnAirItem>,
    onOpenChannel: (Long) -> Unit,
    onWatchFromStart: (ChannelEntity, EpgProgrammeEntity) -> Unit,
) {
    if (items.isEmpty()) return

    var selectedGenre by rememberSaveable { mutableStateOf(OnAirGenre.ALL) }
    val availableGenres = remember(items) {
        OnAirGenre.entries.filter { genre ->
            genre == OnAirGenre.ALL || items.any { item -> genre in item.genres }
        }
    }
    val visibleItems = remember(items, selectedGenre) {
        if (selectedGenre == OnAirGenre.ALL) items else items.filter { selectedGenre in it.genres }
    }
    val context = LocalContext.current
    val timeFormatter = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
    val palette = LocalStagePalette.current
    val accent = stageAccent.accent

    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Text(
            stringResource(R.string.home_row_now_on_air),
            style = stageText(17f, 800),
            color = palette.text,
            modifier = Modifier.padding(start = 14.dp, bottom = 8.dp),
        )

        if (availableGenres.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 10.dp),
            ) {
                items(availableGenres, key = { it.name }) { genre ->
                    val selected = genre == selectedGenre
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) accent.copy(alpha = 0.2f) else palette.controlFill)
                            .clickable { selectedGenre = genre }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(genre.titleRes),
                            style = stageText(13f, if (selected) 700 else 500),
                            color = if (selected) accent else palette.text,
                        )
                    }
                }
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(visibleItems, key = { it.channel.id }) { item ->
                MobileOnAirCard(
                    item = item,
                    timeFormatted = stringResource(R.string.on_air_ends_at, timeFormatter.format(java.util.Date(item.programme.stopMs))),
                    onClick = { onOpenChannel(item.channel.id) },
                    onWatchFromStart = if (item.canWatchFromStart) { { onWatchFromStart(item.channel, item.programme) } } else null,
                )
            }
        }
    }
}

@Composable
private fun MobileOnAirCard(
    item: OnAirItem,
    timeFormatted: String,
    onClick: () -> Unit,
    onWatchFromStart: (() -> Unit)?,
) {
    val palette = LocalStagePalette.current
    val accent = stageAccent.accent
    val shape = RoundedCornerShape(16.dp)
    val totalProgress = item.progress.coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .width(260.dp)
            .height(130.dp)
            .clip(shape)
            .background(palette.controlFill)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(44.dp, 32.dp).clip(RoundedCornerShape(8.dp)).background(palette.cardSolid),
                    contentAlignment = Alignment.Center,
                ) {
                    ChannelLogoImage(
                        url = item.channel.displayLogoUrl,
                        modifier = Modifier.fillMaxSize().padding(3.dp),
                        plateOn = palette.cardSolid,
                        fallback = {
                            Text(
                                item.channel.name.take(1).uppercase(),
                                style = stageText(14f, 800),
                                color = palette.text,
                            )
                        },
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.channel.name,
                        style = stageText(14f, 700),
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.programme.title,
                        style = stageText(12f, 500),
                        color = palette.dim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Progress bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(palette.dim.copy(alpha = 0.2f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(totalProgress)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accent),
                )
            }

            // Bottom row: end time and optional "From start" button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    timeFormatted,
                    style = stageText(11f, 500),
                    color = palette.dim,
                )

                if (onWatchFromStart != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(accent.copy(alpha = 0.15f))
                            .clickable(onClick = onWatchFromStart)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                MobileIcons.Catchup,
                                contentDescription = stringResource(R.string.on_air_from_start),
                                tint = accent,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                stringResource(R.string.on_air_from_start),
                                style = stageText(11f, 700),
                                color = accent,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoritesQuickTile(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalStagePalette.current
    val accent = stageAccent
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.glassOff)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent.accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    StageIcon(MobileIcons.Favorite, size = 20.dp, tint = accent.accent)
                }
                Column {
                    Text(
                        text = stringResource(R.string.home_tile_favorites),
                        style = stageText(15f, 700),
                        color = palette.text,
                    )
                    Text(
                        text = stringResource(R.string.home_tile_favorites_desc),
                        style = stageText(12f, 400),
                        color = palette.muted,
                    )
                }
            }
            StageIcon(MobileIcons.KeyboardArrowRight, size = 16.dp, tint = palette.muted)
        }
    }
}
