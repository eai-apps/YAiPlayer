package tv.own.owntv.core.sync

import android.os.SystemClock
import android.util.Log
import androidx.work.ExistingWorkPolicy
import kotlinx.coroutines.flow.first
import tv.own.owntv.core.database.dao.EpgDao
import tv.own.owntv.core.database.dao.ProfileDao
import tv.own.owntv.core.database.dao.resolveExistingProfileId
import tv.own.owntv.core.epg.EpgSourceStore
import tv.own.owntv.core.repository.SourceRepository
import tv.own.owntv.core.settings.EpgAutoRefresh
import tv.own.owntv.core.settings.EpgRefresh
import tv.own.owntv.core.settings.PlaylistAutoRefresh
import tv.own.owntv.core.settings.PlaylistRefresh
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sync.work.CatalogSyncScheduler
import tv.own.owntv.core.sync.work.EpgSyncScheduler

/**
 * The playlist and guide "Auto refresh" settings, for both apps. It used to live in the TV app's
 * shell, so the phone stored the setting and never acted on it.
 *
 * - `includeStartup = true` (cold start): runs once per process, refreshes STARTUP sources
 *   unconditionally and interval sources whose data is at least as old as their threshold. Never
 *   time-throttled, so STARTUP always fires on a real cold start.
 * - `includeStartup = false` (app back in the foreground): skips STARTUP sources and refreshes
 *   interval sources past their threshold. Throttled to once per [RESUME_THROTTLE_MS].
 *
 * Enqueues use [ExistingWorkPolicy.KEEP], so a source already syncing or queued is left alone.
 * Manual re-syncs use REPLACE at their own call sites. A job enqueued here carries
 * [REASON], and the workers hold such a job back while something is playing ([tv.own.owntv.core.live.WatchSession]).
 *
 * A singleton, so the once-per-process rule holds even when the Activity is rebuilt.
 */
