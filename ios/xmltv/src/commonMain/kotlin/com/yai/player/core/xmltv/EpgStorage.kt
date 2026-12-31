// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

/**
 * Хранилище телепрограммы. Реализации: [CompactEpgStorage] (в памяти, плотное — по умолчанию),
 * [ObjectEpgStorage] (в памяти, простое). Приложение может написать свою — например, поверх базы на диске.
 *
 * Порядок работы: [putChannel] и [putProgramme] сколько угодно раз, затем [commit];
 * после этого можно читать. Одновременные вызовы с разных потоков хранилище само не защищает —
 * это делает [XmltvEpgStore].
 */
interface EpgStorage {
    fun putChannel(channel: XmltvChannel)

    fun putProgramme(programme: XmltvProgramme)

    /** Завершает пачку добавлений: упорядочивает по времени и убирает повторы (одинаковое начало на одном канале). */
    fun commit()

    fun channels(): List<XmltvChannel>

    /** Идентификаторы каналов, у которых есть передачи. */
    fun channelIds(): Set<String>

    /**
     * Передачи канала, пересекающие промежуток, по возрастанию времени начала.
     * У каждой заполнено время окончания: если в исходных данных его не было, оно равно началу следующей
     * передачи (для последней — начало плюс два часа).
     */
    fun programmes(channelId: String, fromMillis: Long?, toMillis: Long?): List<XmltvProgramme>

    fun programmeCount(): Int

    fun clear()

    companion object {
        /** Сколько длится передача без времени окончания, если после неё ничего нет. */
        const val DEFAULT_LAST_DURATION_MILLIS = 2 * 3_600_000L
    }
}

/** Простое хранилище: каждая передача — отдельный объект. Понятное, но расточительное по памяти. */
class ObjectEpgStorage : EpgStorage {
    private val channels = LinkedHashMap<String, XmltvChannel>()
    private val programmes = HashMap<String, ArrayList<XmltvProgramme>>()
    private val dirty = HashSet<String>()

    override fun putChannel(channel: XmltvChannel) {
        if (channel.id !in channels) channels[channel.id] = channel
    }

    override fun putProgramme(programme: XmltvProgramme) {
        // пустые строки хранятся как «нет значения» — так же, как в плотном хранилище
        val p = if (programme.description == "" || programme.category == "" || programme.icon == "") {
            programme.copy(
                description = programme.description?.takeIf { it.isNotEmpty() },
                category = programme.category?.takeIf { it.isNotEmpty() },
                icon = programme.icon?.takeIf { it.isNotEmpty() },
            )
        } else {
            programme
        }
        programmes.getOrPut(p.channelId) { ArrayList() } += p
        dirty += p.channelId
    }

    override fun commit() {
        for (id in dirty) {
            val list = programmes[id] ?: continue
            list.sortBy { it.startMillis }
            var i = 1
            while (i < list.size) {
                if (list[i].startMillis == list[i - 1].startMillis) list.removeAt(i) else i++
            }
        }
        dirty.clear()
    }

    override fun channels(): List<XmltvChannel> = channels.values.toList()

    override fun channelIds(): Set<String> = programmes.keys.toSet()

    override fun programmes(channelId: String, fromMillis: Long?, toMillis: Long?): List<XmltvProgramme> {
        val list = programmes[channelId] ?: return emptyList()
        val result = ArrayList<XmltvProgramme>()
        for (i in list.indices) {
            val p = list[i]
            val stop = p.stopMillis ?: list.getOrNull(i + 1)?.startMillis ?: (p.startMillis + EpgStorage.DEFAULT_LAST_DURATION_MILLIS)
            if (toMillis != null && p.startMillis >= toMillis) break
            if (fromMillis != null && stop <= fromMillis) continue
            result += if (p.stopMillis == stop) p else p.copy(stopMillis = stop)
        }
        return result
    }

    override fun programmeCount(): Int = programmes.values.sumOf { it.size }

    override fun clear() {
        channels.clear()
        programmes.clear()
        dirty.clear()
    }
}

/**
 * Плотное хранилище телепрограммы в памяти.
 *
 * - Передача — это шесть чисел в общем массиве канала (начало, длительность, ссылки на название, описание,
 *   рубрику и картинку), а не объект со строками: 24 байта вместо сотен.
 * - Тексты лежат в общем хранилище в UTF-8 и не повторяются: одинаковые названия («Новости»),
 *   описания повторов и рубрики хранятся один раз.
 * - Время хранится в секундах (в XMLTV точнее и не бывает).
 *
 * Объекты [XmltvProgramme] создаются только при чтении и только для запрошенного промежутка.
 *
 * @param maxDescriptionChars описания длиннее обрезаются (0 — описания не хранить вовсе)
 */
