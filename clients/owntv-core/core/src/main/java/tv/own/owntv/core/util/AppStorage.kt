// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.util

import android.content.Context
import android.text.format.Formatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owner 9.12 (п.184): «сколько места занимает приложение» — shown in Settings › Profile with «Очистить телепрограмму».
 * Counts what the app keeps on the device (database, downloaded guide, pictures, cache), not the app's own code.
 */
object AppStorage {
    suspend fun usedBytes(context: Context): Long = withContext(Dispatchers.IO) {
        val roots = listOfNotNull(context.dataDir, context.externalCacheDir, context.getExternalFilesDir(null))
        roots.sumOf { runCatching { sizeOf(it) }.getOrDefault(0L) }
    }

    fun format(context: Context, bytes: Long): String = Formatter.formatFileSize(context, bytes)

    private fun sizeOf(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { sizeOf(it) } ?: 0L
    }
}