class AutoRefresh(
    private val settings: SettingsRepository,
    private val sourceRepository: SourceRepository,
    private val profileDao: ProfileDao,
    private val catalogSyncScheduler: CatalogSyncScheduler,
    private val epgSyncScheduler: EpgSyncScheduler,
    private val epgSourceStore: EpgSourceStore,
    private val epgDao: EpgDao,
    private val importFinalizer: ImportFinalizer,
    private val vodResort: M3uVodResort,
    /** Starts [tv.own.owntv.core.sync.work.RefreshQueueWorker] with these jobs. */
    private val startQueue: (List<RefreshJob>) -> Unit,
    private val sourceDaoAll: suspend () -> List<tv.own.owntv.core.database.entity.SourceEntity>,
) {
    private var coldStartCheckDone = false
    /** The queue was stopped because the app left the screen (phone); the next return finishes it. */
    @Volatile private var pausedForBackground = false
    private var lastResumeCheckAtElapsed = 0L

    suspend fun check(includeStartup: Boolean) {
        // miptv: the first seconds after switching on belong to the menu and the first channel.
        if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) kotlinx.coroutines.delay(SWITCH_ON_DELAY_MS)
        if (includeStartup) {
            runCatching {
                org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.repository.EpgRepository>().checkup("app-start")
            }
        }
        epgSourceStore.updateCatchupSchedule()
        synchronized(this) {
            if (includeStartup) {
                if (coldStartCheckDone) return
                coldStartCheckDone = true
            } else if (!pausedForBackground) {
                val now = SystemClock.elapsedRealtime()
                // miptv: opening a source asks too, right after the start's own check; its gaps already hold it back.
                if (now - lastResumeCheckAtElapsed < RESUME_THROTTLE_MS && !tv.own.owntv.core.CoreBuildInfo.operatorEdition) return
                lastResumeCheckAtElapsed = now
            }
        }
        pausedForBackground = false
        // Owner 3.12: «в 6 утра не обновило каналы с 26.11». The daily catch-up must not depend on the
        // «refresh on startup» switch, nor on the app having been restarted: a box in standby keeps the
        // process, and its morning return is a resume, not a cold start.
        val startupRefresh = includeStartup && settings.autoRefreshOnStartup.first()
        val nowMs = System.currentTimeMillis()
        val pid = profileDao.resolveExistingProfileId(settings.activeProfileId.first()) ?: return
        // The startup catch-up is part of background resync: switched off there, off here too.
        // Back after a pause: the same catch-up again; what finished before the pause counts as done today.
        val staleCatchUp = settings.backgroundResyncEnabled.first()
        // Everything due goes into ONE queue, run one after another (RefreshQueuePlanner): first this profile's
        // playlists, then their guides, then unclaimed feeds, then the built-in guide. Other profiles wait until
        // they are opened or until the background refresh.
        val playlistModes = settings.playlistAutoRefresh.first()
        val dailyOffer = settings.dailyRefreshOffer.first()
        val epgRepository = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.repository.EpgRepository>()
        val active = sourceRepository.observeSources(pid).first()
        // A profile with no playlist or portal has nothing to refresh — and must not pull the built-in guide (owner, 12.11).
        if (active.isEmpty()) return
        val activeIds = active.map { it.id }.toSet()
        val others = runCatching { sourceDaoAll() }.getOrDefault(emptyList()).filter { it.id !in activeIds }
        // miptv (owner 24.12): every time the box is switched on (a start, or a return from standby) the channels and the guide
        // of the open source refresh quietly; off with «Обновлять при включении». The gaps only keep a quick exit and
        // return from starting it all over. A portal cannot say «nothing changed», so its guide comes at most every 6 h.
        val switchOn = tv.own.owntv.core.CoreBuildInfo.operatorEdition && settings.autoRefreshOnStartup.first()
        fun olderThan(at: Long?, gapMs: Long) = nowMs - (at ?: 0L) !in 0 until gapMs
        val switchOnPrefs = org.koin.core.context.GlobalContext.get().get<android.content.Context>()
            .getSharedPreferences("mip_switch_on", android.content.Context.MODE_PRIVATE)
        val playlists = active.map { source ->
            val mode = playlistModes[source.id] ?: PlaylistRefresh.OFF
            val due = shouldRefresh(mode, source.lastSyncAt, nowMs, startupRefresh) ||
                // Owner 27.11: «Ежедневное обновление» — quietly every morning (default) or offered once a day.
                (staleCatchUp && !dailyOffer && WeeklySchedule.isCatalogDue(source.lastSyncAt, nowMs))
            val portal = source.type == tv.own.owntv.core.model.SourceType.STALKER
            // A portal's films and series stay with the morning refresh; a source never loaded yet is not this refresh's job.
            val lightDue = switchOn && !due && source.lastSyncAt != null &&
                olderThan(if (portal) switchOnPrefs.getLong("live_" + source.id, 0L) else source.lastSyncAt, SWITCH_ON_GAP_MS)
            if (lightDue && portal) switchOnPrefs.edit().putLong("live_" + source.id, nowMs).apply()
            val counts = if (due || lightDue) importFinalizer.contentCounts(source.id) else null
            PlaylistInfo(
                source.id, true, due || lightDue,
                counts?.let { if (lightDue && portal) it.channels else it.channels + it.movies + it.series } ?: 0,
                epgRepository.guideUrls(source), liveOnly = lightDue && portal,
            )
        } + others.map { PlaylistInfo(it.id, false, false, 0, epgRepository.guideUrls(it)) }
        val epgModes = settings.epgAutoRefresh.first()
        val all = epgSourceStore.getAll()
        // The built-in guide is a chain: its first feed asks for the next, so only the first is due here.
        val firstBuiltinId = all.firstOrNull { it.builtin }?.id
        // Owner 16.11: a playlist/portal refreshed on its own timer (new sources: every 72 h) takes its own guide
        // with it — «полное обновление портала: каналы и ЭПГ оператора».
        val dueGuideUrls = playlists.filter { it.active && it.due && !it.liveOnly }.flatMap { it.guideUrls }.map { it.trim().lowercase() }.toSet()
        // miptv (owner 28.11): only the guide of the playlist / portal that is open now — the other one loads when
        // it is opened, never both at once in the background.
        val ownGuideUrls = if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) {
            (playlists.filter { it.active }.flatMap { it.guideUrls } +
                active.filter { it.type == tv.own.owntv.core.model.SourceType.STALKER }.map { tv.own.owntv.core.repository.EpgRepository.stalkerGuideUrl(it.id) })
                .map { it.trim().lowercase() }.toSet()
        } else null
        val feeds = all.filter { !it.builtin || it.id == firstBuiltinId }
            .filter { ownGuideUrls == null || it.url.trim().lowercase() in ownGuideUrls }
            .map { src ->
            val mode = epgModes[src.id] ?: EpgRefresh.OFF
            val due = shouldRefreshEpg(mode, src.lastSyncAt, nowMs, startupRefresh) ||
                (staleCatchUp && WeeklySchedule.isGuideDue(src.lastSyncAt, nowMs)) ||
                (!src.builtin && src.url.trim().lowercase() in dueGuideUrls) ||
                (switchOn && !src.builtin && src.lastSyncAt != null && olderThan(
                    src.lastSyncAt,
                    if (tv.own.owntv.core.repository.EpgRepository.stalkerSourceIdOf(src.url) != null) SWITCH_ON_PORTAL_GUIDE_GAP_MS else SWITCH_ON_GAP_MS,
                ))
            GuideFeedInfo(src.id, src.url, src.builtin, due, if (due) epgDao.countForSources(listOf(src.id)) else 0)
        }
        val jobs = ordered(RefreshQueuePlanner.plan(playlists, feeds), active)
        if (jobs.isNotEmpty()) {
            Log.d(TAG, "checkAutoRefresh queue=${jobs.size}")
            runCatching { markTrigger(jobs, manual = false) }
            startQueue(jobs)
        }
        if (includeStartup) {
            refillGuideEmptiedByMigration()
            vodResort.runOnce()
        }
    }

    /**
     * The active profile's playlists and portals that have not been refreshed for [STALE_OFFER_MS]
     * (owner 26.11): other profiles are not refreshed in the background, so on coming back to one the
     * app OFFERS to refresh it instead of showing a list days out of date.
     */
    suspend fun staleSourcesOfActive(nowMs: Long = System.currentTimeMillis()): List<tv.own.owntv.core.database.entity.SourceEntity> {
        val pid = profileDao.resolveExistingProfileId(settings.activeProfileId.first()) ?: return emptyList()
        return sourceRepository.observeSources(pid).first().filter { (it.lastSyncAt ?: 0L) in 1 until nowMs - STALE_OFFER_MS }
    }

    /**
     * The active profile's playlists/portals not refreshed today (owner 27.11): once a day — at the first
     * opening of a profile, or when a new day starts with the box left on — the app offers to refresh them.
     */
    suspend fun notRefreshedToday(nowMs: Long = System.currentTimeMillis()): List<tv.own.owntv.core.database.entity.SourceEntity> {
        val pid = profileDao.resolveExistingProfileId(settings.activeProfileId.first()) ?: return emptyList()
        return sourceRepository.observeSources(pid).first().filter { !syncedToday(it.lastSyncAt, nowMs) }
    }

    /**
     * When [source] last refreshed (owner 30.11, п.144): its channel list / catalogue, and — separately —
     * its guide, the latest of the feeds it names (its own `url-tvg`, or the portal's own guide).
     * Shown in the «Синхронизация» window and under the profile name on the home screen.
     */
    suspend fun stampsOf(source: tv.own.owntv.core.database.entity.SourceEntity): SyncStamps {
        val epgRepository = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.repository.EpgRepository>()
        val urls = epgRepository.guideUrls(source).map { it.trim().lowercase() }.toSet()
        val guideAt = epgSourceStore.getAll().filter { it.url.trim().lowercase() in urls }.mapNotNull { it.lastSyncAt }.maxOrNull()
        val context = org.koin.core.context.GlobalContext.get().get<android.content.Context>()
        return SyncStamps(source.lastSyncAt, guideAt, SyncTrigger.manualOf(context, source.id))
    }

    /** "Refresh now" from that offer: each playlist/portal (its channels), then its own guide feeds. */
    suspend fun refreshNow(sources: List<tv.own.owntv.core.database.entity.SourceEntity>) {
        if (sources.isEmpty()) return
        val epgRepository = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.repository.EpgRepository>()
        val playlists = sources.map { source ->
            val counts = importFinalizer.contentCounts(source.id)
            PlaylistInfo(source.id, true, true, counts.channels + counts.movies + counts.series, epgRepository.guideUrls(source))
        }
        val urls = playlists.flatMap { it.guideUrls }.map { it.trim().lowercase() }.toSet()
        val feeds = epgSourceStore.getAll().filter { !it.builtin && it.url.trim().lowercase() in urls }.map { src ->
            GuideFeedInfo(src.id, src.url, false, true, epgDao.countForSources(listOf(src.id)))
        }
        val jobs = ordered(RefreshQueuePlanner.plan(playlists, feeds), sources)
        Log.i(TAG, "stale offer accepted: sources=${sources.size} jobs=${jobs.size}")
        if (jobs.isNotEmpty()) {
            runCatching { markTrigger(jobs, manual = true) }
            startQueue(jobs)
        }
    }

    private fun ordered(jobs: List<RefreshJob>, sources: List<tv.own.owntv.core.database.entity.SourceEntity>): List<RefreshJob> =
        if (!tv.own.owntv.core.CoreBuildInfo.operatorEdition) jobs
        else RefreshQueuePlanner.catalogsLast(jobs, sources.filter { it.type == tv.own.owntv.core.model.SourceType.STALKER }.map { it.id }.toSet())

    private fun markTrigger(jobs: List<RefreshJob>, manual: Boolean) {
        val context = org.koin.core.context.GlobalContext.get().get<android.content.Context>()
        SyncTrigger.mark(context, jobs.filterIsInstance<RefreshJob.Catalog>().map { it.id }, manual)
    }

    /**
     * The app left the screen. On a phone ([tv.own.owntv.core.CoreBuildInfo.batteryPowered]) the automatic
     * queue stops here — downloading guides with the screen off drained a phone to empty (owner, 11.11) —
     * and [check] on the next return starts it again for what is still due. Manual refreshes are not touched.
     */
    fun onAppBackground(context: android.content.Context) {
        if (!tv.own.owntv.core.CoreBuildInfo.batteryPowered) return
        val tracker = org.koin.core.context.GlobalContext.get().get<RefreshQueueTracker>()
        if (tv.own.owntv.core.sync.work.RefreshQueueScheduler.pause(context, tracker)) {
            pausedForBackground = true
            Log.i(TAG, "refresh queue paused: app in background")
        }
    }

    /**
     * Refill a guide that `MIGRATION_8_9` emptied.
     *
     * That migration deletes every `epg_programmes` row and nothing schedules a re-fetch, so an
     * upgrading user's Guide is simply blank until they think to re-sync EPG by hand. Runs **once per
     * install** (so it also catches users who passed through 8→9 in an earlier version) and only for
     * sources that had previously synced successfully but now hold zero programmes — that is the
     * exact signature of the wipe.
     *
     * EPG is opt-in by design, and this respects that: adding an EPG source *is* the opt-in, and a
     * source the user has never synced is left alone rather than silently downloaded. The enqueue is
     * an ordinary [EpgSyncScheduler] job, so it shows the standard EPG-syncing pill.
     *
     * The one-shot flag is read first and the DB is touched only when it is unset, so this adds no
     * work to a normal cold start.
     */
    private suspend fun refillGuideEmptiedByMigration() {
        if (settings.epgRefillChecked.first()) return
        runCatching {
            val sources = epgSourceStore.getAll().filter { (it.lastSyncAt ?: 0L) > 0L }
            for (src in sources) {
                if (epgDao.countForSources(listOf(src.id)) > 0) continue
                Log.i(TAG, "epgRefill sourceId=${src.id} — synced before but guide is empty, re-fetching")
                epgSyncScheduler.enqueueSync(
                    src.id,
                    reason = "migration_refill",
                    baseProgrammes = 0,
                    policy = ExistingWorkPolicy.KEEP,
                )
            }
        }.onFailure { Log.w(TAG, "epgRefill check failed", it) }
        // Marked regardless: a failed check must not retry on every launch forever, and a failed
        // *sync* is already retried by the scheduler's own policy.
        settings.markEpgRefillChecked()
    }

    /**
     * Whether a playlist source should auto-refresh now. OFF never; STARTUP only on cold start
     * ([includeStartup]); interval modes when `now - lastSyncAt >= threshold` (a null lastSyncAt — never
     * successfully synced — counts as infinitely stale so recovery happens).
     */
    private fun shouldRefresh(
        refresh: PlaylistRefresh,
        lastSyncAt: Long?,
        now: Long,
        includeStartup: Boolean,
    ): Boolean = when (refresh.mode) {
        PlaylistAutoRefresh.OFF -> false
        PlaylistAutoRefresh.STARTUP -> includeStartup
        else -> (now - (lastSyncAt ?: 0L)) >= (refresh.thresholdMs ?: Long.MAX_VALUE)
    }

    /** EPG equivalent of [shouldRefresh]. */
    private fun shouldRefreshEpg(
        refresh: EpgRefresh,
        lastSyncAt: Long?,
        now: Long,
        includeStartup: Boolean,
    ): Boolean = when (refresh.mode) {
        EpgAutoRefresh.OFF -> false
        EpgAutoRefresh.STARTUP -> includeStartup
        // MANUAL's threshold is its day count; every other mode carries its own. Identical shape to
        // [shouldRefresh], which is the point of the parity.
        else -> (now - (lastSyncAt ?: 0L)) >= (refresh.thresholdMs ?: Long.MAX_VALUE)
    }

    companion object {
        /** Two days without a refresh: the profile is offered one when it is opened (owner 26.11). */
        const val STALE_OFFER_MS = 2L * 24 * 60 * 60 * 1000
        private const val TAG = "OwnTVHome"
        /** The work reason the sync workers recognise as automatic, and hold back during playback. */
        const val REASON = "auto_refresh"
        /** Minimum gap between resume-triggered checks (rotation, rapid background/foreground). */
        private const val RESUME_THROTTLE_MS = 60_000L
        private const val SWITCH_ON_DELAY_MS = 15_000L
        private const val SWITCH_ON_GAP_MS = 60L * 60 * 1000
        private const val SWITCH_ON_PORTAL_GUIDE_GAP_MS = 6L * 60 * 60 * 1000
    }
}

