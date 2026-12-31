// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.model.ContentKind

/** Номер сезона и серии, найденные в названии записи. */
data class EpisodeRef(
    val seriesTitle: String,
    val season: Int,
    /** null — в названии указан только сезон; номер серии назначается по порядку. */
    val episode: Int?,
    val episodeTitle: String?,
)

data class M3uClassification(val kind: ContentKind, val episode: EpisodeRef? = null)

/**
 * Определяет, что перед нами: канал, фильм или серия сериала.
 *
 * Порядок признаков:
 * 1. явный атрибут type / tvg-type;
 * 2. путь ссылки (/series/, /movie/, /vod/, /live/);
 * 3. номер серии в названии (S01E02, 1x02, «1 сезон 2 серия», [S01]);
 * 4. расширение файла (mp4, mkv, avi…);
 * 5. группа: слово VOD всегда, «Фильмы/Сериалы/Movies/Series» — только если указана длительность,
 *    потому что так же называют и группы обычных телеканалов.
 */
object M3uClassifier {
    private val sxxExx = Regex("(?iu)(?<![A-Za-z0-9])S(\\d{1,2})\\s*[.\\-_ ]?\\s*E[Pp]?(\\d{1,4})(?!\\d)")
    private val nxnn = Regex("(?<![\\dA-Za-z])(\\d{1,2})[xXхХ](\\d{2,3})(?![\\dA-Za-z])")
    private val russian = Regex("(?iu)(\\d{1,2})\\s*сезон[\\s,.\\-]*(\\d{1,4})\\s*сери[яи]")
    private val russianReversed = Regex("(?iu)сезон\\s*(\\d{1,2})[\\s,.\\-]*сери[яи]\\s*(\\d{1,4})")
    private val bracketSeason = Regex("(?iu)\\[S(\\d{1,2})]")
    private val bracketEpisode = Regex("(?iu)\\[E[Pp]?(\\d{1,4})]|(?<![A-Za-zА-Яа-я])(?:E|EP|сери[яи])\\s*(\\d{1,4})(?!\\d)|(\\d{1,4})\\s*сери[яи]")

    private val fileExtensions = setOf("mp4", "mkv", "avi", "mov", "m4v", "flv", "wmv", "mpg", "mpeg", "webm", "divx")
    private val liveSchemes = setOf("udp", "rtp", "rtsp", "rtmp", "rtmps", "mms", "srt")
    private val vodWord = Regex("(?iu)(?<![a-z])vod(?![a-z])|видеотека|видеоклуб")
    private val seriesWords = Regex("(?iu)сериал|series|serial|tv\\s*shows?|tvshows")
    private val movieWords = Regex("(?iu)фильм|movie|film|кинозал|cinema\\s*vod")

    fun classify(entry: M3uEntry): M3uClassification {
        val explicit = (entry.attributes["type"] ?: entry.attributes["tvg-type"])?.lowercase()
        val scheme = entry.url.substringBefore(':', "").lowercase()
        val path = entry.url.substringBefore('?').substringBefore('|').lowercase()
        val extension = path.substringAfterLast('/').substringAfterLast('.', "")
        val group = entry.group.orEmpty()
        // Every supported episode pattern includes a digit and one of these markers.
        val episode = if (entry.name.any { it in "sSxXхХсС" } && entry.name.any { it.isDigit() })
            findEpisode(entry.name, group) else null

        val kind = when {
            explicit == "live" || explicit == "stream" || explicit == "channel" -> ContentKind.LIVE
            explicit == "series" || explicit == "episode" -> ContentKind.SERIES
            explicit == "movie" || explicit == "vod" -> if (episode != null) ContentKind.SERIES else ContentKind.MOVIE
            scheme in liveSchemes -> ContentKind.LIVE
            "/series/" in path -> ContentKind.SERIES
            "/movie/" in path || "/movies/" in path || "/vod/" in path ->
                if (episode != null) ContentKind.SERIES else ContentKind.MOVIE
            "/live/" in path -> ContentKind.LIVE
            episode != null -> ContentKind.SERIES
            extension in fileExtensions ->
                if (seriesWords.containsMatchIn(group)) ContentKind.SERIES else ContentKind.MOVIE
            vodWord.containsMatchIn(group) || entry.durationSeconds > 0 -> when {
                seriesWords.containsMatchIn(group) -> ContentKind.SERIES
                vodWord.containsMatchIn(group) || movieWords.containsMatchIn(group) -> ContentKind.MOVIE
                else -> ContentKind.LIVE
            }
            else -> ContentKind.LIVE
        }

        return when (kind) {
            ContentKind.SERIES -> M3uClassification(
                kind,
                episode ?: EpisodeRef(seriesTitle = entry.name.trim(), season = 1, episode = null, episodeTitle = null),
            )
            else -> M3uClassification(kind)
        }
    }

    /** Ищет в названии номер сезона и серии. */
    fun findEpisode(name: String, fallbackTitle: String = ""): EpisodeRef? {
        for (regex in listOf(sxxExx, russian, russianReversed, nxnn)) {
            val m = regex.find(name) ?: continue
            val season = m.groupValues[1].toIntOrNull() ?: continue
            val episode = m.groupValues[2].toIntOrNull() ?: continue
            return ref(name, m.range, season, episode, fallbackTitle)
        }
        val s = bracketSeason.find(name) ?: return null
        val season = s.groupValues[1].toIntOrNull() ?: return null
        val rest = name.removeRange(s.range)
        val e = bracketEpisode.find(rest)
        val episode = e?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
        val title = cleanTitle(name.substring(0, s.range.first)).ifEmpty {
            cleanTitle(if (e != null) rest.removeRange(e.range) else rest)
        }
        return EpisodeRef(title.ifEmpty { fallbackTitle.ifEmpty { name.trim() } }, season, episode, null)
    }

    private fun ref(name: String, range: IntRange, season: Int, episode: Int, fallbackTitle: String): EpisodeRef {
        val before = cleanTitle(name.substring(0, range.first))
        val after = cleanTitle(name.substring(range.last + 1))
        val title = before.ifEmpty { after }.ifEmpty { fallbackTitle.ifEmpty { name.trim() } }
        return EpisodeRef(title, season, episode, after.takeIf { it.isNotEmpty() && before.isNotEmpty() })
    }

    private fun cleanTitle(text: String): String =
        text.trim().trim('-', '–', '—', ':', '|', '.', ',', '/', '_', ' ', '\t')
            .removeSuffix("(").removeSuffix("[").removePrefix(")").removePrefix("]")
            .trim().trim('-', '–', '—', ':', '|', '.', ',', ' ')
}
