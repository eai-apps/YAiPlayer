// miptv (operator edition). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.core.mip

import android.content.Context
import androidx.annotation.StringRes
import tv.own.owntv.core.CoreBuildInfo
import tv.own.owntv.core.R

/** When the portal's films and series refresh by themselves (owner 1.01): every day, once a week or by hand only. */
enum class MipLibraryMode(@StringRes val label: Int) {
    DAILY(R.string.mip_library_daily),
    WEEKLY(R.string.mip_library_weekly),
    MANUAL(R.string.mip_library_manual),
}

object MipLibrary {
    private const val PREFS = "mip_library"
    private const val MODE = "mode"

    /** Half a day short of a week: the morning refresh a week later is not missed by a few hours. */
    private const val WEEK_MS = 13L * 12 * 60 * 60 * 1000

    fun mode(context: Context): MipLibraryMode {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(MODE, null)
        return MipLibraryMode.entries.firstOrNull { it.name == name } ?: MipLibraryMode.DAILY
    }

    fun set(context: Context, mode: MipLibraryMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(MODE, mode.name).apply()
    }

    /** The films and series go with an automatic refresh now. A portal never loaded yet always gets everything. */
    fun due(mode: MipLibraryMode, lastFullAt: Long?, nowMs: Long): Boolean = lastFullAt == null || when (mode) {
        MipLibraryMode.DAILY -> true
        MipLibraryMode.WEEKLY -> nowMs - lastFullAt !in 0 until WEEK_MS
        MipLibraryMode.MANUAL -> false
    }

    /** An automatic refresh of the portal takes the channels alone. Always false outside miptv. */
    fun channelsOnly(context: Context, portal: Boolean, lastFullAt: Long?, nowMs: Long): Boolean =
        CoreBuildInfo.operatorEdition && portal && !due(mode(context), lastFullAt, nowMs)

    /** When the portal's channels last refreshed on their own: such a pass does not move the source's own stamp. */
    fun channelsAt(context: Context, sourceId: Long): Long =
        context.getSharedPreferences("mip_switch_on", Context.MODE_PRIVATE).getLong("live_$sourceId", 0L)

    fun markChannels(context: Context, sourceId: Long, nowMs: Long) {
        context.getSharedPreferences("mip_switch_on", Context.MODE_PRIVATE).edit().putLong("live_$sourceId", nowMs).apply()
    }
}
