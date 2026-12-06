package tv.own.owntv.core.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerGuidePlanTest {
    private val norm: (String) -> String = { it.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "") }

    private val channels = ServerGuidePlan.parseChannels(
        """{"updated":1,"channels":[
            {"id":"1-2","names":["1+2","1+2 HD"],"icon":"","last":5},
            {"id":"kino-tv","names":["Кино ТВ"],"icon":"x","last":0},
            {"id":"a/b","names":["Ab"],"icon":"","last":1}]}""",
    )

    @Test fun `channels are parsed with their names`() {
        assertEquals(listOf("1-2", "kino-tv", "a/b"), channels.map { it.id })
        assertEquals(listOf("1+2", "1+2 HD"), channels[0].names)
    }

    @Test fun `a channel is found by its id first and then by name`() {
        val index = ServerGuidePlan.buildIndex(channels, norm)
        assertEquals("1-2", index.match(" 1-2 ", "whatever", norm))
        assertEquals("kino-tv", index.match("no-such-id", "Кино ТВ", norm))
        assertNull(index.match("no-such-id", "Нет такого", norm))
        assertNull(index.match("no-such-id", null, norm))
    }

    @Test fun `programmes are read in milliseconds and ordered, bad rows dropped`() {
        val rows = ServerGuidePlan.parseProgrammes(
            """{"epg_data":[
                {"name":"B","time":200,"time_to":300,"descr":"d"},
                {"name":"A","time":100,"time_to":200,"descr":""},
                {"name":"","time":300,"time_to":400,"descr":""},
                {"name":"Z","time":500,"time_to":500,"descr":""}]}""",
        )
        assertEquals(listOf("A", "B"), rows.map { it.title })
        assertEquals(100_000L, rows[0].startMs)
        assertEquals(300_000L, rows[1].stopMs)
    }

    @Test fun `an empty file is no programmes`() {
        assertEquals(0, ServerGuidePlan.parseProgrammes("""{"epg_data":[]}""").size)
    }

    @Test fun `file names are urlencoded whole`() {
        assertEquals("a%2Fb.json", ServerGuidePlan.fileName("a/b"))
        assertEquals("%D0%BA%D0%B8%D0%BD%D0%BE.json", ServerGuidePlan.fileName("кино"))
        assertEquals("a%20b.json", ServerGuidePlan.fileName("a b"))
    }

    @Test fun `the server store sits apart from archive stores and playlists`() {
        assertEquals(-2_000_000_007L, ServerGuidePlan.storeId(7))
    }
}
