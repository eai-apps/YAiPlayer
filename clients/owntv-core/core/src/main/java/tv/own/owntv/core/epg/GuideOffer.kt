// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.epg

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tv.own.owntv.core.customize.CustomizationStore
import tv.own.owntv.core.repository.chosenOnly
import tv.own.owntv.core.customize.CustomizeKeys
import tv.own.owntv.core.database.OwnTVDatabase
import tv.own.owntv.core.database.dao.resolveExistingProfileId
import tv.own.owntv.core.live.epgKeyOf
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sync.BuiltinGuide

/**
 * The reserve guide is OFFERED, never downloaded by itself (owner 13.11: it loaded on its own after a playlist was
 * added, the box lagged and the player crashed). After a playlist's own guide is in, if channels still have no
 * programme, the app asks: «load the missing guide from additional source 1?» — one source at a time; after
 * source 1 has filled what it can and channels are still missing, source 2 is offered, then 3. «Not now» stops
 * the offers until the next playlist sync. Portals keep their own «additional guide for the portal» switch.
 */
class GuideOffer(
    private val db: OwnTVDatabase,
    private val store: EpgSourceStore,
    private val customize: CustomizationStore,
    private val settings: SettingsRepository,
) {
    /**
     * What the chooser shows: [number] of the source to load (1..3), channels [missing] of [total]. With
     * [portalId] it is a Stalker portal without a guide of its own (owner 16.11): accepting switches on the
     * reserve guide for that portal.
     */
    data class Offer(
        val feedId: Long, val number: Int, val missing: Int, val total: Int,
        val portalId: Long? = null, val portalName: String? = null,
    )

    private val _weekly = MutableStateFlow(false)
    /** Monday/Tuesday morning: this week's guide is not in yet — «Загрузить новый телегид?» (owner 16.11). */
    val weekly: StateFlow<Boolean> = _weekly

    /**
     * Owner 20.11: the daily check on entering — the guide is running out (most channels end within a day) or
     * clearly more channels than usual have nothing on today. [untilMs]: where the guide of most channels ends.
     */
    data class Stale(val missing: Int, val total: Int, val untilMs: Long?)

    private val _stale = MutableStateFlow<Stale?>(null)
    /** Shown at most once a day, whatever the answer. */
    val stale: StateFlow<Stale?> = _stale

    private val _offer = MutableStateFlow<Offer?>(null)
    val offer: StateFlow<Offer?> = _offer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var declined = false

    /**
     * A playlist's own guide finished: start over from source 1. [auto]: it was the morning refresh, not the person —
     * then a refused offer is not repeated until clearly more channels than at that refusal have no programme.
     */
    fun afterPlaylistGuide(auto: Boolean = false) {
        if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) return // miptv: the operator's guide only, no offers (owner 28.11)
        if (!auto) declined = false
        evaluate(after = 0, auto = auto)
    }

    /** The offer being prepared; a newer event replaces it, so several guides ending in a row ask once. */
    @Volatile private var pending: kotlinx.coroutines.Job? = null

    private fun offerLater(block: suspend () -> Unit) {
        pending?.cancel()
        pending = scope.launch {
            try { block() } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (e: Exception) {
                android.util.Log.w("GuideOffer", "offer check failed", e)
            }
        }
    }

    /**
     * Owner 23.12 (п.245): «сразу предлагает запасной источник, ещё не дождавшись, пока все обновятся». An offer waits
     * until no channel list and no provider guide is loading or queued, and that has held for a few seconds (the next
     * guide of the queue starts with a short gap). False: still busy after [SETTLE_LIMIT_MS] — then nothing is asked.
     */
    private suspend fun guidesSettled(): Boolean {
        val koin = org.koin.core.context.GlobalContext.get()
        val guides = koin.get<tv.own.owntv.core.sync.EpgActivityTracker>()
        val catalogs = koin.get<tv.own.owntv.core.sync.SyncActivityTracker>()
        val queue = koin.get<tv.own.owntv.core.sync.RefreshQueueTracker>()
        val scheduler = koin.get<tv.own.owntv.core.sync.work.EpgSyncScheduler>()
        val until = android.os.SystemClock.elapsedRealtime() + SETTLE_LIMIT_MS
        var quiet = 0
        while (android.os.SystemClock.elapsedRealtime() < until) {
            val busy = guides.active.value.isNotEmpty() || catalogs.active.value.isNotEmpty() || queue.progress.value != null ||
                store.getAll().any { !it.builtin && scheduler.observeSync(it.id).first().isActive }
            quiet = if (busy) 0 else quiet + 1
            if (quiet >= SETTLE_CHECKS) return true
            kotlinx.coroutines.delay(SETTLE_STEP_MS)
        }
        return false
    }

    /**
     * Owner 23.12 (п.244): the guide refreshes by itself (every morning at 6, on its own timer, or together with its
     * playlist), so there is nothing to offer — a box switched on later catches up in the background. Only when that has
     * plainly not worked for [AUTO_STUCK_MS] may the app ask.
     */
    private suspend fun refreshesItself(
        sources: List<tv.own.owntv.core.database.entity.SourceEntity>, guides: List<EpgSource>, now: Long,
    ): Boolean {
        if (guides.isEmpty()) return false
        val everyMorning = settings.backgroundResyncEnabled.first() && !settings.dailyRefreshOffer.first() && settings.dailyRefreshGuide.first()
        val guideModes = settings.epgAutoRefresh.first()
        val listModes = settings.playlistAutoRefresh.first()
        val auto = everyMorning ||
            guides.all { (guideModes[it.id]?.mode ?: tv.own.owntv.core.settings.EpgAutoRefresh.OFF) != tv.own.owntv.core.settings.EpgAutoRefresh.OFF } ||
            sources.all { (listModes[it.id]?.mode ?: tv.own.owntv.core.settings.PlaylistAutoRefresh.OFF) != tv.own.owntv.core.settings.PlaylistAutoRefresh.OFF }
        val last = guides.mapNotNull { it.lastSyncAt }.maxOrNull()
        return autoGuideKeepsUp(auto, last, now)
    }

    /** The portal the current chain of offers is for (after its own guide, then source 1, then 2). */
    @Volatile private var chainPortal: Long? = null

    /** A portal's own guide finished: what it covered, then source 1 for the rest (owner 16.11). */
    fun afterPortalGuide(portalId: Long, auto: Boolean = false) {
        if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) return
        offerLater {
                if (!guidesSettled()) return@offerLater
                val active = db.profileDao().resolveExistingProfileId(settings.activeProfileId.first()) ?: return@offerLater
                val portal = db.sourceDao().getById(portalId) ?: return@offerLater
                val (missing, total) = portalCoverage(active, portal) ?: return@offerLater
                val context = org.koin.core.context.GlobalContext.get().get<android.content.Context>()
                val text = context.getString(tv.own.owntv.core.R.string.guide_portal_done, portal.name, total - missing, total)
                kotlinx.coroutines.withContext(Dispatchers.Main) { android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show() }
                if (!auto) declined = false
                if (missing > 0 && store.builtinEnabled.first() && !(auto && alreadyRefused(missing, total))) {
                    kotlinx.coroutines.delay(NEXT_OFFER_DELAY_MS)
                    val feed = store.getAll().firstOrNull { it.builtin } ?: return@offerLater
                    chainPortal = portalId
                    _offer.value = Offer(feed.id, 1, missing, total, portalId, portal.name)
                }
        }
    }

    /** Additional source [number] finished: offer the next one if channels are still missing. */
    fun afterFeed(feedId: Long, filled: Int = 0) {
        if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) return
        scope.launch {
            val n = store.getAll().filter { it.builtin }.indexOfFirst { it.id == feedId }
            if (n < 0) return@launch
            // Owner 13.11: the next offer came at once and nothing seemed loaded. Say what this source gave first.
            runCatching {
                val context = org.koin.core.context.GlobalContext.get().get<android.content.Context>()
                val text = if (filled > 0) context.resources.getQuantityString(tv.own.owntv.core.R.plurals.guide_offer_filled, filled, n + 1, filled)
                else context.getString(tv.own.owntv.core.R.string.guide_offer_filled_none, n + 1)
                kotlinx.coroutines.withContext(Dispatchers.Main) { android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show() }
            }
            // Owner 20.11: what is still missing after our source filled it — the «normal» gap for the daily check.
            runCatching { coverage()?.let { (m, t) -> prefs().edit().putInt(FLOOR_MISSING, m).putInt(FLOOR_TOTAL, t).apply() } }
            kotlinx.coroutines.delay(NEXT_OFFER_DELAY_MS)
            // A portal's chain: the next source for the same portal (owner 16.11: source 2 offered too).
            val portalId = chainPortal
            if (portalId != null) {
                runCatching {
                    val active = db.profileDao().resolveExistingProfileId(settings.activeProfileId.first()) ?: return@launch
                    val portal = db.sourceDao().getById(portalId) ?: return@launch
                    val next = store.getAll().filter { it.builtin }.getOrNull(n + 1)
                    val (missing, total) = portalCoverage(active, portal) ?: return@launch
                    if (next == null || missing == 0 || declined) { chainPortal = null; _offer.value = null; return@launch }
                    _offer.value = Offer(next.id, n + 2, missing, total, portalId, portal.name)
                }
                return@launch
            }
            evaluate(after = n + 1)
        }
    }

    fun decline() {
        _offer.value?.let { prefs().edit().putInt(REFUSED_MISSING, it.missing).putInt(REFUSED_TOTAL, it.total).apply() }
        declined = true; chainPortal = null; _offer.value = null
    }

    /** «Не сейчас» was the answer to this same gap (or nearly): the morning refresh does not ask again. */
    private fun alreadyRefused(missing: Int, total: Int): Boolean =
        prefs().getInt(REFUSED_TOTAL, -1).let { it > 0 && missing <= prefs().getInt(REFUSED_MISSING, 0) + maxOf(5, total / 20) }

    /** «Load»: source 1 directly; sources 2 and 3 are switched on first (they are off by default). */
    fun accept(o: Offer) {
        _offer.value = null
        scope.launch {
            o.portalId?.let { settings.setPortalBuiltinEpg(it, true); chainPortal = it }
            val guide = BuiltinGuide.fromKoin()
            val feed = guide.feeds().first().firstOrNull { it.id == o.feedId } ?: return@launch
            if (feed.number == 1) guide.refreshFeed(feed.id) else guide.setFeedEnabled(feed, true)
        }
    }

    /**
     * On entering a profile (after it settles): the weekly offer on Monday/Tuesday morning, and — when a
     * portal of the profile has no programme for most of its channels and its reserve guide is off — the
     * offer to load the reserve for it.
     */
    fun onProfileEntered() {
        if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) return
        scope.launch {
            runCatching {
                val active = db.profileDao().resolveExistingProfileId(settings.activeProfileId.first()) ?: return@launch
                val own = db.sourceDao().sourceIdsForProfile(active).toSet()
                val sources = db.sourceDao().getAllOnce().filter { it.id in own }
                    .chosenOnly(settings.defaultSourceId.first()).filter { it.lastSyncAt != null }
                if (sources.isEmpty()) return@launch
                val guides = store.getAll()
                val repo = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.repository.EpgRepository>()
                val ownGuides = sources.flatMap { src ->
                    val urls = repo.guideUrls(src).toSet() +
                        (if (src.type == SourceType.STALKER) setOf(tv.own.owntv.core.repository.EpgRepository.stalkerGuideUrl(src.id)) else emptySet())
                    guides.filter { !it.builtin && it.url in urls }
                }
                val lastGuide = (ownGuides + guides.filter { it.builtin }).mapNotNull { it.lastSyncAt }.maxOrNull()
                val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
                val automatic = refreshesItself(sources, ownGuides, System.currentTimeMillis())
                if (automatic) tv.own.owntv.core.util.GuideTrace.add("guide offer: skipped, refreshes by itself")
                // Whatever is due starts first (the queue is planned on entry too), and is waited for.
                if (!guidesSettled()) return@launch
                if (!automatic && tv.own.owntv.core.sync.WeeklySchedule.isGuideOfferTime(lastGuide, System.currentTimeMillis()) &&
                    prefs().getString(WEEKLY_DECLINED, null) != today
                ) {
                    _weekly.value = true
                    return@launch
                }
                if (!automatic) dailyCheck(today)?.let { _stale.value = it; return@launch }
                portalOffer(active, sources.filter { it.type == SourceType.STALKER })?.let { _offer.value = it }
            }
        }
    }

    /**
     * Owner 20.11: «если человек зашёл через 2 дня, а там наполовину программы — предложить обновить, раз в
     * день». Nothing while a guide is downloading (the playlist's own guide may be loading on entry).
     */
    private suspend fun dailyCheck(today: String): Stale? {
        if (prefs().getString(DAILY_SHOWN, null) == today) return null
        val tracker = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.sync.EpgActivityTracker>()
        if (tracker.active.value.isNotEmpty()) return null
        val active = db.profileDao().resolveExistingProfileId(settings.activeProfileId.first()) ?: return null
        val own = db.sourceDao().sourceIdsForProfile(active).toSet()
        val playlists = db.sourceDao().getAllOnce().filter { it.id in own && it.type != SourceType.STALKER && it.type != SourceType.LOCAL_BACKUP }
        if (playlists.isEmpty()) return null
        val cust = customize.observe(active, MediaType.LIVE).first()
        val channels = db.channelDao().allForSources(playlists.map { it.id }, Int.MAX_VALUE)
            .filter { CustomizeKeys.channel(it) !in cust.hiddenItems }
        if (channels.isEmpty()) return null
        val keys = channels.map { epgKeyOf(it, cust) }
        val now = System.currentTimeMillis()
        val have = HashSet<String>()
        val ends = ArrayList<Long>()
        keys.filterNotNull().distinct().chunked(500).forEach {
            have.addAll(db.epgDao().keysWithGuide(it, now, now + 86_400_000L))
            ends.addAll(db.epgDao().guideEnds(it))
        }
        val missing = keys.count { it == null || it !in have }
        val total = channels.size
        // Where the guide of most channels ends: the lower quartile, so a few long feeds do not hide it.
        val until = ends.filter { it > now }.sorted().let { if (it.isEmpty()) null else it[it.size / 4] }
        val runningOut = until != null && until < now + 86_400_000L
        // Channels that never have a guide must not make it ask every day. The «normal» number of channels
        // without a programme is recorded only AFTER our additional sources have tried to fill them
        // (afterFeed) — owner 20.11: the first check took today's gap itself as normal and never asked.
        val p = prefs()
        val floorTotal = p.getInt(FLOOR_TOTAL, -1)
        val floorKnown = floorTotal == total
        val floor = p.getInt(FLOOR_MISSING, 0)
        val moreMissing = missing * 5 > total && (!floorKnown || missing > floor + maxOf(5, total / 20))
        val normal = if (floorKnown) floor else -1
        val untilAt = until ?: 0L
        tv.own.owntv.core.util.GuideTrace.add("daily check: missing=$missing total=$total normal=$normal until=$untilAt")
        if (!runningOut && !moreMissing && have.isNotEmpty()) return null
        p.edit().putString(DAILY_SHOWN, today).apply()
        return Stale(missing, total, until)
    }

    /** The daily offer's «От провайдера» / «Из наших источников» / «Не сейчас». */
    fun staleFromProvider() { _stale.value = null; weeklyFromProvider() }
    fun staleFromReserve() { _stale.value = null; weeklyFromReserve() }
    fun staleLater() { _stale.value = null }

    @Volatile private var checkedDay: String? = null

    /**
     * Owner 20.11: the box keeps the app alive for days, so the daily check also runs when the app comes back
     * to the screen — at most once a day.
     */
    fun onAppResumed() {
        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
        if (checkedDay == today) return
        checkedDay = today
        onProfileEntered()
    }

    /** «От провайдера»: every guide the profile's playlists and portals name. */
    fun weeklyFromProvider() {
        _weekly.value = false
        scope.launch {
            runCatching {
                val active = db.profileDao().resolveExistingProfileId(settings.activeProfileId.first()) ?: return@launch
                val own = db.sourceDao().sourceIdsForProfile(active).toSet()
                val quick = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.sync.QuickActionsSync>()
                db.sourceDao().getAllOnce().filter { it.id in own }.forEach { quick.refreshEpg(it) }
            }
        }
    }

    /** «Из наших источников»: the reserve sources that are on. */
    fun weeklyFromReserve() {
        _weekly.value = false
        scope.launch {
            runCatching {
                val guide = BuiltinGuide.fromKoin()
                guide.feeds().first().filter { it.enabled }.forEach { guide.refreshFeed(it.id) }
            }
        }
    }

    /** «Не сейчас»: not again today. */
    fun weeklyLater() {
        _weekly.value = false
        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
        prefs().edit().putString(WEEKLY_DECLINED, today).apply()
    }

    private suspend fun portalOffer(active: Long, portals: List<tv.own.owntv.core.database.entity.SourceEntity>): Offer? {
        if (declined || !store.builtinEnabled.first() || portals.isEmpty()) return null
        val extra = settings.portalBuiltinEpgSources.first()
        val feed = store.getAll().firstOrNull { it.builtin } ?: return null
        for (portal in portals.filter { it.id !in extra }) {
            val (missing, total) = portalCoverage(active, portal) ?: continue
            // Most of the portal without a programme: it has no guide of its own worth the name.
            if (missing * 2 > total) return Offer(feed.id, 1, missing, total, portal.id, portal.name)
        }
        return null
    }

    /** Channels of [portal] (not hidden) without a programme for now → (missing, total). */
    private suspend fun portalCoverage(active: Long, portal: tv.own.owntv.core.database.entity.SourceEntity): Pair<Int, Int>? {
        val cust = customize.observe(active, MediaType.LIVE).first()
        val channels = db.channelDao().allForSources(listOf(portal.id), Int.MAX_VALUE)
            .filter { CustomizeKeys.channel(it) !in cust.hiddenItems }
        if (channels.isEmpty()) return null
        val keys = channels.map { epgKeyOf(it, cust) }
        val now = System.currentTimeMillis()
        val have = HashSet<String>()
        keys.filterNotNull().distinct().chunked(500).forEach { have.addAll(db.epgDao().keysWithGuide(it, now - 3 * 3_600_000L, now + 86_400_000L)) }
        return keys.count { it == null || it !in have } to channels.size
    }

    private fun prefs() = org.koin.core.context.GlobalContext.get().get<android.content.Context>()
        .getSharedPreferences("guide_offer", android.content.Context.MODE_PRIVATE)

    private fun evaluate(after: Int, auto: Boolean = false) {
        if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) { _offer.value = null; return }
        offerLater {
                if (declined || !store.builtinEnabled.first()) { _offer.value = null; return@offerLater }
                if (!guidesSettled()) return@offerLater
                val feeds = store.getAll().filter { it.builtin }
                val next = feeds.getOrNull(after) ?: run { _offer.value = null; return@offerLater }
                val (missing, total) = coverage() ?: run { _offer.value = null; return@offerLater }
                _offer.value = if (missing > 0 && !(auto && alreadyRefused(missing, total))) Offer(next.id, after + 1, missing, total) else null
        }
    }

    /** Channels of the active profile's playlists (not portals, not hidden) without a programme for now → (missing, total). */
    suspend fun coverage(): Pair<Int, Int>? {
        val active = db.profileDao().resolveExistingProfileId(settings.activeProfileId.first()) ?: return null
        val own = db.sourceDao().sourceIdsForProfile(active).toSet()
        val playlists = db.sourceDao().getAllOnce().filter { it.id in own && it.type != SourceType.STALKER && it.type != SourceType.LOCAL_BACKUP }
        if (playlists.isEmpty()) return null
        val cust = customize.observe(active, MediaType.LIVE).first()
        val channels = db.channelDao().allForSources(playlists.map { it.id }, Int.MAX_VALUE)
            .filter { CustomizeKeys.channel(it) !in cust.hiddenItems }
        if (channels.isEmpty()) return null
        val keys = channels.map { epgKeyOf(it, cust) }
        val now = System.currentTimeMillis()
        val have = HashSet<String>()
        keys.filterNotNull().distinct().chunked(500).forEach { have.addAll(db.epgDao().keysWithGuide(it, now - 3 * 3_600_000L, now + 86_400_000L)) }
        val missing = keys.count { it == null || it !in have }
        return missing to channels.size
    }

    companion object {
        private const val NEXT_OFFER_DELAY_MS = 4_000L
        private const val REFUSED_MISSING = "refused_missing"
        private const val REFUSED_TOTAL = "refused_total"
        /** Quiet for [SETTLE_CHECKS] looks in a row, [SETTLE_STEP_MS] apart; given up after [SETTLE_LIMIT_MS]. */
        private const val SETTLE_STEP_MS = 3_000L
        private const val SETTLE_CHECKS = 4
        private const val SETTLE_LIMIT_MS = 45 * 60_000L
        internal const val AUTO_STUCK_MS = 3 * 86_400_000L

        /** A guide with automatic refresh ([auto]) last loaded at [last]: the schedule is doing its work at [now]. */
        internal fun autoGuideKeepsUp(auto: Boolean, last: Long?, now: Long): Boolean =
            auto && (last == null || now - last < AUTO_STUCK_MS)

        private const val WEEKLY_DECLINED = "weekly_declined_day"
        private const val DAILY_SHOWN = "daily_shown_day"
        private const val FLOOR_MISSING = "missing_floor"
        private const val FLOOR_TOTAL = "missing_floor_total"
        fun fromKoin(): GuideOffer = org.koin.core.context.GlobalContext.get().get()
    }
}
