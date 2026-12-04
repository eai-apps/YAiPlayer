// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.sync

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Owner 17.11: «если у меня в профиле 20 подпрофилей и все 20 начнут обновляться одновременно — это положит
 * всё». Channel/film loads and guide loads take turns: one at a time for the whole app, the rest wait in line.
 * Only the workers' own runs pass through here (never a call that waits on another worker), so it cannot
 * deadlock.
 */
object SyncGate {
    private const val PERMITS = 1
    private val heavy = Semaphore(PERMITS)
    private val portalGuide = Semaphore(PERMITS)

    suspend fun <T> heavy(block: suspend () -> T): T = heavy.withPermit { block() }

    /**
     * A portal's guide is a small JSON load, a playlist's guide is a big XML parse. Each profile has its own
     * guide, so a portal profile's refresh must not sit in the line behind a playlist profile's XML (and the
     * other way round) — owner 30.11. Portal guides take turns among themselves; the rest stays as it was.
     */
    suspend fun <T> portalGuide(block: suspend () -> T): T = portalGuide.withPermit { block() }
}
