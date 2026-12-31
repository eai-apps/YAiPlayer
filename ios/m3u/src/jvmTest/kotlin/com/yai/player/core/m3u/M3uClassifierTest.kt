// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.model.ContentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3uClassifierTest {
    private fun entry(name: String, url: String, group: String? = null, duration: Long = -1, attrs: Map<String, String> = emptyMap()) =
        M3uEntry(name, duration, attrs, group, url)

    private fun kind(name: String, url: String, group: String? = null, duration: Long = -1) =
        M3uClassifier.classify(entry(name, url, group, duration)).kind

    @Test
    fun plainChannelsAreLive() {
        assertEquals(ContentKind.LIVE, kind("Первый канал HD", "http://h/1/index.m3u8", "Эфирные"))
        assertEquals(ContentKind.LIVE, kind("Кинопремьера", "http://h/2/mpegts", "Кино"))
        assertEquals(ContentKind.LIVE, kind("HBO", "http://h/live/u/p/15.ts", "Movies"))
        assertEquals(ContentKind.LIVE, kind("Multicast", "udp://@239.0.0.1:1234", "VOD"))
        assertEquals(ContentKind.LIVE, kind("Авто 4x4", "http://h/3.ts", "Авто"))
        assertEquals(ContentKind.LIVE, kind("Eurosport 1920x1080", "http://h/4.ts"))
    }

    @Test
    fun moviesByPathExtensionAndVodGroup() {
        assertEquals(ContentKind.MOVIE, kind("Матрица (1999)", "http://h/movie/u/p/77.mkv"))
        assertEquals(ContentKind.MOVIE, kind("Матрица", "http://h/files/matrix.MP4?token=1"))
        assertEquals(ContentKind.MOVIE, kind("Матрица", "http://h/play/77", "VOD | Боевики"))
        assertEquals(ContentKind.MOVIE, kind("Матрица", "http://h/play/77", "Фильмы", duration = 8160))
    }

    @Test
    fun movieWordsWithoutDurationStayLive() {
        assertEquals(ContentKind.LIVE, kind("Дом кино", "http://h/play/5", "Фильмы"))
    }

    @Test
    fun explicitTypeAttributeWins() {
        val c = M3uClassifier.classify(entry("Что-то", "http://h/x", attrs = mapOf("type" to "movie")))
        assertEquals(ContentKind.MOVIE, c.kind)
    }

    @Test
    fun episodesByNamePatterns() {
        val a = M3uClassifier.classify(entry("Во все тяжкие S02E05 Мёртвый груз", "http://h/series/u/p/9.mkv"))
        assertEquals(ContentKind.SERIES, a.kind)
        assertEquals(EpisodeRef("Во все тяжкие", 2, 5, "Мёртвый груз"), a.episode)

        val b = M3uClassifier.findEpisode("Друзья - 3x12")!!
        assertEquals(Triple("Друзья", 3, 12), Triple(b.seriesTitle, b.season, b.episode))

        val c = M3uClassifier.findEpisode("Кухня 1 сезон 7 серия")!!
        assertEquals(Triple("Кухня", 1, 7), Triple(c.seriesTitle, c.season, c.episode))

        val d = M3uClassifier.findEpisode("The Office s01.e03")!!
        assertEquals(Triple("The Office", 1, 3), Triple(d.seriesTitle, d.season, d.episode))

        val e = M3uClassifier.findEpisode("Остров сокровищ [S01] серия 5")!!
        assertEquals(Triple("Остров сокровищ", 1, 5), Triple(e.seriesTitle, e.season, e.episode))

        val f = M3uClassifier.findEpisode("Яга [S02]")!!
        assertEquals("Яга", f.seriesTitle)
        assertEquals(2, f.season)
        assertNull(f.episode)

        assertNull(M3uClassifier.findEpisode("Россия 24"))
        assertNull(M3uClassifier.findEpisode("ТНТ4 HD"))
    }

    @Test
    fun seriesGroupWithFileOrDuration() {
        assertEquals(ContentKind.SERIES, kind("Пилот", "http://h/f/pilot.avi", "Сериалы"))
        assertEquals(ContentKind.SERIES, kind("Пилот", "http://h/play/1", "VOD Series"))
        assertEquals(ContentKind.SERIES, kind("Пилот", "http://h/play/1", "Сериалы", duration = 2400))
    }
}
