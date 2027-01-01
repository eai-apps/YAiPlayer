// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

/** Which account records a removal on this device speaks for (п.502); see [AccountService.userRemovesSource]. */
object UserRemovals {
    /** Every place where the person removes a playlist calls this before the row is deleted. */
    fun note(localId: Long) {
        runCatching { account()?.userRemovesSource(localId) }
    }

    /** The playlist is the account's: removing it removes it on every device, and the question says so. */
    fun isInAccount(localId: Long): Boolean = runCatching { account()?.isAccountSource(localId) }.getOrNull() == true

    private fun account(): AccountService? = org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<AccountService>()

    /** Records tied to the local playlist [localId]; one never sent (rev 0) has nothing to remove on the server. */
    fun recordsOf(links: Map<String, AccountStore.SourceLink>, localId: Long): Set<String> =
        links.filterValues { it.localId == localId && it.rev > 0 }.keys

    /** A removal is done with once its record is no longer linked: the server accepted it or deleted it itself. */
    fun stillPending(removed: Set<String>, links: Map<String, AccountStore.SourceLink>): Set<String> =
        removed.filterTo(HashSet()) { it in links }
}
