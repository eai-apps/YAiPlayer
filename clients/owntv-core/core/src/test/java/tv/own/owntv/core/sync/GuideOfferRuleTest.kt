// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.epg.GuideOffer.Companion.autoGuideKeepsUp

/** Owner 23.12 (п.244): no «refresh the guide?» window while the guide refreshes by itself. */
class GuideOfferRuleTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Test fun firstLaunchOfTheDayAsksNothing() = assertTrue(autoGuideKeepsUp(auto = true, last = now - 28 * hour, now = now))
    @Test fun neverLoadedYetIsLeftToTheSchedule() = assertTrue(autoGuideKeepsUp(auto = true, last = null, now = now))
    @Test fun asksWhenTheScheduleHasNotWorkedForDays() = assertFalse(autoGuideKeepsUp(auto = true, last = now - 80 * hour, now = now))
    @Test fun manualRefreshKeepsTheOffer() = assertFalse(autoGuideKeepsUp(auto = false, last = now - 28 * hour, now = now))
}
