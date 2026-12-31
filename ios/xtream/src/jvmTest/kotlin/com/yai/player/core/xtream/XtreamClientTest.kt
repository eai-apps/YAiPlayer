// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xtream

import com.yai.player.core.common.HttpEngine
import com.yai.player.core.common.RetryPolicy
import com.yai.player.core.model.AuthException
import com.yai.player.core.model.Catchup
import com.yai.player.core.model.CatchupType
import com.yai.player.core.model.ContentKind
import com.yai.player.core.model.ProtocolException
import com.yai.player.core.model.Series
import com.yai.player.core.model.StreamRequest
import com.yai.player.core.model.XtreamSource
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class XtreamClientTest {
    private lateinit var server: MockWebServer
    private val seen = ArrayList<String>()
    private val responses = HashMap<String, String>()

    private val authOk = """
        {"user_info":{"username":"user","password":"p@ss","message":"","auth":1,"status":"Active",
          "exp_date":"1798761599","is_trial":"0","active_cons":"1","created_at":"1600000000","max_connections":"2",
          "allowed_output_formats":["m3u8","ts"]},
         "server_info":{"url":"host","port":"8080","https_port":"443","server_protocol":"http",
          "timezone":"Europe/Moscow","timestamp_now":1700000000,"time_now":"2023-11-15 01:13:20"}}
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                seen += url.encodedPath + "?" + (url.encodedQuery ?: "")
                if (url.encodedPath != "/player_api.php") return MockResponse().setResponseCode(404)
                val action = url.queryParameter("action") ?: "auth"
                val body = responses[action] ?: return MockResponse().setResponseCode(404)
                return MockResponse().setBody(body)
            }
        }
        server.start()
        responses["auth"] = authOk
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun base() = server.url("/").toString().trimEnd('/')

    private fun client(format: String = "ts") = XtreamClient(
        XtreamSource("x", "Xtream", base() + "/player_api.php?username=old", "user", "p@ss", liveFormat = format, userAgent = "YAi/1"),
        HttpEngine(retry = RetryPolicy.NONE),
    )

    @Test
    fun authReturnsStatusAndExpiry() = runBlocking {
        val info = client().accountInfo()
        assertEquals(true, info.active)
        assertEquals("Active", info.status)
        assertEquals(1798761599000L, info.expiresAtMillis)
        assertFalse(info.unlimited)
        assertFalse(info.trial)
        assertEquals(2, info.maxConnections)
        assertEquals(1, info.activeConnections)
        assertEquals("Europe/Moscow", info.serverTimezone)
        assertEquals("/player_api.php?username=user&password=p%40ss", seen.single())
    }

    @Test
    fun noExpiryMeansUnlimited() = runBlocking {
        responses["auth"] = """{"user_info":{"auth":1,"status":"Active","exp_date":null},"server_info":{}}"""
        val info = client().accountInfo()
        assertTrue(info.unlimited)
        assertNull(info.expiresAtMillis)
    }

    @Test
    fun expiredAccountIsNotActive() = runBlocking {
        responses["auth"] = """{"user_info":{"auth":1,"status":"Expired","exp_date":"1600000000"},"server_info":{}}"""
        val info = client().accountInfo()
        assertEquals(false, info.active)
        assertEquals(0L, info.daysLeft(System.currentTimeMillis()))
    }

    @Test
    fun wrongPasswordIsAuthError() = runBlocking {
        responses["auth"] = """{"user_info":{"auth":0}}"""
        try {
            client().accountInfo()
            fail("expected AuthException")
        } catch (e: AuthException) {
            assertTrue(e.message!!.contains("wrong username"))
        }
    }

    @Test(expected = ProtocolException::class)
    fun htmlAnswerIsProtocolError(): Unit = runBlocking {
        responses["auth"] = "<html>blocked</html>"
        client().accountInfo()
    }

    @Test
    fun categoriesForAllKinds() = runBlocking {
        responses["get_live_categories"] = """[{"category_id":"1","category_name":"Новости","parent_id":0},{"category_id":2,"category_name":"Спорт","parent_id":1}]"""
        responses["get_vod_categories"] = """[{"category_id":"10","category_name":"Боевики","parent_id":0}]"""
        responses["get_series_categories"] = """{"0":{"category_id":"20","category_name":"Драмы","parent_id":0}}"""
        val client = client()
        val live = client.categories(ContentKind.LIVE)
        assertEquals(listOf("Новости", "Спорт"), live.map { it.name })
        assertNull(live[0].parentId)
        assertEquals("1", live[1].parentId)
        assertEquals("10", client.categories(ContentKind.MOVIE).single().id)
        assertEquals(ContentKind.SERIES, client.categories(ContentKind.SERIES).single().kind)
    }

    @Test
    fun liveStreamsWithArchive() = runBlocking {
        responses["get_live_streams"] = """
            [{"num":1,"name":"Первый","stream_type":"live","stream_id":101,"stream_icon":"http://l/1.png",
              "epg_channel_id":"first.ru","added":"1","category_id":"1","tv_archive":1,"tv_archive_duration":"3","is_adult":"0"},
             {"num":"2","name":"Ночной","stream_id":"102","stream_icon":"","epg_channel_id":null,"category_id":"9",
              "tv_archive":0,"tv_archive_duration":0,"is_adult":"1"},
             {"name":"без id"}]
        """.trimIndent()
        val channels = client().channels("1")
        assertTrue(seen.last().endsWith("action=get_live_streams&category_id=1"))
        assertEquals(2, channels.size)
        val first = channels[0]
        assertEquals("101", first.id)
        assertEquals(1, first.number)
        assertEquals("first.ru", first.tvgId)
        assertEquals("http://l/1.png", first.logo)
        assertEquals(Catchup(CatchupType.XTREAM, 3), first.catchup)
        assertEquals("${base()}/live/user/p%40ss/101.ts", first.url)
        assertEquals("YAi/1", first.headers.userAgent)
        assertNull(channels[1].logo)
        assertNull(channels[1].catchup)
        assertTrue(channels[1].adult)
    }

    @Test
    fun vodAndSeriesLists() = runBlocking {
        responses["get_vod_streams"] = """[{"num":1,"name":"Матрица","stream_type":"movie","stream_id":555,"stream_icon":"http://p/m.jpg","rating":"8.7","added":"1650000000","category_id":"10","container_extension":"mkv"}]"""
        responses["get_series"] = """[{"num":1,"name":"Друзья","series_id":77,"cover":"http://p/f.jpg","plot":"Шестеро друзей","genre":"Комедия","releaseDate":"1994-09-22","rating":"9","category_id":"20"}]"""
        val client = client()
        val movie = client.movies().single()
        assertEquals("555", movie.id)
        assertEquals("mkv", movie.containerExtension)
        assertEquals(1650000000L, movie.addedEpochSeconds)
        assertEquals("${base()}/movie/user/p%40ss/555.mkv", movie.url)
        val series = client.series().single()
        assertEquals("77", series.id)
        assertEquals(1994, series.year)
        assertTrue(series.seasons.isEmpty())
    }

    @Test
    fun seriesInfoWithObjectEpisodes() = runBlocking {
        responses["get_series_info"] = """
            {"seasons":[{"season_number":1,"name":"Сезон первый"},{"season_number":2,"name":"Сезон второй"}],
             "info":{"name":"Друзья","cover":"http://p/f.jpg","plot":"Описание"},
             "episodes":{
               "1":[{"id":"1002","episode_num":2,"title":"Вторая","container_extension":"mp4","info":{"duration_secs":1320,"movie_image":"http://p/e2.jpg","plot":"Сюжет 2"},"season":1},
                    {"id":"1001","episode_num":"1","title":"Первая","container_extension":"mkv","info":{"duration_secs":"1300"},"season":1}],
               "2":[{"id":"2001","episode_num":1,"title":"Снова вместе","container_extension":"mp4","info":[]}]}}
        """.trimIndent()
        val client = client()
        val full = client.seriesDetails(Series(id = "77", name = "Друзья (кратко)"))
        assertTrue(seen.last().endsWith("action=get_series_info&series_id=77"))
        assertEquals("Друзья", full.name)
        assertEquals(listOf(1, 2), full.seasons.map { it.number })
        assertEquals("Сезон первый", full.seasons[0].name)
        assertEquals(listOf("1001", "1002"), full.seasons[0].episodes.map { it.id })
        assertEquals(1300L, full.seasons[0].episodes[0].durationSeconds)
        assertEquals("Сюжет 2", full.seasons[0].episodes[1].plot)
        val s2e1 = full.seasons[1].episodes.single()
        assertEquals(2, s2e1.season)
        assertEquals("${base()}/series/user/p%40ss/2001.mp4", client.streamLink(StreamRequest.EpisodeStream(s2e1)).url)
        // каждая серия получает свою ссылку
        assertEquals(3, full.seasons.flatMap { it.episodes }.map { it.url }.distinct().size)
    }

    @Test
    fun seriesInfoWithArrayEpisodes() = runBlocking {
        responses["get_series_info"] = """{"info":{},"episodes":[[{"id":"1","episode_num":1,"season":3,"container_extension":"mp4"}],[{"id":"2","season":4}]]}"""
        val full = client().seriesDetails(Series(id = "5", name = "X"))
        assertEquals(listOf(3, 4), full.seasons.map { it.number })
        assertEquals("X", full.name)
    }

    @Test
    fun shortEpgIsDecodedFromBase64() = runBlocking {
        responses["get_live_streams"] = """[{"name":"Первый","stream_id":101,"tv_archive":1,"tv_archive_duration":3}]"""
        responses["get_short_epg"] = """
            {"epg_listings":[
              {"id":"2","epg_id":"5","title":"0KTQuNC70YzQvA==","start":"2023-11-14 23:00:00","end":"2023-11-15 00:00:00","description":"","start_timestamp":"1700002800","stop_timestamp":"1700006400"},
              {"id":"1","epg_id":"5","title":"0J3QvtCy0L7RgdGC0Lg=","start":"2023-11-14 22:00:00","end":"2023-11-14 23:00:00","description":"0J7Qv9C40YHQsNC90LjQtQ==","start_timestamp":"1699999200","stop_timestamp":"1700002800","has_archive":1}]}
        """.trimIndent()
        val client = client()
        val channel = client.channels().single()
        val epg = client.programmes(channel)
        assertTrue(seen.last().endsWith("action=get_short_epg&stream_id=101&limit=20"))
        assertEquals(listOf("Новости", "Фильм"), epg.map { it.title })
        assertEquals("Описание", epg[0].description)
        assertEquals(1699999200000L, epg[0].startMillis)
        assertTrue(epg[0].hasArchive)
        assertNull(epg[1].description)
    }

    @Test
    fun fullEpgIsFilteredByTime() = runBlocking {
        responses["get_live_streams"] = """[{"name":"Первый","stream_id":101}]"""
        responses["get_simple_data_table"] = """
            {"epg_listings":[
              {"id":"1","title":"QQ==","start_timestamp":"1000","stop_timestamp":"2000"},
              {"id":"2","title":"Qg==","start_timestamp":"2000","stop_timestamp":"3000"},
              {"id":"3","title":"Qw==","start_timestamp":"3000","stop_timestamp":"4000"}]}
        """.trimIndent()
        val client = client()
        val epg = client.programmes(client.channels().single(), fromMillis = 2_000_000, toMillis = 3_000_000)
        assertEquals(listOf("B"), epg.map { it.title })
    }

    @Test
    fun liveMovieAndTimeshiftLinks() = runBlocking {
        responses["get_live_streams"] = """[{"name":"Первый","stream_id":101,"tv_archive":1,"tv_archive_duration":3},{"name":"Без архива","stream_id":102}]"""
        val client = client(format = "m3u8")
        val (first, second) = client.channels()
        assertEquals("${base()}/live/user/p%40ss/101.m3u8", client.streamLink(StreamRequest.Live(first)).url)
        // 1700000000 = 2023-11-14 22:13:20 UTC = 2023-11-15 01:13 по Москве (пояс сервера)
        val archive = client.streamLink(StreamRequest.Archive(first, 1_700_000_000, 3500))
        assertEquals("${base()}/timeshift/user/p%40ss/59/2023-11-15:01-13/101.ts", archive.url)
        assertEquals("YAi/1", archive.headers.userAgent)
        try {
            client.streamLink(StreamRequest.Archive(second, 1_700_000_000, 60))
            fail("expected UnsupportedSourceOperation")
        } catch (e: com.yai.player.core.model.UnsupportedSourceOperation) {
            // у канала нет архива
        }
    }

    @Test
    fun normalizesAddressesAndReadsPlaylistLink() {
        assertEquals("http://host:8080", XtreamUrls.normalizeBase(" http://host:8080/ "))
        assertEquals("http://host:8080", XtreamUrls.normalizeBase("host:8080"))
        assertEquals("http://host:8080", XtreamUrls.normalizeBase("http://host:8080/player_api.php?username=a&password=b"))
        assertEquals("https://host/iptv", XtreamUrls.normalizeBase("https://host/iptv/get.php?username=a"))
        val source = XtreamUrls.sourceFromPlaylistUrl("id", "n", "http://host:8080/get.php?username=us%20er&password=pa%26ss&type=m3u_plus&output=ts")!!
        assertEquals("http://host:8080", source.baseUrl)
        assertEquals("us er", source.username)
        assertEquals("pa&ss", source.password)
        assertNull(XtreamUrls.sourceFromPlaylistUrl("id", "n", "http://host/list.m3u"))
        assertEquals("http://host:8080/xmltv.php?username=us%20er&password=pa%26ss", XtreamUrls.xmltv(source))
    }

    @Test
    fun vodMovieDetailsFull() = runBlocking {
        responses["get_vod_info"] = """
            {"info":{"name":"Интерстеллар","description":"Команда исследователей отправляется сквозь червоточину","director":"Кристофер Нолан",
                     "actors":"Мэттью Макконахи, Энн Хэтэуэй, Джессика Честейн","genre":"Фантастика, Драма","releasedate":"2014-11-07",
                     "rating":"8.7","duration_secs":10140,"cover_big":"http://p/cover.jpg","backdrop_path":["http://p/back.jpg"],
                     "youtube_trailer":"https://youtube.com/watch?v=trailer1","country":"США, Великобритания","age":"12+","tmdb_id":"157336"},
             "movie_data":{"stream_id":"404","name":"Интерстеллар","container_extension":"mp4"}}
        """.trimIndent()
        val client = client()
        val details = client.movieDetails("404")
        assertTrue(seen.last().endsWith("action=get_vod_info&vod_id=404"))
        assertEquals("404", details.id)
        assertEquals("Интерстеллар", details.name)
        assertEquals("Кристофер Нолан", details.director)
        assertEquals(listOf("Мэттью Макконахи", "Энн Хэтэуэй", "Джессика Честейн"), details.cast)
        assertEquals(listOf("Фантастика", "Драма"), details.genres)
        assertEquals(2014, details.year)
        assertEquals("8.7", details.rating)
        assertEquals(10140L, details.durationSeconds)
        assertEquals("http://p/cover.jpg", details.poster)
        assertEquals("http://p/back.jpg", details.backdrop)
        assertEquals("https://youtube.com/watch?v=trailer1", details.trailerUrl)
        assertEquals("США, Великобритания", details.country)
        assertEquals("12+", details.ageRating)
        assertEquals("157336", details.tmdbId)
    }

    @Test
    fun vodMovieDetailsEmptyAndTolerant() = runBlocking {
        responses["get_vod_info"] = """{"info":{},"movie_data":{}}"""
        val client = client()
        val details = client.movieDetails("999")
        assertEquals("999", details.id)
        assertNull(details.name)
        assertNull(details.year)
        assertTrue(details.cast.isEmpty())
        assertTrue(details.genres.isEmpty())

        // Проверка терпимости к типам: массив в actors/genre, длительность "01:45:00", backdrop строкой
        responses["get_vod_info"] = """
            {"info":{"name":"Фильм","actors":["Актёр 1","Актёр 2"],"genre":["Боевик","Триллер"],"duration":"01:45:30",
                     "backdrop_path":"http://p/bg.jpg","year":"2022","rating_5based":4.5},
             "movie_data":{"stream_id":888}}
        """.trimIndent()
        val details2 = client.movieDetails(com.yai.player.core.model.Movie(id = "888", name = "Запасное"))
        assertEquals("888", details2.id)
        assertEquals("Фильм", details2.name)
        assertEquals(listOf("Актёр 1", "Актёр 2"), details2.cast)
        assertEquals(listOf("Боевик", "Триллер"), details2.genres)
        assertEquals(1 * 3600 + 45 * 60 + 30L, details2.durationSeconds)
        assertEquals(2022, details2.year)
        assertEquals("http://p/bg.jpg", details2.backdrop)
    }
}

/** Большие ответы и потоковое чтение. */
class XtreamStreamingTest {
    private fun source(server: MockWebServer) = XtreamSource("x", "X", server.url("/").toString(), "user", "pass")

    private fun bigList(count: Int): okio.Buffer {
        val buffer = okio.Buffer()
        buffer.writeUtf8("[")
        for (i in 1..count) {
            if (i > 1) buffer.writeUtf8(",")
            buffer.writeUtf8("""{"num":$i,"name":"Фильм номер $i","stream_type":"movie","stream_id":$i,"stream_icon":"http://img.example/posters/$i.jpg","rating":"7.$i","added":"16500$i","category_id":"${i % 50}","container_extension":"mkv","custom_sid":"","direct_source":""}""")
        }
        buffer.writeUtf8("]")
        return buffer
    }

    @Test
    fun hundredThousandMoviesAreStreamedOneByOne() = runBlocking {
        val server = MockWebServer()
        val total = 120_000
        val body = bigList(total)
        val megabytes = body.size / 1_000_000
        server.enqueue(MockResponse().setBody(body))
        server.start()
        try {
            val client = XtreamClient(source(server), HttpEngine(retry = RetryPolicy.NONE))
            var sum = 0L
            var last: com.yai.player.core.model.Movie? = null
            val count = client.forEachMovie { movie ->
                sum += movie.id.toLong()
                last = movie
            }
            assertEquals(total, count)
            assertEquals(total.toLong() * (total + 1) / 2, sum)
            assertEquals("Фильм номер $total", last!!.name)
            assertTrue(last!!.url!!.endsWith("/movie/user/pass/$total.mkv"))
            println("CORE-REPORT Xtream get_vod_streams: $total items, $megabytes MB response streamed item by item")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun listEndpointsDetectAuthFailureAndObjectMaps() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"user_info":{"auth":0}}"""))
        server.enqueue(MockResponse().setBody("""{"1":{"stream_id":5,"name":"A"},"2":{"stream_id":6,"name":"B"},"3":{"name":"без id"}}"""))
        server.enqueue(MockResponse().setBody("[]"))
        server.enqueue(MockResponse().setResponseCode(403))
        server.start()
        try {
            val client = XtreamClient(source(server), HttpEngine(retry = RetryPolicy.NONE))
            try {
                client.channels()
                fail("expected AuthException")
            } catch (e: AuthException) {
                assertTrue(e.message!!.contains("wrong username"))
            }
            assertEquals(listOf("5", "6"), client.channels().map { it.id })
            assertTrue(client.movies().isEmpty())
            try {
                client.series()
                fail("expected AuthException")
            } catch (e: AuthException) {
                assertTrue(e.message!!.contains("403"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun interruptedCallbackStreamIsNotRetried() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(bigList(5000)).setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setBody(bigList(5000)).setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setBody(bigList(5000)))
        server.start()
        try {
            val client = XtreamClient(source(server), HttpEngine(retry = RetryPolicy(maxAttempts = 3, baseDelayMillis = 1)))
            var seen = 0
            try {
                client.forEachMovie { seen++ }
                fail("expected NetworkException")
            } catch (e: com.yai.player.core.common.NetworkException) {
                assertTrue(seen in 1 until 5000)
                assertEquals(1, server.requestCount) // повтора не было: уже отданные записи не дублируются
            }
            // обычный список при обрыве повторяется и приходит целиком, без дублей
            assertEquals(5000, client.movies().size)
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
