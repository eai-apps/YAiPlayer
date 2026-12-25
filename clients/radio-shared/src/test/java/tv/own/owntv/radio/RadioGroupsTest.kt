// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadioGroupsTest {
    private fun station(id: String, code: String?, vararg tags: String) =
        RadioStation(id, id, "https://x/$id", null, null, tags.toList(), null, null, 0, 0, code)

    @Test fun `every genre stands in exactly one group`() {
        val grouped = RadioGroups.Group.entries.flatMap { it.genres }
        assertEquals(RadioGenres.all.map { it.id }.sorted(), grouped.sorted())
    }

    @Test fun `a genre is read from free tags, short words only on their own`() {
        assertEquals("pop", RadioGroups.genreOf(station("a", null, "Top 40")))
        assertEquals("metal", RadioGroups.genreOf(station("a", null, "music", "heavy metal")))
        assertEquals("80s", RadioGroups.genreOf(station("a", null, "80er")))
        assertEquals("hiphop", RadioGroups.genreOf(station("a", null, "rap")))
        assertNull(RadioGroups.genreOf(station("a", null, "rundfunk", "dubai", "trap")))
        assertNull(RadioGroups.genreOf(station("a", null)))
    }

    @Test fun `countries - mine first, then the larger ones, the single ones together`() {
        val list = List(5) { station("de$it", "DE") } + List(4) { station("fr$it", "FR") } + station("ua", "UA") + station("jp", "JP") + station("none", null)
        val groups = RadioGroups.byCountry(list, "UA")
        assertEquals(listOf("UA", "DE", "FR", null), groups.map { it.code })
        assertEquals(listOf("jp", "none"), groups.last().stations.map { it.id })
        assertEquals(list.size, groups.sumOf { it.stations.size })
    }

    @Test fun `a country by kind of music, the unknown last and nothing lost`() {
        val list = listOf(station("1", "DE", "xyz"), station("2", "DE", "rock"), station("3", "DE", "pop"), station("4", "DE", "news"))
        val groups = RadioGroups.byGenre(list)
        assertEquals(listOf(RadioGroups.Group.HITS, RadioGroups.Group.ROCK, RadioGroups.Group.TALK, null), groups.map { it.first })
        assertEquals(list.size, groups.sumOf { it.second.size })
    }
}
