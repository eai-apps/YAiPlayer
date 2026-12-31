// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.model.Catchup
import com.yai.player.core.model.CatchupType
import com.yai.player.core.model.Category
import com.yai.player.core.model.Channel
import com.yai.player.core.model.ContentKind
import com.yai.player.core.model.Episode
import com.yai.player.core.model.Movie
import com.yai.player.core.model.Season
import com.yai.player.core.model.Series
import com.yai.player.core.model.StreamHeaders
import com.yai.player.core.common.ByteInput
import com.yai.player.core.common.Hashing

/** Разобранный плейлист в общих моделях. */
class M3uPlaylist(
    val header: M3uHeader,
    val channels: List<Channel>,
    val movies: List<Movie>,
    val series: List<Series>,
    val categories: List<Category>,
    val stats: M3uStats,
) {
    companion object {
        /** Читает плейлист из потока (файл, сеть) и раскладывает записи по каналам, фильмам и сериалам. */
        fun read(input: ByteInput, fallbackCharset: String = "windows-1251"): M3uPlaylist {
            val builder = M3uPlaylistBuilder()
            val stats = M3uParser.parse(input, fallbackCharset, builder::onHeader, builder::onEntry)
            return builder.build(stats)
        }
    }
}

internal class M3uPlaylistBuilder {
    private var header = M3uHeader()
    private val channels = ArrayList<Channel>()
    private val movies = ArrayList<Movie>()
    private val categories = LinkedHashMap<String, Category>()
    private val seriesOrder = LinkedHashMap<String, SeriesDraft>()

    private class SeriesDraft(val id: String, val name: String, val group: String?, var poster: String?) {
        val episodes = ArrayList<Episode>()
    }

    fun onHeader(h: M3uHeader) {
        header = M3uHeader((header.epgUrls + h.epgUrls).distinct(), header.attributes + h.attributes)
    }

