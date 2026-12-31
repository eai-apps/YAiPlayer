// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.player

import org.junit.Assert.assertEquals
import org.junit.Test
class TrackTitleTest {

    private val ru = "ru"

    private fun kindRu(k: TrackTitleKind) = when (k) {
        TrackTitleKind.FORCED -> "Форсированные"
        TrackTitleKind.FULL -> "Полные"
        TrackTitleKind.SDH -> "Для слабослышащих"
        TrackTitleKind.DUB -> "Дубляж"
        TrackTitleKind.MVO -> "Многоголосый"
        TrackTitleKind.DVO -> "Двухголосый"
        TrackTitleKind.AVO -> "Авторский"
        TrackTitleKind.ORIGINAL -> "Оригинал"
        TrackTitleKind.COMMENTARY -> "Комментарии"
    }

    private fun show(
        title: String?,
        lang: String?,
        forcedFlag: Boolean = false,
        codec: String? = null,
        channels: String? = null,
    ) = TrackTitle.display(
        title = title,
        langCode = lang,
        localeTag = ru,
        kindText = ::kindRu,
        fallback = "Субтитры 4",
        separator = " · ",
        forcedFlag = forcedFlag,
        codecDesc = codec,
        channelsDesc = channels,
    )

    @Test
    fun kindWordsNoLongerHideTheLanguage() {
        assertEquals("Русский · Форсированные", show("forced", "rus"))
        assertEquals("Английский · Полные", show("full", "eng"))
        assertEquals("Русский · Дубляж", show("Русский (дублированный)", "rus"))
    }

    @Test
    fun genericTitlesFallBackToTheLanguage() {
        assertEquals("Английский", show("Subtitle 4", "eng"))
        assertEquals("Русский", show("", "ru"))
    }

    @Test
    fun languageFromTheTitleWhenTheStreamHasNone() {
        assertEquals("Русский · Многоголосый", show("RUS MVO", null))
        assertEquals("Украинский · Дубляж", show("Ukr Dub", "und"))
    }

    @Test
    fun anythingElseInTheTitleIsKeptAfterTheLanguage() {
        assertEquals("Русский · Многоголосый · Пифагор", show("Многоголосый, Пифагор", "rus"))
        assertEquals("Русский · Пифагор", show("Пифагор", "rus"))
    }

    @Test
    fun nothingToGoOn() {
        assertEquals("Субтитры 4", show(null, null))
        assertEquals("Субтитры 4 · Форсированные", show("forced", null))
        assertEquals("Something", show("Something", null))
    }

    @Test
    fun streamForcedFlagCountsWhenTheTitleDoesNotSayIt() {
        val flagged = show("Subtitle 4", "rus", forcedFlag = true)
        assertEquals("Русский · Форсированные", flagged)

        val named = show("forced", "rus", forcedFlag = true)
        assertEquals("Русский · Форсированные", named)
    }

    @Test
    fun displaysCodecAndChannelsIfProvided() {
        val withTech = show("MVO", "rus", codec = "AC3", channels = "5.1")
        assertEquals("Русский · Многоголосый · AC3 5.1", withTech)
    }
}
