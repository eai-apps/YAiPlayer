// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.sync

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Owner 27.12 (п.377): a guide loads only while what uses it is open. Leaving the playlist or the profile, or
 * putting the app away, stops the load; it is remembered and starts again on coming back.
 */
object GuideHold {
    /** An activity of the app is on screen. False in a process WorkManager started by itself. */
    val foreground = MutableStateFlow(false)

    /** «Кто смотрит?» is on screen: no profile is open. */
    val gate = MutableStateFlow(false)

    /** A moment away (a system window, a quick look at Home) does not throw the download away. */
    private const val GRACE_MS = 10_000L
    private const val PREFS = "guide_hold"
    private const val KEY = "held"

    /** A load the person asked for starts for any playlist; one the app started, only for the open one. */
    fun mayStart(manual: Boolean, foreground: Boolean, gate: Boolean, open: Boolean): Boolean =
        foreground && (manual || (!gate && open))

    fun isManual(reason: String): Boolean = reason.startsWith("manual") || reason == "add" || reason == "update"

    fun remember(context: Context, sourceId: Long, reason: String) = edit(context) { set ->
        set.removeAll { it.startsWith("$sourceId|") }
        set.add("$sourceId|$reason")
    }

    fun forget(context: Context, sourceId: Long) = edit(context) { set -> set.removeAll { it.startsWith("$sourceId|") } }

    fun held(context: Context): List<Pair<Long, String>> =
        prefs(context).getStringSet(KEY, emptySet()).orEmpty().mapNotNull { entry ->
            entry.substringBefore('|').toLongOrNull()?.let { it to entry.substringAfter('|') }
        }

    /**
     * Runs [load] and stops it once something in [left] changes and [stillOpen] says no for [GRACE_MS].
     * Returns null when it was stopped that way.
     */
    suspend fun <T : Any> runWhileOpen(
        profile: Flow<Long>,
        playlist: Flow<Long>,
        stillOpen: suspend () -> Boolean,
        load: suspend () -> T,
    ): T? = coroutineScope {
        var stopped = false
        val running = async { load() }
        val watcher = launch {
            combine(foreground, gate, profile, playlist) { f, g, p, s -> listOf<Any>(f, g, p, s) }
                .distinctUntilChanged()
                .drop(1)
                .collectLatest {
                    if (foreground.value && !gate.value && stillOpen()) return@collectLatest
                    delay(GRACE_MS)
                    stopped = true
                    running.cancel()
                }
        }
        try {
            running.await()
        } catch (c: CancellationException) {
            if (stopped) null else throw c
        } finally {
            watcher.cancel()
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    private fun edit(context: Context, change: (MutableSet<String>) -> Unit) {
        val set = prefs(context).getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        change(set)
        prefs(context).edit().putStringSet(KEY, set).apply()
    }
}
