// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

import com.yai.player.core.model.Channel

/**
 * Приводит название канала к виду, пригодному для сравнения:
 * регистр, пометки качества (HD/FHD/UHD/4K…), пробелы и знаки, кириллица/латиница.
 * «Россия 1 HD», «РОССИЯ-1», «Rossiya 1 FHD» и «Rossia 1» дают одну и ту же строку.
 */
object ChannelNameNormalizer {
    private val quality = Regex(
        "(full\\s*hd|ultra\\s*hd|fhd|uhd|qhd|hd|sd|hq|lq|4k|8k|hevc|h\\.?26[45]|50\\s*fps|60\\s*fps|orig(inal)?)",
    )

    /** Убирает пометки качества, стоящие отдельным словом. Границы слова проверяются здесь: на iOS в Regex нет \\p{L} и \\p{N}. */
    private fun withoutQuality(name: String): String {
        val out = StringBuilder(name.length)
        var from = 0
        var search = 0
        while (search < name.length) {
            val found = quality.find(name, search) ?: break
            val start = found.range.first
            val end = found.range.last + 1
            val whole = (start == 0 || !name[start - 1].isLetterOrDigit()) && (end == name.length || !name[end].isLetterOrDigit())
            if (!whole) { search = start + 1; continue }
            out.append(name, from, start).append(' ')
            from = end
            search = end
        }
        return out.append(name, from, name.length).toString()
    }

    private val cyrillic = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "zh", 'з' to "z",
        'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r",
        'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sh",
        'ъ' to "", 'ы' to "i", 'ь' to "", 'э' to "e", 'ю' to "iu", 'я' to "ia",
        'і' to "i", 'ї' to "i", 'є' to "e", 'ґ' to "g",
    )

    fun normalize(name: String): String {
        var s = name.lowercase()
        s = withoutQuality(s)
        val latin = StringBuilder(s.length + 8)
        for (c in s) {
            val mapped = cyrillic[c]
            when {
                mapped != null -> latin.append(mapped)
                c.isLetterOrDigit() || c == '+' -> latin.append(c)
                // пробелы и знаки отбрасываются
            }
        }
        // разные способы записать один звук латиницей сводятся к одному
        s = latin.toString()
            .replace("shch", "sh").replace("sch", "sh")
            .replace("kh", "h")
            .replace('y', 'i').replace('j', 'i')
            .replace('w', 'v')
        // повторы букв убираются («rossiia» → «rosia»); цифры не трогаем: «11» не равно «1»
        val out = StringBuilder(s.length)
        for (c in s) {
            if (out.isNotEmpty() && out[out.length - 1] == c && !c.isDigit()) continue
            out.append(c)
        }
        return out.toString()
    }
}

/**
 * Находит канал телепрограммы для канала плейлиста:
 * сначала по tvg-id (точно, затем без учёта регистра), потом по названию после нормализации.
 */
class EpgChannelMatcher(channels: Iterable<XmltvChannel>) {
    private val byId = HashMap<String, String>()
    private val byLowerId = HashMap<String, String>()
    private val byName = HashMap<String, String>()

    init {
        for (channel in channels) {
            if (channel.id !in byId) byId[channel.id] = channel.id
            val lowerId = channel.id.lowercase()
            if (lowerId !in byLowerId) byLowerId[lowerId] = channel.id
        }
        // названия — вторым проходом, чтобы совпадение по названию не перебивало чужой id
        for (channel in channels) {
            for (name in channel.displayNames) {
                ChannelNameNormalizer.normalize(name).takeIf { it.isNotEmpty() }?.let { if (it !in byName) byName[it] = channel.id }
            }
        }
    }

    /** id канала в телепрограмме либо null. */
    fun match(channel: Channel): String? {
        channel.tvgId?.trim()?.takeIf { it.isNotEmpty() }?.let { id ->
            byId[id]?.let { return it }
            byLowerId[id.lowercase()]?.let { return it }
        }
        for (candidate in listOfNotNull(channel.tvgName, channel.name)) {
            val key = ChannelNameNormalizer.normalize(candidate)
            if (key.isNotEmpty()) byName[key]?.let { return it }
        }
        return null
    }
}
