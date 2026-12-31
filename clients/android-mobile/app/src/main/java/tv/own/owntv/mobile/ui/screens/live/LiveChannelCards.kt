// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.mobile.ui.screens.live

import androidx.annotation.StringRes
import app.yai.shells.vizo.VizoChannelView
import tv.own.owntv.core.R as CoreR

/** Owner 13.12 (п.195/199, phone parity): the channel list as a list, tiles, a grid or posters in the Vizo theme. */
internal enum class LiveViewMode(val key: String, @StringRes val label: Int, val page: VizoChannelView?) {
    LIST("list", CoreR.string.live_view_list, null),
    TILE("tile", CoreR.string.live_view_tile, VizoChannelView.TILE),
    GRID("grid", CoreR.string.live_view_grid, VizoChannelView.GRID),
    POSTER("poster", CoreR.string.live_view_poster, VizoChannelView.POSTER),
    ;

    companion object {
        fun of(key: String?): LiveViewMode = entries.firstOrNull { it.key == key } ?: LIST
    }
}
