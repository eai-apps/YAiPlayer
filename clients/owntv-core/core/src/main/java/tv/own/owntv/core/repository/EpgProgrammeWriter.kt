// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.repository

import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.own.owntv.core.database.OwnTVDatabase
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.util.UserActivity

/**
 * Writes programmes, each synopsis once (п.478). See [tv.own.owntv.core.database.entity.EpgTextEntity] for how a text
 * is kept and dropped.
 *
 * Which texts are already stored is known from [known], read once per guide load ([session]). Without a session, or
 * when there are too many texts, a programme simply keeps its own synopsis, which every read understands as well —
 * so nothing here can cost a programme its text, only space.
 *
 * [lock] covers reading [known], every commit that uses it and every removal of texts, so a programme is never
 * pointed at a text that is being removed.
 */
internal class EpgProgrammeWriter(private val db: OwnTVDatabase, private val maxTexts: Int = MAX_TEXTS) {
    private val lock = Mutex()
    private var sessions = 0
    private var known: LongIntMap? = null
    private var nextId = 1L

    /** One guide load: synopses are shared inside it, and with what earlier loads stored. */
    suspend fun <T> session(block: suspend () -> T): T {
        lock.withLock { sessions++ }
        try {
            return block()
        } finally {
            withContext(NonCancellable) { lock.withLock { if (--sessions == 0) known = null } }
        }
    }

    /** Store [part] in one commit. */
    suspend fun store(part: List<EpgProgrammeEntity>) {
        if (part.isEmpty()) return
        lock.withLock {
            if (sessions > 0 && known == null) known = loadKnown()
            try {
                commit(part, known)
            } catch (e: Throwable) {
                known = null // what this commit added may not be stored: read again before the next one
                throw e
            }
        }
    }

    private suspend fun commit(part: List<EpgProgrammeEntity>, texts: LongIntMap?) {
        val ids = LongArray(part.size)
        val fresh = ArrayList<Int>()
        if (texts != null) {
            part.forEachIndexed { i, p ->
                val text = p.description ?: return@forEachIndexed
                if (text.length < MIN_SHARED_LENGTH) return@forEachIndexed
                val key = EpgTextKeys.key(EpgTextKeys.hash(text), EpgTextKeys.expiry(p.stopMs))
                val stored = texts[key]
                if (stored != 0) {
                    ids[i] = stored.toLong()
                } else if (texts.size < maxTexts && nextId < Int.MAX_VALUE) {
                    ids[i] = nextId
                    texts.put(key, nextId.toInt())
                    nextId++
                    fresh.add(i)
                }
            }
        }
        db.useWriterConnection { connection ->
            connection.immediateTransaction {
                if (fresh.isNotEmpty()) {
                    usePrepared(INSERT_TEXT_SQL) { statement ->
                        for (i in fresh) {
                            val text = part[i].description.orEmpty()
                            statement.bindLong(1, ids[i])
                            statement.bindLong(2, EpgTextKeys.expiry(part[i].stopMs))
                            statement.bindLong(3, EpgTextKeys.hash(text))
                            statement.bindText(4, text)
                            statement.step()
                            statement.reset()
                        }
                    }
                }
                usePrepared(UPSERT_PROGRAMME_SQL) { statement ->
                    part.forEachIndexed { i, p ->
                        statement.bindLong(1, p.id)
                        statement.bindLong(2, p.sourceId)
                        statement.bindText(3, p.epgChannelId)
                        statement.bindLong(4, p.startMs)
                        statement.bindLong(5, p.stopMs)
                        statement.bindText(6, p.title)
                        p.description?.takeIf { ids[i] == 0L }?.let { statement.bindText(7, it) } ?: statement.bindNull(7)
                        statement.bindLong(8, p.contentHash.toLong())
                        p.categories?.let { statement.bindText(9, it) } ?: statement.bindNull(9)
                        p.year?.let { statement.bindLong(10, it.toLong()) } ?: statement.bindNull(10)
                        p.rating?.let { statement.bindText(11, it) } ?: statement.bindNull(11)
                        p.lengthMin?.let { statement.bindLong(12, it.toLong()) } ?: statement.bindNull(12)
                        p.episode?.let { statement.bindText(13, it) } ?: statement.bindNull(13)
                        if (ids[i] != 0L) statement.bindLong(14, ids[i]) else statement.bindNull(14)
                        statement.step()
                        statement.reset()
                    }
                }
            }
        }
    }

    /** Numbers only, from a reader connection: the screens' reads and writes go on beside it. */
    private suspend fun loadKnown(): LongIntMap = db.useReaderConnection { connection ->
        val map = LongIntMap()
        var last = 0L
        connection.usePrepared(SELECT_KNOWN_SQL) { statement ->
            while (statement.step()) {
                val id = statement.getLong(0)
                last = id
                if (map.size < maxTexts && id < Int.MAX_VALUE) {
                    map.put(EpgTextKeys.key(statement.getLong(2), statement.getLong(1)), id.toInt())
                }
            }
        }
        nextId = last + 1
        map
    }