/** [channelsAt]: the playlist/portal's list (and media library); [guideAt]: its TV guide. Epoch millis, null = never. */
data class SyncStamps(val channelsAt: Long?, val guideAt: Long?, val manual: Boolean? = null) {
    companion object {
        /** «29.11.26, 06:02» in the device's own format; [never] when there was no refresh. */
        fun format(ms: Long?, never: String): String =
            if (ms == null || ms <= 0L) never
            else java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(ms))

        /** The two small lines: channels (portal: channels and library) and the TV guide. */
        fun lines(context: android.content.Context, stamps: SyncStamps, portal: Boolean): List<String> {
            val never = context.getString(tv.own.owntv.core.R.string.sync_stamp_never)
            // Owner 30.11 (п.156): say who started it — «вручную» / «авто» — once known.
            val how = when (stamps.manual) {
                true -> " (" + context.getString(tv.own.owntv.core.R.string.sync_stamp_manual) + ")"
                false -> " (" + context.getString(tv.own.owntv.core.R.string.sync_stamp_auto) + ")"
                null -> ""
            }
            return listOf(
                context.getString(if (portal) tv.own.owntv.core.R.string.sync_stamp_portal else tv.own.owntv.core.R.string.sync_stamp_channels, format(stamps.channelsAt, never)) + if (stamps.channelsAt != null) how else "",
                context.getString(tv.own.owntv.core.R.string.sync_stamp_guide, format(stamps.guideAt, never)),
            )
        }
    }
}