class CompactEpgStorage(private val maxDescriptionChars: Int = 2000) : EpgStorage {
    private val channels = LinkedHashMap<String, XmltvChannel>()
    private val records = HashMap<String, Records>()
    private val pool = TextPool()
    private var total = 0

    /** Передачи одного канала: по [FIELDS] чисел на передачу. */
    private class Records {
        var data = IntArray(FIELDS * 16)
        var count = 0
        var sorted = true

        /** Наибольшая длительность передачи на канале, секунды: насколько раньше начала промежутка надо начинать поиск. */
        var longest = (EpgStorage.DEFAULT_LAST_DURATION_MILLIS / 1000).toInt()

        fun add(start: Int, duration: Int, title: Int, description: Int, category: Int, icon: Int) {
            if (duration > longest) longest = duration
            if ((count + 1) * FIELDS > data.size) data = data.copyOf(data.size + data.size / 2 + FIELDS)
            val o = count * FIELDS
            if (count > 0 && start <= data[o - FIELDS]) sorted = false
            data[o] = start
            data[o + 1] = duration
            data[o + 2] = title
            data[o + 3] = description
            data[o + 4] = category
            data[o + 5] = icon
            count++
        }

        /** Упорядочивает по началу и убирает повторы; возвращает число убранных. */
        fun normalize(): Int {
            if (sorted) return 0
            val order = (0 until count).sortedBy { data[it * FIELDS] } // устойчивая сортировка: при равном начале остаётся первая
            val result = IntArray(count * FIELDS)
            var n = 0
            var previousStart = 0
            for (index in order) {
                val o = index * FIELDS
                if (n > 0 && data[o] == previousStart) continue
                data.copyInto(result, n * FIELDS, o, o + FIELDS)
                previousStart = data[o]
                n++
            }
            val removed = count - n
            data = if (n * FIELDS == result.size) result else result.copyOf(n * FIELDS)
            count = n
            sorted = true
            return removed
        }

        fun trim() {
            if (data.size > count * FIELDS) data = data.copyOf(count * FIELDS)
        }
    }

    override fun putChannel(channel: XmltvChannel) {
        if (channel.id !in channels) channels[channel.id] = channel
    }

    override fun putProgramme(programme: XmltvProgramme) {
        // ключ канала — одна общая строка на все его передачи, а не новая на каждую
        val list = records[programme.channelId] ?: Records().also { records[programme.channelId] = it }
        val start = (programme.startMillis / 1000).toInt()
        val stop = programme.stopMillis
        val duration = if (stop == null) UNKNOWN else ((stop - programme.startMillis) / 1000).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        val description = programme.description?.let { if (maxDescriptionChars <= 0) null else if (it.length > maxDescriptionChars) it.substring(0, maxDescriptionChars) else it }
        list.add(start, duration, pool.intern(programme.title), pool.intern(description), pool.intern(programme.category), pool.intern(programme.icon))
        total++
    }

    override fun commit() {
        for (list in records.values) {
            total -= list.normalize()
            list.trim()
        }
    }

    override fun channels(): List<XmltvChannel> = channels.values.toList()

    override fun channelIds(): Set<String> = records.keys.toSet()

    override fun programmes(channelId: String, fromMillis: Long?, toMillis: Long?): List<XmltvProgramme> {
        val list = records[channelId] ?: return emptyList()
        if (!list.sorted) list.normalize()
        val data = list.data
        val count = list.count
        // первая передача, которая может пересечь промежуток: двоичный поиск по началу с запасом
        // на самую длинную передачу канала (передачи могут накладываться друг на друга)
        var first = 0
        if (fromMillis != null) {
            val fromSeconds = fromMillis / 1000 - list.longest
            var low = 0
            var high = count
            while (low < high) {
                val mid = (low + high) ushr 1
                if (data[mid * FIELDS].toLong() < fromSeconds) low = mid + 1 else high = mid
            }
            first = if (low > 0) low - 1 else 0
        }
        val result = ArrayList<XmltvProgramme>()
        for (i in first until count) {
            val o = i * FIELDS
            val start = data[o].toLong() * 1000
            if (toMillis != null && start >= toMillis) break
            val stop = when {
                data[o + 1] != UNKNOWN -> start + data[o + 1].toLong() * 1000
                i + 1 < count -> data[o + FIELDS].toLong() * 1000
                else -> start + EpgStorage.DEFAULT_LAST_DURATION_MILLIS
            }
            if (fromMillis != null && stop <= fromMillis) continue
            result += XmltvProgramme(channelId, start, stop, pool.get(data[o + 2]) ?: "", pool.get(data[o + 3]), pool.get(data[o + 4]), pool.get(data[o + 5]))
        }
        return result
    }

