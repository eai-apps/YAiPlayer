// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import org.junit.Assert.assertEquals
import org.junit.Test
import tv.own.owntv.core.repository.ProfilePlaylists

class ProfilePlaylistsTest {
    @Test fun `a profile given everybody's playlists keeps only its own`() {
        assertEquals(setOf(1L, 2L, 3L), ProfilePlaylists.mixedIn("kino", mapOf(1L to "edem", 2L to "portal", 3L to "edem", 9L to "kino")))
    }

    @Test fun `one playlist borrowed by hand stays, and a profile without its own is not emptied`() {
        assertEquals(emptySet<Long>(), ProfilePlaylists.mixedIn("kino", mapOf(1L to "edem", 9L to "kino")))
        assertEquals(emptySet<Long>(), ProfilePlaylists.mixedIn("kino", mapOf(1L to "edem", 2L to "portal")))
        assertEquals(emptySet<Long>(), ProfilePlaylists.mixedIn("kino", mapOf(8L to "kino", 9L to "kino")))
    }
}
