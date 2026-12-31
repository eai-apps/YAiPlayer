package tv.own.owntv.core.model

import androidx.compose.runtime.Immutable

import org.json.JSONArray
import org.json.JSONObject

enum class HomeRow {
    TRENDING,
    HERO,

    /** On Air Now: currently broadcasting programmes across genres with from-start catchup. */
    NOW_ON_AIR,

    /** Sports Hub: followed matches, drawn only while one is live or kicks off within the hour. */
    LIVE_SPORTS,
    RECENT_CHANNELS,
    FAVORITE_CHANNELS,

    /** Owner 16.11: channels the provider added this week (the «Последние добавленные» category). */
    NEW_CHANNELS,

    /** One rail per channel category (News, Cinema, Sport …), in the playlist's own order. */
    LIVE_CATEGORIES,

    /** The first channels of the active playlists, in provider order. */
    ALL_CHANNELS,
    FAVORITE_MOVIES,
    FAVORITE_SERIES,
    CONTINUE_MOVIES,
    CONTINUE_SERIES,

    /** Films most recently added to the playlists. */
    RECENT_MOVIES;

    val implemented: Boolean get() = true
}

enum class HomeLiveRowMode {
    CARDS,
    ON_NOW;

    fun toggled(): HomeLiveRowMode = when (this) {
        CARDS -> ON_NOW
        ON_NOW -> CARDS
    }
}

/**
 * How the Trending row is drawn: the full card with the artwork, badges and reasons, or the plain
 * strip of posters. [HERO] is the default, so nothing changes for anyone who never opens the setting.
 */
enum class HomeTrendingStyle {
    HERO,
    POSTERS,
}

/**
 * Owner 18.12 (п.233): what pressing a category tile on Home does. [OPEN_LIVE] jumps to Channels with that
 * category on (what it did until now); [EXPAND_HERE] opens the category's channels under the tiles, on Home.
 */
enum class HomeCategoryTap {
    OPEN_LIVE,
    EXPAND_HERE,
}

enum class HeroKind {
    LIVE, MOVIES, SERIES,
}

