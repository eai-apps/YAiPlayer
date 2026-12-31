// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.stalker

import com.yai.player.core.common.HttpEngine
import com.yai.player.core.common.RetryPolicy
import com.yai.player.core.model.AuthException
import com.yai.player.core.model.Catchup
import com.yai.player.core.model.CatchupType
import com.yai.player.core.model.ContentKind
import com.yai.player.core.model.Programme
import com.yai.player.core.model.ProtocolException
import com.yai.player.core.model.Series
import com.yai.player.core.model.StalkerSource
import com.yai.player.core.model.StreamRequest
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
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
import java.util.Collections

class StalkerClientTest {
    private lateinit var server: MockWebServer
    private val mac = "00:1A:79:AA:BB:CC"

    // --- поведение поддельного портала ---
    private var apiPath = "/stalker_portal/server/load.php"
    private var handshakes = 0
    private var requireLogin = false
    private var doAuthRejects = false
    private var loggedIn = false
    private var blocked = false
    private val expiredTokens = Collections.synchronizedSet(HashSet<String>())
    private val handlers = HashMap<String, (HttpUrl) -> String>()
    private val requests = Collections.synchronizedList(ArrayList<RecordedRequest>())

    private fun actions() = requests.map { it.requestUrl!!.queryParameter("type") + "/" + it.requestUrl!!.queryParameter("action") }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (url.encodedPath != apiPath) return MockResponse().setResponseCode(404).setBody("not found")
                requests += request
                val key = url.queryParameter("type") + "/" + url.queryParameter("action")
                val token = request.getHeader("Authorization")?.removePrefix("Bearer ")
                if (key == "stb/handshake") {
                    handshakes++
                    return js("""{"token":"T$handshakes","random":"r$handshakes"}""")
                }
                if (token == null || token in expiredTokens) return MockResponse().setBody("Authorization failed.")
                return when (key) {
                    "stb/get_profile" -> when {
                        blocked -> js("""{"id":"7","status":1,"block_msg":"Оплатите услугу"}""")
                        requireLogin && !loggedIn -> js("""{"id":null,"status":2,"msg":"auth required"}""")
                        else -> js("""{"id":"7","name":"7","mac":"$mac","status":0,"expire_billing_date":"2026-12-31 23:59:59","default_timezone":"Europe/Kiev"}""")
                    }
                    "stb/do_auth" -> {
                        loggedIn = !doAuthRejects && url.queryParameter("login") == "ivan" && url.queryParameter("password") == "secret"
                        js(if (loggedIn) "true" else "false")
                    }
                    "stb/auth_simple" -> {
                        loggedIn = url.queryParameter("login") == "ivan" && url.queryParameter("password") == "secret"
                        js(if (loggedIn) "true" else "false")
                    }
                    else -> try {
                        handlers[key]?.let { js(it(url)) } ?: MockResponse().setResponseCode(404)
                    } catch (e: IllegalStateException) {
                        MockResponse().setResponseCode(500) // обработчик «сломался» — портал отвечает ошибкой
                    }
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun js(content: String) = MockResponse().setBody("""{"js":$content,"text":""}""")

    private fun base() = server.url("/").toString()

    private fun client(
        portal: String = base() + "stalker_portal/c/",
        login: String? = null,
        password: String? = null,
        macAddress: String? = mac,
        authMode: StalkerAuthMode = StalkerAuthMode.DO_AUTH,
    ) = StalkerClient(
        StalkerSource("st", "Портал", portal, mac = macAddress, login = login, password = password, timezone = "Europe/Kiev"),
        HttpEngine(retry = RetryPolicy.NONE),
        clock = { 1_700_000_000 },
        authMode = authMode,
    )

    // --- вход ---

    @Test
    fun handshakeProfileAndHeaders() = runBlocking {
        val info = client().accountInfo()
        assertEquals(true, info.active)
        assertEquals(1798754399000L, info.expiresAtMillis) // 2026-12-31 23:59:59 по Киеву
        assertEquals(listOf("stb/handshake", "stb/get_profile", "account_info/get_main_info"), actions())

        val handshake = requests[0]
        assertNull(handshake.getHeader("Authorization"))
        assertEquals("1-xml", handshake.requestUrl!!.queryParameter("JsHttpRequest"))
        assertEquals(StalkerDevice.USER_AGENT, handshake.getHeader("User-Agent"))
        assertTrue(handshake.getHeader("User-Agent")!!.contains("MAG200 stbapp ver: 2 rev: 250"))
        assertEquals("Model: MAG250; Link: WiFi", handshake.getHeader("X-User-Agent"))
        assertEquals("mac=$mac; stb_lang=ru; timezone=Europe/Kiev", handshake.getHeader("Cookie"))
        assertEquals(base() + "stalker_portal/c/", handshake.getHeader("Referer"))

        val profile = requests[1]
        val device = StalkerDevice.from(StalkerSource("x", "x", "http://h/", mac = mac))
        val q = profile.requestUrl!!
        assertEquals("Bearer T1", profile.getHeader("Authorization"))
        assertEquals(device.serialNumber, q.queryParameter("sn"))
        assertEquals(device.deviceId, q.queryParameter("device_id"))
        assertEquals(device.deviceId2, q.queryParameter("device_id2"))
        assertEquals(device.signature, q.queryParameter("signature"))
        assertEquals("MAG250", q.queryParameter("stb_type"))
        assertEquals("1700000000", q.queryParameter("timestamp"))
        assertTrue(q.queryParameter("metrics")!!.contains("\"random\":\"r1\""))
    }

    @Test
    fun findsApiAmongCandidates() = runBlocking {
        apiPath = "/server/load.php"
        val client = client(portal = base() + "c/")
        client.accountInfo()
        assertEquals(1, handshakes)
        // portal.php ответил 404, load.php подошёл и запомнен
        handlers["itv/get_genres"] = { """[{"id":"1","title":"Новости"}]""" }
        assertEquals(1, client.categories(ContentKind.LIVE).size)
        assertTrue(requests.all { it.requestUrl!!.encodedPath == "/server/load.php" })
    }

    @Test
    fun portalWithoutApiIsReported() = runBlocking {
        apiPath = "/nowhere.php"
        try {
            client().accountInfo()
            fail("expected ProtocolException")
        } catch (e: ProtocolException) {
            assertTrue(e.message!!.contains("portal API not found"))
        }
    }

    @Test
    fun loginAndPasswordWithoutMac() = runBlocking {
        requireLogin = true
        val client = client(login = "ivan", password = "secret", macAddress = null)
        val info = client.accountInfo()
        assertEquals(true, info.active)
        assertEquals(
            listOf("stb/handshake", "stb/get_profile", "stb/do_auth", "stb/get_profile", "account_info/get_main_info"),
            actions(),
        )
        val auth = requests[2].requestUrl!!
        assertEquals("ivan", auth.queryParameter("login"))
        assertEquals("secret", auth.queryParameter("password"))
        assertEquals(client.device.deviceId, auth.queryParameter("device_id"))
        assertEquals("0", requests[1].requestUrl!!.queryParameter("auth_second_step"))
        assertEquals("1", requests[3].requestUrl!!.queryParameter("auth_second_step"))
        assertTrue(requests[0].getHeader("Cookie")!!.startsWith("mac=00:1A:79:"))
    }

    @Test
    fun wrongPasswordIsAuthError() = runBlocking {
        requireLogin = true
        try {
            client(login = "ivan", password = "oops").accountInfo()
            fail("expected AuthException")
        } catch (e: AuthException) {
            assertTrue(e.message!!.contains("wrong login or password"))
        }
    }

    @Test
    fun loginRequiredButNotGiven() = runBlocking {
        requireLogin = true
        try {
            client().accountInfo()
            fail("expected AuthException")
        } catch (e: AuthException) {
            assertTrue(e.message!!.contains("requires login"))
        }
    }

    @Test
    fun blockedDeviceIsAuthErrorWithPortalMessage() = runBlocking {
        blocked = true
        try {
            client().accountInfo()
            fail("expected AuthException")
        } catch (e: AuthException) {
            assertTrue(e.message!!.contains("Оплатите услугу"))
        }
    }

    @Test
    fun reauthorizesWhenTokenExpires() = runBlocking {
        handlers["itv/get_genres"] = { """[{"id":"*","title":"All"},{"id":"1","title":"Новости","censored":"0"},{"id":"9","title":"Взрослые","censored":1}]""" }
        val client = client()
        assertEquals(2, client.categories(ContentKind.LIVE).size)
        expiredTokens += "T1"
        val genres = client.categories(ContentKind.LIVE)
        assertEquals(listOf("Новости", "Взрослые"), genres.map { it.name })
        assertTrue(genres[1].adult)
        assertEquals(2, handshakes)
        assertEquals("Bearer T2", requests.last().getHeader("Authorization"))
    }

    @Test
    fun givesUpWhenPortalKeepsRejecting() = runBlocking {
        handlers["itv/get_genres"] = { "[]" }
        val client = client()
        client.accountInfo()
        expiredTokens += listOf("T1", "T2")
        try {
            client.categories(ContentKind.LIVE)
            fail("expected AuthException")
        } catch (e: AuthException) {
            assertEquals(2, handshakes) // один повторный вход, без зацикливания
        }
    }

    // --- подписка ---

    @Test
    fun expiryFromMainInfoPhoneField() = runBlocking {
        handlers["account_info/get_main_info"] = { """{"mac":"$mac","phone":"December 31, 2027, 11:59 pm","tariff_plan":"Премиум"}""" }
        val info = client().accountInfo()
        assertEquals(1830290340000L, info.expiresAtMillis) // 2027-12-31 23:59 по Киеву
        assertEquals("Премиум", info.tariff)
        assertFalse(info.unlimited)
    }

    @Test
    fun zeroDateInAccountFallsBackToProfileDate() = runBlocking {
        handlers["account_info/get_main_info"] = { """{"end_date":"0000-00-00 00:00:00"}""" }
        val client = StalkerClient(
            StalkerSource("st", "П", base() + "stalker_portal/c/", mac = mac),
            HttpEngine(retry = RetryPolicy.NONE),
        )
        // профиль поддельного портала содержит дату, но первой идёт запись аккаунта без срока
        val info = client.accountInfo()
        assertEquals(1798754399000L, info.expiresAtMillis)
    }

    // --- каналы ---

    private val channelsJson = """
        {"data":[
          {"id":"11","name":"Первый","number":"1","cmd":"ffmpeg http://localhost/ch/11","logo":"1.png","tv_genre_id":"1",
           "xmltv_id":"first","tv_archive":"1","tv_archive_duration":"72","censored":"0"},
          {"id":"12","name":"Спорт","number":2,"cmds":[{"id":"5","url":"ffrt http://cdn.example/sport.m3u8"}],
           "logo":"http://img.example/s.png","tv_genre_id":"2","enable_tv_archive":0,"censored":"1"},
          {"name":"без id"}]}
    """.trimIndent()

    @Test
    fun allChannels() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        val client = client()
        val channels = client.channels()
        assertEquals(2, channels.size)
        val first = channels[0]
        assertEquals("11", first.id)
        assertEquals(1, first.number)
        assertEquals("first", first.tvgId)
        assertEquals("1", first.categoryId)
        assertEquals("ffmpeg http://localhost/ch/11", first.cmd)
        assertEquals(base() + "stalker_portal/misc/logos/320/1.png", first.logo)
        assertEquals(Catchup(CatchupType.STALKER, 3), first.catchup)
        assertEquals("ffrt http://cdn.example/sport.m3u8", channels[1].cmd)
        assertEquals("http://img.example/s.png", channels[1].logo)
        assertNull(channels[1].catchup)
        assertTrue(channels[1].adult)
        assertEquals(listOf("Спорт"), client.channels("2").map { it.name })
    }

