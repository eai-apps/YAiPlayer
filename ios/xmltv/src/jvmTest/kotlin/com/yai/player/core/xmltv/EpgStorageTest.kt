// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

import com.yai.player.core.model.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.Random

class EpgStorageTest {
    private val hour = 3_600_000L
    private val base = 1_700_000_000_000L

    private fun fill(storage: EpgStorage) {
        storage.putChannel(XmltvChannel("a", listOf("Канал А"), "http://img/a.png"))
        storage.putChannel(XmltvChannel("a", listOf("повтор не заменяет")))
        // не по порядку, с повтором начала и с передачами без окончания
        storage.putProgramme(XmltvProgramme("a", base + 2 * hour, base + 3 * hour, "Третья", "Описание третьей", "Кино", "http://img/3.jpg"))
        storage.putProgramme(XmltvProgramme("a", base, base + hour, "Первая", null, "Новости"))
        storage.putProgramme(XmltvProgramme("a", base + hour, null, "Вторая (без окончания)"))
        storage.putProgramme(XmltvProgramme("a", base, base + hour, "Повтор первой — отбрасывается"))
        storage.putProgramme(XmltvProgramme("b", base + 5 * hour, null, "Последняя без окончания", "", ""))
        storage.commit()
    }

    private fun check(storage: EpgStorage) {
        assertEquals(4, storage.programmeCount())
        assertEquals(listOf(XmltvChannel("a", listOf("Канал А"), "http://img/a.png")), storage.channels())
        assertEquals(setOf("a", "b"), storage.channelIds())
        val all = storage.programmes("a", null, null)
        assertEquals(listOf("Первая", "Вторая (без окончания)", "Третья"), all.map { it.title })
        assertEquals(XmltvProgramme("a", base + 2 * hour, base + 3 * hour, "Третья", "Описание третьей", "Кино", "http://img/3.jpg"), all[2])
        assertNull(all[0].description)
        assertEquals("Новости", all[0].category)
        // без окончания — до начала следующей; у последней — два часа
        assertEquals(base + 2 * hour, all[1].stopMillis)
        val last = storage.programmes("b", null, null).single()
        assertEquals(base + 7 * hour, last.stopMillis)
        assertNull(last.description)
        // границы промежутка
        assertEquals(listOf("Вторая (без окончания)"), storage.programmes("a", base + hour, base + 2 * hour).map { it.title })
        assertEquals(listOf("Первая"), storage.programmes("a", base + hour - 1, base + hour).map { it.title })
        assertEquals(listOf("Третья"), storage.programmes("a", base + 3 * hour - 1, null).map { it.title })
        assertTrue(storage.programmes("a", base + 3 * hour, null).isEmpty())
        assertTrue(storage.programmes("a", null, base).isEmpty())
        assertTrue(storage.programmes("нет", null, null).isEmpty())
        storage.clear()
        assertEquals(0, storage.programmeCount())
        assertTrue(storage.channels().isEmpty())
    }

    @Test
    fun objectStorageContract() = ObjectEpgStorage().let { fill(it); check(it) }

    @Test
    fun compactStorageContract() = CompactEpgStorage().let { fill(it); check(it) }

