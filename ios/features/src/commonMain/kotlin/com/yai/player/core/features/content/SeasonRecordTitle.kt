// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.content

/**
 * Обработка названий сериалов, разбитых на отдельные записи по сезонам в Stalker/Ministra порталах
 * и плейлистах («Король гольфа [S01]», «Король гольфа [S02] [05 из 06] [ua] [ru]»).
 *
 * Объединяет отдельные сезоны в одну карточку сериала, очищает базовое название от тегов в скобках,
 * корректно обрабатывает двуязычные названия («Название / Назва [S01]») и подзаголовки сезонов
 * («Американская история ужасов: Отель [S05]»).
 */
object SeasonRecordTitle {

    private val TAG = Regex("""\s*\[[^\]]*]\s*""")
    private val SEASON = Regex("""\[S(\d{1,3})(?:E\d{1,4})?]""", RegexOption.IGNORE_CASE)

    private const val MIN_BASE = 3
    private val ALT_TITLE = charArrayOf(' ', '/', ' ').concatToString()
    /** Начала подзаголовков сезонов («: Отель», « — Культ» и т.п.). */
    private val SUBTITLE_STARTS = listOf(":", " :", ".", " - ", " — ", " – ", "—", "–", " (")

    /** Проверяет, содержит ли название метку сезона в квадратных скобках (например, `[S01]`). */
    fun isSeasonRecord(name: String?): Boolean = name != null && SEASON.containsMatchIn(name)

    /** Очищает название от любых квадратных скобок и лишних пробелов, оставляя базовое имя сериала. */
    fun base(name: String): String = TAG.replace(name, " ").replace(Regex("\\s+"), " ").trim()

    /** Извлекает номер сезона из названия (например, `[S02]` -> 2, `[s12e03]` -> 12). */
    fun season(name: String?): Int? = name?.let { SEASON.find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** Проверяет точное совпадение базовых названий без учета регистра. */
    fun sameShow(a: String, b: String): Boolean = base(a).equals(base(b), ignoreCase = true)

    /**
     * Нестрогая проверка принадлежности к одному сериалу:
     * учитывает подзаголовки сезонов («Американская история ужасов: Отель [S05]» и «Американская история ужасов [S01]»),
     * а также двуязычные названия («Американская история ужасов / Американська історія жаху»).
     */
    fun sameShowLoose(a: String, b: String): Boolean {
        val x = base(a).lowercase()
        val y = base(b).lowercase()
        if (looseKeys(x, y)) return true

        val lx = leftPart(x)
        val ly = leftPart(y)
        return (lx != x || ly != y) && lx.length >= MIN_BASE && ly.length >= MIN_BASE && looseKeys(lx, ly)
    }

    private fun leftPart(key: String): String = key.substringBefore(ALT_TITLE).trim()

    private fun looseKeys(x: String, y: String): Boolean {
        if (x == y) return true
        val (short, long) = if (x.length <= y.length) x to y else y to x
        if (short.length < MIN_BASE || !long.startsWith(short)) return false
        val rest = long.substring(short.length)
        return SUBTITLE_STARTS.any { rest.startsWith(it) }
    }

    /**
     * Результат группировки сезонов: список скрытых записей-дубликатов и очищенные отображаемые названия.
     */
    data class Cards(
        /** ID записей сезонов, которые нужно скрыть из общего каталога (показывается только одна главная карточка). */
        val hidden: Set<Long>,
        /** Имя для показа главной карточки (ID главной карточки -> очищенное базовое имя). */
        val names: Map<Long, String>,
    )

    /**
     * Линейная группировка записей по сериалам: работает за O(N) без зависаний на каталогах
     * из десятков тысяч записей.
     *
     * @param rows список пар (id, name).
     */
    fun cards(rows: List<Pair<Long, String>>): Cards {
        class Rec(val id: Long, val shown: String, val key: String)

        val records = rows.filter { isSeasonRecord(it.second) }
            .map { val shown = base(it.second); Rec(it.first, shown, shown.lowercase()) }
            .sortedBy { it.key.length }

        val groups = ArrayList<MutableList<Rec>>()
        val byKey = HashMap<String, MutableList<Rec>>()

        for (r in records) {
            var g = byKey[r.key]
            val left = leftPart(r.key)
            if (g == null && left != r.key && left.length >= MIN_BASE) g = byKey[left]
            if (g == null) {
                var idx = MIN_BASE
                while (idx < r.key.length && g == null) {
                    if (SUBTITLE_STARTS.any { r.key.startsWith(it, idx) }) {
                        g = byKey[r.key.substring(0, idx)]
                    }
                    idx++
                }
            }
            if (g == null) {
                g = mutableListOf()
                groups.add(g)
                byKey[r.key] = g
                if (left != r.key && left.length >= MIN_BASE && left !in byKey) byKey[left] = g
            }
            g.add(r)
        }

        val hidden = HashSet<Long>()
        val names = HashMap<Long, String>()
        for (g in groups) {
            val keep = g.minBy { it.id }
            g.forEach { if (it.id != keep.id) hidden.add(it.id) }
            names[keep.id] = g.first().shown
        }
        return Cards(hidden, names)
    }

    /**
     * Категория каждой скрытой записи сезона (id, name, categoryId).
     */
    fun hiddenCategories(rows: List<Triple<Long, String, Long?>>): List<Long?> {
        val cards = cards(rows.map { it.first to it.second })
        if (cards.hidden.isEmpty()) return emptyList()
        return rows.filter { it.first in cards.hidden }.map { it.third }
    }

    /**
     * Считает, сколько скрытых записей сезонов нужно вычесть из счетчика категории,
     * чтобы отображалось число сериалов, а не число записей сезонов.
     */
    fun hiddenInCount(
        hiddenCategories: Collection<Long?>,
        folder: Long?,
        hiddenCats: Set<Long> = emptySet(),
    ): Int {
        return if (folder != null) {
            hiddenCategories.count { it == folder }
        } else {
            hiddenCategories.count { it == null || it !in hiddenCats }
        }
    }
}
