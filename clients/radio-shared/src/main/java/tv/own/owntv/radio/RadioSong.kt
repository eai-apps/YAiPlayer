// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.radio

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/** What a station says is on the air — the stream title, internet radio's RDS (owner 25.12, п.327). */
object RadioSong {
    /**
     * Russian stations often send their title in windows-1251, which the player reads as Latin letters
     * («Êèíî» instead of «Кино»). Put right only when nearly every letter is of that kind: a German or French title has
     * a few such letters among plain ones and stays as it is.
     */
    fun repair(raw: String): String {
        val letters = raw.filter { it.isLetter() }
        if (letters.length < 3 || raw.any { it.code > 0xFF }) return raw
        if (letters.count { it.code >= 0xC0 } < letters.length * 0.6) return raw
        return String(raw.toByteArray(Charsets.ISO_8859_1), charset("windows-1251"))
    }

    /** The title worth showing, or null: stations also send dashes, their own name or an address. */
    fun clean(raw: String?, station: String): String? {
        val t = repair(raw ?: return null).replace(Regex("\\s+"), " ").trim().trim('-', '–', '—', '|', '~', ' ')
        if (t.count { it.isLetterOrDigit() } < 2 || t.equals(station.trim(), ignoreCase = true)) return null
        if (t.startsWith("http", ignoreCase = true) || t.lowercase() in setOf("unknown", "no title", "airtime!", "advert", "stream")) return null
        return t
    }

    /** [artist] and [title] of the stream's own tags as one line in the usual form. */
    fun line(artist: String?, title: String?): String? = when {
        title.isNullOrBlank() -> null
        artist.isNullOrBlank() || title.contains(artist, ignoreCase = true) -> title
        else -> "$artist - $title"
    }

    /** The song in YouTube's own app — the television's or the phone's — or in a browser. False when nothing opens it. */
    fun openClip(context: Context, artist: String, title: String): Boolean {
        val words = "$artist $title"
        val page = Uri.parse("https://www.youtube.com/results").buildUpon().appendQueryParameter("search_query", words).build()
        val ways = listOf(
            Intent(Intent.ACTION_VIEW, page).setPackage("com.google.android.youtube.tv"),
            Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra("query", words),
            Intent(Intent.ACTION_VIEW, page),
        )
        for (way in ways) try {
            context.startActivity(way.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
        return false
    }
}