@Immutable
data class HomeConfig(
    val order: List<HomeRow> = HomeRow.entries.toList(),
    // Owner 17.11: «Сейчас в тренде» is off until turned on in Settings → Home screen.
    // Owner 14.12 (п.221): Home keeps «Продолжить просмотр» and the category tiles — «Сейчас в эфире» and «Все каналы» are off.
    // Owner 18.12 (п.234): «Избранные каналы» also leaves Home (the Favourites tab has them).
    val hidden: Set<HomeRow> = setOf(
        HomeRow.RECENT_CHANNELS, HomeRow.TRENDING, HomeRow.NOW_ON_AIR, HomeRow.ALL_CHANNELS, HomeRow.FAVORITE_CHANNELS,
    ),
    val heroIncludeLive: Boolean = true,
    val heroIncludeMovies: Boolean = true,
    val heroIncludeSeries: Boolean = true,
    val recentLiveMode: HomeLiveRowMode = HomeLiveRowMode.CARDS,
    val favoriteLiveMode: HomeLiveRowMode = HomeLiveRowMode.ON_NOW,
    val trendingStyle: HomeTrendingStyle = HomeTrendingStyle.HERO,
    val categoryTap: HomeCategoryTap = HomeCategoryTap.OPEN_LIVE,
) {
    val visibleOrder: List<HomeRow>
        get() = buildList {
            // Trending is a fixed, optional Home feature rather than a reorderable content row.
            // When enabled it always owns the top position, regardless of any previously saved order.
            if (HomeRow.TRENDING !in hidden) add(HomeRow.TRENDING)
            addAll(order.filter { it != HomeRow.TRENDING && it.implemented && it !in hidden })
        }

    val settingsRows: List<HomeRow>
        get() = order.filter { it != HomeRow.TRENDING && it.implemented }

    fun toJson(): JSONObject = JSONObject().apply {
        put("order", JSONArray(order.map { it.name }))
        put("hidden", JSONArray(hidden.map { it.name }))
        put("heroLive", heroIncludeLive)
        put("heroMovies", heroIncludeMovies)
        put("heroSeries", heroIncludeSeries)
        put("recentLiveMode", recentLiveMode.name)
        put("favoriteLiveMode", favoriteLiveMode.name)
        put("trendingStyle", trendingStyle.name)
        put("categoryTap", categoryTap.name)
        put("v", CONFIG_VERSION)
    }

    companion object {
        private const val CONFIG_VERSION = 3

        fun fromJson(raw: String?): HomeConfig {
            if (raw.isNullOrBlank()) return HomeConfig()
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return HomeConfig()
            val storedOrder = obj.optJSONArray("order").toHomeRows()
            var hidden = if (obj.has("hidden")) obj.optJSONArray("hidden").toHomeRows().toSet()
                else HomeConfig().hidden
            // Owner 14.12 (п.221): once, for a config saved before version 2, hide the two rows he asked to remove.
            // They can be turned back on in Settings → Home screen; the version is written on the next save.
            val savedVersion = obj.optInt("v", 1)
            if (savedVersion < 2) hidden = hidden + setOf(HomeRow.NOW_ON_AIR, HomeRow.ALL_CHANNELS)
            // Owner 18.12 (п.234): once, for a config saved before version 3, hide «Избранные каналы» too.
            if (savedVersion < 3) hidden = hidden + HomeRow.FAVORITE_CHANNELS
            return HomeConfig(
                order = mergeOrder(storedOrder),
                hidden = hidden,
                heroIncludeLive = readBool(obj, "heroLive", "heroIncludeLive", default = true),
                heroIncludeMovies = readBool(obj, "heroMovies", "heroIncludeMovies", default = true),
                heroIncludeSeries = readBool(obj, "heroSeries", "heroIncludeSeries", default = true),
                recentLiveMode = readLiveMode(obj, "recentLiveMode", HomeLiveRowMode.CARDS),
                favoriteLiveMode = readLiveMode(obj, "favoriteLiveMode", HomeLiveRowMode.ON_NOW),
                // Absent in every config written before the setting existed, and in every backup
                // taken then — those all read as the hero, which is what they were showing.
                trendingStyle = runCatching { HomeTrendingStyle.valueOf(obj.optString("trendingStyle")) }
                    .getOrDefault(HomeTrendingStyle.HERO),
                categoryTap = runCatching { HomeCategoryTap.valueOf(obj.optString("categoryTap")) }
                    .getOrDefault(HomeCategoryTap.OPEN_LIVE),
            )
        }

        private fun readBool(obj: JSONObject, primary: String, fallback: String, default: Boolean): Boolean =
            when {
                obj.has(primary) -> obj.optBoolean(primary, default)
                obj.has(fallback) -> obj.optBoolean(fallback, default)
                else -> default
            }

        private fun readLiveMode(obj: JSONObject, key: String, default: HomeLiveRowMode): HomeLiveRowMode =
            runCatching { HomeLiveRowMode.valueOf(obj.optString(key)) }.getOrDefault(default)
    }
}

fun mergeOrder(stored: List<HomeRow>): List<HomeRow> {
    val result = LinkedHashSet<HomeRow>()
    stored.forEach { result += it }
    HomeRow.entries.forEachIndexed { index, row ->
        if (row !in result) {
            val current = result.toMutableList()
            current.add(index.coerceAtMost(current.size), row)
            result.clear()
            result += current
        }
    }
    return result.toList()
}

private fun JSONArray?.toHomeRows(): List<HomeRow> {
    if (this == null) return emptyList()
    val out = ArrayList<HomeRow>(length())
    for (i in 0 until length()) {
        val row = runCatching { HomeRow.valueOf(optString(i)) }.getOrNull() ?: continue
        if (row !in out) out += row
    }
    return out
}
