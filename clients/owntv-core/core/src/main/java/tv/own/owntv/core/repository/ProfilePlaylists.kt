// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.repository

import org.koin.core.context.GlobalContext
import tv.own.owntv.core.account.AccountService
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.database.entity.ProfileSourceCrossRef
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.epg.BuiltinGuideMatcher

/** The one playlist chosen in the profile, or all of its own when none is ([SourceDao] order kept). */
fun List<SourceEntity>.chosenOnly(defaultSourceId: Long): List<SourceEntity> =
    if (defaultSourceId > 0 && any { it.id == defaultSourceId }) filter { it.id == defaultSourceId } else this

/**
 * Which playlists a profile has (owner 24.12, п.262: one tap on «Плейлисты других профилей» tied every playlist of the
 * device to the open profile, with no question and no way back).
 */
object ProfilePlaylists {
    suspend fun addAll(dao: SourceDao, profileId: Long) {
        if (profileId < 0) return
        dao.allSourceIds().forEach { dao.link(ProfileSourceCrossRef(profileId = profileId, sourceId = it)) }
        changed()
    }

    /** Playlists of [profileId] another profile has too: only these can leave it without being lost. */
    suspend fun sharedWithOthers(dao: SourceDao, profileId: Long): Set<Long> {
        val links = dao.allLinks()
        val elsewhere = links.filter { it.profileId != profileId }.map { it.sourceId }.toSet()
        return links.filter { it.profileId == profileId && it.sourceId in elsewhere }.map { it.sourceId }.toSet()
    }

    suspend fun remove(dao: SourceDao, profileId: Long, sourceId: Long) = remove(dao, profileId, setOf(sourceId))

    /** [keepId] stays; the profile's other playlists leave it, except those no other profile has. */
    suspend fun keepOnly(dao: SourceDao, profileId: Long, keepId: Long) =
        remove(dao, profileId, sharedWithOthers(dao, profileId) - keepId)

    private suspend fun remove(dao: SourceDao, profileId: Long, ids: Set<Long>) {
        val gone = ids intersect sharedWithOthers(dao, profileId)
        if (gone.isEmpty()) return
        // First remembered, so the account's sharing does not bring them back.
        runCatching { GlobalContext.getOrNull()?.getOrNull<AccountService>()?.leaveOut(profileId, gone) }
        gone.forEach { dao.unlink(profileId, it) }
        changed()
    }

    internal suspend fun changed() {
        runCatching { GlobalContext.get().get<BuiltinGuideMatcher>().syncProfiles() }
    }

    /**
     * Account profiles mixed by that tap: a playlist's home is the profile the account keeps it in. Playlists from two
     * or more OTHER profiles beside the profile's own are the mark of the tap; one picked by hand is left alone.
     * [homes]: playlist → its home profile, for the playlists now tied to [profile].
     */
    fun mixedIn(profile: String, homes: Map<Long, String>): Set<Long> {
        val foreign = homes.filterValues { it != profile }
        return if (foreign.size < homes.size && foreign.values.toSet().size >= 2) foreign.keys else emptySet()
    }
}
