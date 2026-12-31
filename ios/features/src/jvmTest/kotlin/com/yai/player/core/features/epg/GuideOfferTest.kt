// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GuideOfferTest {

    private val feeds = listOf(
        GuideOffer.ReserveFeed(id = 101L, number = 1, name = "Основной резерв"),
        GuideOffer.ReserveFeed(id = 102L, number = 2, name = "Дополнительный резерв"),
        GuideOffer.ReserveFeed(id = 103L, number = 3, name = "Запасной резерв"),
    )

    @Test
    fun initialOfferWhenMissing() {
        val offer = GuideOffer.initialPlaylistOffer(missing = 15, total = 50, feeds = feeds)
        assertNotNull(offer)
        assertEquals(101L, offer!!.feedId)
        assertEquals(1, offer.number)
        assertEquals(15, offer.missing)
        assertEquals(50, offer.total)
    }

    @Test
    fun noInitialOfferWhenFullCoverageOrDeclined() {
        assertNull(GuideOffer.initialPlaylistOffer(missing = 0, total = 50, feeds = feeds))
        assertNull(GuideOffer.initialPlaylistOffer(missing = 10, total = 50, feeds = feeds, declined = true))
    }

    @Test
    fun chainsToNextFeedWhenStillMissing() {
        val next = GuideOffer.nextFeedOffer(
            currentFeedId = 101L,
            missing = 5,
            total = 50,
            feeds = feeds,
        )
        assertNotNull(next)
        assertEquals(102L, next!!.feedId)
        assertEquals(2, next.number)
        assertEquals(5, next.missing)

        val nextAfterSecond = GuideOffer.nextFeedOffer(
            currentFeedId = 102L,
            missing = 2,
            total = 50,
            feeds = feeds,
        )
        assertNotNull(nextAfterSecond)
        assertEquals(103L, nextAfterSecond!!.feedId)
        assertEquals(3, nextAfterSecond.number)

        // После третьего источников больше нет
        val noneLeft = GuideOffer.nextFeedOffer(
            currentFeedId = 103L,
            missing = 2,
            total = 50,
            feeds = feeds,
        )
        assertNull(noneLeft)
    }

    @Test
    fun portalOfferOnlyWhenMajorityMissing() {
        // missing = 20, total = 50 (20 * 2 = 40 <= 50, не большинство)
        assertNull(
            GuideOffer.portalOffer(
                portalId = 1L,
                portalName = "Portal",
                missing = 20,
                total = 50,
                feeds = feeds,
            )
        )

        // missing = 30, total = 50 (30 * 2 = 60 > 50, большинство)
        val offer = GuideOffer.portalOffer(
            portalId = 1L,
            portalName = "Portal",
            missing = 30,
            total = 50,
            feeds = feeds,
        )
        assertNotNull(offer)
        assertEquals(1L, offer!!.portalId)
        assertEquals("Portal", offer.portalName)
        assertEquals(1, offer.number)
    }
}
