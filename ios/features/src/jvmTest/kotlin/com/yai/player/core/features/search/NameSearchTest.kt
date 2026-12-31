// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NameSearchTest {

    private fun globMatches(pattern: String, name: String): Boolean {
        val regex = Regex(pattern.trim('*').let { inner ->
            val sb = StringBuilder()
            var i = 0
            while (i < inner.length) {
                val c = inner[i]
                if (c == '[') {
                    val end = inner.indexOf(']', i + 2)
                    sb.append(inner, i, end + 1)
                    i = end + 1
                } else {
                    sb.append(Regex.escape(c.toString()))
                    i++
                }
            }
            sb.toString()
        })
        return regex.containsMatchIn(name)
    }

    @Test
    fun lowercaseCyrillicFindsCapitalisedInGlob() {
        val p = NameSearch.glob("кино")
        assertEquals("*[кК][иИ][нН][оО]*", p)
        assertTrue(globMatches(p, "КиноКнига"))
        assertTrue(globMatches(p, "Кинозал | Советское Кино"))
        assertTrue(globMatches(p, "КИНОМИКС"))
    }

    @Test
    fun midWordCapitalAndYoInGlob() {
        assertTrue(globMatches(NameSearch.glob("кинокнига"), "КиноКнига"))
        assertTrue(globMatches(NameSearch.glob("елка"), "Ёлка ТВ"))
        assertTrue(globMatches(NameSearch.glob("ёлка"), "Елка HD"))
    }

    @Test
    fun blankGlobMatchesAll() {
        assertEquals("*", NameSearch.glob("  "))
    }

    @Test
    fun pureMatchesWithoutSqlite() {
        assertTrue(NameSearch.matches("кино", "КиноКнига"))
        assertTrue(NameSearch.matches("кино", "КИНОЗАЛ"))
        assertTrue(NameSearch.matches("елка", "Ёлка ТВ"))
        assertTrue(NameSearch.matches("ёлка", "Елка Премиум"))
        assertTrue(NameSearch.matches("первый hd", "Первый Канал HD"))
        assertFalse(NameSearch.matches("первый hd", "Второй Канал HD"))
        assertTrue(NameSearch.matches("   ", "Любой канал"))
    }

    @Test
    fun normalizeHandlesYoAndCase() {
        assertEquals("ежик в тумане", NameSearch.normalize("  Ёжик В Тумане  "))
        assertEquals("зеленый", NameSearch.normalize("ЗЕЛЁНЫЙ"))
    }
}