    /**
     * Drop the texts of weeks that ended before [before]. Call it after programmes that old were dropped. In small
     * portions with pauses, so it is never what a button press waits for.
     */
    suspend fun dropExpiredTexts(before: Long) {
        val limit = before - SAFETY_MS
        val expired = db.useReaderConnection { connection ->
            connection.usePrepared(SELECT_EXPIRED_SQL) { statement ->
                statement.bindLong(1, limit)
                val ids = ArrayList<Long>()
                while (statement.step()) ids.add(statement.getLong(0))
                ids
            }
        }
        for (ids in expired.chunked(DELETE_SLICE)) {
            UserActivity.awaitQuiet()
            lock.withLock {
                known = null
                db.useWriterConnection { connection ->
                    connection.usePrepared(DELETE_EXPIRED_SQL) { statement ->
                        statement.bindLong(1, ids.first())
                        statement.bindLong(2, ids.last())
                        statement.bindLong(3, limit)
                        statement.step()
                    }
                }
            }
        }
    }

    /** After the whole guide was deleted its texts go as well; does nothing while any programme is stored. */
    suspend fun dropTextsOfEmptyGuide() {
        while (true) {
            val removed = lock.withLock {
                known = null
                db.useWriterConnection { connection ->
                    connection.immediateTransaction {
                        usePrepared(DELETE_ORPHANS_SQL) { it.bindLong(1, DELETE_SLICE.toLong()); it.step() }
                        usePrepared(CHANGES_SQL) { if (it.step()) it.getLong(0) else 0L }
                    }
                }
            }
            if (removed <= 0L) return
        }
    }

    private companion object {
        /** About 6 MB of memory while a guide loads. */
        const val MAX_TEXTS = 300_000
        /** A shorter text costs less in its own row than the reference to it. */
        const val MIN_SHARED_LENGTH = 20
        const val DELETE_SLICE = 2_000
        const val SAFETY_MS = 24L * 60 * 60 * 1000

        const val INSERT_TEXT_SQL = "INSERT INTO `epg_texts` (`id`,`expiresMs`,`hash`,`body`) VALUES (?,?,?,?)"
        const val SELECT_KNOWN_SQL = "SELECT `id`, `expiresMs`, `hash` FROM `epg_texts` ORDER BY `id`"
        const val SELECT_EXPIRED_SQL = "SELECT `id` FROM `epg_texts` WHERE `expiresMs` < ? ORDER BY `id`"
        const val DELETE_EXPIRED_SQL = "DELETE FROM `epg_texts` WHERE `id` BETWEEN ? AND ? AND `expiresMs` < ?"
        const val DELETE_ORPHANS_SQL =
            "DELETE FROM `epg_texts` WHERE `id` IN (SELECT `id` FROM `epg_texts` LIMIT ?) AND NOT EXISTS (SELECT 1 FROM `epg_programmes`)"
        const val CHANGES_SQL = "SELECT changes()"
        const val UPSERT_PROGRAMME_SQL =
            "INSERT OR REPLACE INTO `epg_programmes` (`id`,`sourceId`,`epgChannelId`,`startMs`,`stopMs`,`title`,`description`," +
                "`contentHash`,`categories`,`year`,`rating`,`lengthMin`,`episode`,`descId`) VALUES (nullif(?, 0),?,?,?,?,?,?,?,?,?,?,?,?,?)"
    }
}

/** How a synopsis is recognised: 64 bits of its text, and the week it is stored for. */
internal object EpgTextKeys {
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    /** The end of the week [stopMs] falls in — always later than [stopMs] itself. */
    fun expiry(stopMs: Long): Long = (Math.floorDiv(stopMs, WEEK_MS) + 1) * WEEK_MS

    fun hash(text: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (c in text) {
            h = (h xor c.code.toLong()) * 0x100000001b3L
            h = h xor (h ushr 32)
        }
        return mix(h)
    }

    fun key(hash: Long, expiresMs: Long): Long = mix(hash + expiresMs * -0x61c8864680b583ebL)

    private fun mix(value: Long): Long {
        var h = value
        h = (h xor (h ushr 33)) * -0xae502812aa7333L
        h = (h xor (h ushr 33)) * -0x3b314601e57a13adL
        return h xor (h ushr 33)
    }
}

/** Long → non-zero Int without boxing: 12 bytes a slot, so a whole guide's texts fit in a few megabytes. */
internal class LongIntMap {
    private var keys = LongArray(1 shl 12)
    private var values = IntArray(1 shl 12)
    var size = 0
        private set

    operator fun get(key: Long): Int = values[slot(key)]

    fun put(key: Long, value: Int) {
        require(value != 0)
        if (size * 4 >= keys.size * 3) grow()
        val i = slot(key)
        if (values[i] == 0) size++
        keys[i] = key
        values[i] = value
    }

    private fun slot(key: Long): Int {
        val mask = keys.size - 1
        var i = key.toInt() and mask
        while (values[i] != 0 && keys[i] != key) i = (i + 1) and mask
        return i
    }

    private fun grow() {
        val oldKeys = keys
        val oldValues = values
        keys = LongArray(oldKeys.size * 2)
        values = IntArray(oldKeys.size * 2)
        for (i in oldKeys.indices) if (oldValues[i] != 0) {
            val at = slot(oldKeys[i])
            keys[at] = oldKeys[i]
            values[at] = oldValues[i]
        }
    }
}
