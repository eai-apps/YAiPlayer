package tv.own.owntv.core.player

/**
 * Playback defaults the settings store has to know before any engine exists.
 *
 * The engine that acts on them lives in the player, but the value a fresh install starts from is
 * part of the persisted setting, so it is declared here and referenced from the engine — never the
 * other way round, and never copied.
 */
object PlaybackDefaults {
    /** Settings → "Give up on a channel after", in seconds. Owner 6.12: a channel on the operator's panel can be
     *  gone for 30-40 s while the panel restarts, and a 30 s budget made the player give up just before it
     *  came back («Повторить» by hand). Two minutes covers that; a channel that answers with a format error
     *  still moves on at once, only an unanswering server is waited for (see LiveTuneController.advance). */
    const val LIVE_TUNE_BUDGET_SECS = 120
}
