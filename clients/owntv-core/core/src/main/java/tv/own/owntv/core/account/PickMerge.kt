// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

/** What to do about one profile's chosen playlists (docs/SYNC_API.md §16); all ids are the account's record ids. */
internal object PickMerge {
    class Step(val link: Set<String> = emptySet(), val unlink: Set<String> = emptySet(), val push: Set<String>? = null, val agreed: String? = null)

    fun write(rev: Int, ids: Set<String>) = "$rev|${ids.sorted().joinToString(",")}"

    /**
     * [known]: other profiles' playlists present on this device, [here]: those tied to the profile now, [agreed]: what
     * was written last time ("rev|ids"). A playlist not on the device yet (still locked) is never taken for a removed one.
     */
    fun step(
        hasRecord: Boolean, rev: Int, wanted: Set<String>, known: Set<String>, here: Set<String>,
        agreed: String?, leftOut: Boolean, sharing: Boolean, homes: Int,
    ): Step {
        if (!hasRecord) {
            // First choice made here: something was taken out of a sharing profile, or one playlist was borrowed by hand.
            // Playlists from several profiles at once are the old mix-up, not a choice.
            val chosen = if (sharing) leftOut else here.isNotEmpty() && homes < 2
            return if (chosen) Step(push = here) else Step()
        }
        val oldRev = agreed?.substringBefore('|')?.toIntOrNull()
        val old = agreed?.substringAfter('|')?.split(',')?.filterTo(HashSet()) { it.isNotEmpty() }.orEmpty()
        val target = wanted intersect known
        if (oldRev != rev) return Step(link = target - here, unlink = here - target, agreed = write(rev, target))
        val arrived = target - old
        val now = here + arrived
        val base = (old intersect known) + arrived
        return Step(
            link = arrived - here,
            push = if (now != base) now + (wanted - known) else null,
            agreed = if (arrived.isNotEmpty()) write(rev, base) else null,
        )
    }
}
