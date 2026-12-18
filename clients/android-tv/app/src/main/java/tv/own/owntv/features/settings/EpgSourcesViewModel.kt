package tv.own.owntv.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.own.owntv.core.epg.EpgSource
import tv.own.owntv.core.epg.EpgSourceStore
import tv.own.owntv.core.live.LiveEpgReader
import tv.own.owntv.core.repository.EpgRepository
import tv.own.owntv.core.repository.SourceRepository
import tv.own.owntv.core.sync.work.EpgSyncScheduler
import tv.own.owntv.core.sync.work.EpgSyncState
import tv.own.owntv.core.settings.EpgAutoRefresh
import tv.own.owntv.core.settings.EpgRefresh
import tv.own.owntv.core.settings.SettingsRepository

/** Manage standalone EPG (XMLTV) sources: list, add (auto-sync), edit, re-sync, delete. */
class EpgSourcesViewModel(
    private val store: EpgSourceStore,
    private val epgRepository: EpgRepository,
    private val sourceRepository: SourceRepository,
    private val settings: SettingsRepository,
    private val epgDao: tv.own.owntv.core.database.dao.EpgDao,
    private val channelDao: tv.own.owntv.core.database.dao.ChannelDao,
    private val epgSyncScheduler: EpgSyncScheduler,
    private val liveEpgReader: LiveEpgReader,
    private val companion: tv.own.owntv.core.companion.CompanionController,
) : ViewModel() {

    // ---- Guide address typed on a phone: the LAN companion page sends it here. ----
    val remoteState get() = companion.state
    val remoteEpgConfigs get() = companion.epgConfigs
    fun startRemoteEpg(port: Int) = companion.startForEpgSource(port)
    fun stopRemoteEpg() = companion.stop()

    /** An existing playlist's EPG feed, offered as a one-tap "fill from playlist" option. */
    data class PlaylistEpg(val name: String, val url: String)

    val sources: StateFlow<List<EpgSource>> =
        store.visibleSources.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The app's hidden built-in guides for playlists and portals; on by default. */
    val builtinEnabled: StateFlow<Boolean> =
        store.builtinEnabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val stalkerCatchupEnabled = store.stalkerCatchupEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
    fun setStalkerCatchupEnabled(enabled: Boolean) {
        viewModelScope.launch { store.setStalkerCatchupEnabled(enabled) }
    }

    private val portalSwitches = tv.own.owntv.core.epg.PortalGuideSwitches.fromKoin()
    val portalGuide: StateFlow<Boolean> = portalSwitches.portalGuide
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
    val portalExtraGuide: StateFlow<Boolean> = portalSwitches.additionalGuide
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    fun setPortalGuide(on: Boolean) { viewModelScope.launch { portalSwitches.setPortalGuide(on) } }
    fun setPortalExtraGuide(on: Boolean) { viewModelScope.launch { portalSwitches.setAdditionalGuide(on) } }

    fun setBuiltinFeedEnabled(feed: tv.own.owntv.core.sync.BuiltinGuide.Feed, on: Boolean) {
        viewModelScope.launch { tv.own.owntv.core.sync.BuiltinGuide.fromKoin().setFeedEnabled(feed, on) }
    }

    fun setBuiltinEnabled(enabled: Boolean) {
        viewModelScope.launch { store.setBuiltinEnabled(enabled) }
    }

    val autoRefreshOnStartup: StateFlow<Boolean> = settings.autoRefreshOnStartup
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun setAutoRefreshOnStartup(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoRefreshOnStartup(enabled) }
    }

    val backgroundResyncEnabled: StateFlow<Boolean> = settings.backgroundResyncEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsRepository.DEFAULT_BACKGROUND_RESYNC_ENABLED)

    fun setBackgroundResyncEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setBackgroundResyncEnabled(enabled) }
    }

    /** "Update hidden categories" (owner 12.11). */
    val syncHiddenCategories: StateFlow<Boolean> = settings.syncHiddenCategories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun setSyncHiddenCategories(enabled: Boolean) {
        viewModelScope.launch { settings.setSyncHiddenCategories(enabled) }
    }

    val backgroundResyncHours: StateFlow<Int> = settings.backgroundResyncHours
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsRepository.DEFAULT_BACKGROUND_RESYNC_HOURS)

    fun cycleBackgroundResyncHours() {
        viewModelScope.launch {
            val current = backgroundResyncHours.value
            val options = SettingsRepository.BACKGROUND_RESYNC_HOUR_OPTIONS
            val nextIndex = (options.indexOf(current) + 1).let { if (it in options.indices) it else 0 }
            settings.setBackgroundResyncHours(options[nextIndex])
        }
    }

    fun setBackgroundResyncHours(hours: Int) {
        viewModelScope.launch { settings.setBackgroundResyncHours(hours) }
    }

    private val builtinGuide = tv.own.owntv.core.sync.BuiltinGuide(store, settings, epgSyncScheduler)

    val builtinStatus: StateFlow<tv.own.owntv.core.sync.BuiltinGuide.Status> = builtinGuide.status()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), tv.own.owntv.core.sync.BuiltinGuide.Status())

    val builtinSchedule: StateFlow<tv.own.owntv.core.sync.BuiltinGuide.Schedule> = builtinGuide.schedule()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), tv.own.owntv.core.sync.BuiltinGuide.Schedule.WEEKLY)

    fun cycleBuiltinSchedule() {
        viewModelScope.launch { builtinGuide.cycleSchedule() }
    }

    /** The three built-in feeds one by one: how many channels each supplies, and a refresh for each. */
    val builtinFeeds: StateFlow<List<tv.own.owntv.core.sync.BuiltinGuide.Feed>> = builtinGuide.feeds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun refreshBuiltinFeed(id: Long) {
        viewModelScope.launch { builtinGuide.refreshFeed(id) }
    }

    fun refreshBuiltin() {
        viewModelScope.launch { builtinGuide.refresh() }
    }

    /** Per-source EPG auto-refresh selection (Off / Startup / staleness threshold). */
    val autoRefresh: StateFlow<Map<Long, EpgRefresh>> = settings.epgAutoRefresh
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun setAutoRefresh(source: EpgSource, refresh: EpgRefresh) {
        viewModelScope.launch { settings.setEpgAutoRefresh(source.id, refresh) }
    }

    /** EPG sources whose own `<icon src>` logos replace the playlist's channel logos. */
    val useLogos: StateFlow<Set<Long>> = settings.epgUseLogos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun setUseLogos(source: EpgSource, enabled: Boolean) {
        viewModelScope.launch { settings.setEpgUseLogos(source.id, enabled) }
    }

    fun add(name: String, url: String, userAgent: String? = null, autoRefresh: EpgRefresh = EpgRefresh.OFF, useLogos: Boolean = false) {
        viewModelScope.launch {
            val source = store.add(name, url, userAgent)
            settings.setEpgAutoRefresh(source.id, autoRefresh)
            if (useLogos) settings.setEpgUseLogos(source.id, true)
            epgSyncScheduler.enqueueSync(source.id, "add")
        }
    }

    /**
     * Move [source] one place up or down the list: its guide priority. Live TV's cached now/next
     * came from the old order, so it is dropped; the Guide drops its rows itself the next time it
     * opens, because the ordered source ids it loaded from no longer match.
     */
    fun move(source: EpgSource, up: Boolean) {
        viewModelScope.launch {
            store.move(source.id, up)
            liveEpgReader.clearCache()
        }
    }

    fun resync(source: EpgSource) {
        viewModelScope.launch {
            val base = epgDao.countForSources(listOf(source.id))
            epgSyncScheduler.enqueueSync(source.id, "manual_resync", base)
        }
    }

    fun update(source: EpgSource, name: String, url: String, userAgent: String?) {
        viewModelScope.launch {
            val updated = source.copy(name = name.trim().ifBlank { source.name }, url = url.trim(), userAgent = userAgent?.trim()?.takeIf { it.isNotBlank() })
            store.update(updated)
            val base = epgDao.countForSources(listOf(updated.id))
            epgSyncScheduler.enqueueSync(updated.id, "update", base)
        }
    }

    /** Sources whose guide data is being deleted right now — the row shows a "Deleting…" status and
     *  hides its actions until the (potentially large) DELETE finishes. */
    private val _deletingIds = MutableStateFlow<Set<Long>>(emptySet())
    val deletingIds: StateFlow<Set<Long>> = _deletingIds.asStateFlow()

    fun delete(source: EpgSource) {
        if (source.id in _deletingIds.value) return
        viewModelScope.launch {
            epgSyncScheduler.cancelSync(source.id)
            _deletingIds.value = _deletingIds.value + source.id
            try {
                // NonCancellable + DB-clear-BEFORE-store-remove: a big EPG (100k+ programmes) can take a
                // while to delete. If the user leaves the screen mid-delete, finish anyway — otherwise the
                // source would already be gone from the list while its programmes were left orphaned with
                // nothing left to clean them up.
                withContext(NonCancellable) {
                    epgRepository.clear(source.id)
                    store.remove(source.id)
                }
            } finally {
                _deletingIds.value = _deletingIds.value - source.id
            }
        }
    }

    /** «Удалить всю загруженную телепрограмму» (owner 16.11). */
    fun clearAllGuides(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { epgRepository.clearAllGuides() }
            onDone()
        }
    }

    fun observeSync(sourceId: Long): Flow<EpgSyncState> = epgSyncScheduler.observeSync(sourceId)

    fun cancelSync(source: EpgSource) {
        epgSyncScheduler.cancelSync(source.id)
    }

    /** A source's status line: guide channels, stored programmes, and how many of the profile's
     *  channels advertise catch-up (the last is playlist-wide, shown so it's visible alongside the EPG). */
    suspend fun counts(id: Long): Triple<Int, Int, Int> {
        val channels = epgDao.countGuideChannels(listOf(id))
        val programmes = epgDao.countForSources(listOf(id))
        val pid = settings.activeProfileId.first()
        val playlistIds = if (pid < 0) emptyList() else sourceRepository.observeSources(pid).first().map { it.id }
        val catchup = if (playlistIds.isEmpty()) 0 else channelDao.countCatchup(playlistIds)
        return Triple(channels, programmes, catchup)
    }

    /** Playlists whose own EPG can pre-fill the add form (Xtream xmltv.php / M3U url-tvg). */
    suspend fun playlistEpgOptions(): List<PlaylistEpg> {
        val pid = settings.activeProfileId.first()
        if (pid < 0) return emptyList()
        return sourceRepository.observeSources(pid).first()
            // A comma-separated url-tvg names several feeds; offer each one on its own.
            .flatMap { src -> epgRepository.guideUrls(src).map { PlaylistEpg(src.name, it) } }

    }
}
