// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
    @Test
    fun streamHeadersMergeIntoOneMap() {
        val h = StreamHeaders(userAgent = "UA", referer = "http://r/", extra = mapOf("Origin" to "http://o"))
        assertEquals(mapOf("Origin" to "http://o", "User-Agent" to "UA", "Referer" to "http://r/"), h.asMap())
        assertFalse(h.isEmpty())
        assertTrue(StreamHeaders.NONE.isEmpty())
    }

    @Test
    fun channelArchiveFlagFollowsCatchup() {
        val plain = Channel(id = "1", name = "One")
        assertFalse(plain.hasArchive)
        assertTrue(plain.copy(catchup = Catchup(CatchupType.SHIFT, days = 3)).hasArchive)
    }

    @Test
    fun daysLeftIsCountedFromNow() {
        val now = 1_000_000_000_000L
        val info = AccountInfo(active = true, expiresAtMillis = now + 3 * 86_400_000L + 5_000)
        assertEquals(3L, info.daysLeft(now))
        assertEquals(0L, info.daysLeft(now + 10 * 86_400_000L))
        assertNull(AccountInfo(active = true, unlimited = true).daysLeft(now))
    }

    @Test
    fun sourcesAreDistinguishableByType() {
        val sources: List<Source> = listOf(
            M3uSource("a", "A", "http://x/list.m3u"),
            XtreamSource("b", "B", "http://x:8080", "u", "p"),
            StalkerSource("c", "C", "http://x/c/", mac = "00:1A:79:00:00:01"),
        )
        val kinds = sources.map {
            when (it) {
                is M3uSource -> "m3u"
                is XtreamSource -> "xtream"
                is StalkerSource -> "stalker"
            }
        }
        assertEquals(listOf("m3u", "xtream", "stalker"), kinds)
    }
}
