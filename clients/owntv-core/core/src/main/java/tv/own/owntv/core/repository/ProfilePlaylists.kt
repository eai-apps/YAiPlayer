// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import tv.own.owntv.core.account.AccountService
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.database.entity.ProfileSourceCrossRef
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.epg.BuiltinGuideMatcher
import tv.own.owntv.core.profile.GuestSlots
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.settings.SettingsRepository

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
        // The profile goes on showing what it showed: the added playlists are there to switch to, not mixed in (п.332).
        GlobalContext.getOrNull()?.getOrNull<SettingsRepository>()?.let { settings ->
            val own = dao.observeForProfile(profileId).first()
            if (own.isNotEmpty() && own.none { it.id == settings.defaultSourceId.first() }) settings.setDefaultSource(own.first().id)
        }
        val koin = GlobalContext.getOrNull()
        val settings = koin?.getOrNull<SettingsRepository>()
        if (settings != null && profileId in settings.guestProfileIds.first()) {
            // A guest holds one source (п.445): each of the others goes to a guest of its own.
            val profiles = koin!!.get<tv.own.owntv.core.database.dao.ProfileDao>()
            val held = GuestSlots.ids(profiles, settings).flatMap { dao.sourceIdsForProfile(it) }.toSet()
            for (id in dao.allSourceIds().filter { it !in held }) {
                val target = GuestSlots.targetFor(profiles, dao, settings, profileId)
                if (target == profileId && dao.sourceIdsForProfile(profileId).isNotEmpty()) break
                dao.link(ProfileSourceCrossRef(profileId = target, sourceId = id))
            }
        } else {
            dao.allSourceIds().forEach { dao.link(ProfileSourceCrossRef(profileId = profileId, sourceId = it)) }
        }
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

    /**
     * Owner 25.12 (п.332): «плейлист — только его каналы, Сталкер — только свои». A profile with a portal and a playlist
     * showed both in one list whenever no playlist was chosen in it: at first, and after another profile's choice. Such
     * a profile now opens on one of them, the last one shown there or the first. «All playlists» picked by hand stays.
     */
    fun keepApart(scope: CoroutineScope, settings: SettingsRepository, dao: SourceDao) {
        scope.launch {
            runCatching { settings.forgetOldAllPlaylistsOnce() }
            settings.activeProfileId.collectLatest { profile ->
                if (profile < 0) return@collectLatest
                combine(dao.observeForProfile(profile), settings.chosenSourceId) { own, chosen -> own to chosen }
                    .distinctUntilChanged()
                    .collect { (own, chosen) ->
                        runCatching {
                            if (chosen != null && own.any { it.id == chosen }) settings.rememberSourceOf(profile, chosen)
                            else toShow(own.map { it.id to it.type }, chosen, settings.lastSourceOf(profile))?.let { settings.setDefaultSource(it) }
                        }
                    }
            }
        }
    }

    /** Which playlist a profile without a choice of its own opens on; null = leave it as it is. */
    internal fun toShow(own: List<Pair<Long, SourceType>>, chosen: Long?, last: Long?): Long? {
        if (chosen != null && (chosen <= 0 || own.any { it.first == chosen })) return null
        if (own.none { it.second == SourceType.STALKER } || own.all { it.second == SourceType.STALKER }) return null
        return last?.takeIf { id -> own.any { it.first == id } } ?: own.first().first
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
