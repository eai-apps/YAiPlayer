// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.shared

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class BridgeTest {
    @Test fun toneLimitsOutputAndShapesSpeech() {
        val flat = CoreBridge.tone("",0.0,0.0,0.0,false,"")
        assertTrue(flat.all { it == 0.0 })
        val voice = CoreBridge.tone("",0.0,0.0,0.0,true,"")
        assertTrue(voice[7] > voice[1])
        val shaped = CoreBridge.tone("toneBass",12.0,0.0,-2.0,false,"9,0,0")
        assertEquals(18.0,shaped[1],0.0001)
        assertTrue(shaped.drop(1).all { it + shaped[0] <= 0.0 })
    }

    @Test fun archiveUsesPlaylistTemplateAndCurrentTime() {
        val batch = CoreBridge.playlistText("""#EXTM3U
            |#EXTINF:-1 catchup="append" catchup-days="3" catchup-source="?from={utc}&length={duration}",One
            |https://example.invalid/live/1.m3u8""".trimMargin())
        val channel = batch.channels.single()
        val rule = requireNotNull(channel.catchup)
        assertEquals(3, rule.days)
        assertEquals("stream?from=100&length=90", CoreBridge.archive("stream", rule.type.name, rule.source.orEmpty(), 100,90,200))
        assertEquals("stream?utc=100&lutc=200", CoreBridge.archive("stream", "SHIFT", "",100,90,200))
        assertEquals("", CoreBridge.archive("stream","SHIFT","",300,90,200))
    }

    @Test fun guideRetainsEveryAddressAndChannel() {
        val sources = (1..4).map { "https://example.invalid/guide/$it.xml" }
        val text = buildString {
            appendLine("#EXTM3U url-tvg=\"" + sources.joinToString(",") + "\"")
            for (i in 1..96) {
                appendLine("#EXTINF:-1 tvg-id=\"$i\",Station $i")
                appendLine("https://example.invalid/live/$i.ts")
            }
        }
        val playlist = CoreBridge.playlistText(text)
        assertEquals(sources, playlist.guideUrls)
        assertEquals(96, playlist.channels.size)
        val seen = mutableSetOf<String>()
        for (page in 0..3) {
            val xml = buildString {
                append("<tv>")
                for (i in page * 24 + 1..(page + 1) * 24) {
                    append("""<programme channel="$i" start="20261228090000 +0000" stop="20261228100000 +0000"><title>Event $i</title></programme>""")
                }
                append("</tv>")
            }
            guide(xml, playlist.channels.map { GuideTarget(it.id, it.name, it.tvgId.orEmpty(), "", 0) }).forEach { row ->
                seen += playlist.channels.single { it.id == row.channel }.tvgId.orEmpty()
            }
        }
        assertEquals(playlist.channels.mapNotNull { it.tvgId }.toSet(), seen)
    }

    @Test fun xmlGuidePreservesTimeZoneAndEntities() {
        val raw = """<tv><programme channel="a" start="20261228090000 +0100" stop="20261228100000 +0100"><title>A &amp; B</title></programme></tv>"""
        val event = guide(raw, listOf(GuideTarget("a", "a", "a", "", 0))).single()
        assertEquals("A & B", event.title)
        assertEquals(3600L, event.stop - event.start)
        assertEquals(8L, event.start / 3600 % 24)
    }

    @Test fun cataloguesAndEpisodeRequests() {
        MockWebServer().use { server ->
            val session = UUID.randomUUID().toString()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl ?: return MockResponse().setResponseCode(400)
                    val action = url.queryParameter("action")
                    val payload = when (action) {
                        "get_live_streams" -> """[{"stream_id":5,"name":"Live"}]"""
                        "get_vod_streams" -> """[{"stream_id":8,"name":"Movie","container_extension":"mkv"}]"""
                        "get_series" -> """[{"series_id":4,"name":"Show"}]"""
                        "get_series_info" -> """{"episodes":{"2":[{"id":"11","season":2,"episode_num":3,"title":"Night","container_extension":"mkv"}]}}"""
                        "handshake" -> """{"js":{"token":"$session"}}"""
                        "get_profile" -> """{"js":{"id":"3","status":0}}"""
                        "get_all_channels" -> """{"js":{"data":[{"id":"9","name":"Sky","cmd":"test"}]}}"""
                        "get_epg_info" -> """{"js":{"data":{"9":[{"id":"7","name":"Day","start_timestamp":100,"stop_timestamp":200}]}}}"""
                        "get_ordered_list" -> """{"js":{"total_items":0,"max_page_items":10,"data":[]}}"""
                        "create_link" -> """{"js":{"cmd":"${server.url("/sample/" + url.queryParameter("series"))}"}}"""
                        null -> """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
                        "get_live_categories", "get_vod_categories", "get_series_categories" -> "[]"
                        else -> """{"js":[]}"""
                    }
                    return MockResponse().setBody(payload)
                }
            }
            server.start()
            fun config(kind: String) = buildJsonObject {
                put("id", "sample")
                put("name", "Sample")
                put("kind", kind)
                put("url", server.url("/").toString())
                put("mac", CoreBridge.generateMac(session))
                if (kind == "xtream") {
                    put("login", UUID.randomUUID().toString())
                    put("password", UUID.randomUUID().toString())
                }
            }.toString()
            fun link(kind: String, action: String, key: String) = runBlocking {
                CoreBridge.link(config(kind), action, key, "test", 0, 0, "")
            }
            val xt = runBlocking { CoreBridge.catalog(config("xtream"), "") }
            assertEquals("", xt.error)
            assertTrue(xt.channels.single().url!!.contains("5.ts"))
            assertTrue(xt.movies.single().url!!.contains("8.mkv"))
            val show = runBlocking { CoreBridge.seasons(config("xtream"), "4") }.series.single()
            assertTrue(show.seasons.single().episodes.single().url!!.contains("11.mkv"))
            assertTrue(runBlocking { CoreBridge.catalog(config("xtream"), "movies,series") }.movies.isEmpty())
            val portal = runBlocking { CoreBridge.catalog(config("stalker"), "") }
            assertEquals("Sky", portal.channels.single().name)
            val rows = ArrayList<GuideRow>()
            val sink = object : GuideSink { @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE") override fun rows(part: List<GuideRow>) { rows.addAll(part) } }
            assertEquals("", runBlocking { CoreBridge.portalGuide(config("stalker"), 0, Long.MAX_VALUE, sink) })
            assertTrue(rows.any { it.title == "Day" && it.channel == "9" && it.event == "7" })
            assertTrue(link("stalker","episode","9|3").endsWith("/sample/3"))
        }
    }

    private fun guide(xml: String, targets: List<GuideTarget>): List<GuideRow> {
        val file = java.io.File.createTempFile("guide", ".xml").apply { deleteOnExit(); writeText(xml) }
        val all = ArrayList<GuideRow>()
        assertEquals("", CoreBridge.xmlGuide(file.path, targets, 0, Long.MAX_VALUE, object : GuideSink {
            override fun rows(rows: List<GuideRow>) { all += rows }
        }))
        return all
    }
}
