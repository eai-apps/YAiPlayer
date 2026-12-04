// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveOutageSpentTest {
    private val t0 = 1_000_000L

    @Test fun refusedConnectionsDoNotGiveUpAfterSixQuickAttempts() {
        // Six attempts 3.5 s apart = ~21 s: the panel restart case, must keep trying.
        assertFalse(OwnTVPlayer.liveOutageSpent(6, t0, t0 + 21_000L))
    }

    @Test fun givesUpAfterTwoMinutes() {
        assertTrue(OwnTVPlayer.liveOutageSpent(6, t0, t0 + OwnTVPlayer.LIVE_OUTAGE_GIVE_UP_MS))
    }

    @Test fun fewAttemptsKeepGoing() {
        assertFalse(OwnTVPlayer.liveOutageSpent(2, t0, t0 + 5 * 60_000L))
    }

    @Test fun runawayGuardStopsAtTheHardCap() {
        assertTrue(OwnTVPlayer.liveOutageSpent(OwnTVPlayer.MAX_LIVE_RECONNECTS_HARD, t0, t0 + 1_000L))
    }
}
