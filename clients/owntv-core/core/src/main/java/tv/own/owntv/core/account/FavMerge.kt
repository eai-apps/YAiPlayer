// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

/** Which agreed favorites this device does not hold (п.381). */
object FavMerge {
    fun <T> missing(local: List<T>, agreed: List<T>, key: (T) -> String): List<T> {
        val here = local.mapTo(HashSet(), key)
        return agreed.filter { key(it) !in here }
    }
}
