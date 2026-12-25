// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.mobile.ui.paging

import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey

/*
 * Owner 25.12 (п.312), crash «index 0 in ItemSnapshotList of size 0»: a filter («only with archive») or a sync can make
 * a paged list shorter between two frames. The grid is then measured once more with the old number of rows, and Paging
 * throws for a row that is gone. These two answer «not there» instead; the next frame has the right number.
 */

/** [itemKey] that survives a list which has just become shorter. */
fun <T : Any> LazyPagingItems<T>.steadyKey(key: (T) -> Any): (Int) -> Any {
    val usual = itemKey(key)
    return { index -> if (index in 0 until itemCount) usual(index) else "gone-$index" }
}

/** The item at [index] (and its page is asked for), or null when it is not loaded or no longer there. */
fun <T : Any> LazyPagingItems<T>.at(index: Int): T? = if (index in 0 until itemCount) get(index) else null
