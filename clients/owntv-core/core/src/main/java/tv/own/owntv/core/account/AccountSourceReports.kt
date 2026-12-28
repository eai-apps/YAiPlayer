// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.context.GlobalContext
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.epg.EpgSourceStore
import tv.own.owntv.core.live.WatchSession
import tv.own.owntv.core.repository.EpgRepository
import tv.own.owntv.core.settings.EpgRefresh
import tv.own.owntv.core.settings.PlaylistRefresh
import tv.own.owntv.core.settings.SettingsRepository
import java.io.File

/**
 * Owner 28.12 (п.407, п.408): each source's sub-profile in the cabinet shows when it was last refreshed, what appeared
 * in it and how much of it has a guide, and sets how often it is refreshed. SYNC_API §17.
 */
class AccountSourceReports(
    private val context: Context,
    private val sourceDao: SourceDao,
    private val settings: SettingsRepository,
) {
    private val prefs by lazy { context.getSharedPreferences("account_source_reports", Context.MODE_PRIVATE) }

    /** The guides a playlist names, among those this device has. */
    private suspend fun guidesOf(source: SourceEntity) = GlobalContext.get().let { koin ->
        val urls = koin.get<EpgRepository>().guideUrls(source).map { it.trim().lowercase() }.toSet()
        koin.get<EpgSourceStore>().getAll().filter { it.url.trim().lowercase() in urls }
    }

    /** Refresh settings chosen on the site; each revision is applied once, a later choice on the device stays. */
    suspend fun applySettings(records: Map<String, JSONObject>, localIds: Map<String, Long>) {
        for ((rid, localId) in localIds) {
            val rec = records["ss_$rid"]?.takeUnless { it.optBoolean("deleted") } ?: continue
            val rev = rec.optInt("rev")
            if (prefs.getInt("set_$localId", 0) == rev) continue
            val source = sourceDao.getById(localId) ?: continue
            val data = rec.optJSONObject("data") ?: continue
            data.optString("playlistRefresh").takeIf(PLAYLIST_VALUE::matches)
                ?.let { settings.setPlaylistAutoRefresh(localId, PlaylistRefresh.parse(it)) }
            val epg = data.optString("epgRefresh").takeIf(EPG_VALUE::matches)
            if (epg != null) {
                val guides = guidesOf(source)
                // Its guide is not set up here yet: try again at a later sync.
                if (guides.isEmpty()) continue
                guides.forEach { settings.setEpgAutoRefresh(it.id, EpgRefresh.parse(epg)) }
            }
            prefs.edit().putInt("set_$localId", rev).apply()
        }
    }

    /** Records to push: only sources refreshed since the last report. Counting is skipped while something plays. */
    suspend fun changes(records: Map<String, JSONObject>, links: Map<String, AccountStore.SourceLink>): List<Pair<JSONObject, () -> Unit>> =
        withContext(Dispatchers.IO) {
            if (GlobalContext.get().getOrNull<WatchSession>()?.watching?.value?.isNotEmpty() == true) return@withContext emptyList()
            links.mapNotNull { (rid, link) ->
                val source = sourceDao.getById(link.localId) ?: return@mapNotNull null
                val playlistAt = source.lastSyncAt ?: return@mapNotNull null
                val epgAt = guidesOf(source).mapNotNull { it.lastSyncAt }.maxOrNull() ?: 0L
                val channels = sourceDao.channelCount(source.id)
                val movies = sourceDao.movieCount(source.id)
                val series = sourceDao.seriesCount(source.id)
                val signature = "$playlistAt|$epgAt|$channels|$movies|$series"
                if (prefs.getString("sig_$rid", null) == signature) return@mapNotNull null
                val id = "st_$rid"
                val old = records[id]?.takeUnless { it.optBoolean("deleted") }?.optJSONObject("data")
                val data = JSONObject().put("source", rid).put("device", Build.MODEL.orEmpty().take(40))
                    .put("at", System.currentTimeMillis()).put("playlistAt", playlistAt)
                    .put("channels", channels).put("movies", movies).put("series", series)
                if (epgAt > 0) {
                    val with = sourceDao.channelsWithGuide(source.id)
                    data.put("epgAt", epgAt).put("withEpg", with).put("noEpg", (channels - with).coerceAtLeast(0))
                }
                val seen = remember(source.id, data, old)
                val change = JSONObject().put("id", id).put("profileId", link.profileServerId).put("kind", "source_status")
                    .put("baseRev", records[id]?.optInt("rev") ?: 0).put("data", data)
                change to {
                    seen()
                    prefs.edit().putString("sig_$rid", signature).apply()
                }
            }
        }

    /** Adds the new names to [data]; the returned call keeps what was seen, once the server has the report. */
    private suspend fun remember(sourceId: Long, data: JSONObject, old: JSONObject?): () -> Unit {
        val file = File(context.filesDir, "source_report_$sourceId.json")
        val last = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
        val lookedAt = last.optLong("at")
        val kept = JSONObject().put("at", System.currentTimeMillis())
        var found = false
        val lists = listOf(
            "newChannels" to sourceDao.channelNames(sourceId).map { SourceNews.Item(it) },
            "newMovies" to sourceDao.movieNames(sourceId).map { SourceNews.Item(it.name, it.addedAt) },
            "newSeries" to sourceDao.seriesNames(sourceId).map { SourceNews.Item(it.name, it.addedAt) },
        ).map { (key, items) ->
            val before = last.optJSONArray(key)
            val seen = HashSet<Int>().apply { if (before != null) for (i in 0 until before.length()) add(before.getInt(i)) }
            kept.put(key, JSONArray(items.map { SourceNews.key(it.name) }.distinct()))
            val fresh = SourceNews.fresh(items, seen, lookedAt)
            if (fresh.isNotEmpty()) found = true
            key to fresh
        }
        if (found) {
            lists.forEach { (key, fresh) -> data.put(key, JSONArray(fresh)) }
            data.put("newAt", System.currentTimeMillis())
        } else if (old != null) {
            // Nothing new this time: the last news stays on the page.
            listOf("newChannels", "newMovies", "newSeries", "newAt").forEach { k -> old.opt(k)?.let { data.put(k, it) } }
        }
        return { runCatching { file.writeText(kept.toString()) } }
    }

    private companion object {
        val PLAYLIST_VALUE = Regex("OFF|STARTUP|HOURS_6|HOURS_12|MANUAL:\\d{1,2}")
        val EPG_VALUE = Regex("OFF|STARTUP|HOURS_(1|3|6|12|24|48)|MANUAL:\\d{1,2}")
    }
}
