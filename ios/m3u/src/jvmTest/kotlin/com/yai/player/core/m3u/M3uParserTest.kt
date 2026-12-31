// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.Charset

class M3uParserTest {
    private fun parse(text: String, charset: Charset = Charsets.UTF_8): Triple<M3uHeader?, List<M3uEntry>, M3uStats> =
        parseBytes(text.toByteArray(charset))

    private fun parseBytes(bytes: ByteArray): Triple<M3uHeader?, List<M3uEntry>, M3uStats> {
        var header: M3uHeader? = null
        val entries = ArrayList<M3uEntry>()
        val stats = M3uParser.parse(ByteArrayInputStream(bytes), onHeader = { header = it }, onEntry = { entries += it })
        return Triple(header, entries, stats)
    }

    @Test
    fun readsHeaderEpgUrls() {
        val (header, _, _) = parse("#EXTM3U url-tvg=\"http://a/epg.xml.gz,http://b/epg.xml\" x-tvg-url=\"http://c/e.xml\" catchup=\"shift\"\n")
        assertEquals(listOf("http://a/epg.xml.gz", "http://b/epg.xml", "http://c/e.xml"), header!!.epgUrls)
        assertEquals("shift", header.attributes["catchup"])
    }

    @Test
    fun readsExtInfAttributesAndName() {
        val (_, entries, stats) = parse(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="first.ru" tvg-name="Первый" tvg-logo="http://l/1.png" group-title="Эфирные, главные" catchup="append" catchup-source="?utc={utc}" catchup-days="5" tvg-rec="3",Первый канал, HD
            http://host/1/index.m3u8
            """.trimIndent(),
        )
        assertEquals(1, stats.entries)
        val e = entries.single()
        assertEquals("Первый канал, HD", e.name)
        assertEquals(-1L, e.durationSeconds)
        assertEquals("first.ru", e.attributes["tvg-id"])
        assertEquals("Первый", e.attributes["tvg-name"])
        assertEquals("http://l/1.png", e.attributes["tvg-logo"])
        assertEquals("Эфирные, главные", e.group)
        assertEquals("append", e.attributes["catchup"])
        assertEquals("?utc={utc}", e.attributes["catchup-source"])
        assertEquals("5", e.attributes["catchup-days"])
        assertEquals("3", e.attributes["tvg-rec"])
        assertEquals("http://host/1/index.m3u8", e.url)
    }

    @Test
    fun readsGroupVlcOptionsKodiPropsAndHeaders() {
        val (_, entries, _) = parse(
            """
            #EXTM3U
            #EXTINF:0,News
            #EXTGRP:Новости
            #EXTVLCOPT:http-user-agent=MyAgent/1.0
            #EXTVLCOPT:http-referrer=http://ref.example/
            #KODIPROP:inputstream.adaptive.license_type=clearkey
            #KODIPROP:inputstream.adaptive.license_key=aa:bb
            #EXTHTTP:{"Origin":"http://o.example"}
            http://host/news.mpd|X-Token=abc%20def
            """.trimIndent(),
        )
        val e = entries.single()
        assertEquals("Новости", e.group)
        assertEquals("MyAgent/1.0", e.vlcOptions["http-user-agent"])
        assertEquals("http://ref.example/", e.vlcOptions["http-referrer"])
        assertEquals("clearkey", e.kodiProps["inputstream.adaptive.license_type"])
        assertEquals("aa:bb", e.kodiProps["inputstream.adaptive.license_key"])
        assertEquals("http://host/news.mpd", e.url)
        assertEquals(mapOf("Origin" to "http://o.example", "X-Token" to "abc def"), e.httpHeaders)
    }

    @Test
    fun groupTitleWinsOverExtGrpAndOptionsDoNotLeakToNextEntry() {
        val (_, entries, _) = parse(
            "#EXTINF:-1 group-title=\"A\",One\n#EXTGRP:B\n#EXTVLCOPT:http-user-agent=UA\nhttp://h/1\n#EXTINF:-1,Two\nhttp://h/2\n",
        )
        assertEquals("A", entries[0].group)
        assertNull(entries[1].group)
        assertTrue(entries[1].vlcOptions.isEmpty())
    }

    @Test
    fun handlesBomAndCrLf() {
        val body = "#EXTM3U url-tvg=\"http://e/x.xml\"\r\n#EXTINF:-1 tvg-id=\"a\",A\r\nhttp://h/a\r\n\r\n#EXTINF:-1,B\r\nhttp://h/b\r\n"
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body.toByteArray()
        val (header, entries, _) = parseBytes(bytes)
        assertEquals(listOf("http://e/x.xml"), header!!.epgUrls)
        assertEquals(listOf("A", "B"), entries.map { it.name })
        assertEquals("http://h/b", entries[1].url)
    }

    @Test
    fun handlesOldMacLineEndings() {
        val (_, entries, _) = parse("#EXTM3U\r#EXTINF:-1,A\rhttp://h/a\r#EXTINF:-1,B\rhttp://h/b")
        assertEquals(listOf("http://h/a", "http://h/b"), entries.map { it.url })
    }

    @Test
    fun fallsBackToWindows1251() {
        val (_, entries, _) = parse("#EXTM3U\n#EXTINF:-1 group-title=\"Кино\",Россия 1\nhttp://h/r1\n", Charset.forName("windows-1251"))
        assertEquals("Россия 1", entries.single().name)
        assertEquals("Кино", entries.single().group)
    }

    @Test
    fun mixedEncodingsAreDecodedPerLine() {
        val bytes = "#EXTINF:-1,Первый\nhttp://h/1\n".toByteArray(Charsets.UTF_8) +
            "#EXTINF:-1,Второй\nhttp://h/2\n".toByteArray(Charset.forName("windows-1251"))
        val (_, entries, _) = parseBytes(bytes)
        assertEquals(listOf("Первый", "Второй"), entries.map { it.name })
    }

    @Test
    fun readsUtf16WithBom() {
        val (_, entries, _) = parse("﻿#EXTM3U\r\n#EXTINF:-1,Канал\r\nhttp://h/k\r\n", Charsets.UTF_16LE)
        assertEquals("Канал", entries.single().name)
    }

    @Test
    fun survivesBrokenLines() {
        val (_, entries, stats) = parse(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="a" tvg-name="Broken "quotes"" group-title="G",Good one
            http://h/1
            это просто мусор
            #EXTINF:-1 tvg-id="lost",No url follows
            #EXTINF:abc tvg-logo="http://l/unclosed,Unclosed quote
            http://h/2
            #EXTINF:-1
            http://h/video/three.ts
            http://h/bare/four.m3u8
            #SOME-UNKNOWN-TAG:1
            #EXTINF:-1 Name without comma
            http://h/5
            """.trimIndent(),
        )
        assertEquals(listOf("http://h/1", "http://h/2", "http://h/video/three.ts", "http://h/bare/four.m3u8", "http://h/5"), entries.map { it.url })
        assertEquals("Good one", entries[0].name)
        assertEquals("a", entries[0].attributes["tvg-id"])
        assertEquals("Unclosed quote", entries[1].name)
        assertEquals("three", entries[2].name)
        assertEquals("four", entries[3].name)
        assertEquals("Name without comma", entries[4].name)
        assertEquals(2, stats.skippedLines) // строка-мусор и #EXTINF без ссылки
    }

