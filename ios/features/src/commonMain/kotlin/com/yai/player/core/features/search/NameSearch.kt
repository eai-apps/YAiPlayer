// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.search

/**
 * Поиск по названиям каналов и медиафайлов с поддержкой кириллицы, нечувствительностью к регистру
 * и равенством букв «е» и «ё».
 *
 * Содержит:
 * 1. [glob] — построение GLOB-шаблона для запросов к SQLite (буквы превращаются в классы `[кК]`, `е/ё` — в `[еЕёЁ]`).
 * 2. [normalize] — чистая нормализация строки (нижний регистр, «ё» -> «е», обрезка пробелов).
 * 3. [matches] — чистая функция проверки совпадения без обращений к SQLite (поддерживает поиск по нескольким словам).
 */
object NameSearch {

    /**
     * Формирует GLOB-шаблон для SQLite с классами символов.
     * Например: «кино» -> «*[кК][иИ][нН][оО]*», «елка» -> «*[еЕёЁ][лЛ][кК][аА]*».
     */
    fun glob(query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return "*"
        val sb = StringBuilder("*")
        for (ch in q) {
            when {
                ch == 'е' || ch == 'ё' || ch == 'Е' || ch == 'Ё' -> sb.append("[еЕёЁ]")
                ch == '*' || ch == '?' || ch == '[' -> sb.append('[').append(ch).append(']')
                ch.isLetter() && ch.lowercaseChar() != ch.uppercaseChar() ->
                    sb.append('[').append(ch.lowercaseChar()).append(ch.uppercaseChar()).append(']')
                else -> sb.append(ch)
            }
        }
        return sb.append('*').toString()
    }

    /**
     * Нормализует строку для поиска: приводит к нижнему регистру, заменяет «ё» на «е»,
     * удаляет крайние пробельные символы.
     */
    fun normalize(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val lower = ch.lowercaseChar()
            if (lower == 'ё') {
                sb.append('е')
            } else {
                sb.append(lower)
            }
        }
        return sb.toString().trim()
    }

    /**
     * Проверяет, подходит ли [name] под поисковый запрос [query].
     * Поиск нечувствителен к регистру и считает «е» и «ё» одинаковыми.
     * Если [query] содержит несколько слов через пробел, каждое слово должно присутствовать в [name].
     */
    fun matches(query: String, name: String): Boolean {
        val qNorm = normalize(query)
        if (qNorm.isEmpty()) return true
        val nNorm = normalize(name)
        if (nNorm.isEmpty()) return false

        val words = qNorm.split(' ', '\t').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        return words.all { nNorm.contains(it) }
    }
}