    fun onEntry(entry: M3uEntry) {
        val classification = M3uClassifier.classify(entry)
        val group = entry.group?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() }
        val categoryId = group?.let { category(it, classification.kind) }
        val headers = headersOf(entry)
        val logo = entry.attributes["tvg-logo"]?.takeIf { it.isNotBlank() } ?: entry.attributes["logo"]?.takeIf { it.isNotBlank() }
        when (classification.kind) {
            ContentKind.LIVE -> channels += Channel(
                id = "m3u:" + hash(entry.name + "\n" + entry.url),
                name = entry.name,
                number = (entry.attributes["tvg-chno"] ?: entry.attributes["channel-number"] ?: entry.attributes["ch-number"])
                    ?.trim()?.toIntOrNull(),
                logo = logo,
                tvgId = entry.attributes["tvg-id"]?.takeIf { it.isNotBlank() },
                tvgName = entry.attributes["tvg-name"]?.takeIf { it.isNotBlank() },
                categoryId = categoryId,
                group = entry.group,
                url = entry.url,
                catchup = catchupOf(entry),
                headers = headers,
                properties = entry.kodiProps,
                epgShiftMinutes = shiftMinutes(entry.attributes["tvg-shift"] ?: header.attributes["tvg-shift"]),
                adult = entry.attributes["parent-code"] != null || entry.attributes["adult"] == "1",
            )
            ContentKind.MOVIE -> movies += Movie(
                id = "m3u:" + hash(entry.name + "\n" + entry.url),
                name = entry.name,
                categoryId = categoryId,
                group = entry.group,
                poster = logo,
                durationSeconds = entry.durationSeconds.takeIf { it > 0 },
                containerExtension = extension(entry.url),
                url = entry.url,
                headers = headers,
            )
            ContentKind.SERIES -> {
                val ref = classification.episode!!
                val key = (group.orEmpty() + "\u0000" + ref.seriesTitle).lowercase()
                val draft = seriesOrder.getOrPut(key) { SeriesDraft("m3u:" + hash(key), ref.seriesTitle, entry.group, logo) }
                if (draft.poster == null) draft.poster = logo
                val number = ref.episode ?: (draft.episodes.count { it.season == ref.season } + 1)
                draft.episodes += Episode(
                    id = "m3u:" + hash(entry.url),
                    seriesId = draft.id,
                    season = ref.season,
                    number = number,
                    title = ref.episodeTitle ?: entry.name,
                    poster = logo,
                    durationSeconds = entry.durationSeconds.takeIf { it > 0 },
                    containerExtension = extension(entry.url),
                    url = entry.url,
                    headers = headers,
                )
            }
        }
    }

    fun build(stats: M3uStats): M3uPlaylist {
        val series = seriesOrder.values.map { draft ->
            val seasons = draft.episodes.groupBy { it.season }.entries.sortedBy { it.key }.map { (number, episodes) ->
                Season(number = number, name = null, episodes = episodes.sortedBy { it.number })
            }
            Series(
                id = draft.id,
                name = draft.name,
                categoryId = draft.group?.split(';')?.firstOrNull()?.trim()?.let { categoryKey(it, ContentKind.SERIES) },
                group = draft.group,
                poster = draft.poster,
                seasons = seasons,
            )
        }
        return M3uPlaylist(header, channels, movies, series, categories.values.toList(), stats)
    }

    private fun categoryKey(name: String, kind: ContentKind) = kind.name.lowercase() + ":" + name

    private fun category(name: String, kind: ContentKind): String {
        val id = categoryKey(name, kind)
        categories.getOrPut(id) { Category(id = id, name = name, kind = kind) }
        return id
    }

    private fun headersOf(entry: M3uEntry): StreamHeaders {
        if (entry.httpHeaders.isEmpty() && entry.vlcOptions.isEmpty() && entry.kodiProps.isEmpty() &&
            "user-agent" !in entry.attributes && "http-user-agent" !in entry.attributes &&
            "referrer" !in entry.attributes && "http-referrer" !in entry.attributes) return StreamHeaders.NONE
        val all = LinkedHashMap<String, String>()
        entry.kodiProps["inputstream.adaptive.stream_headers"]?.let { all.putAll(M3uParser.parseHeaderList(it)) }
        all.putAll(entry.httpHeaders)
        var userAgent = entry.vlcOptions["http-user-agent"] ?: entry.attributes["user-agent"] ?: entry.attributes["http-user-agent"]
        var referer = entry.vlcOptions["http-referrer"] ?: entry.vlcOptions["http-referer"]
            ?: entry.attributes["referrer"] ?: entry.attributes["http-referrer"]
        val extra = LinkedHashMap<String, String>()
        for ((k, v) in all) {
            when (k.lowercase()) {
                "user-agent" -> if (userAgent == null) userAgent = v
                "referer", "referrer" -> if (referer == null) referer = v
                else -> extra[k] = v
            }
        }
        entry.vlcOptions["http-origin"]?.let { extra["Origin"] = it }
        if (userAgent == null && referer == null && extra.isEmpty()) return StreamHeaders.NONE
        return StreamHeaders(userAgent, referer, extra)
    }

    private fun catchupOf(entry: M3uEntry): Catchup? {
        val a = entry.attributes
        val typeText = (a["catchup"] ?: a["catchup-type"] ?: header.attributes["catchup"] ?: header.attributes["catchup-type"])
            ?.trim()?.lowercase()
        val source = (a["catchup-source"] ?: header.attributes["catchup-source"])?.takeIf { it.isNotBlank() }
        if (typeText.isNullOrEmpty() && source == null && "catchup-days" !in a && "tvg-rec" !in a &&
            "timeshift" !in a && "catchup-days" !in header.attributes) return null
        val days = sequenceOf(a["catchup-days"], a["tvg-rec"], a["timeshift"], header.attributes["catchup-days"])
            .mapNotNull { it?.trim()?.toDoubleOrNull()?.toInt() }
            .firstOrNull { it > 0 } ?: 0
        val type = when (typeText) {
            null, "" -> when {
                source != null -> CatchupType.DEFAULT
                days > 0 -> CatchupType.SHIFT // tvg-rec без типа: общепринятый архив через utc/lutc
                else -> return null
            }
            "default" -> CatchupType.DEFAULT
            "append" -> CatchupType.APPEND
            "shift", "timeshift" -> CatchupType.SHIFT
            "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> CatchupType.FLUSSONIC
            "xc" -> CatchupType.XTREAM
            else -> return null
        }
        if ((type == CatchupType.DEFAULT || type == CatchupType.APPEND) && source == null) return null
        return Catchup(type, days, source)
    }

    private fun shiftMinutes(text: String?): Int =
        text?.trim()?.removePrefix("+")?.toDoubleOrNull()?.let { (it * 60).toInt() } ?: 0

    private fun extension(url: String): String? =
        url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
            .takeIf { it.length in 2..5 && it.all { c -> c.isLetterOrDigit() } }

    private fun hash(text: String): String =
        Hashing.sha1(text.encodeToByteArray()).take(8).joinToString("") {
            val v = it.toInt() and 0xFF
            "0123456789abcdef".substring(v shr 4, (v shr 4) + 1) + "0123456789abcdef".substring(v and 0x0F, (v and 0x0F) + 1)
        }
}
