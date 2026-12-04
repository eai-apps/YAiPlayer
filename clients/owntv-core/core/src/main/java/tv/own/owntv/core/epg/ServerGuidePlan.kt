package tv.own.owntv.core.epg

import org.json.JSONObject

/**
 * The rules for the guide from our own server («Наш сервер»): a backup for channels the playlist's own
 * guide has nothing for. The server cuts every guide source into a small file per channel
 * (`/epgx/<source>/epg/<id>.json`) with an index (`/epgx/<source>/channels.json`), so the box fetches
 * only the channels it lacks instead of parsing a 200 MB XMLTV.
 *
 * Pure logic only — parsing, matching, ids — so it is tested without a network
 * ([tv.own.owntv.core.repository.EpgRepository.fillGuideFromServer] does the fetching and writing).
 */
internal object ServerGuidePlan {
    // miptv: the operator's own panel and its own guide source; the other builds keep the shared server.
    val BASE_URL: String get() = if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) tv.own.owntv.core.mip.MipConfig.BASE + "/epgx" else "https://panel.mlist.bid/epgx"
    val SOURCE: String get() = if (tv.own.owntv.core.CoreBuildInfo.operatorEdition) "mlist" else "iptvx"

    private const val STORE_BASE = 2_000_000_000L

    /**
     * The guide store a playlist's server rows are written under — apart from the playlist's own id (its
     * guide sync would delete rows its feed does not list) and from [ArchiveGuidePlan.storeId]'s range.
     * Not an EPG source, so it ranks below every feed in [GuidePriority]: the provider's guide wins.
     */
    fun storeId(playlistSourceId: Long): Long = -(STORE_BASE + playlistSourceId)

    class ServerChannel(val id: String, val names: List<String>)

    class ServerProgramme(val startMs: Long, val stopMs: Long, val title: String, val description: String)

    /** Server channels by their own id and by every name, so a playlist's tvg-id or its channel name finds one. */
    class Index(private val byId: Map<String, String>, private val byName: Map<String, String>) {
        /** The server's id for a channel whose guide key is [epgKey] and whose name is [name], or null. */
        fun match(epgKey: String, name: String?, normalize: (String) -> String): String? {
            byId[epgKey.trim().lowercase()]?.let { return it }
            val n = name?.takeIf { it.isNotBlank() }?.let(normalize)?.takeIf { it.isNotEmpty() } ?: return null
            return byName[n]
        }
    }

    fun buildIndex(channels: List<ServerChannel>, normalize: (String) -> String): Index {
        val byId = HashMap<String, String>(channels.size * 2)
        val byName = HashMap<String, String>(channels.size * 3)
        for (ch in channels) {
            byId.putIfAbsent(ch.id.trim().lowercase(), ch.id)
            for (name in ch.names) {
                val n = normalize(name)
                // The first channel to claim a name keeps it: a name two channels share is ambiguous anyway.
                if (n.isNotEmpty()) byName.putIfAbsent(n, ch.id)
            }
        }
        return Index(byId, byName)
    }

    fun parseChannels(json: String): List<ServerChannel> {
        val arr = JSONObject(json).optJSONArray("channels") ?: return emptyList()
        val out = ArrayList<ServerChannel>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            val names = o.optJSONArray("names")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            out += ServerChannel(id, names)
        }
        return out
    }

    /** The programmes of one channel file, in milliseconds, ordered by start; rows without a title or time are dropped. */
    fun parseProgrammes(json: String): List<ServerProgramme> {
        val arr = JSONObject(json).optJSONArray("epg_data") ?: return emptyList()
        val out = ArrayList<ServerProgramme>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val start = o.optLong("time", 0) * 1000
            val stop = o.optLong("time_to", 0) * 1000
            val title = o.optString("name").trim()
            if (title.isEmpty() || start <= 0 || stop <= start) continue
            out += ServerProgramme(start, stop, title, o.optString("descr"))
        }
        return out.sortedBy { it.startMs }
    }

    /** A channel id as the file name the server expects: urlencoded whole ("/" as %2F, Cyrillic too), a space as %20. */
    fun fileName(id: String): String = java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20") + ".json"

    fun channelsUrl(): String = "$BASE_URL/$SOURCE/channels.json"
    fun channelUrl(id: String): String = "$BASE_URL/$SOURCE/epg/${fileName(id)}"
}
