// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.sync

import kotlinx.coroutines.flow.collectLatest
import androidx.work.ExistingWorkPolicy
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tv.own.owntv.core.database.dao.EpgDao
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.epg.EpgSourceStore
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.repository.EpgRepository
import tv.own.owntv.core.repository.chosenOnly
import tv.own.owntv.core.sync.work.CatalogSyncScheduler
import tv.own.owntv.core.sync.work.EpgSyncScheduler

class QuickActionsSync(
    private val catalogSyncScheduler: CatalogSyncScheduler,
    private val epgSyncScheduler: EpgSyncScheduler,
    private val epgSourceStore: EpgSourceStore,
    private val epgDao: EpgDao,
    private val epgRepository: EpgRepository,
    private val importFinalizer: ImportFinalizer,
) {
    /*
     * Fire-and-forget on the app's own scope. The callers are dialogs that close in the same click
     * (TV side rail «Синхронизация», phone playlist sheet): a sync launched in the dialog's
     * rememberCoroutineScope was cancelled the moment the dialog left the composition, before the
     * first DB read — the owner's «choose any item, nothing happens» (П1, 10.11.2026).
     */
    fun refreshPlaylist(source: SourceEntity) = launch(source, QuickSyncAction.PLAYLIST)
    fun refreshChannelsOnly(source: SourceEntity) = launch(source, QuickSyncAction.CHANNELS)
    fun refreshChannelsAndEpg(source: SourceEntity) = launch(source, QuickSyncAction.CHANNELS_AND_EPG)
    fun refreshAll(source: SourceEntity) = launch(source, QuickSyncAction.ALL)
    fun refreshVod(source: SourceEntity) = launch(source, QuickSyncAction.VOD)
    fun refreshEpg(source: SourceEntity) = launch(source, QuickSyncAction.EPG)

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private fun launch(source: SourceEntity, action: QuickSyncAction) {
        // Owner 12.11: pressing «Обновить» showed nothing. Say at once that it started (TV and phone, every menu).
        scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            runCatching {
                val context = org.koin.core.context.GlobalContext.get().get<android.content.Context>()
                android.widget.Toast.makeText(context, tv.own.owntv.core.R.string.sync_started, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        runCatching { SyncTrigger.mark(org.koin.core.context.GlobalContext.get().get<android.content.Context>(), listOf(source.id), manual = true) }
        scope.launch {
            try {
                refresh(source, action)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Exception) {
                android.util.Log.w(TAG, "quick sync failed sourceId=${source.id} action=$action", e)
            }
        }
    }

    private suspend fun refresh(source: SourceEntity, action: QuickSyncAction) {
        val plan = selectiveSyncPlan(action, source)
        // Owner 26.12 (п.345): a portal's guide needs nothing from the channel list, and behind the films it could wait
        // for hours or never come. It starts at once, beside the channels.
        val guideNow = plan.epg && source.type == SourceType.STALKER && source.lastSyncAt != null
        if (plan.catalog?.hasAny == true) runCatching {
            // An automatic refresh waiting for playback to stop would hold this one behind it.
            val koin = org.koin.core.context.GlobalContext.get()
            if (koin.get<RefreshQueueTracker>().currentWork == CatalogSyncScheduler.workName(source.id)) {
                koin.get<AutoRefresh>().onChosenChanged(koin.get())
            }
        }
        dispatchSelectiveSync(plan, catalog = { contentTypes ->
            val counts = importFinalizer.contentCounts(source.id)
            val base = (if (contentTypes.live) counts.channels else 0) +
                (if (contentTypes.movies) counts.movies else 0) + (if (contentTypes.series) counts.series else 0)
            catalogSyncScheduler.enqueueSync(source.id, reason = "manual_resync", contentTypes = contentTypes,
                baseItemCount = base, policy = ExistingWorkPolicy.APPEND_OR_REPLACE, includeGuide = false,
                afterEpgSourceIds = if (plan.epg && !guideNow) selectedGuideSources(source).map { it.id } else emptyList())
        }, epg = { if (guideNow || plan.catalog?.hasAny != true) refreshEpgOnly(source) })
    }

    private suspend fun refreshEpgOnly(source: SourceEntity) {
        selectedGuideSources(source).forEach { src ->
            val base = epgDao.countForSources(listOf(src.id))
            epgSyncScheduler.enqueueManual(src.id, if (src.builtin) "manual_builtin" else "manual_resync", base)
        }
    }

    /**
     * Owner 13.11: entering a profile (or an account) loads the guide the playlist itself names, when it has none
     * yet (16.11: no longer when merely old — see WeeklySchedule). Only the playlist's own guide: the additional sources stay manual.
     * Asked once per guide while a profile stays active; a source that arrives later (an account's playlist after
     * its first load) is picked up when the profile's list changes.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    fun startGuideOnEnter(
        appScope: kotlinx.coroutines.CoroutineScope,
        activeProfileId: kotlinx.coroutines.flow.Flow<Long>,
        sourcesFor: (Long) -> kotlinx.coroutines.flow.Flow<List<SourceEntity>>,
        /** The playlist chosen in the profile (-1 = all of its own): only that one is loaded (owner 24.12, п.263). */
        chosenPlaylist: kotlinx.coroutines.flow.Flow<Long>,
    ) {
        if (guideOnEnterStarted) return
        guideOnEnterStarted = true
        // Owner 27.12 (п.377): loads stopped on leaving start again once their playlist is open.
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.flow.combine(GuideHold.foreground, GuideHold.gate, activeProfileId, chosenPlaylist) { f, g, p, s ->
                listOf<Any>(f, g, p, s)
            }.distinctUntilChanged().collectLatest {
                if (!GuideHold.foreground.value || GuideHold.gate.value) return@collectLatest
                kotlinx.coroutines.delay(GUIDE_ON_ENTER_DELAY_MS)
                runCatching {
                    val koin = org.koin.core.context.GlobalContext.get()
                    val context = koin.get<android.content.Context>()
                    GuideHold.held(context).forEach { (id, reason) ->
                        if (!koin.get<AutoRefresh>().stillWanted(RefreshJob.Guide(id, 0))) return@forEach
                        GuideHold.forget(context, id)
                        epgSyncScheduler.enqueueSync(id, reason, epgDao.countForSources(listOf(id)), ExistingWorkPolicy.KEEP)
                    }
                }.onFailure { android.util.Log.w(TAG, "held guides not resumed", it) }
            }
        }
        val asked = HashSet<Long>()
        var open: Pair<Long, Long>? = null
        var recheck = false
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.flow.combine(activeProfileId, chosenPlaylist) { id, chosen -> id to chosen }.distinctUntilChanged()
                .flatMapLatest { now ->
                    val (id, chosen) = now
                    asked.clear()
                    if (open.let { it != null && it.first >= 0 && it != now }) runCatching {
                        val koin = org.koin.core.context.GlobalContext.get()
                        koin.get<AutoRefresh>().onChosenChanged(koin.get())
                        recheck = true
                    }
                    open = now
                    if (id < 0) kotlinx.coroutines.flow.flowOf(emptyList<SourceEntity>() to emptyList<SourceEntity>())
                    else sourcesFor(id).map { it to it.chosenOnly(chosen) }
                }
                .debounce(GUIDE_ON_ENTER_DELAY_MS)
                .collect { (all, sources) ->
                    if (recheck && sources.isNotEmpty()) {
                        recheck = false
                        runCatching { org.koin.core.context.GlobalContext.get().get<AutoRefresh>().check(includeStartup = false) }
                    }
                    runCatching {
                        // Owner 17.11: a playlist / portal that arrived from the account for another profile
                        // was not loaded then — it loads now, on the first entry into its profile.
                        // Only account ones: a playlist added by hand is already loading through its own flow.
                        val account = org.koin.core.context.GlobalContext.getOrNull()
                            ?.getOrNull<tv.own.owntv.core.account.AccountService>()
                        // Owner 28.12 (п.396): only what is opened loads. With several new playlists and nothing chosen,
                        // the profile opens on the first; a list left for another one stops loading.
                        val pending = all.filter { it.lastSyncAt == null && account?.isAccountSource(it.id) == true }
                        if (pending.size > 1) {
                            val settings = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.settings.SettingsRepository>()
                            val choice = settings.chosenSourceId.first()
                            if (choice == null || (choice > 0 && all.none { it.id == choice })) {
                                settings.setDefaultSource(all.first().id)
                                return@runCatching
                            }
                        }
                        pending.filter { p -> sources.none { it.id == p.id } }.forEach { catalogSyncScheduler.cancelSync(it.id) }
                        sources.filter { it.lastSyncAt == null && account?.isAccountSource(it.id) == true }.forEach { source ->
                            if (asked.add(-source.id - 1)) {
                                catalogSyncScheduler.enqueueSync(source.id, reason = "profile_enter", policy = ExistingWorkPolicy.KEEP)
                            }
                        }
                        // A playlist not loaded yet runs its guide with its first load; it is looked at again once loaded.
                        sources.filter { it.lastSyncAt != null }.forEach { source ->
                            val own = selectedGuideSources(source).filter { !it.builtin }
                            own.forEach { src ->
                                // Owner 16.11: a guide loads by itself only once a week (Monday 18:00); on entry
                                // only one never loaded yet. Monday/Tuesday mornings offer the new one instead.
                                if (src.lastSyncAt == null && src.lastError == null && asked.add(src.id)) {
                                    val base = epgDao.countForSources(listOf(src.id))
                                    epgSyncScheduler.enqueueSync(src.id, "profile_enter", base, ExistingWorkPolicy.KEEP)
                                }
                            }
                        }
                        runCatching { tv.own.owntv.core.epg.GuideOffer.fromKoin().onProfileEntered() }
                    }.onFailure { android.util.Log.w(TAG, "guide on enter failed", it) }
                }
        }
    }

    @Volatile private var guideOnEnterStarted = false

    private suspend fun selectedGuideSources(source: SourceEntity): List<tv.own.owntv.core.epg.EpgSource> {
        // Owner 18.12 (п.235): a guide address that changed (the playlist names a new one) had no entry in the list, so
        // the match below found nothing and only the built-in guide was refreshed. Register it first.
        val urls = epgRepository.guideUrls(source).toSet()
        urls.forEach { url -> runCatching { epgSourceStore.ensure(source.name, url, source.userAgent) } }
        val allEpg = epgSourceStore.getAll()
        val stalkerUrl = EpgRepository.stalkerGuideUrl(source.id)
        val matched = allEpg.filter { it.url in urls || (source.type == SourceType.STALKER && it.url == stalkerUrl) }
        return matched.ifEmpty { allEpg.firstOrNull { it.builtin }?.let { listOf(it) }.orEmpty() }
    }

    private companion object {
        const val TAG = "QuickActionsSync"
        /** After the profile settles (and after a new account playlist's own first load has begun). */
        const val GUIDE_ON_ENTER_DELAY_MS = 8_000L
    }
}