    override fun programmeCount(): Int = total

    override fun clear() {
        channels.clear()
        records.clear()
        pool.clear()
        total = 0
    }

    /** Сколько байт занимают тексты (для замеров). */
    fun textBytes(): Long = pool.usedBytes()

    private companion object {
        const val FIELDS = 6
        const val UNKNOWN = -1
    }
}

/**
 * Хранилище строк без повторов. Строки лежат подряд в больших массивах байтов в UTF-8:
 * перед каждой — её длина. Ссылка на строку — одно число (смещение). 0 означает «нет строки».
 */
internal class TextPool {
    private val chunks = ArrayList<ByteArray>()
    private var chunkUsed = CHUNK // первый кусок создаётся при первой записи
    private var table = IntArray(1024)
    private var entries = 0

    fun clear() {
        chunks.clear()
        chunkUsed = CHUNK
        table = IntArray(1024)
        entries = 0
    }

    fun usedBytes(): Long = if (chunks.isEmpty()) 0 else (chunks.size - 1).toLong() * CHUNK + chunkUsed

    /** Возвращает ссылку на строку, добавляя её, если такой ещё нет. null и пустая строка → 0. */
    fun intern(text: String?): Int {
        if (text.isNullOrEmpty()) return 0
        val bytes = text.encodeToByteArray()
        if (bytes.size > MAX_STRING) return 0
        val hash = hash(bytes, 0, bytes.size)
        var slot = hash and (table.size - 1)
        while (true) {
            val ref = table[slot]
            if (ref == 0) break
            if (matches(ref, bytes)) return ref
            slot = (slot + 1) and (table.size - 1)
        }
        val ref = append(bytes)
        if (ref == 0) return 0
        table[slot] = ref
        entries++
        if (entries * 10 > table.size * 6) grow()
        return ref
    }

    fun get(ref: Int): String? {
        if (ref == 0) return null
        val chunk = chunks[(ref - 1) / CHUNK]
        var at = (ref - 1) % CHUNK
        var length = 0
        var shift = 0
        while (true) {
            val b = chunk[at++].toInt()
            length = length or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        return chunk.decodeToString(at, at + length)
    }

    private fun append(bytes: ByteArray): Int {
        val headerLength = when {
            bytes.size < 0x80 -> 1
            bytes.size < 0x4000 -> 2
            else -> 3
        }
        val needed = headerLength + bytes.size
        if (chunkUsed + needed > CHUNK) {
            // ссылка — положительное число типа Int: больше двух гигабайт текста не адресуется
            if (chunks.size >= MAX_CHUNKS) return 0
            chunks += ByteArray(CHUNK)
            chunkUsed = 0
        }
        val chunk = chunks[chunks.size - 1]
        val ref = (chunks.size - 1) * CHUNK + chunkUsed + 1
        var length = bytes.size
        var at = chunkUsed
        while (length >= 0x80) {
            chunk[at++] = ((length and 0x7F) or 0x80).toByte()
            length = length ushr 7
        }
        chunk[at++] = length.toByte()
        bytes.copyInto(chunk, at)
        chunkUsed += needed
        return ref
    }

    private fun matches(ref: Int, bytes: ByteArray): Boolean {
        val chunk = chunks[(ref - 1) / CHUNK]
        var at = (ref - 1) % CHUNK
        var length = 0
        var shift = 0
        while (true) {
            val b = chunk[at++].toInt()
            length = length or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        if (length != bytes.size) return false
        for (i in 0 until length) if (chunk[at + i] != bytes[i]) return false
        return true
    }

    private fun hash(bytes: ByteArray, from: Int, to: Int): Int {
        var h = -0x7ee3623b // FNV-1a
        for (i in from until to) h = (h xor (bytes[i].toInt() and 0xFF)) * 0x01000193
        return h xor (h ushr 15)
    }

    private fun grow() {
        val old = table
        table = IntArray(old.size * 2)
        for (ref in old) {
            if (ref == 0) continue
            val chunk = chunks[(ref - 1) / CHUNK]
            var at = (ref - 1) % CHUNK
            var length = 0
            var shift = 0
            while (true) {
                val b = chunk[at++].toInt()
                length = length or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            var slot = hash(chunk, at, at + length) and (table.size - 1)
            while (table[slot] != 0) slot = (slot + 1) and (table.size - 1)
            table[slot] = ref
        }
    }

    private companion object {
        const val CHUNK = 1 shl 18 // 256 КБ
        const val MAX_STRING = CHUNK - 8
        const val MAX_CHUNKS = 8000
    }
}