    /** Плотное хранилище отдаёт ровно то же, что простое, на случайных данных и случайных запросах. */
    @Test
    fun compactStorageMatchesObjectStorageOnRandomData() {
        val random = Random(11)
        val simple = ObjectEpgStorage()
        val compact = CompactEpgStorage()
        val titles = List(40) { "Передача №$it — «название» ${"я".repeat(it % 7)}" }
        repeat(3) { batch ->
            repeat(4000) {
                val channel = "ch" + random.nextInt(25)
                val start = base + random.nextInt(24 * 14 * 4) * 900_000L // сетка по 15 минут: будут совпадения начала
                val stop = if (random.nextInt(5) == 0) null else start + (1 + random.nextInt(8)) * 900_000L
                val p = XmltvProgramme(
                    channel, start, stop, titles[random.nextInt(titles.size)],
                    if (random.nextBoolean()) "Описание " + random.nextInt(500) + " " + "текст ".repeat(random.nextInt(30)) else null,
                    if (random.nextInt(3) == 0) null else "Рубрика " + random.nextInt(6),
                    if (random.nextInt(10) == 0) "http://img/${random.nextInt(50)}.jpg" else null,
                )
                simple.putProgramme(p)
                compact.putProgramme(p)
            }
            simple.commit()
            compact.commit()
            assertEquals("batch $batch", simple.programmeCount(), compact.programmeCount())
            assertEquals(simple.channelIds(), compact.channelIds())
            for (id in simple.channelIds()) assertEquals(simple.programmes(id, null, null), compact.programmes(id, null, null))
            repeat(300) {
                val id = "ch" + random.nextInt(26)
                val from = if (random.nextInt(4) == 0) null else base + random.nextInt(24 * 14) * hour + random.nextInt(3) * 1000L - 1000
                val to = if (random.nextInt(4) == 0) null else (from ?: base) + random.nextInt(48) * hour
                assertEquals("$id $from..$to", simple.programmes(id, from, to), compact.programmes(id, from, to))
            }
        }
    }

    @Test
    fun textPoolStoresEachStringOnce() {
        val pool = TextPool()
        assertEquals(0, pool.intern(null))
        assertEquals(0, pool.intern(""))
        val news = pool.intern("Новости")
        assertTrue(news != 0)
        assertEquals(news, pool.intern("Нов" + "ости")) // та же строка, другой объект
        val used = pool.usedBytes()
        repeat(1000) { pool.intern("Новости") }
        assertEquals(used, pool.usedBytes())
        // много разных строк, в том числе длинные: всё читается обратно
        val refs = HashMap<String, Int>()
        for (i in 0 until 60_000) {
            val text = "Строка $i " + "щ".repeat(i % 300)
            refs[text] = pool.intern(text)
        }
        assertEquals(60_000, refs.values.toSet().size)
        for ((text, ref) in refs) {
            assertEquals(text, pool.get(ref))
            assertEquals(ref, pool.intern(text))
        }
        assertEquals("Новости", pool.get(news))
        assertNull(pool.get(0))
        val long = "ж".repeat(100_000) // длиннее 16 КБ: длина занимает три байта
        assertEquals(long, pool.get(pool.intern(long)))
        assertEquals(0, pool.intern("я".repeat(200_000))) // больше куска хранилища — не хранится
    }

    @Test
    fun descriptionsCanBeTruncatedOrDropped() {
        val long = "Очень длинное описание. ".repeat(500)
        val p = XmltvProgramme("a", base, base + hour, "Т", long)
        val default = CompactEpgStorage().apply { putProgramme(p); commit() }
        assertEquals(2000, default.programmes("a", null, null).single().description!!.length)
        val none = CompactEpgStorage(maxDescriptionChars = 0).apply { putProgramme(p); commit() }
        assertNull(none.programmes("a", null, null).single().description)
    }

    @Test
    fun storeWorksWithEitherStorage() {
        val xml = """<tv><channel id="one"><display-name>Первый</display-name></channel>
            <programme start="20231114190000 +0000" stop="20231114200000 +0000" channel="one"><title>Новости</title><desc>Главное</desc></programme>
            <programme start="20231114200000 +0000" channel="one"><title>Кино</title></programme></tv>"""
        for (factory in listOf<() -> EpgStorage>({ CompactEpgStorage() }, { ObjectEpgStorage() })) {
            val store = XmltvEpgStore(storageFactory = factory)
            store.load(ByteArrayInputStream(xml.toByteArray()))
            store.load(ByteArrayInputStream(xml.toByteArray())) // повторная загрузка не удваивает
            assertEquals(2, store.programmeCount())
            val channel = Channel("c", "ПЕРВЫЙ HD", epgShiftMinutes = 60)
            val list = store.programmesNow(channel)
            assertEquals(listOf("Новости", "Кино"), list.map { it.title })
            assertEquals(1699988400000L + hour, list[0].startMillis) // сдвиг канала на час
            assertEquals("Главное", list[0].description)
            assertEquals("Кино", store.current(channel, 1699988400000L + 2 * hour + 5)!!.title)
        }
    }

