// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PickMergeTest {
    private val all = setOf("edem", "stalker", "showtime", "mlist")
    private fun step(
        wanted: Set<String>? = null, here: Set<String> = all, agreed: String? = null, known: Set<String> = all, rev: Int = 5,
        leftOut: Boolean = false, sharing: Boolean = true, homes: Int = 1,
    ) = PickMerge.step(wanted != null, rev, wanted.orEmpty(), known, here, agreed, leftOut, sharing, homes)

    @Test fun `a choice made in the bot takes the other playlists out of the profile`() {
        val s = step(wanted = setOf("showtime"))
        assertEquals(setOf("edem", "stalker", "mlist"), s.unlink)
        assertEquals("5|showtime", s.agreed)
        assertNull(s.push)
        val calm = step(wanted = setOf("showtime"), here = setOf("showtime"), agreed = "5|showtime")
        assertEquals(emptySet<String>(), calm.link + calm.unlink); assertNull(calm.push)
    }

    @Test fun `adding and removing on the device goes up`() {
        assertEquals(setOf("showtime", "edem"), step(setOf("showtime"), setOf("showtime", "edem"), "5|showtime").push)
        assertEquals(emptySet<String>(), step(setOf("showtime"), emptySet(), "5|showtime").push)
    }

    @Test fun `a playlist still locked on this device is not taken for a removed one`() {
        val locked = step(setOf("showtime", "edem"), setOf("edem"), "5|edem", known = setOf("edem"))
        assertNull(locked.push)
        val opened = step(setOf("showtime", "edem"), setOf("edem"), "5|edem")
        assertEquals(setOf("showtime"), opened.link); assertNull(opened.push); assertEquals("5|edem,showtime", opened.agreed)
        assertEquals(setOf("showtime"), step(setOf("showtime", "edem"), emptySet(), "5|edem", known = setOf("edem")).push)
    }

    @Test fun `without a record only a real choice creates one`() {
        assertNull(step().push)
        assertEquals(setOf("showtime"), step(here = setOf("showtime"), leftOut = true).push)
        assertEquals(setOf("showtime"), step(here = setOf("showtime"), sharing = false).push)
        assertNull(step(sharing = false, homes = 2).push)
        assertNull(step(here = emptySet(), sharing = false).push)
    }
}
