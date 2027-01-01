// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import org.koin.core.context.GlobalContext
import tv.own.owntv.core.database.dao.ProfileDao
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.profile.GuestSlots
import tv.own.owntv.core.profile.ProfileManager
import tv.own.owntv.core.settings.SettingsRepository

/** Which account records a removal on this device speaks for (п.502); see [AccountService.userRemovesSource]. */
object UserRemovals {
    /**
     * Every place where the person removes a playlist goes through here; [delete] removes the row. The
     * removal is remembered for the account (п.502), and the sub-profile that held the playlist goes with
     * it (п.507). The main profile and the first guest stay.
     */
    suspend fun remove(localId: Long, delete: suspend () -> Unit) {
        runCatching { account()?.userRemovesSource(localId) }
        val home = runCatching { homeOf(localId) }.getOrNull()
        delete()
        if (home != null) runCatching { dropProfile(home) }
    }

    private suspend fun homeOf(localId: Long): Long? {
        account()?.homeProfileOf(localId)?.let { return it }
        val sources = GlobalContext.getOrNull()?.getOrNull<SourceDao>() ?: return null
        return sources.allLinks().filter { it.sourceId == localId }.map { it.profileId }.singleOrNull()
    }

    private suspend fun dropProfile(id: Long) {
        val koin = GlobalContext.getOrNull() ?: return
        val sources = koin.get<SourceDao>()
        val account = account()
        val own = account?.hasOwnSource(id) ?: sources.sourceIdsForProfile(id).isNotEmpty()
        if (own) return
        if (account?.queueEmptiedProfile(id) == true) return
        val profiles = koin.get<ProfileDao>()
        val settings = koin.get<SettingsRepository>()
        val guests = GuestSlots.ids(profiles, settings)
        val keep = if (id in guests) id == guests.first() else id == profiles.getAllOnce().firstOrNull()?.id
        if (keep) return
        val profile = profiles.getById(id) ?: return
        koin.get<ProfileManager>().delete(profile)
        if (id in guests) settings.removeGuestProfileId(id)
    }

    /** The playlist is the account's: removing it removes it on every device, and the question says so. */
    fun isInAccount(localId: Long): Boolean = runCatching { account()?.isAccountSource(localId) }.getOrNull() == true

    private fun account(): AccountService? = GlobalContext.getOrNull()?.getOrNull<AccountService>()

    /** Records tied to the local playlist [localId]; one never sent (rev 0) has nothing to remove on the server. */
    fun recordsOf(links: Map<String, AccountStore.SourceLink>, localId: Long): Set<String> =
        links.filterValues { it.localId == localId && it.rev > 0 }.keys

    /** A removal is done with once its record is no longer linked: the server accepted it or deleted it itself. */
    fun stillPending(removed: Set<String>, links: Map<String, AccountStore.SourceLink>): Set<String> =
        removed.filterTo(HashSet()) { it in links }
}