    // ---------- замер памяти ----------

    /** Правдоподобная телепрограмма: названия и рубрики часто повторяются, описания — частично. */
    private fun generate(count: Int, sink: (XmltvProgramme) -> Unit) {
        val random = Random(2026)
        val shows = Array(3000) { "Сериал «История номер $it» ${if (it % 3 == 0) "Новый сезон" else ""}".trim() }
        val common = arrayOf("Новости", "Погода", "Вести", "Время", "Спорт", "Мультфильмы", "Художественный фильм", "Документальный фильм", "Музыка", "Телемагазин")
        val categories = arrayOf("Сериал", "Новости", "Спорт", "Кино", "Детям", "Документальное", "Развлечения", "Музыка", "Познавательное", "Ток-шоу")
        val sentences = Array(400) { "Герои снова оказываются в сложной ситуации номер $it, и только смекалка помогает им найти выход." }
        fun description(seed: Int): String {
            val r = Random(seed.toLong())
            val sb = StringBuilder()
            repeat(1 + r.nextInt(3)) { sb.append(sentences[r.nextInt(sentences.size)]).append(' ') }
            return sb.toString().trim()
        }
        val channels = 500
        val perChannel = count / channels
        for (c in 0 until channels) {
            var start = base
            for (i in 0 until perChannel) {
                val duration = (1 + random.nextInt(8)) * 900_000L
                val kind = random.nextInt(100)
                val title = if (kind < 35) common[random.nextInt(common.size)] else shows[random.nextInt(shows.size)]
                val text = when {
                    kind < 25 -> null // у новостей и погоды описаний обычно нет
                    kind < 80 -> description(random.nextInt(30_000)) // повторяющиеся описания (повторы серий)
                    else -> description(1_000_000 + c * 10_000 + i) + " Выпуск " + (c * 1000 + i) // неповторимые
                }
                // каждая строка — новый объект, как после настоящего разбора XML
                sink(XmltvProgramme(String(("ch$c").toCharArray()), start, start + duration, String(title.toCharArray()), text, String(categories[random.nextInt(categories.size)].toCharArray())))
                start += duration
            }
        }
    }

    private fun usedMemory(): Long {
        val runtime = Runtime.getRuntime()
        var best = Long.MAX_VALUE
        repeat(4) {
            System.gc()
            Thread.sleep(60)
            best = minOf(best, runtime.totalMemory() - runtime.freeMemory())
        }
        return best
    }

    /** Замер из задания: 450 000 передач. Плотное хранилище должно занимать как минимум втрое меньше простого. */
    @Test
    fun compactStorageUsesAtLeastThreeTimesLessMemory() {
        val count = 450_000
        val empty = usedMemory()
        var simple: EpgStorage? = ObjectEpgStorage()
        generate(count) { simple!!.putProgramme(it) }
        simple!!.commit()
        val simpleBytes = usedMemory() - empty
        assertEquals(count, simple!!.programmeCount())
        val sample = simple!!.programmes("ch7", null, null)
        simple = null

        val before = usedMemory()
        val compact = CompactEpgStorage()
        generate(count) { compact.putProgramme(it) }
        compact.commit()
        val compactBytes = usedMemory() - before
        assertEquals(count, compact.programmeCount())
        assertEquals(sample, compact.programmes("ch7", null, null)) // данные те же самые

        val start = System.nanoTime()
        var read = 0
        for (c in 0 until 500) read += compact.programmes("ch$c", base + 24 * hour, base + 30 * hour).size
        val queryMicros = (System.nanoTime() - start) / 1000 / 500

        val ratio = simpleBytes.toDouble() / compactBytes
        println(
            "CORE-REPORT EPG memory, %d programmes: object storage %.1f MB, compact storage %.1f MB (texts %.1f MB) — %.1fx smaller; 6-hour window query %d µs/channel (%d programmes read)"
                .format(count, simpleBytes / 1048576.0, compactBytes / 1048576.0, compact.textBytes() / 1048576.0, ratio, queryMicros, read),
        )
        assertTrue("only %.2fx smaller".format(ratio), ratio >= 3.0)
    }
}
