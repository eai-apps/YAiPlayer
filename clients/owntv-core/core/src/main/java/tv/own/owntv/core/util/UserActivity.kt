// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.util

import kotlinx.coroutines.delay

/**
 * When the person last pressed the remote or touched the screen. Owner 25.12 (п.336): the guide's writes step aside
 * while someone is pressing buttons, so the lists answer first and the guide goes on in the pauses.
 */
object UserActivity {
    private const val QUIET_MS = 700L
    private const val STEP_MS = 100L

    /** One portion of the guide never waits longer than this, so it still gets loaded under constant pressing. */
    private const val MAX_WAIT_MS = 3_000L

    @Volatile private var lastNs = 0L

    fun touched() { lastNs = System.nanoTime() }

    internal fun waitMs(sinceTouchMs: Long, waitedMs: Long): Long =
        if (sinceTouchMs >= QUIET_MS || waitedMs >= MAX_WAIT_MS) 0L else STEP_MS

    suspend fun awaitQuiet() {
        if (lastNs == 0L) return
        var waited = 0L
        while (true) {
            val step = waitMs((System.nanoTime() - lastNs) / 1_000_000, waited)
            if (step == 0L) return
            delay(step)
            waited += step
        }
    }
}
