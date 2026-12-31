// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeasonRecordTitleTest {

    @Test
    fun operatorTitlesShareOneBase() {
        assertEquals("Остров сокровищ", SeasonRecordTitle.base("Остров сокровищ [S01] [05 из 06]"))
        assertEquals("Баба-яга / Яга", SeasonRecordTitle.base("Баба-яга / Яга [S01] [04 из 08] [ua] [ru]"))
        assertTrue(SeasonRecordTitle.sameShow("Король гольфа [S01]", "Король гольфа [S02] [ua] [ru]"))
        assertFalse(SeasonRecordTitle.sameShow("Король гольфа [S01]", "Король гольфа 2 [S01]"))
    }

    @Test
    fun seasonNumberAndRecordKind() {
        assertEquals(2, SeasonRecordTitle.season("Король гольфа [S02] [05 из 06]"))
        assertEquals(12, SeasonRecordTitle.season("Show [s12e03]"))
        assertTrue(SeasonRecordTitle.isSeasonRecord("Show [S01]"))
        assertFalse(SeasonRecordTitle.isSeasonRecord("Show (2024)"))
    }

    @Test
    fun subtitledSeasonsBelongToTheShow() {
        assertTrue(SeasonRecordTitle.sameShowLoose("Американская история ужасов [S13]", "Американская история ужасов: Отель [S05] [ru]"))
        assertTrue(SeasonRecordTitle.sameShowLoose("Американская история ужасов — Культ [S07]", "Американская история ужасов [S01]"))
        assertFalse(SeasonRecordTitle.sameShowLoose("Баба [S01]", "Баба-яга / Яга [S01]"))
        assertFalse(SeasonRecordTitle.sameShowLoose("Король гольфа [S01]", "Король гольфа 2 [S01]"))
    }

    @Test
    fun bilingualAndPlainTitlesAreOneShow() {
        val bi = "Американская история ужасов / Американська історія жаху"
        assertTrue(SeasonRecordTitle.sameShowLoose("$bi [S13]", "Американская история ужасов [S05]"))
        assertTrue(SeasonRecordTitle.sameShowLoose("Американская история ужасов [S05]", "$bi [S01]"))
        assertFalse(SeasonRecordTitle.sameShowLoose("Мужчина / Женщина [S01]", "Мужик [S01]"))

        val cards = SeasonRecordTitle.cards(
            listOf(
                1L to "$bi [S13]",
                2L to "$bi [S01]",
                3L to "Американская история ужасов [S05]",
                4L to "Американская история ужасов [S06]",
            ),
        )
        assertEquals(setOf(2L, 3L, 4L), cards.hidden)
        assertEquals("Американская история ужасов", cards.names[1L])

        val plainFirst = SeasonRecordTitle.cards(listOf(1L to "Американская история ужасов [S05]", 2L to "$bi [S13]"))
        assertEquals(setOf(2L), plainFirst.hidden)
    }

    @Test
    fun oneCardPerShow() {
        val cards = SeasonRecordTitle.cards(
            listOf(
                10L to "Извне [S02] [ua] [ru]", 7L to "Извне [S01]", 12L to "Извне [S04]",
                20L to "Американская история ужасов [S13]", 21L to "Американская история ужасов: Отель [S05]",
                30L to "Остров сокровищ", 31L to "Баба-яга / Яга [S01]",
            ),
        )
        assertEquals(setOf(10L, 12L, 21L), cards.hidden)
        assertEquals("Извне", cards.names[7L])
        assertEquals("Американская история ужасов", cards.names[20L])
        assertEquals("Баба-яга / Яга", cards.names[31L])
        assertFalse(30L in cards.names)
    }

    @Test
    fun countsLoseHiddenSeasonRecords() {
        val rows = listOf(
            Triple(7L, "Извне [S01]", 1L), Triple(10L, "Извне [S02] [ua] [ru]", 1L), Triple(12L, "Извне [S04]", 2L),
            Triple(30L, "Остров сокровищ", 1L), Triple(40L, "Тьма [S01]", null), Triple(41L, "Тьма [S02]", 3L),
        )
        val hidden = SeasonRecordTitle.hiddenCategories(rows)
        assertEquals(listOf(1L, 2L, 3L), hidden.sortedBy { it ?: 0 })
        assertEquals(3, SeasonRecordTitle.hiddenInCount(hidden, null))
        assertEquals(1, SeasonRecordTitle.hiddenInCount(hidden, 1L))
        assertEquals(1, SeasonRecordTitle.hiddenInCount(hidden, 2L))
        assertEquals(2, SeasonRecordTitle.hiddenInCount(hidden, null, hiddenCats = setOf(3L)))
    }
}
