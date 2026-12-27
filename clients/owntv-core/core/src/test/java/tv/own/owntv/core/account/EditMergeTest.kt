// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import org.junit.Assert.assertEquals
import org.junit.Test

class EditMergeTest {
    @Test
    fun cabinetHidesAndShowsWithoutTouchingTheDevicesOwn() {
        assertEquals(setOf("own", "b"), EditMerge.hidden(setOf("own", "a"), before = setOf("a"), now = setOf("b")))
        assertEquals(setOf("own"), EditMerge.hidden(setOf("own", "a"), before = setOf("a"), now = emptySet()))
    }

    @Test
    fun cabinetOrderReplacesItsEarlierOne() {
        assertEquals(
            mapOf("mine" to 0, "b" to 0, "a" to 1),
            EditMerge.positions(mapOf("mine" to 0, "a" to 0, "c" to 1), before = listOf("a", "c"), now = listOf("b", "a")),
        )
    }
}
