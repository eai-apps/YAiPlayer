// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.common.HttpEngine
import com.yai.player.core.common.RetryPolicy
import com.yai.player.core.model.Catchup
import com.yai.player.core.model.CatchupType
import com.yai.player.core.model.Channel
import com.yai.player.core.model.ContentKind
import com.yai.player.core.model.EpgProvider
import com.yai.player.core.model.M3uSource
import com.yai.player.core.model.Programme
import com.yai.player.core.model.ProtocolException
import com.yai.player.core.model.StreamRequest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.ZoneId

class M3uSourceClientTest {
    private lateinit var server: MockWebServer
    private val engine = HttpEngine(retry = RetryPolicy.NONE)

    private val playlist = """
        #EXTM3U url-tvg="http://epg.example/guide.xml.gz" tvg-shift="2"
        #EXTINF:-1 tvg-id="first" tvg-name="Perviy" tvg-logo="http://l/1.png" tvg-chno="1" group-title="Эфирные" catchup="shift" catchup-days="7",Первый канал
        #EXTVLCOPT:http-user-agent=Player/2.0
        #EXTVLCOPT:http-referrer=http://ref/
        http://tv.example/first/index.m3u8
        #EXTINF:-1 tvg-id="second" group-title="Эфирные;Новости" tvg-rec="3",Россия 24
        http://tv.example/r24/mpegts?token=t
        #EXTINF:-1 group-title="Спорт" catchup="default" catchup-source="http://tv.example/arch/sport-${'$'}{start}-${'$'}{duration}.m3u8",Матч
        #KODIPROP:inputstream.adaptive.stream_headers=User-Agent=KodiUA&X-Key=1
        http://tv.example/sport.m3u8
        #EXTINF:7200 tvg-logo="http://l/m.jpg" group-title="VOD Фильмы",Матрица (1999)
        http://tv.example/movie/u/p/10.mkv
        #EXTINF:-1 group-title="VOD Сериалы",Друзья S01E02
        http://tv.example/series/u/p/22.mp4
        #EXTINF:-1 group-title="VOD Сериалы",Друзья S01E01 Пилот
        http://tv.example/series/u/p/21.mp4
        #EXTINF:-1 group-title="VOD Сериалы",Друзья S02E01
        http://tv.example/series/u/p/31.mp4
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(epg: EpgProvider? = null) = M3uSourceClient(
        M3uSource("s1", "Мой плейлист", server.url("/list.m3u").toString(), userAgent = "YAi/1"),
        engine,
        epg,
        clock = { 1_700_010_000 },
    )

    @Test
    fun loadsChannelsWithAllFields() = runBlocking {
        server.enqueue(MockResponse().setBody(playlist))
        val client = client()
        val channels = client.channels()
        assertEquals("YAi/1", server.takeRequest().getHeader("User-Agent"))
        assertEquals(listOf("Первый канал", "Россия 24", "Матч"), channels.map { it.name })

        val first = channels[0]
        assertEquals(1, first.number)
        assertEquals("first", first.tvgId)
        assertEquals("Perviy", first.tvgName)
        assertEquals("http://l/1.png", first.logo)
        assertEquals("Эфирные", first.group)
        assertEquals(Catchup(CatchupType.SHIFT, 7), first.catchup)
        assertEquals("Player/2.0", first.headers.userAgent)
        assertEquals("http://ref/", first.headers.referer)
        assertEquals(120, first.epgShiftMinutes)

        assertEquals(Catchup(CatchupType.SHIFT, 3), channels[1].catchup)
        assertEquals("live:Эфирные", channels[1].categoryId)
        assertEquals("KodiUA", channels[2].headers.userAgent)
        assertEquals(mapOf("X-Key" to "1"), channels[2].headers.extra)

        assertEquals(listOf("http://epg.example/guide.xml.gz"), client.epgUrls())
        assertNull(client.accountInfo())
        assertEquals(1, server.requestCount) // плейлист скачан один раз
    }

    @Test
    fun splitsMoviesAndSeriesAndCategories() = runBlocking {
        server.enqueue(MockResponse().setBody(playlist))
        val client = client()

        val movie = client.movies().single()
        assertEquals("Матрица (1999)", movie.name)
        assertEquals(7200L, movie.durationSeconds)
        assertEquals("mkv", movie.containerExtension)
        assertEquals("http://l/m.jpg", movie.poster)

        val series = client.series().single()
        assertEquals("Друзья", series.name)
        assertEquals(listOf(1, 2), series.seasons.map { it.number })
        assertEquals(listOf(1, 2), series.seasons[0].episodes.map { it.number })
        assertEquals("Пилот", series.seasons[0].episodes[0].title)
        assertEquals(series, client.seriesDetails(series.copy(seasons = emptyList())))

        assertEquals(listOf("Эфирные", "Спорт"), client.categories(ContentKind.LIVE).map { it.name })
        assertEquals(listOf("VOD Фильмы"), client.categories(ContentKind.MOVIE).map { it.name })
        assertEquals(listOf("VOD Сериалы"), client.categories(ContentKind.SERIES).map { it.name })
        assertEquals(1, client.channels("live:Спорт").size)
        assertEquals(1, client.series("series:VOD Сериалы").size)

        val episode = series.seasons[1].episodes.single()
        assertEquals("http://tv.example/series/u/p/31.mp4", client.streamLink(StreamRequest.EpisodeStream(episode)).url)
        assertEquals("http://tv.example/movie/u/p/10.mkv", client.streamLink(StreamRequest.MovieStream(movie)).url)
    }

    @Test
    fun buildsLiveAndArchiveLinks() = runBlocking {
        server.enqueue(MockResponse().setBody(playlist))
        val client = client()
        val (first, r24, sport) = client.channels()

        val live = client.streamLink(StreamRequest.Live(first))
        assertEquals("http://tv.example/first/index.m3u8", live.url)
        assertEquals("Player/2.0", live.headers.userAgent)

        assertEquals(
            "http://tv.example/first/index.m3u8?utc=1700000000&lutc=1700010000",
            client.streamLink(StreamRequest.Archive(first, 1_700_000_000, 3600)).url,
        )
        assertEquals(
            "http://tv.example/r24/mpegts?token=t&utc=1700000000&lutc=1700010000",
            client.streamLink(StreamRequest.Archive(r24, 1_700_000_000, 3600)).url,
        )
        assertEquals(
            "http://tv.example/arch/sport-1700000000-3600.m3u8",
            client.streamLink(StreamRequest.Archive(sport, 1_700_000_000, 3600)).url,
        )
    }

    @Test
    fun refreshDownloadsAgain() = runBlocking {
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:-1,A\nhttp://h/a\n"))
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:-1,A\nhttp://h/a\n#EXTINF:-1,B\nhttp://h/b\n"))
        val client = client()
        assertEquals(1, client.channels().size)
        client.refresh()
        assertEquals(2, client.channels().size)
    }

    @Test
    fun htmlPageInsteadOfPlaylistIsAnError() = runBlocking {
        server.enqueue(MockResponse().setBody("<html><body>Not found</body></html>"))
        try {
            client().channels()
            fail("expected ProtocolException")
        } catch (e: ProtocolException) {
            assertTrue(e.message!!.contains("No playlist entries"))
        }
    }

    @Test
    fun programmesComeFromEpgProvider() = runBlocking {
        server.enqueue(MockResponse().setBody(playlist))
        val epg = EpgProvider { channel: Channel, _, _ -> listOf(Programme(channel.id, "Новости", 0, 1000)) }
        val client = client(epg)
        val channel = client.channels().first()
        assertEquals("Новости", client.programmes(channel).single().title)
    }

    @Test
    fun catchupTemplatesAndDerivedUrls() {
        val start = 1_700_000_000L // 2023-11-14 22:13:20 UTC
        assertEquals(
            "http://h/a?s=1700000000&e=1700003600&d=3600&m=60&n=1700010000&o=10000&t=2023-11-14_22-13-20",
            CatchupUrlBuilder.fill(
                "http://h/a?s={utc}&e={utcend}&d={duration}&m={duration:60}&n={lutc}&o=\${offset}&t={Y}-{m}-{d}_{H}-{M}-{S}",
                start, 3600, 1_700_010_000,
            ),
        )
        fun build(url: String, type: CatchupType, source: String? = null, zone: ZoneId = ZoneId.of("UTC")) =
            CatchupUrlBuilder.build(url, Catchup(type, 3, source), start, 3600, 1_700_010_000, zone)

        assertEquals("http://h/ch/index-1700000000-3600.m3u8?token=x", build("http://h/ch/index.m3u8?token=x", CatchupType.FLUSSONIC))
        assertEquals("http://h/ch/timeshift_abs-1700000000.ts?token=x", build("http://h/ch/mpegts?token=x", CatchupType.FLUSSONIC))
        assertEquals("http://h/ch/live.ts?utc=1700000000", build("http://h/ch/live.ts", CatchupType.APPEND, "?utc={utc}"))
        assertEquals(
            "http://h:8080/timeshift/user/pass/60/2023-11-15:01-13/42.ts",
            build("http://h:8080/live/user/pass/42.ts", CatchupType.XTREAM, zone = ZoneId.of("Europe/Moscow")),
        )
        assertEquals(
            "http://h:8080/timeshift/user/pass/60/2023-11-14:22-13/42.ts",
            build("http://h:8080/user/pass/42", CatchupType.XTREAM),
        )
        assertNull(build("http://h/x", CatchupType.DEFAULT))
        assertNull(build("http://h/x", CatchupType.STALKER))
    }
}
