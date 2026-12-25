// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.epg

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import org.koin.core.context.GlobalContext
import tv.own.owntv.core.customize.EpgMatchResolver
import tv.own.owntv.core.customize.SectionCustomizations
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.repository.EpgRepository
import tv.own.owntv.core.settings.SettingsRepository

/**
 * Whose guide is whose (owner 25.12, п.333: «плейлист = только его ЭПГ, Сталкер = только свои»).
 *
 * Programmes are looked up by guide id alone, and a portal's ids are its own channel numbers («5»), which many
 * playlists use as `tvg-id` too: one channel then showed the other's programme. The rows stay stored as they are;
 * this decides which of them a channel may show.
 *
 * - a portal's guide belongs to that portal only;
 * - a playlist's own guide (its `url-tvg`, its archive days) belongs to the playlists that name it;
 * - a feed the user added by hand serves every playlist, and a portal channel only by a real guide id;
 * - the app's reserve guide serves playlists, and a portal only when that is switched on for it;
 * - a channel linked by «Match EPG» may read any guide except another portal's.
 */
class GuideScope(
    private val portals: Set<Long>,
    /** Every playlist on the device: rows of an id not among them are old leftovers. */
    private val playlists: Set<Long>,
    /** Guide feed id → the portal it is the guide of. */
    private val portalOfFeed: Map<Long, Long>,
    /** Guide feed id → the playlists that name it as their own guide. */
    private val ownersOfFeed: Map<Long, Set<Long>>,
    private val builtin: Set<Long>,
    /** Portals the reserve guide is switched on for. */
    private val portalsWithReserve: Set<Long>,
) {
    fun allows(rowSourceId: Long, channelSourceId: Long, linked: Boolean, ownNumber: Boolean): Boolean {
        val portal = channelSourceId in portals
        ownerOf(rowSourceId)?.let { owner ->
            return owner == channelSourceId || (owner !in playlists && !portal) || (linked && owner !in portals)
        }
        portalOfFeed[rowSourceId]?.let { return it == channelSourceId }
        if (linked) return true
        ownersOfFeed[rowSourceId]?.let { return channelSourceId in it }
        if (rowSourceId in builtin) return !portal || channelSourceId in portalsWithReserve
        return !portal || !ownNumber
    }

    /** The rows of [rows] (one guide id) that [channel] may show. */
    fun of(channel: ChannelEntity, cust: SectionCustomizations?, rows: List<EpgProgrammeEntity>): List<EpgProgrammeEntity> =
        of(channel, linked = cust?.epgMatchResolver?.epgIdFor(channel) != null, rows)

    fun of(channel: ChannelEntity, linked: Boolean, rows: List<EpgProgrammeEntity>): List<EpgProgrammeEntity> {
        if (rows.isEmpty()) return rows
        val test = tester(channel, linked)
        return if (rows.all { test(it.sourceId) }) rows else rows.filter { test(it.sourceId) }
    }

    /** Whether [channel] may show a row of one guide; the answer per guide is worked out once. */
    fun tester(channel: ChannelEntity, linked: Boolean): (Long) -> Boolean {
        val number = isOwnNumber(channel)
        val known = HashMap<Long, Boolean>(4)
        return { id -> known.getOrPut(id) { allows(id, channel.sourceId, linked, number) } }
    }

    /** The playlist a store kept beside the feeds belongs to: its own rows, its archive days, its server guide. */
    private fun ownerOf(rowSourceId: Long): Long? = when {
        rowSourceId > 0 -> rowSourceId
        rowSourceId <= ServerGuidePlan.storeId(0) -> ServerGuidePlan.storeId(0) - rowSourceId
        rowSourceId <= ArchiveGuidePlan.storeId(0) -> ArchiveGuidePlan.storeId(0) - rowSourceId
        else -> null
    }

    companion object {
        /** Nothing known yet about the playlists: everything is shown, as before. */
        val OPEN = GuideScope(emptySet(), emptySet(), emptyMap(), emptyMap(), emptySet(), emptySet())

        /** The channel's guide id is just the portal's number for it, not an id a guide would know it by. */
        fun isOwnNumber(channel: ChannelEntity): Boolean =
            channel.remoteId != null && channel.epgChannelId?.trim().equals(channel.remoteId.trim(), ignoreCase = true)

        fun build(
            sources: List<Pair<Long, SourceType>>,
            feeds: List<EpgSource>,
            guideUrls: Map<Long, List<String>>,
            portalsWithReserve: Set<Long>,
        ): GuideScope {
            val portalOfFeed = HashMap<Long, Long>()
            val owners = HashMap<Long, Set<Long>>()
            for (feed in feeds) {
                if (feed.builtin) continue
                val portal = EpgRepository.stalkerSourceIdOf(feed.url)
                if (portal != null) { portalOfFeed[feed.id] = portal; continue }
                val url = feed.url.trim()
                val own = guideUrls.filterValues { list -> list.any { it.trim() == url } }.keys
                if (own.isNotEmpty()) owners[feed.id] = own.toSet()
            }
            return GuideScope(
                portals = sources.filter { it.second == SourceType.STALKER }.map { it.first }.toSet(),
                playlists = sources.map { it.first }.toSet(),
                portalOfFeed = portalOfFeed,
                ownersOfFeed = owners,
                builtin = feeds.filter { it.builtin }.map { it.id }.toSet(),
                portalsWithReserve = portalsWithReserve,
            )
        }

        suspend fun current(): GuideScope = GlobalContext.getOrNull()?.getOrNull<GuideScopes>()?.current() ?: OPEN
    }
}

/** The [GuideScope] of the playlists and guides as they are now; kept in memory, rebuilt when they change. */
class GuideScopes(sourceDao: SourceDao, store: EpgSourceStore, settings: SettingsRepository, repository: EpgRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val scopes: Flow<GuideScope> =
        combine(sourceDao.observeAll(), store.sources, settings.portalBuiltinEpgSources) { sources, feeds, reserve ->
            GuideScope.build(sources.map { it.id to it.type }, feeds, sources.associate { it.id to repository.guideUrls(it) }, reserve) to
                sources.map { it.id }.toSet()
        }
            // A guide link of a playlist that is still here never answers for another playlist's channel.
            .onEach { (_, ids) -> EpgMatchResolver.livePlaylists = ids }
            .map { it.first }
            .shareIn(scope, SharingStarted.Eagerly, replay = 1)

    suspend fun current(): GuideScope = scopes.first()
}
