// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

/** Playlist edits made in the cabinet (п.385, п.386): what the device's own settings become. */
object EditMerge {
    /**
     * [here] with what the cabinet hides now added, and what it hid before and no longer does taken out.
     * What the person hid on this device himself is left as it is.
     */
    fun hidden(here: Set<String>, before: Set<String>, now: Set<String>): Set<String> = here - (before - now) + now

    /** The same for saved positions: the cabinet's order replaces the one it had set earlier. */
    fun positions(here: Map<String, Int>, before: List<String>, now: List<String>): Map<String, Int> =
        here - before.toSet() + now.withIndex().associate { (i, k) -> k to i }
}
