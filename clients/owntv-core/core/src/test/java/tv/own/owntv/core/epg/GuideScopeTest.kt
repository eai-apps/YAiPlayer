// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.EpgChannelEntity
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.repository.EpgRepository
import tv.own.owntv.core.repository.ProfilePlaylists
import tv.own.owntv.core.repository.changedGuideChannels
import tv.own.owntv.core.util.UserActivity

/** Owner 25.12 (п.332–336): the playlist (1), another playlist (2) and the portal (3) all number a channel «5». */
class GuideScopeTest {
    private val portalFeed = EpgSource(-1, "Portal", EpgRepository.stalkerGuideUrl(3))
    private val ownFeed = EpgSource(-2, "Playlist", "http://epg/one.xml")
    private val reserve = EpgSource(-3, "Reserve", "http://epg/reserve.xml", builtin = true)
    private val added = EpgSource(-4, "Added", "http://epg/added.xml")

    private fun scope(reserveFor: Set<Long> = emptySet()) = GuideScope.build(
        sources = listOf(1L to SourceType.M3U, 2L to SourceType.M3U, 3L to SourceType.STALKER),
        feeds = listOf(portalFeed, ownFeed, reserve, added),
        guideUrls = mapOf(1L to listOf("http://epg/one.xml"), 2L to emptyList(), 3L to listOf(EpgRepository.stalkerGuideUrl(3))),
        portalsWithReserve = reserveFor,
    )

    private fun channel(source: Long, epg: String = "5", remote: String? = if (source == 3L) "5" else null) =
        ChannelEntity(sourceId = source, name = "Канал", streamUrl = "u", epgChannelId = epg, remoteId = remote)

    private val rows = listOf(-1L, -2L, -3L, -4L, ArchiveGuidePlan.storeId(1), ArchiveGuidePlan.storeId(3), ServerGuidePlan.storeId(1), ServerGuidePlan.storeId(3))
        .map { EpgProgrammeEntity(sourceId = it, epgChannelId = "5", startMs = 0, stopMs = 1, title = "x") }

    private fun shown(ch: ChannelEntity, linked: Boolean = false, s: GuideScope = scope()) = s.of(ch, linked, rows).map { it.sourceId }

    @Test fun thePortalShowsOnlyItsOwn() =
        assertEquals(listOf(-1L, ArchiveGuidePlan.storeId(3), ServerGuidePlan.storeId(3)), shown(channel(3)))

    @Test fun thePlaylistNeverShowsThePortals() =
        assertEquals(listOf(-2L, -3L, -4L, ArchiveGuidePlan.storeId(1), ServerGuidePlan.storeId(1)), shown(channel(1)))

    @Test fun anotherPlaylistDoesNotTakeTheFirstOnesGuide() = assertEquals(listOf(-3L, -4L), shown(channel(2)))

    @Test fun theReserveServesAPortalOnlyWhenSwitchedOn() {
        assertFalse(-3L in shown(channel(3)))
        assertTrue(-3L in shown(channel(3), s = scope(setOf(3L))))
    }

    @Test fun aFeedAddedByHandServesAPortalByARealId() = assertTrue(-4L in shown(channel(3, epg = "ntv.ru")))

    @Test fun aLinkMadeByHandReadsAnyGuideButAnotherPortals() {
        assertTrue(-2L in shown(channel(2), linked = true))
        assertFalse(-1L in shown(channel(2), linked = true))
    }

    @Test fun beforeThePlaylistsAreReadNothingIsHidden() = assertEquals(rows.size, shown(channel(1), s = GuideScope.OPEN).size)

    @Test fun aMixedProfileOpensOnOne() {
        val both = listOf(1L to SourceType.M3U, 3L to SourceType.STALKER)
        assertEquals(1L, ProfilePlaylists.toShow(both, chosen = null, last = null))
        assertEquals(3L, ProfilePlaylists.toShow(both, chosen = 77, last = 3))
        assertEquals(null, ProfilePlaylists.toShow(both, chosen = -1, last = 3))
        assertEquals(null, ProfilePlaylists.toShow(both, chosen = 3, last = 1))
        assertEquals(null, ProfilePlaylists.toShow(listOf(1L to SourceType.M3U, 2L to SourceType.M3U), chosen = null, last = null))
    }

    @Test fun onlyChangedGuideChannelsAreWritten() {
        fun ch(id: String, name: String, row: Long = 0) = EpgChannelEntity(id = row, sourceId = -2, epgChannelId = id, displayName = name)
        val stored = listOf(ch("a", "A", 10), ch("b", "B", 11)).associateBy { it.epgChannelId }
        assertEquals(listOf(ch("b", "B2", 11), ch("c", "C")), changedGuideChannels(stored, listOf(ch("a", "A"), ch("b", "B2"), ch("c", "C"))))
    }

    @Test fun theGuideWaitsForAPauseButNotForever() {
        assertTrue(UserActivity.waitMs(sinceTouchMs = 100, waitedMs = 0) > 0)
        assertEquals(0L, UserActivity.waitMs(sinceTouchMs = 900, waitedMs = 0))
        assertEquals(0L, UserActivity.waitMs(sinceTouchMs = 100, waitedMs = 3_000))
        assertTrue(UserActivity.openingWaitMs(leftMs = 2_000, waitedMs = 3_000) > 0) // a channel is opening: longer
        assertEquals(0L, UserActivity.openingWaitMs(leftMs = 0, waitedMs = 0))
        assertEquals(0L, UserActivity.openingWaitMs(leftMs = 2_000, waitedMs = 12_000))
    }
}
