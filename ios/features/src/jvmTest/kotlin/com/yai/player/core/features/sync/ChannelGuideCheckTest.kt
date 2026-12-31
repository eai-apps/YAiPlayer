// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.sync

import com.yai.player.core.model.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelGuideCheckTest {

    @Test
    fun evaluatesSingleChannelStatus() {
        val chWithId = Channel(id = "1", name = "Channel 1", tvgId = "  Channel1.ru  ", url = "http://1")
        val statusHas = ChannelGuideCheck.evaluateStatus(chWithId, upcomingCount = 12)
        assertTrue(statusHas is ChannelGuideCheck.ChannelEpgStatus.HasGuide)
        assertEquals("channel1.ru", (statusHas as ChannelGuideCheck.ChannelEpgStatus.HasGuide).epgKey)
        assertEquals(12, statusHas.upcomingCount)

        val statusEmpty = ChannelGuideCheck.evaluateStatus(chWithId, upcomingCount = 0)
        assertTrue(statusEmpty is ChannelGuideCheck.ChannelEpgStatus.NoProgrammes)
        assertEquals("channel1.ru", (statusEmpty as ChannelGuideCheck.ChannelEpgStatus.NoProgrammes).epgKey)

        val chNoId = Channel(id = "2", name = "Channel 2", tvgId = null, url = "http://2")
        val statusNoId = ChannelGuideCheck.evaluateStatus(chNoId, upcomingCount = 0)
        assertTrue(statusNoId is ChannelGuideCheck.ChannelEpgStatus.NoEpgId)

        // Ручной маппинг перекрывает epgId канала
        val manualStatus = ChannelGuideCheck.evaluateStatus(chNoId, upcomingCount = 5, manualMappingKey = "Manual.Id")
        assertTrue(manualStatus is ChannelGuideCheck.ChannelEpgStatus.HasGuide)
        assertEquals("manual.id", (manualStatus as ChannelGuideCheck.ChannelEpgStatus.HasGuide).epgKey)
    }

    @Test
    fun checksListCoverage() {
        val ch1 = Channel(id = "1", name = "Ch 1", tvgId = "ch1", url = "http://1")
        val ch2 = Channel(id = "2", name = "Ch 2", tvgId = "ch2", url = "http://2")
        val ch3 = Channel(id = "3", name = "Ch 3", tvgId = null, url = "http://3")
        val ch4 = Channel(id = "4", name = "Ch 4", tvgId = "ch4", url = "http://4")

        val keysWithProgrammes = setOf("ch1", "ch2")
        val report = ChannelGuideCheck.checkCoverage(
            channels = listOf(ch1, ch2, ch3, ch4),
            keysWithProgrammes = keysWithProgrammes,
        )

        assertEquals(4, report.totalChannels)
        assertEquals(2, report.coveredCount)
        assertEquals(2, report.missingCount)
        assertEquals(50.0, report.coveredPercent, 0.001)
        assertEquals(listOf("3", "4"), report.missingChannels.map { it.id })
    }
}
