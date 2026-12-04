// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.sync

import android.content.Context

/**
 * Who started the latest refresh of a playlist/portal: the person («вручную») or the app on its own
 * schedule («авто»). Owner 30.11 (п.144/156): the dates in the sync window say which. One small
 * preferences file, a flag per source id; nothing reads it but the stamps.
 */
object SyncTrigger {
    private const val FILE = "sync_trigger"

    fun mark(context: Context, sourceIds: Collection<Long>, manual: Boolean) {
        if (sourceIds.isEmpty()) return
        runCatching {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().apply {
                sourceIds.forEach { putBoolean(it.toString(), manual) }
            }.apply()
        }
    }

    /** True = by hand, false = automatic, null = not known (refreshed before this was recorded). */
    fun manualOf(context: Context, sourceId: Long): Boolean? = runCatching {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (p.contains(sourceId.toString())) p.getBoolean(sourceId.toString(), false) else null
    }.getOrNull()
}
