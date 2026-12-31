// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.shared

import java.io.File
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreBridgeTest {
    private class Rows : GuideSink {
        val all = ArrayList<GuideRow>()
        override fun rows(rows: List<GuideRow>) { all += rows }
    }

    private fun gz(text: String) = File.createTempFile("guide", ".xml.gz").apply {
        deleteOnExit()
        GZIPOutputStream(outputStream()).use { it.write(text.toByteArray()) }
    }.path

    private val day = "20270101"

    @Test
    fun guideMatchesNamesAndFillsMissingEnd() {
        val path = gz("""<?xml version="1.0" encoding="UTF-8"?><tv>
            <channel id="k1"><display-name>Кинозал</display-name></channel>
            <channel id="k2"><display-name>Спорт 1</display-name></channel>
            <programme start="${day}100000 +0000" channel="k1"><title>A</title></programme>
            <programme start="${day}113000 +0000" channel="k1"><title>B</title></programme>
            <programme start="${day}100000 +0000" stop="${day}110000 +0000" channel="k2"><title>C</title></programme></tv>""")
        val sink = Rows()
        val targets = listOf(GuideTarget("x|1", "Кинозал HD", "", "", 0), GuideTarget("x|2", "Другое", "K2", "", 60))
        assertEquals("", CoreBridge.xmlGuide(path, targets, 0, Long.MAX_VALUE, sink))
        val first = sink.all.filter { it.channel == "x|1" }.sortedBy { it.start }
        assertEquals(listOf("A", "B"), first.map { it.title })
        assertEquals(first[1].start, first[0].stop)
        val second = sink.all.single { it.channel == "x|2" }
        assertEquals(first[0].start + 3600, second.start)
    }

    @Test
    fun guideReadsChannelsListedLast() {
        val path = gz("""<tv><programme start="${day}100000 +0000" stop="${day}110000 +0000" channel="z"><title>A</title></programme>
            <channel id="z"><display-name>Луна</display-name></channel></tv>""")
        val sink = Rows()
        CoreBridge.xmlGuide(path, listOf(GuideTarget("x|1", "Луна", "", "", 0)), 0, Long.MAX_VALUE, sink)
        assertEquals(1, sink.all.size)
    }

    /** Большая программа не должна целиком оседать в памяти. */
    @Test
    fun bigGuideArrivesInParts() {
        val body = buildString {
            append("<tv><channel id=\"a\"><display-name>A</display-name></channel>")
            repeat(60_000) { append("<programme start=\"${day}100000 +0000\" stop=\"${day}110000 +0000\" channel=\"a\"><title>T$it</title><desc>${"x".repeat(100)}</desc></programme>") }
            append("</tv>")
        }
        var parts = 0
        var count = 0
        val sink = object : GuideSink { override fun rows(rows: List<GuideRow>) { parts++; count += rows.size } }
        CoreBridge.xmlGuide(gz(body), listOf(GuideTarget("1", "A", "a", "", 0)), 0, Long.MAX_VALUE, sink)
        assertEquals(60_000, count)
        assertEquals(30, parts)
    }

    @Test
    fun playlistFromFileKeepsGroupOrderAndHeaders() {
        val file = File.createTempFile("list", ".m3u").apply { deleteOnExit() }
        file.writeText("#EXTM3U url-tvg=\"https://example.invalid/a.xml\"\n#EXTINF:-1 group-title=\"Спорт\",Два\n" +
            "#EXTVLCOPT:http-user-agent=Box\nhttps://example.invalid/2.m3u8\n#EXTINF:-1 group-title=\"Кино\",Один\nhttps://example.invalid/1.m3u8\n")
        val result = CoreBridge.playlist(file.path)
        assertEquals(listOf("Спорт", "Кино"), result.groups)
        assertEquals("Box", result.channels.first().headers.asMap()["User-Agent"])
        assertEquals(listOf("https://example.invalid/a.xml"), result.guideUrls)
        assertTrue(CoreBridge.playlist("/nope").error.isNotEmpty())
    }

    @Test
    fun providerGivesCategoryNamesAndKeepsMoviesOnFailure() = runBlocking {
        val server = MockWebServer()
        var login = "1"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.queryParameter("action")) {
                null -> MockResponse().setBody("""{"user_info":{"auth":$login,"status":"Active","exp_date":"1900000000"},"server_info":{}}""")
                "get_live_categories" -> MockResponse().setBody("""[{"category_id":"7","category_name":"Новости"}]""")
                "get_live_streams" -> MockResponse().setBody("""[{"stream_id":5,"name":"Канал","category_id":"7"}]""")
                "get_vod_streams" -> MockResponse().setResponseCode(404)
                else -> MockResponse().setBody("[]")
            }
        }
        server.start()
        val config = """{"id":"s","name":"n","kind":"xtream","url":"${server.url("/")}","login":"u","password":"p","enabled":true}"""
        val result = CoreBridge.catalog(config, "")
        assertEquals("", result.error)
        assertEquals("Новости", result.channels.single().group)
        assertEquals(listOf("Новости"), result.groups)
        assertTrue(result.moviesFailed)
        assertEquals(1_900_000_000L, result.expiresAt)
        login = "0"
        assertEquals("auth", CoreBridge.catalog(config, "").error)
        server.shutdown()
    }

    @Test
    fun deviceAndMac() {
        assertEquals("00:1A:79:AA:BB:CC", CoreBridge.normalizeMac("001a79aabbcc"))
        assertEquals("", CoreBridge.normalizeMac("нет"))
        assertEquals(4, CoreBridge.deviceFor("00:1A:79:AA:BB:CC").size)
        assertEquals(CoreBridge.generateMac("a"), CoreBridge.generateMac("a"))
    }

    @Test
    fun titles() {
        assertEquals("Гарри Поттер (2026)", CoreBridge.title("Гарри Поттер [02 из 08] [ua] [ru]", 2026))
        assertEquals("Фильм [4K] (2024)", CoreBridge.title("Фильм [4K] [ru]", 2024))
        assertEquals("Фильм [EN]", CoreBridge.title("Фильм [EN]", 2024))
        assertEquals("Просто фильм", CoreBridge.title("Просто фильм", 2020))
        assertEquals("[ua]", CoreBridge.title("[ua]", 2020))
    }
}