    @Test
    fun fallsBackToPagedChannelList() = runBlocking {
        handlers["itv/get_all_channels"] = { """{"data":[]}""" }
        handlers["itv/get_ordered_list"] = { url ->
            val page = url.queryParameter("p")!!.toInt()
            val items = (1..2).map { (page - 1) * 2 + it }.filter { it <= 5 }
                .joinToString(",") { """{"id":"$it","name":"Канал $it","number":"$it","cmd":"ffmpeg http://s/$it","tv_genre_id":"1"}""" }
            """{"total_items":"5","max_page_items":2,"cur_page":$page,"data":[$items]}"""
        }
        val channels = client().channels()
        assertEquals(listOf("1", "2", "3", "4", "5"), channels.map { it.id })
        val pages = requests.filter { it.requestUrl!!.queryParameter("action") == "get_ordered_list" }
            .map { it.requestUrl!!.queryParameter("p") }.sortedBy { it }
        assertEquals(listOf("1", "2", "3"), pages)
        assertEquals("*", requests.last { it.requestUrl!!.queryParameter("action") == "get_ordered_list" }.requestUrl!!.queryParameter("genre"))
    }

    @Test
    fun liveLinkViaCreateLink() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        handlers["itv/create_link"] = { url ->
            assertEquals("ffmpeg http://localhost/ch/11", url.queryParameter("cmd"))
            """{"id":"11","cmd":"ffmpeg http://stream.example:8080/live/abc/11.ts?play_token=XYZ","streamer_id":0}"""
        }
        val client = client()
        val link = client.streamLink(StreamRequest.Live(client.channels()[0]))
        assertEquals("http://stream.example:8080/live/abc/11.ts?play_token=XYZ", link.url)
        assertEquals(StalkerDevice.USER_AGENT, link.headers.userAgent)
    }

    @Test
    fun liveLinkFallsBackToChannelCmd() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        handlers["itv/create_link"] = { """{"cmd":"","error":"link_fault"}""" }
        val client = client()
        val (first, sport) = client.channels()
        assertEquals("http://cdn.example/sport.m3u8", client.streamLink(StreamRequest.Live(sport)).url)
        // localhost в команде заменяется адресом портала
        assertEquals(base() + "ch/11", client.streamLink(StreamRequest.Live(first)).url)
    }

    // --- видеоклуб ---

    private fun vodHandlers() {
        handlers["vod/get_categories"] = { """[{"id":"*","title":"Все"},{"id":"3","title":"Боевики"}]""" }
        handlers["vod/get_ordered_list"] = { url ->
            assertEquals("3", url.queryParameter("category"))
            when (url.queryParameter("p")) {
                "1" -> """{"total_items":3,"max_page_items":2,"data":[
                    {"id":"100","name":"Матрица","o_name":"The Matrix","description":"Нео","year":"1999","time":"136","rating_imdb":"8.7",
                     "genres_str":"фантастика","screenshot_uri":"http://img/m.jpg","cmd":"/media/file_100.mpg","added":"2024-01-02 10:00:00","category_id":"3","series":[]},
                    {"id":"200","name":"Старый сериал","cmd":"/media/file_200.mpg","category_id":"3","series":[1,2,3]}]}"""
                else -> """{"total_items":3,"max_page_items":2,"data":[{"id":"101","name":"Терминатор","cmd":"/media/file_101.mpg","series":[]}]}"""
            }
        }
    }

    @Test
    fun movieCategoriesAndPagedList() = runBlocking {
        vodHandlers()
        val client = client()
        assertEquals(listOf("Боевики"), client.categories(ContentKind.MOVIE).map { it.name })
        val movies = client.movies("3")
        assertEquals(listOf("Матрица", "Терминатор"), movies.map { it.name })
        val m = movies[0]
        assertEquals(1999, m.year)
        assertEquals(136 * 60L, m.durationSeconds)
        assertEquals("8.7", m.rating)
        assertEquals("http://img/m.jpg", m.poster)
        assertEquals("/media/file_100.mpg", m.cmd)

        handlers["vod/create_link"] = { url ->
            assertEquals("/media/file_100.mpg", url.queryParameter("cmd"))
            assertEquals("", url.queryParameter("series"))
            """{"cmd":"ffmpeg http://vod.example/100.mp4?token=1"}"""
        }
        assertEquals("http://vod.example/100.mp4?token=1", client.streamLink(StreamRequest.MovieStream(m)).url)
    }

    @Test
    fun oldStyleSeriesFromVideoClubPassEpisodeNumber() = runBlocking {
        vodHandlers()
        val client = client()
        assertTrue(client.categories(ContentKind.SERIES).isEmpty()) // раздела type=series нет
        val series = client.series("3").single()
        assertEquals("Старый сериал", series.name)
        val episodes = series.seasons.single().episodes
        assertEquals(listOf(1, 2, 3), episodes.map { it.number })
        assertEquals(series, client.seriesDetails(series))

        val asked = ArrayList<String?>()
        handlers["vod/create_link"] = { url ->
            asked += url.queryParameter("series")
            """{"cmd":"ffmpeg http://vod.example/200_${url.queryParameter("series")}.mp4"}"""
        }
        val links = episodes.map { client.streamLink(StreamRequest.EpisodeStream(it)).url }
        assertEquals(listOf("1", "2", "3"), asked)
        // у каждой серии своя ссылка, а не ссылка первой серии
        assertEquals(
            listOf("http://vod.example/200_1.mp4", "http://vod.example/200_2.mp4", "http://vod.example/200_3.mp4"),
            links,
        )
    }

    /** Весь сериал одной записью: номера серий — это «миллион + сезон × 1000 + серия». */
    @Test
    fun mergedSeriesSplitsIntoSeasons() = runBlocking {
        handlers["series/get_categories"] = { "false" }
        handlers["vod/get_ordered_list"] = {
            """{"total_items":1,"max_page_items":14,"data":[{"id":"77","name":"Большой сериал","has_seasons":1,
                "cmd":"ffmpeg http://vod.example/77.mkv","category_id":"3","series":[1001001,1001002,"1002001",1010012]}]}"""
        }
        val client = client()
        val series = client.series().single()
        assertEquals(listOf(1, 2, 10), series.seasons.map { it.number })
        assertEquals(listOf(listOf(1, 2), listOf(1), listOf(12)), series.seasons.map { season -> season.episodes.map { it.number } })
        assertEquals(4, series.seasons.flatMap { it.episodes }.map { it.id }.toSet().size)

        val asked = ArrayList<Pair<String?, String?>>()
        handlers["vod/create_link"] = { url ->
            asked += url.queryParameter("cmd") to url.queryParameter("series")
            """{"cmd":"ffmpeg http://vod.example/ok.mp4"}"""
        }
        client.streamLink(StreamRequest.EpisodeStream(series.seasons.last().episodes.single()))
        assertEquals(listOf<Pair<String?, String?>>("/media/77.mpg" to "1010012"), asked)
    }

    /** Портал не понимает movie_id и отвечает всем каталогом: чужие сериалы не должны стать «сезонами». */
    @Test
    fun portalThatIgnoresMovieIdDoesNotMixSeries() = runBlocking {
        handlers["series/get_categories"] = { """[{"id":"5","title":"Драмы"}]""" }
        var pages = 0
        handlers["series/get_ordered_list"] = { url ->
            pages++
            if (url.queryParameter("search") != null) """{"total_items":1,"max_page_items":14,"data":[{"id":"7","name":"Свой [S01]","cmd":"abc","series":[1,2,3]}]}"""
            else """{"total_items":9000,"max_page_items":14,"data":[{"id":"1","name":"Чужой","cmd":"x","series":[1]},{"id":"2","name":"Ещё чужой","cmd":"y","series":[1]}]}"""
        }
        val full = client().seriesDetails(Series(id = "7", name = "Свой [S01]"))
        assertEquals(listOf(1, 2, 3), full.seasons.single().episodes.map { it.number })
        assertTrue("скачивал весь каталог: $pages", pages <= 2)
    }

    @Test
    fun adultGenreHiddenFromTheCommonListIsAskedSeparately() = runBlocking {
        handlers["itv/get_genres"] = { """[{"id":"*","title":"Все"},{"id":"1","title":"Новости"},{"id":"9","title":"Ночные","censored":1}]""" }
        handlers["itv/get_all_channels"] = { """{"data":[{"id":"12","name":"Второй","number":"2","tv_genre_id":"1","cmd":"ffmpeg http://a/2"},{"id":"11","name":"Первый","number":"1","tv_genre_id":"1","cmd":"ffmpeg http://a/1"}]}""" }
        handlers["itv/get_ordered_list"] = { url ->
            assertEquals("9", url.queryParameter("genre"))
            """{"total_items":1,"max_page_items":14,"data":[{"id":"90","name":"Ночной","number":"300","tv_genre_id":"9","cmd":"ffmpeg http://a/90"}]}"""
        }
        val channels = client().channels()
        assertEquals(listOf("Первый", "Второй", "Ночной"), channels.map { it.name })
    }

    @Test
    fun lostPageIsAskedAgain() = runBlocking {
        var broken = true
        handlers["vod/get_ordered_list"] = { url ->
            val page = url.queryParameter("p")
            if (page == "2" && broken) { broken = false; "oops" }
            else """{"total_items":6,"max_page_items":2,"data":[{"id":"$page-1","name":"Фильм","cmd":"/media/1.mpg"},{"id":"$page-2","name":"Фильм","cmd":"/media/2.mpg"}]}"""
        }
        val report = client().moviesReport()
        assertEquals(0, report.failedPages)
        assertEquals(6, report.items.size)
    }

    @Test
    fun seasonNumberIsNotTakenFromTheTitle() {
        assertEquals(2, seasonNumber("Король гольфа [S02] [05 из 06]"))
        assertEquals(3, seasonNumber("Сезон 3"))
        assertEquals(4, seasonNumber("4 сезон"))
        assertNull(seasonNumber("24 часа"))
        assertNull(seasonNumber("1883"))
    }

    @Test
    fun seriesSectionWithSeasonsAndEpisodes() = runBlocking {
        handlers["series/get_categories"] = { """[{"id":"*","title":"Все"},{"id":"5","title":"Драмы"}]""" }
        handlers["series/get_ordered_list"] = { url ->
            val movieId = url.queryParameter("movie_id")
            val seasonId = url.queryParameter("season_id")
            when {
                movieId == null ->
                    """{"total_items":1,"max_page_items":14,"data":[{"id":"300","name":"Новый сериал","category_id":"5","year":"2020","screenshot_uri":"/img/300.jpg"}]}"""
                seasonId == "0" -> """{"total_items":2,"max_page_items":14,"data":[
                    {"id":"300:2","name":"Сезон 2","cmd":"eyJzZWFzb24iOjJ9","series":[1,2]},
                    {"id":"301","name":"Сезон 1","is_season":true}]}"""
                seasonId == "301" -> """{"total_items":2,"max_page_items":14,"data":[
                    {"id":"901","name":"Начало","series_number":"1","cmd":"/media/901.mpg"},
                    {"id":"902","name":"Продолжение","series_number":"2","cmd":"/media/902.mpg"}]}"""
                else -> """{"total_items":0,"data":[]}"""
            }
        }
        val client = client()
        assertEquals(listOf("Драмы"), client.categories(ContentKind.SERIES).map { it.name })
        val series = client.series("5").single()
        assertEquals("300", series.id)
        assertEquals(base().trimEnd('/') + "/img/300.jpg", series.poster)
        assertTrue(series.seasons.isEmpty())

        val full = client.seriesDetails(series)
        assertEquals(listOf(1, 2), full.seasons.map { it.number })
        assertEquals(listOf("Начало", "Продолжение"), full.seasons[0].episodes.map { it.title })
        assertEquals(listOf(1, 2), full.seasons[1].episodes.map { it.number })

        val calls = ArrayList<Pair<String?, String?>>()
        handlers["vod/create_link"] = { url ->
            calls += url.queryParameter("cmd") to url.queryParameter("series")
            """{"cmd":"ffmpeg http://vod.example/x${calls.size}.mp4"}"""
        }
        client.streamLink(StreamRequest.EpisodeStream(full.seasons[0].episodes[1]))
        client.streamLink(StreamRequest.EpisodeStream(full.seasons[1].episodes[1]))
        assertEquals(listOf("/media/902.mpg" to "", "eyJzZWFzb24iOjJ9" to "2"), calls)
    }

    // --- телепрограмма ---

    @Test
    fun shortEpg() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        handlers["itv/get_short_epg"] = { url ->
            assertEquals("11", url.queryParameter("ch_id"))
            """[{"id":"5002","ch_id":"11","time":"2023-11-15 01:00:00","time_to":"2023-11-15 02:00:00","name":"Кино","descr":""},
                {"id":"5001","ch_id":"11","start_timestamp":"1699999200","stop_timestamp":1700002800,"name":"Новости","descr":"Главное","mark_archive":1}]"""
        }
        val client = client()
        val epg = client.programmes(client.channels()[0])
        assertEquals(listOf("Новости", "Кино"), epg.map { it.title })
        assertEquals(1699999200000L, epg[0].startMillis)
        assertEquals("Главное", epg[0].description)
        assertTrue(epg[0].hasArchive)
        assertEquals(1700002800000L, epg[1].startMillis) // 01:00 по Киеву = 23:00 UTC
        assertEquals("5002", epg[1].id)
    }

    @Test
    fun epgInfoForAllChannels() = runBlocking {
        handlers["itv/get_epg_info"] = { url ->
            assertEquals("6", url.queryParameter("period"))
            """{"data":{"11":[{"id":"1","name":"A","start_timestamp":100,"stop_timestamp":200}],
                        "12":[{"id":"3","name":"C","start_timestamp":300,"stop_timestamp":400},{"id":"2","name":"B","start_timestamp":200,"stop_timestamp":300}]}}"""
        }
        val epg = client().epgInfo(6)
        assertEquals(setOf("11", "12"), epg.keys)
        assertEquals(listOf("B", "C"), epg["12"]!!.map { it.title })
    }

    @Test
    fun archiveLinkUsesProgrammeId() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        handlers["tv_archive/create_link"] = { url ->
            assertEquals("auto /media/5001.mpg", url.queryParameter("cmd"))
            """{"cmd":"ffmpeg http://arch.example/11/5001.m3u8"}"""
        }
        val client = client()
        val channel = client.channels()[0]
        val programme = Programme(channel.id, "Новости", 1699999200000L, 1700002800000L, id = "5001", hasArchive = true)
        val link = client.streamLink(StreamRequest.Archive(channel, 1699999200, 3600, programme))
        assertEquals("http://arch.example/11/5001.m3u8", link.url)
    }

    // --- исправления 0.2.0: сбои страниц, часы, большие ответы ---

    @Test
    fun failedPageIsSkippedAndCounted() = runBlocking {
        handlers["vod/get_ordered_list"] = { url ->
            val page = url.queryParameter("p")!!.toInt()
            if (page == 3) throw IllegalStateException("page 3 is broken") // поддельный сервер ответит 500
            val items = (1..10).joinToString(",") { """{"id":"${(page - 1) * 10 + it}","name":"Фильм ${(page - 1) * 10 + it}","cmd":"/media/x.mpg","series":[]}""" }
            """{"total_items":50,"max_page_items":10,"data":[$items]}"""
        }
        val report = client().moviesReport("3")
        assertEquals(1, report.failedPages)
        assertEquals(5, report.totalPages)
        assertFalse(report.isComplete)
        assertEquals(40, report.items.size)
        assertTrue(report.items.none { it.id.toInt() in 21..30 }) // записей третьей страницы нет, остальные на месте
        assertEquals(40, client().movies("3").size)
    }

    @Test
    fun brokenFirstPageStillFails() = runBlocking {
        handlers["vod/get_ordered_list"] = { throw IllegalStateException("down") }
        try {
            client().moviesReport()
            fail("expected an error")
        } catch (e: com.yai.player.core.model.SourceException) {
            // без первой страницы неизвестно даже число записей
        }
    }

    @Test
    fun expiredTokenOnOnePageIsRecoveredNotCounted() = runBlocking {
        handlers["vod/get_ordered_list"] = { url ->
            val page = url.queryParameter("p")!!.toInt()
            """{"total_items":30,"max_page_items":10,"data":[{"id":"$page","name":"Ф$page","cmd":"/m.mpg"}]}"""
        }
        val client = client()
        client.accountInfo()
        expiredTokens += "T1"
        val report = client.moviesReport()
        assertEquals(0, report.failedPages)
        assertEquals(listOf("1", "2", "3"), report.items.map { it.id }.sorted())
    }

    @Test
    fun rangedProgrammesUseInjectedClock() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        var askedPeriod: String? = null
        handlers["itv/get_epg_info"] = { url ->
            askedPeriod = url.queryParameter("period")
            """{"data":{"11":[{"id":"1","name":"Сейчас","start_timestamp":1700000000,"stop_timestamp":1700003600},
                              {"id":"2","name":"Потом","start_timestamp":1700003600,"stop_timestamp":1700007200},
                              {"id":"3","name":"Поздно","start_timestamp":1700030000,"stop_timestamp":1700033600}],
                        "12":[{"id":"9","name":"Чужой канал","start_timestamp":1700000000,"stop_timestamp":1700003600}]}}"""
        }
        val client = client() // часы клиента стоят на 1 700 000 000 с
        val channel = client.channels()[0]
        val now = 1_700_000_000_000L
        val epg = client.programmes(channel, fromMillis = now, toMillis = now + 5 * 3_600_000L)
        // 5 часов вперёд от часов клиента, а не от настоящего времени (иначе получилось бы 1 — «в прошлом»)
        assertEquals("6", askedPeriod)
        assertEquals(listOf("Сейчас", "Потом"), epg.map { it.title })
    }

    @Test
    fun weekOfEpgForThousandsOfChannelsIsStreamed() = runBlocking {
        val channels = 2000
        val perChannel = 60
        val body = okio.Buffer()
        body.writeUtf8("""{"js":{"data":{""")
        for (c in 1..channels) {
            if (c > 1) body.writeUtf8(",")
            body.writeUtf8("\"$c\":[")
            for (p in 0 until perChannel) {
                if (p > 0) body.writeUtf8(",")
                val start = 1_700_000_000L + p * 3600
                body.writeUtf8("""{"id":"${c * 1000 + p}","ch_id":"$c","name":"Передача $p канала $c","descr":"Описание передачи, достаточно длинное, чтобы ответ был большим","start_timestamp":$start,"stop_timestamp":${start + 3600},"mark_archive":0}""")
            }
            body.writeUtf8("]")
        }
        body.writeUtf8("}},\"text\":\"\"}")
        val megabytes = body.size / 1_000_000
        val big = MockWebServer()
        big.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                return when (url.queryParameter("action")) {
                    "handshake" -> MockResponse().setBody("""{"js":{"token":"T"}}""")
                    "get_profile" -> MockResponse().setBody("""{"js":{"id":"1","status":0}}""")
                    "get_epg_info" -> MockResponse().setBody(body.clone())
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        big.start()
        try {
            val client = StalkerClient(
                StalkerSource("st", "П", big.url("/stalker_portal/c/").toString(), mac = mac),
                HttpEngine(retry = RetryPolicy.NONE), clock = { 1_700_000_000 },
            )
            var programmes = 0
            var largest = 0
            val count = client.forEachEpgChannel(168) { _, list ->
                programmes += list.size
                largest = maxOf(largest, list.size)
            }
            assertEquals(channels, count)
            assertEquals(channels * perChannel, programmes)
            assertEquals(perChannel, largest) // одновременно в памяти — программа одного канала
            println("CORE-REPORT Stalker get_epg_info: $channels channels, $programmes programmes, $megabytes MB response streamed channel by channel")
        } finally {
            big.shutdown()
        }
    }

    @Test
    fun streamedCallsReauthorizeAndAcceptFlatEpg() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        handlers["itv/get_epg_info"] = {
            """{"data":[{"id":"2","ch_id":"12","name":"B","start_timestamp":200,"stop_timestamp":300},
                        {"id":"1","ch_id":"11","name":"A","start_timestamp":100,"stop_timestamp":200},
                        {"id":"3","ch_id":"12","name":"C","start_timestamp":100,"stop_timestamp":200}]}"""
        }
        val client = client()
        assertEquals(2, client.channels().size)
        expiredTokens += "T1" // портал ответит текстом «Authorization failed.» на потоковый запрос
        assertEquals(2, client.channels().size)
        assertEquals(2, handshakes)
        val epg = client.epgInfo(3)
        assertEquals(listOf("C", "B"), epg["12"]!!.map { it.title })
        assertEquals(listOf("A"), epg["11"]!!.map { it.title })
        val report = client.channelsReport("2")
        assertEquals(listOf("Спорт"), report.items.map { it.name })
        assertTrue(report.isComplete)
    }

    // --- 03a: auth_simple и выбор способа входа ---

    @Test
    fun loginWithAuthSimpleSuccess() = runBlocking {
        requireLogin = true
        val client = client(login = "ivan", password = "secret", authMode = StalkerAuthMode.AUTH_SIMPLE)
        val info = client.accountInfo()
        assertEquals(true, info.active)
        assertTrue(actions().contains("stb/auth_simple"))
        assertFalse(actions().contains("stb/do_auth"))
    }

    @Test
    fun loginWithAuthSimpleWrongPassword() = runBlocking {
        requireLogin = true
        try {
            client(login = "ivan", password = "wrong", authMode = StalkerAuthMode.AUTH_SIMPLE).accountInfo()
            fail("expected AuthException")
        } catch (e: AuthException) {
            assertTrue(e.message!!.contains("wrong login or password"))
        }
    }

    @Test
    fun loginWithTryBothModeFallsBackToAuthSimple() = runBlocking {
        requireLogin = true
        doAuthRejects = true // do_auth возвращает false, а auth_simple успешен
        val client = client(login = "ivan", password = "secret", authMode = StalkerAuthMode.TRY_BOTH)
        val info = client.accountInfo()
        assertEquals(true, info.active)
        assertTrue(actions().contains("stb/do_auth"))
        assertTrue(actions().contains("stb/auth_simple"))
    }

    // --- 03b: get_simple_data_table для архива ---

    @Test
    fun pastDaysEpgSimpleDataTable() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        var capturedDate: String? = null
        var capturedPeriod: String? = null
        handlers["itv/get_simple_data_table"] = { url ->
            capturedDate = url.queryParameter("date")
            capturedPeriod = url.queryParameter("period")
            """{"data":[
                {"id":"101","name":"Прошедшая передача 1","start_timestamp":1699900000,"stop_timestamp":1699903600,"descr":"Архивное описание","mark_archive":"1"},
                {"id":"102","name":"Прошедшая передача 2","start_timestamp":1699903600,"stop_timestamp":1699907200,"descr":"Продолжение","mark_archive":1}
            ]}"""
        }
        val client = client()
        val channel = client.channels()[0]
        val from = 1699900000_000L
        val to = 1699907200_000L
        val programmes = client.programmes(channel, fromMillis = from, toMillis = to)
        assertEquals(2, programmes.size)
        assertEquals("Прошедшая передача 1", programmes[0].title)
        assertEquals("Архивное описание", programmes[0].description)
        assertTrue(programmes[0].hasArchive)
        assertEquals("101", programmes[0].id)
        assertEquals("24", capturedPeriod)
        assertTrue(capturedDate!!.matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
    }

    @Test
    fun pastDaysEpgEmptyResponse() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        handlers["itv/get_simple_data_table"] = { """{"data":[]}""" }
        val client = client()
        val channel = client.channels()[0]
        val programmes = client.pastProgrammes(channel, fromMillis = 1699900000_000L, toMillis = 1699907200_000L)
        assertTrue(programmes.isEmpty())
    }

    @Test
    fun pastDaysEpgStringNumbersAndPeriodUnitSeconds() = runBlocking {
        handlers["itv/get_all_channels"] = { channelsJson }
        var capturedPeriod: String? = null
        handlers["itv/get_simple_data_table"] = { url ->
            capturedPeriod = url.queryParameter("period")
            """{"data":[
                {"id":"777","name":"Ночной выпуск","start_timestamp":"1699899000","stop_timestamp":"1699902600"}
            ]}"""
        }
        val client = client()
        val channel = client.channels()[0]
        val list = client.pastProgrammes(
            channel,
            fromMillis = 1699899000_000L,
            toMillis = 1699902600_000L,
            periodHours = 48,
            periodUnit = SimpleDataTablePeriodUnit.SECONDS,
        )
        assertEquals(1, list.size)
        assertEquals("Ночной выпуск", list[0].title)
        assertEquals(1699899000_000L, list[0].startMillis)
        assertEquals((48 * 3600).toString(), capturedPeriod)
    }
}
