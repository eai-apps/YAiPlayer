// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

import com.yai.player.core.common.HttpEngine
import com.yai.player.core.common.RetryPolicy
import com.yai.player.core.model.Channel
import com.yai.player.core.model.ProtocolException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.time.ZoneId
import java.util.zip.GZIPOutputStream

class XmltvTest {
    private val sample = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tv SYSTEM "xmltv.dtd" [ <!ENTITY x "y"> ]>
        <!-- комментарий с <programme> внутри -->
        <tv generator-info-name="test">
          <channel id="first.ru">
            <display-name lang="ru">Первый канал</display-name>
            <display-name lang="en">Channel One</display-name>
            <icon src="http://img/first.png"/>
          </channel>
          <channel id="r1"><display-name>Россия 1</display-name></channel>
          <programme start="20231114220000 +0300" stop="20231114230000 +0300" channel="first.ru">
            <title lang="ru">Время &amp; &quot;Новости&quot; &#169;</title>
            <title lang="en">News</title>
            <desc lang="ru"><![CDATA[Итоги дня <b>коротко</b>]]></desc>
            <category>Новости</category>
            <icon src='http://img/p.jpg' />
          </programme>
          <programme start="20231114200000" stop="20231114210000" channel="first.ru"><title>Фильм</title></programme>
          <programme start="20231114190000 +0000" channel="r1"><title>Без окончания 1</title></programme>
          <programme start="20231114193000 +0000" channel="r1"><title>Без окончания 2</title></programme>
          <programme start="мусор" stop="20231114210000" channel="r1"><title>Битая</title></programme>
          <programme start="20231114210000" stop="20231114200000" channel="r1"><title>Конец раньше начала</title></programme>
        </tv>
    """.trimIndent()

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    private fun parse(bytes: ByteArray, shift: Long = 0): Triple<List<XmltvChannel>, List<XmltvProgramme>, XmltvStats> {
        val channels = ArrayList<XmltvChannel>()
        val programmes = ArrayList<XmltvProgramme>()
        val stats = XmltvParser.parse(ByteArrayInputStream(bytes), shiftMillis = shift, onChannel = { channels += it }, onProgramme = { programmes += it })
        return Triple(channels, programmes, stats)
    }

    @Test
    fun parsesChannelsAndProgrammes() {
        val (channels, programmes, stats) = parse(sample.toByteArray())
        assertEquals(XmltvStats(channels = 2, programmes = 4, skipped = 2), stats)
        assertEquals(XmltvChannel("first.ru", listOf("Первый канал", "Channel One"), "http://img/first.png"), channels[0])
        val news = programmes[0]
        assertEquals("first.ru", news.channelId)
        assertEquals("Время & \"Новости\" ©", news.title)
        assertEquals("Итоги дня <b>коротко</b>", news.description)
        assertEquals("Новости", news.category)
        assertEquals("http://img/p.jpg", news.icon)
        assertEquals(1699988400000L, news.startMillis) // 22:00 +0300 = 19:00 UTC
        assertEquals(1699992000000L, news.stopMillis)
        assertEquals(1699992000000L, programmes[1].startMillis) // без пояса — UTC
        assertNull(programmes[2].stopMillis)
    }

    @Test
    fun readsGzipTransparently() {
        val (channels, programmes, _) = parse(gzip(sample.toByteArray()))
        assertEquals(2, channels.size)
        assertEquals(4, programmes.size)
    }

    @Test
    fun honoursDeclaredEncodingAndBom() {
        val cp1251 = "<?xml version=\"1.0\" encoding=\"windows-1251\"?><tv><channel id=\"a\"><display-name>Звезда</display-name></channel></tv>"
            .toByteArray(Charset.forName("windows-1251"))
        assertEquals("Звезда", parse(cp1251).first.single().displayNames.single())
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "<tv><channel id=\"a\"><display-name>Дом</display-name></channel></tv>".toByteArray()
        assertEquals("Дом", parse(bom).first.single().displayNames.single())
    }

    @Test
    fun appliesGlobalTimeShift() {
        val (_, programmes, _) = parse(sample.toByteArray(), shift = 3 * 3_600_000L)
        assertEquals(1699988400000L + 3 * 3_600_000L, programmes[0].startMillis)
        assertEquals(1699992000000L + 3 * 3_600_000L, programmes[0].stopMillis)
    }

    @Test
    fun parsesTimeFormats() {
        assertEquals(1699988400000L, XmltvParser.parseTime("20231114220000 +0300"))
        assertEquals(1699988400000L, XmltvParser.parseTime("20231114190000"))
        assertEquals(1699988400000L, XmltvParser.parseTime("202311141900 UTC"))
        assertEquals(1699988400000L, XmltvParser.parseTime("20231114143000 -04:30"))
        assertEquals(1699988400000L, XmltvParser.parseTime("20231114220000", ZoneId.of("Europe/Moscow")))
        assertEquals(1699920000000L, XmltvParser.parseTime("20231114"))
        assertNull(XmltvParser.parseTime("2023"))
        assertNull(XmltvParser.parseTime("20231314000000"))
        assertNull(XmltvParser.parseTime("20231114220000 MSK?"))
        assertNull(XmltvParser.parseTime(null))
    }

    @Test
    fun truncatedFileKeepsWhatWasRead() {
        val cut = sample.substring(0, sample.indexOf("<programme start=\"20231114190000")) + "<programme start=\"2023111419"
        val (channels, programmes, _) = parse(cut.toByteArray())
        assertEquals(2, channels.size)
        assertEquals(2, programmes.size)
    }

    @Test
    fun normalizesNames() {
        val n = ChannelNameNormalizer::normalize
        assertEquals(n("Россия 1"), n("РОССИЯ-1 HD"))
        assertEquals(n("Россия 1"), n("Rossiya 1 FHD"))
        assertEquals(n("Россия 1"), n("Rossia 1"))
        assertEquals(n("Первый канал"), n("  первый   КАНАЛ  UHD "))
        assertEquals(n("Первый канал"), n("Perviy kanal 4K"))
        assertEquals(n("Матч ТВ"), n("Match TV HD"))
        assertEquals(n("ТНТ4"), n("TNT4 Full HD"))
        assertEquals(n("Хит"), n("Khit"))
        assertTrue(n("Россия 1") != n("Россия 11"))
        assertTrue(n("Первый") != n("Первый +2"))
    }

    @Test
    fun matchesByIdThenByName() {
        val matcher = EpgChannelMatcher(
            listOf(
                XmltvChannel("first.ru", listOf("Первый канал", "Channel One")),
                XmltvChannel("R1", listOf("Россия 1")),
                XmltvChannel("match", listOf("Матч ТВ")),
            ),
        )
        assertEquals("first.ru", matcher.match(Channel("1", "Что угодно", tvgId = "first.ru")))
        assertEquals("R1", matcher.match(Channel("2", "Что угодно", tvgId = "r1")))
        assertEquals("R1", matcher.match(Channel("3", "Rossiya 1 HD")))
        assertEquals("first.ru", matcher.match(Channel("4", "Неизвестно", tvgName = "CHANNEL ONE fhd")))
        assertEquals("match", matcher.match(Channel("5", "Match TV UHD", tvgId = "нет-такого")))
        assertNull(matcher.match(Channel("6", "Совсем другой")))
    }

    @Test
    fun storeReturnsProgrammesInRangeWithChannelShift() {
        val store = XmltvEpgStore()
        store.load(ByteArrayInputStream(sample.toByteArray()))
        assertEquals(4, store.programmeCount())
        val first = Channel("c1", "Первый канал FHD")
        val all = store.programmesNow(first)
        assertEquals(listOf("Время & \"Новости\" ©", "Фильм"), all.map { it.title })
        assertEquals("c1", all[0].channelId)
        assertEquals(listOf("Фильм"), store.programmesNow(first, fromMillis = 1699992000000L).map { it.title })
        assertEquals("Фильм", store.current(first, 1699992000000L + 60_000)!!.title)
        assertNull(store.current(first, 1699980000000L))

        // tvg-shift канала: +2 часа
        val shifted = store.programmesNow(first.copy(epgShiftMinutes = 120))
        assertEquals(1699988400000L + 7_200_000L, shifted[0].startMillis)

        // без времени окончания: до начала следующей, последняя — два часа
        val r1 = store.programmesNow(Channel("c2", "x", tvgId = "r1"))
        assertEquals(r1[1].startMillis, r1[0].stopMillis)
        assertEquals(r1[1].startMillis + 7_200_000L, r1[1].stopMillis)
        assertTrue(store.programmesNow(Channel("c3", "Нет такого")).isEmpty())
    }

    @Test
    fun storeKeepsOnlyRequestedWindowAndChannels() {
        val store = XmltvEpgStore()
        store.load(ByteArrayInputStream(sample.toByteArray()), fromMillis = 1699992000000L, channelIds = setOf("first.ru"))
        assertEquals(1, store.programmeCount())
        // повторная загрузка того же файла не создаёт дублей
        store.load(ByteArrayInputStream(sample.toByteArray()), fromMillis = 1699992000000L, channelIds = setOf("first.ru"))
        assertEquals(1, store.programmeCount())
        store.clear()
        assertEquals(0, store.programmeCount())
    }

    @Test
    fun parsesHugeGuideAsAStream() {
        val total = 200_000
        var count = 0
        val stats = XmltvParser.parse(GeneratedGuide(total), onProgramme = { count++ })
        assertEquals(total, count)
        assertEquals(total, stats.programmes)
    }

    @Test
    fun downloadsGzipAndRetriesAfterBrokenTransfer() = runBlocking {
        val server = MockWebServer()
        val body = gzip(sample.toByteArray())
        server.enqueue(MockResponse().setBody(Buffer().write(body)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setBody(Buffer().write(body)))
        server.enqueue(MockResponse().setBody("<html>нет такого файла</html>"))
        server.start()
        try {
            val store = XmltvEpgStore()
            val engine = HttpEngine(retry = RetryPolicy(maxAttempts = 2, baseDelayMillis = 1))
            val stats = store.download(engine, server.url("/epg.xml.gz").toString())
            assertEquals(4, stats.programmes)
            assertEquals(4, store.programmeCount()) // без дублей после повтора
            assertEquals(2, store.channels().size)
            try {
                store.download(engine, server.url("/missing.xml").toString())
                fail("expected ProtocolException")
            } catch (e: ProtocolException) {
                assertEquals(4, store.programmeCount())
            }
        } finally {
            server.shutdown()
        }
    }

    /** Отдаёт большую телепрограмму по кускам, не создавая её в памяти целиком. */
    private class GeneratedGuide(private val total: Int) : InputStream() {
        private var index = -1
        private var chunk = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n".toByteArray()
        private var pos = 0

        override fun read(): Int {
            while (pos >= chunk.size) {
                index++
                chunk = when {
                    index < total -> {
                        val hour = "%02d".format(index % 24)
                        "<programme start=\"20231114${hour}0000 +0000\" stop=\"20231114${hour}3000 +0000\" channel=\"ch${index % 500}\"><title lang=\"ru\">Передача $index</title><desc>Описание &amp; подробности $index</desc></programme>\n"
                            .toByteArray()
                    }
                    index == total -> "</tv>\n".toByteArray()
                    else -> return -1
                }
                pos = 0
            }
            return chunk[pos++].toInt() and 0xFF
        }
    }
}
