// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.repository.EpgProgrammeWriter

/** п.478: a synopsis stored once. The upgrade keeps every stored programme, and every read still returns its text. */
@RunWith(AndroidJUnit4::class)
class Migration55To56Test {
    private val long = "Длинное описание передачи, одинаковое у многих строк"
    private val week = 7L * 24 * 60 * 60 * 1000

    @Test fun upgradeKeepsProgrammesAndTheirText() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val name = "guide-texts-56-test.db"
        context.deleteDatabase(name)
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            val schema = JSONObject(instrumentation.context.assets
                .open("tv.own.owntv.core.database.OwnTVDatabase/54.json").bufferedReader().use { it.readText() })
                .getJSONObject("database")
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (k in 0 until indices.length()) old.execSQL(indices.getJSONObject(k).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.execSQL("INSERT INTO epg_programmes (id,sourceId,epgChannelId,startMs,stopMs,title,description,contentHash) VALUES (10,-1,'news',1000,2000,'Новости','Старый текст',77)")
            old.version = 54
        }
        val db = Room.databaseBuilder(context, OwnTVDatabase::class.java, name)
            .addMigrations(*OwnTVDatabase.ALL_MIGRATIONS).setDriver(BundledSQLiteDriver()).allowMainThreadQueries().build()
        try {
            db.useWriterConnection { } // Runs the migration and Room's own check of the schema.
            val kept = db.epgDao().programmeById(10)!!
            assertEquals("Старый текст", kept.description)
            assertEquals(77, kept.contentHash)
            assertNull(kept.descId)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun sameTextIsStoredOnceAndEveryReadReturnsIt() = runBlocking {
        val db = ownTVTestDatabase()
        try {
            val writer = EpgProgrammeWriter(db)
            writer.session { writer.store((0 until 50).map { programme("a", it * 1000L) } + programme("b", 0, "Коротко") + programme("c", 0, null)) }
            writer.session { writer.store(listOf(programme("d", 5000))) } // a later load finds the stored text
            assertEquals(1L, count(db, "epg_texts"))
            assertEquals(53L, count(db, "epg_programmes"))
            val dao = db.epgDao()
            val rows = dao.programmesForChannel("a", 0, week)
            assertEquals(50, rows.size)
            assertEquals(setOf<String?>(long), rows.map { it.description }.toSet())
            assertEquals(long, dao.upcoming("d", 0, 5).first().single().description)
            assertEquals(long, dao.previousProgramme("a", week)!!.description)
            assertEquals(long, dao.programmeDescription(rows[0].id))
            assertEquals(long, dao.programmeDescriptions(listOf(rows[0].id)).single().description)
            assertEquals("Коротко", dao.programmesForChannel("b", 0, week).single().description)
            assertNull(dao.programmesForChannel("c", 0, week).single().description)
        } finally {
            db.close()
        }
    }

    @Test fun withoutASessionAProgrammeKeepsItsOwnText() = runBlocking {
        val db = ownTVTestDatabase()
        try {
            EpgProgrammeWriter(db).store(listOf(programme("a", 0)))
            assertEquals(0L, count(db, "epg_texts"))
            assertEquals(long, db.epgDao().programmesForChannel("a", 0, week).single().description)
        } finally {
            db.close()
        }
    }

    @Test fun textsLeaveWithTheirWeekAndWithTheWholeGuide() = runBlocking {
        val db = ownTVTestDatabase()
        try {
            val writer = EpgProgrammeWriter(db)
            writer.session { writer.store(listOf(programme("a", 0), programme("a", 3 * week))) }
            assertEquals(2L, count(db, "epg_texts"))
            db.epgDao().prune(2 * week + week / 2)
            writer.dropExpiredTexts(2 * week + week / 2)
            assertEquals(1L, count(db, "epg_texts"))
            assertEquals(long, db.epgDao().programmesForChannel("a", 3 * week, 4 * week).single().description)
            writer.dropTextsOfEmptyGuide()
            assertEquals(1L, count(db, "epg_texts")) // a programme is stored, so nothing goes
            db.epgDao().clearAllProgrammes()
            writer.dropTextsOfEmptyGuide()
            assertEquals(0L, count(db, "epg_texts"))
        } finally {
            db.close()
        }
    }

    private fun programme(channel: String, start: Long, text: String? = long) = EpgProgrammeEntity(
        sourceId = -1, epgChannelId = channel, startMs = start, stopMs = start + 1000, title = "Передача", description = text,
    )

    private suspend fun count(db: OwnTVDatabase, table: String): Long =
        db.useReaderConnection { c -> c.usePrepared("SELECT COUNT(*) FROM $table") { if (it.step()) it.getLong(0) else -1L } }
}
