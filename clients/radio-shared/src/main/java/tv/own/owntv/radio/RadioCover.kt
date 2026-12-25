// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.radio

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/**
 * The cover of the song on the air, like the YAiPlay Radio site: the station's ICY title («Artist - Song») is
 * looked up in the iTunes Search API, and a cover is taken only when the artist matches — otherwise the
 * station's logo stays (a wrong cover is worse than none).
 */
object RadioCover {
    private val cache = HashMap<String, String>()

    private fun norm(s: String) = s.lowercase().replace('ё', 'е')
        .replace(Regex("\\b(feat|ft|featuring)\\b.*$"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** «Double Key - We Love To Love - 1990» → artist, title; null when the title has no «Artist - Song» form. */
    fun split(raw: String): Pair<String, String>? {
        val cleaned = raw.replace(Regex("\\s*[-–—]\\s*(19|20)\\d{2}\\s*$"), "")
            .replace(Regex("\\s*[\\[(](19|20)\\d{2}[\\])]\\s*$"), "").trim()
        val parts = cleaned.split(Regex("\\s+[-–—]\\s+"))
        if (parts.size < 2) return null
        val artist = parts[0].trim()
        val title = parts.drop(1).joinToString(" - ").trim()
        return if (artist.isNotEmpty() && title.isNotEmpty()) artist to title else null
    }

    /** Cover URL (600 px) or null. Blocking: call off the main thread. */
    fun fetch(raw: String): String? {
        val (artist, title) = split(raw) ?: return null
        val key = "${norm(artist)}|${norm(title)}"
        synchronized(cache) { cache[key]?.let { return it.ifEmpty { null } } }
        val plain = title.replace(Regex("[\\[(].*?[\\])]"), "").trim()
        var answered = false
        val art = SOURCES.firstNotNullOfOrNull { source ->
            runCatching { source(artist, plain).also { answered = true } }.getOrNull()
        }
        // «None» is remembered only when somebody really said so, not when the network was away.
        if (art != null || answered) synchronized(cache) { cache[key] = art.orEmpty() }
        return art
    }

    /** Asked in turn (owner 25.12, п.330): what one library does not know, the other often does. */
    private val SOURCES: List<(String, String) -> String?> = listOf(
        { artist, title ->
            val results = get("https://itunes.apple.com/search?term=${code("$artist $title")}&media=music&entity=song&limit=10").optJSONArray("results")
            pick(results, artist, { it.optString("artistName") }) { it.optString("artworkUrl100").replace("100x100bb", "600x600bb") }
        },
        { artist, title ->
            val results = get("https://api.deezer.com/search?limit=10&q=${code("$artist $title")}").optJSONArray("data")
            pick(results, artist, { it.optJSONObject("artist")?.optString("name").orEmpty() }) { it.optJSONObject("album")?.optString("cover_big").orEmpty() }
        },
    )

    private fun code(words: String) = URLEncoder.encode(words, "UTF-8")

    private fun get(address: String): JSONObject {
        val conn = (URL(address).openConnection() as HttpURLConnection).apply { connectTimeout = 5000; readTimeout = 5000 }
        return JSONObject(try { conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() })
    }

    /** The first picture whose artist is the one on the air: a wrong cover is worse than none. */
    internal fun pick(results: org.json.JSONArray?, artist: String, name: (JSONObject) -> String, picture: (JSONObject) -> String): String? {
        val want = norm(artist)
        if (results == null || want.isEmpty()) return null
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            val a = norm(name(r))
            if (a.isNotEmpty() && (a.contains(want) || want.contains(a))) picture(r).takeIf { it.startsWith("http") }?.let { return it }
        }
        return null
    }
}