    @Test
    fun emptyNameFallsBackToTvgName() {
        val (_, entries, _) = parse("#EXTINF:-1 tvg-name=\"From attr\",\nhttp://h/1\n")
        assertEquals("From attr", entries.single().name)
    }

    @Test
    fun unquotedAttributeValues() {
        val (_, entries, _) = parse("#EXTINF:-1 tvg-id=abc tvg-chno=12 group-title=News,Chan\nhttp://h/1\n")
        val e = entries.single()
        assertEquals("abc", e.attributes["tvg-id"])
        assertEquals("12", e.attributes["tvg-chno"])
        assertEquals("News", e.group)
        assertEquals("Chan", e.name)
    }

    @Test
    fun parsesHugePlaylistAsAStream() {
        val total = 120_000
        var count = 0
        var lastUrl = ""
        val stats = M3uParser.parse(GeneratedPlaylist(total), onEntry = {
            count++
            lastUrl = it.url
        })
        assertEquals(total, count)
        assertEquals(total, stats.entries)
        assertEquals(total * 2 + 1, stats.totalLines)
        assertEquals("http://host/stream/${total - 1}.ts", lastUrl)
    }

    /** Отдаёт плейлист нужного размера по кускам, не создавая его в памяти целиком. */
    private class GeneratedPlaylist(private val total: Int) : InputStream() {
        private var index = -1
        private var chunk = "#EXTM3U\n".toByteArray()
        private var pos = 0

        override fun read(): Int {
            while (pos >= chunk.size) {
                index++
                if (index >= total) return -1
                chunk = "#EXTINF:-1 tvg-id=\"id$index\" tvg-logo=\"http://l/$index.png\" group-title=\"Группа ${index % 50}\",Канал $index\r\nhttp://host/stream/$index.ts\r\n"
                    .toByteArray()
                pos = 0
            }
            return chunk[pos++].toInt() and 0xFF
        }
    }
}
