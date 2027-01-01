// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgTextKeysTest {
    private val week = 7L * 24 * 60 * 60 * 1000

    @Test fun aTextAlwaysOutlivesTheProgrammeItBelongsTo() {
        for (stop in listOf(0L, 1L, week - 1, week, week + 1, 1_767_200_000_000L)) {
            val expiry = EpgTextKeys.expiry(stop)
            assertTrue(expiry > stop)
            assertTrue(expiry - stop <= week)
        }
    }

    @Test fun sameTextSameWeekIsOneKeyAndAnotherWeekIsNot() {
        val a = EpgTextKeys.hash("Описание передачи, которое повторяется")
        assertEquals(a, EpgTextKeys.hash("Описание передачи, которое " + "повторяется"))
        assertEquals(EpgTextKeys.key(a, week), EpgTextKeys.key(a, week))
        assertNotEquals(EpgTextKeys.key(a, week), EpgTextKeys.key(a, 2 * week))
    }

    @Test fun similarTextsNeverShareAKey() {
        val seen = HashSet<Long>()
        for (i in 0 until 200_000) assertTrue(seen.add(EpgTextKeys.key(EpgTextKeys.hash("Серия $i. Продолжение"), week)))
    }

    @Test fun mapKeepsEverythingWhileItGrows() {
        val map = LongIntMap()
        for (i in 1..50_000) map.put(EpgTextKeys.hash("t$i"), i)
        assertEquals(50_000, map.size)
        for (i in 1..50_000) assertEquals(i, map[EpgTextKeys.hash("t$i")])
        assertEquals(0, map[EpgTextKeys.hash("absent")])
    }
}
