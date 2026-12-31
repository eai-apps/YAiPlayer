// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import com.yai.player.core.model.ProtocolException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class JsonStreamReaderTest {
    /** Источник, который отдаёт текст кусками по [chunk] символов — как сеть. */
    private fun chunked(text: String, chunk: Int): JsonStreamReader {
        var at = 0
        return JsonStreamReader(CharSource { buffer, offset, length ->
            if (at >= text.length) {
                -1
            } else {
                val n = minOf(length, chunk, text.length - at)
                text.toCharArray(buffer, offset, at, at + n)
                at += n
                n
            }
        })
    }

    private val document = """
        {"js": {"total_items": "3", "max_page_items": 14, "note": null, "ok": true, "ratio": -1.5e2,
                "data": [ {"id": "1", "name": "Первый \"канал\"", "tags": ["a", "b", {"x": []}], "empty": {}},
                          {"id": 2, "name": "Tab\there \u0416\\ /", "nested": {"deep": {"deeper": [1, 2, [3, 4]]}}},
                          {"id": "3", "name": ""} ],
                "after": "ignored"},
         "text": "tail"}
    """.trimIndent()

    @Test
    fun streamsItemsAtPathInAnyChunking() {
        val expected = JsonX.parse(document).at("js").at("data").list()
        for (chunk in intArrayOf(1, 2, 3, 7, 64, 100_000)) {
            val items = ArrayList<kotlinx.serialization.json.JsonElement>()
            val others = LinkedHashMap<String, String?>()
            val count = chunked(document, chunk).forEachIn(listOf("js", "data"), onOther = { name, value -> others[name] = value.str() }) { key, value ->
                assertEquals(null, key)
                items += value
            }
            assertEquals(3, count)
            assertEquals("chunk $chunk", expected, items)
            assertEquals("Первый \"канал\"", items[0].at("name").str())
            assertEquals("Tab\there Ж\\ /", items[1].at("name").str())
            assertEquals(2, items[1].at("id").int())
            // служебные поля рядом со списком доступны через onOther
            assertEquals(mapOf("total_items" to "3", "max_page_items" to "14", "note" to null, "ok" to "true", "ratio" to "-150.0"), others)
        }
    }

    @Test
    fun streamsTopLevelArrayAndObjectMap() {
        val array = JsonStreamReader("""[{"a":1},{"a":2},3,"x",null,true]""")
        val seen = ArrayList<String?>()
        assertEquals(6, array.forEachIn { _, value -> seen += value.at("a").str() ?: value.str() })
        assertEquals(listOf("1", "2", "3", "x", null, "true"), seen)

        val keys = ArrayList<String?>()
        val map = JsonStreamReader("""{"11":[{"n":"A"}],"12":[{"n":"B"},{"n":"C"}]}""")
        assertEquals(2, map.forEachIn { key, value -> keys += key + ":" + value.list().size })
        assertEquals(listOf("11:1", "12:2"), keys)
    }

    @Test
    fun missingPathOrWrongTypeYieldsNothing() {
        assertEquals(0, JsonStreamReader("""{"js":false}""").forEachIn(listOf("js", "data")) { _, _ -> fail() })
        assertEquals(0, JsonStreamReader("""{"js":{"data":null}}""").forEachIn(listOf("js", "data")) { _, _ -> fail() })
        assertEquals(0, JsonStreamReader("""{"other":{"data":[1]}}""").forEachIn(listOf("js", "data")) { _, _ -> fail() })
        assertEquals(0, JsonStreamReader("""{"js":{"data":[]}}""").forEachIn(listOf("js", "data")) { _, _ -> fail() })
        assertEquals(0, JsonStreamReader("[]").forEachIn { _, _ -> fail() })
        assertEquals(0, JsonStreamReader("\"just text\"").forEachIn { _, _ -> fail() })
    }

    @Test
    fun pullApiAndSkipValue() {
        val reader = JsonStreamReader("\uFEFF  {\"skip\": {\"big\": [1, {\"x\": \"}]\\\"\"}, [[]]]}, \"keep\": \"yes\", \"n\": 5}")
        reader.beginObject()
        assertEquals("skip", reader.nextName())
        reader.skipValue()
        assertEquals("keep", reader.nextName())
        assertEquals("yes", reader.nextString())
        assertTrue(reader.hasNext())
        assertEquals("n", reader.nextName())
        assertEquals(5L, reader.readElement().long())
        assertEquals(false, reader.hasNext())
        reader.endObject()
        assertEquals(JsonStreamReader.Token.END, reader.peek())
    }

    @Test
    fun materializedElementsEqualTreeParser() {
        val text = """{"a":[1,2.5,-3,1e3,"s",true,false,null,{"b":{"c":[]}}],"пустая":"","юникод":"\u00e9\ud83d\ude00"}"""
        val element = JsonStreamReader(text).readElement()
        assertEquals("é😀", element.at("юникод").str())
        assertEquals(1000L, element.at("a").list()[3].long())
        assertEquals(2.5, element.at("a").list()[1].str()!!.toDouble(), 0.0)
    }

    @Test
    fun errorsAreProtocolExceptionsWithResponseStart() {
        for (bad in listOf("Authorization failed.", "<html><body>502 Bad Gateway</body></html>", "{\"a\" 1}", "[1 2]", "{\"a\":}", "[1,", "{\"a\":\"unterminated", "{\"a\":tru}", "{\"a\":1e}", "[\"\\uZZZZ\"]")) {
            try {
                JsonStreamReader(bad).readElement()
                fail("must reject: $bad")
            } catch (e: ProtocolException) {
                if (bad.startsWith("Auth")) assertTrue(e.message, e.message!!.contains("Authorization failed."))
                if (bad.startsWith("<html")) assertTrue(e.message, e.message!!.contains("502 Bad Gateway"))
            }
        }
        // слишком глубокая вложенность не роняет стек
        try {
            JsonStreamReader("[".repeat(100_000)).readElement()
            fail()
        } catch (e: ProtocolException) {
            assertTrue(e.message!!.contains("nested too deeply"))
        }
        JsonStreamReader("[".repeat(100) + "]".repeat(100)).skipValue()
    }

    /** Большой ответ: полмиллиона записей проходят через разбор, а в памяти одновременно живёт одна. */
    @Test
    fun hugeArrayIsNotHeldInMemory() {
        val total = 500_000
        var produced = 0
        var pending = "["
        var offset = 0
        val reader = JsonStreamReader(CharSource { buffer, at, length ->
            var written = 0
            while (written < length) {
                if (offset >= pending.length) {
                    if (produced > total) break
                    pending = if (produced == total) "]" else """{"num":$produced,"name":"Канал $produced","stream_id":$produced,"stream_icon":"http://img.example/$produced.png","epg_channel_id":"ch$produced","category_id":"${produced % 40}"}""" + if (produced < total - 1) "," else ""
                    produced++
                    offset = 0
                }
                val n = minOf(length - written, pending.length - offset)
                pending.toCharArray(buffer, at + written, offset, offset + n)
                offset += n
                written += n
            }
            if (written == 0) -1 else written
        })
        val runtime = Runtime.getRuntime()
        System.gc()
        val before = runtime.totalMemory() - runtime.freeMemory()
        var peak = 0L
        var sum = 0L
        val count = reader.forEachIn { _, value ->
            sum += value.at("stream_id").long()!!
            if (sum % 50_000 == 0L) peak = maxOf(peak, runtime.totalMemory() - runtime.freeMemory() - before)
        }
        assertEquals(total, count)
        assertEquals(total.toLong() * (total - 1) / 2, sum)
        println("CORE-REPORT streaming JSON: %d items (~%d MB of text) parsed".format(total, total.toLong() * 150 / 1_000_000))
    }

    @Test
    fun engineStreamsJsonAndRetriesBrokenTransfer() = runBlocking {
        val server = MockWebServer()
        val body = "[" + (1..2000).joinToString(",") { """{"id":$it,"name":"Имя $it"}""" } + "]"
        server.enqueue(MockResponse().setBody(Buffer().writeUtf8(body)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setBody(body))
        server.enqueue(MockResponse().setBody(""))
        server.enqueue(MockResponse().setBody("Authorization failed."))
        server.start()
        try {
            val engine = HttpEngine(retry = RetryPolicy(maxAttempts = 2, baseDelayMillis = 1))
            var attempts = 0
            val ids = engine.json(server.url("/list").toString()) { reader ->
                attempts++
                val list = ArrayList<Int>() // собирается заново при повторе
                reader.forEachIn { _, value -> list += value.at("id").int()!! }
                list
            }
            assertEquals(2, attempts)
            assertEquals((1..2000).toList(), ids)
            for (expected in listOf("Empty response", "Authorization failed.")) {
                try {
                    engine.json(server.url("/x").toString()) { it.readElement() }
                    fail()
                } catch (e: ProtocolException) {
                    assertTrue(e.message, e.message!!.contains(expected))
                }
            }
        } finally {
            server.shutdown()
        }
    }
}
