// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.channels

import com.yai.player.core.model.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NewChannelsTest {

    private val now = 1700000000000L

    @Test
    fun firstSyncOnlyLearnsChannels() {
        val current = listOf("ch1", "ch2", "ch3")
        val diff = NewChannels.computeDiff(
            knownKeys = null,
            currentKeys = current,
            existingAddedMap = emptyMap(),
            now = now,
        )

        assertEquals(0, diff.freshAddedCount)
        assertTrue(diff.newlyAddedKeys.isEmpty())
        assertTrue(diff.updatedAddedMap.isEmpty())
        assertEquals(current.toSet(), diff.updatedKnownKeys)
    }

    @Test
    fun detectsProviderAddedChannels() {
        val known = setOf("ch1", "ch2", "ch3", "ch4", "ch5", "ch6")
        val current = listOf("ch1", "ch2", "ch3", "ch4", "ch5", "ch6", "ch7", "ch8")

        val diff = NewChannels.computeDiff(
            knownKeys = known,
            currentKeys = current,
            existingAddedMap = emptyMap(),
            now = now,
        )

        assertEquals(2, diff.freshAddedCount)
        assertEquals(listOf("ch7", "ch8"), diff.newlyAddedKeys)
        assertEquals(now, diff.updatedAddedMap["ch7"])
        assertEquals(now, diff.updatedAddedMap["ch8"])
    }

    @Test
    fun ignoresMassivePlaylistChange() {
        // Если изменилось больше половины каналов — это другой плейлист
        val known = setOf("ch1", "ch2", "ch3", "ch4")
        val current = listOf("ch1", "new1", "new2", "new3", "new4") // 4 из 5 новые (>50%)

        val diff = NewChannels.computeDiff(
            knownKeys = known,
            currentKeys = current,
            existingAddedMap = emptyMap(),
            now = now,
        )

        assertEquals(0, diff.freshAddedCount)
        assertTrue(diff.newlyAddedKeys.isEmpty())
        assertTrue(diff.updatedAddedMap.isEmpty())
    }

    @Test
    fun expiresChannelsAfterSevenDays() {
        val week = 7L * 24 * 3_600_000L
        val addedMap = mapOf(
            "recent" to (now - 2 * 24 * 3_600_000L),
            "expired" to (now - week - 1000L),
        )

        val cleaned = NewChannels.cleanExpired(addedMap, setOf("recent", "expired"), now)
        assertEquals(1, cleaned.size)
        assertTrue("recent" in cleaned)
    }

    @Test
    fun filtersAndSortsChannels() {
        val ch1 = Channel(id = "ch1", name = "Channel 1", url = "http://ch1")
        val ch2 = Channel(id = "ch2", name = "Channel 2", url = "http://ch2")
        val ch3 = Channel(id = "ch3", name = "Channel 3", url = "http://ch3")

        val addedMap = mapOf(
            "ch1" to 1000L,
            "ch3" to 2000L, // ch3 добавлен позже, должен быть первым
        )

        val result = NewChannels.filterNewChannels(listOf(ch1, ch2, ch3), addedMap)
        assertEquals(listOf("ch3", "ch1"), result.map { it.id })
    }
}
