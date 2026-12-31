// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import org.junit.Assert.assertEquals
import org.junit.Test

class FavMergeTest {
    @Test
    fun `an agreed item that is not here is reported`() =
        assertEquals(listOf("b"), FavMerge.missing(listOf("a", "c"), listOf("a", "b")) { it })

    @Test
    fun `nothing agreed, nothing missing`() = assertEquals(emptyList<String>(), FavMerge.missing(listOf("a"), emptyList()) { it })
}
