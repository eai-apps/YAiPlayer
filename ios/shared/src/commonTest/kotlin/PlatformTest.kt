// Copyright (C) 2026 YAi. All rights reserved.
import com.yai.player.core.common.ByteArrayInput
import com.yai.player.core.model.Channel
import com.yai.player.core.shared.CoreBridge
import com.yai.player.core.xmltv.ChannelNameNormalizer
import com.yai.player.core.xmltv.EpgChannelMatcher
import com.yai.player.core.xmltv.XmltvChannel
import com.yai.player.core.xmltv.XmltvParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Проверка на самой платформе: на iOS выражения Regex и ошибки ведут себя не так, как на JVM. */
class PlatformTest {
    @Test fun namesAreNormalized() {
        val expected = ChannelNameNormalizer.normalize("Пример 1")
        for (name in listOf("Пример 1 HD", "ПРИМЕР-1", "Пример 1 (FHD)", "Пример 1 4K HEVC", "UHD Пример 1")) assertEquals(expected, ChannelNameNormalizer.normalize(name), name)
        assertTrue(ChannelNameNormalizer.normalize("HDtest") != ChannelNameNormalizer.normalize("test"))
    }

    @Test fun guideIsReadAndMatched() {
        val known = ArrayList<XmltvChannel>()
        val titles = ArrayList<String>()
        val text = """<?xml version="1.0" encoding="UTF-8"?><tv><channel id="one"><display-name>Пример 1</display-name></channel>
            <programme channel="one" start="20261231100000 +0000" stop="20261231110000 +0000"><title>Передача</title></programme></tv>"""
        XmltvParser.parse(ByteArrayInput(text.encodeToByteArray()), onChannel = { known.add(it) }) { titles.add(it.title) }
        assertEquals(listOf("Передача"), titles)
        assertEquals("one", EpgChannelMatcher(known).match(Channel("a", "Пример 1 HD", tvgId = null, tvgName = null)))
    }

    @Test fun playlistIsSplit() {
        val catalog = CoreBridge.playlistText("#EXTM3U\n#EXTINF:-1 group-title=\"Эфир\",Канал\nhttp://a.test/1.ts\n" +
            "#EXTINF:-1 group-title=\"Сериалы\",Пример S01E02\nhttp://a.test/2.mkv\n")
        assertEquals("", catalog.error)
        assertEquals(1, catalog.channels.size)
        assertEquals(1, catalog.series.size)
    }

    @Test fun portalDeviceIsMade() {
        val mac = CoreBridge.generateMac("seed")
        assertEquals(17, mac.length)
        assertEquals(4, CoreBridge.deviceFor(mac).size)
    }
}
