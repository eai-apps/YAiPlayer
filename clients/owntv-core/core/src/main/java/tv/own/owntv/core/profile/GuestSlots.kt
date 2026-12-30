// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.profile

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.context.GlobalContext
import tv.own.owntv.core.database.OwnTVDatabase
import tv.own.owntv.core.database.dao.ProfileDao
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.core.database.entity.ProfileSourceCrossRef
import tv.own.owntv.core.settings.SettingsRepository

/**
 * Owner 30.12 (п.445): a profile is one source, the guest too. Two playlists in one guest were shown
 * mixed together, so each further one gets a guest of its own — «Guest 1», «Guest 2», … — up to
 * [GuestPolicy.MAX_GUESTS]. Guests stay on this device like the first one.
 */
object GuestSlots {
    private val lock = Mutex()

    @Volatile
    private var handed: Pair<Long, Long>? = null

    /** The app is about to go from guest [from] to guest [to] by itself: the profile gate must not ask again. */
    fun handOver(from: Long, to: Long) {
        handed = from to to
    }

    /** True once for the change announced by [handOver]. */
    fun takeHandOver(from: Long, to: Long): Boolean {
        if (handed != from to to) return false
        handed = null
        return true
    }

    /** The guest profiles that exist, the first one first. */
    suspend fun ids(profiles: ProfileDao, settings: SettingsRepository): List<Long> {
        val (there, gone) = settings.guestProfileIds.first().partition { profiles.getById(it) != null }
        gone.forEach { settings.removeGuestProfileId(it) }
        return there
    }

    /**
     * The profile a new source belongs to when [current] is the one it was asked for: [current] itself
     * unless it is a guest that already has a source. With every guest taken it stays [current].
     */
    suspend fun targetFor(profiles: ProfileDao, sources: SourceDao, settings: SettingsRepository, current: Long): Long =
        lock.withLock { freeSlot(profiles, sources, settings, current) }

    private suspend fun freeSlot(profiles: ProfileDao, sources: SourceDao, settings: SettingsRepository, current: Long): Long {
        val guests = ids(profiles, settings)
        if (current !in guests || sources.sourceIdsForProfile(current).isEmpty()) return current
        guests.firstOrNull { sources.sourceIdsForProfile(it).isEmpty() }?.let { return it }
        if (guests.size >= GuestPolicy.MAX_GUESTS) return current
        val first = profiles.getById(guests.first()) ?: return current
        val base = first.name.replace(NUMBER, "")
        if (first.name == base) profiles.update(first.copy(name = "$base 1"))
        val taken = guests.mapNotNull { profiles.getById(it)?.name }.toSet() + "$base 1"
        val name = (2..GuestPolicy.MAX_GUESTS + 1).map { "$base $it" }.first { it !in taken }
        val id = profiles.insert(ProfileEntity(name = name, avatarColor = 0, avatarId = 0))
        settings.addGuestProfileId(id)
        return id
    }

    /** Removes a guest made for an add that did not succeed. The first guest is never removed. */
    suspend fun dropIfEmpty(profiles: ProfileDao, sources: SourceDao, settings: SettingsRepository, id: Long) = lock.withLock {
        if (id == settings.guestProfileId.first() || id !in ids(profiles, settings)) return@withLock
        if (sources.sourceIdsForProfile(id).isNotEmpty()) return@withLock
        profiles.getById(id)?.let { profiles.delete(it) }
        settings.removeGuestProfileId(id)
    }

    /** Guests that hold several sources (made before this rule) are taken apart, one source to a guest. */
    suspend fun separate(profiles: ProfileDao, sources: SourceDao, settings: SettingsRepository) = lock.withLock {
        for (guest in ids(profiles, settings)) {
            for (sourceId in sources.sourceIdsForProfile(guest).sorted().drop(1)) {
                val target = freeSlot(profiles, sources, settings, guest)
                if (target == guest) return@withLock
                sources.link(ProfileSourceCrossRef(profileId = target, sourceId = sourceId))
                moveUserData(guest, target, sourceId)
                sources.unlink(guest, sourceId)
            }
        }
    }

    /** [separate] with the app's own database; safe to call on every start, it does nothing when in order. */
    suspend fun separate() {
        val koin = GlobalContext.getOrNull() ?: return
        separate(koin.get(), koin.get(), koin.get())
    }

    /** Favourites, history, resume positions and own order of [source]'s content follow it to [to]. */
    private suspend fun moveUserData(from: Long, to: Long, source: Long) {
        val db = GlobalContext.getOrNull()?.getOrNull<OwnTVDatabase>() ?: return
        val ofSource = "((mediaType = 'LIVE' AND itemId IN (SELECT id FROM channels WHERE sourceId = ?3)) OR " +
            "(mediaType = 'MOVIE' AND itemId IN (SELECT id FROM movies WHERE sourceId = ?3)) OR " +
            "(mediaType = 'SERIES' AND itemId IN (SELECT id FROM series WHERE sourceId = ?3)) OR " +
            "(mediaType = 'EPISODE' AND itemId IN (SELECT e.id FROM episodes e JOIN series s ON s.id = e.seriesId WHERE s.sourceId = ?3)))"
        val statements = listOf("favorites", "watch_history", "playback_progress", "content_order", "custom_category_members")
            .map { "UPDATE OR IGNORE $it SET profileId = ?2 WHERE profileId = ?1 AND $ofSource" } +
            "UPDATE OR IGNORE playback_prefs SET profileId = ?2 WHERE profileId = ?1 AND sourceId = ?3"
        db.useWriterConnection { connection ->
            connection.immediateTransaction {
                for (sql in statements) usePrepared(sql) { statement ->
                    statement.bindLong(1, from)
                    statement.bindLong(2, to)
                    statement.bindLong(3, source)
                    statement.step()
                }
            }
        }
    }

    private val NUMBER = Regex("""\s+\d+$""")
}
