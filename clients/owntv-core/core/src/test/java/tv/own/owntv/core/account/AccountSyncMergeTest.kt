package tv.own.owntv.core.account

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** History, resume positions, settings and the bot's playlists between devices (owner 24.12, п.256–259). */
class AccountSyncMergeTest {
    private val now = 1_800_000_000_000L
    private fun film(name: String, at: Long, pos: Long = 0) = JSONObject().put("t", "MOVIE").put("rid", "id-$name").put("name", name).put("at", at).put("pos", pos)
    private fun names(l: List<JSONObject>) = l.map { it.getString("name") }

    @Test fun newerPositionWinsAndNothingIsLost() {
        val server = listOf(film("A", now - 10, 100), film("B", now - 30, 5))
        val local = listOf(film("A", now - 5, 900), film("C", now - 20, 7))
        val r = WatchedMerge.merge(server, emptyList(), local, emptyList(), now)
        assertEquals(listOf("A", "C", "B"), names(r.items))
        assertEquals(900L, r.items.first().getLong("pos"))
        assertTrue(r.changed)
        assertFalse(WatchedMerge.merge(r.items, r.gone, local, emptyList(), now).changed)
    }

    @Test fun clearingTravelsAndWatchingAgainComesBack() {
        val server = listOf(film("A", now - 100))
        val cleared = WatchedMerge.merge(server, emptyList(), emptyList(), listOf(film("A", now - 50), film("never synced", now)), now)
        assertTrue(cleared.changed); assertEquals(emptyList<String>(), names(cleared.items)); assertEquals(listOf("A"), names(cleared.gone))
        // the other device still has the old row: it must not bring it back
        assertFalse(WatchedMerge.merge(cleared.items, cleared.gone, server, emptyList(), now).changed)
        val again = WatchedMerge.merge(cleared.items, cleared.gone, listOf(film("A", now - 1)), emptyList(), now)
        assertEquals(listOf("A"), names(again.items))
    }

    @Test fun longHistoryIsCutToTheNewest() {
        val r = WatchedMerge.merge(emptyList(), emptyList(), (1..500).map { film("F$it", now - it) }, emptyList(), now)
        assertEquals(WatchedMerge.MAX_ITEMS, r.items.size); assertEquals("F1", r.items.first().getString("name"))
        assertTrue(org.json.JSONArray(r.items).toString().length < 60_000)
    }

    private val keys = setOf("theme", "zoom")
    private fun o(vararg p: Pair<String, Any>) = JSONObject(p.toMap())

    @Test fun firstDeviceGivesSecondTakesThenNewerWins() {
        val first = SettingsMerge.merge(keys, o("theme" to "dark", "zoom" to 2), null, o(), o(), o(), 1000)
        assertTrue(first.push); assertEquals(0, first.apply.length())
        val second = SettingsMerge.merge(keys, o("theme" to "light"), null, o(), first.values, first.at, 2000)
        assertFalse(second.push); assertEquals("dark", second.apply.getString("theme")); assertEquals(2, second.apply.getInt("zoom"))
        // changed on the second device: goes up, and the first one takes it
        val edited = SettingsMerge.merge(keys, o("theme" to "light", "zoom" to 2), second.values, second.at, first.values, first.at, 3000)
        assertTrue(edited.push); assertEquals(0, edited.apply.length())
        val back = SettingsMerge.merge(keys, o("theme" to "dark", "zoom" to 2), first.values, first.at, edited.values, edited.at, 4000)
        assertFalse(back.push); assertEquals("light", back.apply.getString("theme")); assertFalse(back.apply.has("zoom"))
    }

    @Test fun settingsOfANewerBuildSurvive() {
        val r = SettingsMerge.merge(keys, o("theme" to "x"), o("theme" to "y"), o("theme" to 1), o("theme" to "y", "future" to 7), o("theme" to 1, "future" to 5), 9)
        assertTrue(r.push); assertEquals(7, r.values.getInt("future")); assertEquals(5L, r.at.getLong("future"))
    }

    /** Sealed by telegram-bot/cabinet.js for keys made by the site (keys.js). */
    @Test fun opensWhatTheBotSealed() {
        val dk = AccountCrypto.unb64u("rjqq4aR_2-FqiA--AgpnvO5O6htaL19LZccCI-R9ZN8")
        val priv = "nPv7L39WatBl8ogPg5Jun27KdOxnpCeamC6CNbD-4K4morWG4ii7xV9cBf2-D0aGvQO7jFLEdN_4aBqtl1lxIS_eggGUXCWfi16XQyUdNxBu-QTjauRNZwwpUDBMfOjXMuzASYVyxFPGM-eLeRuAS-Tg82SXnLXVv09tnLr3Urx-E8Qje93JCgh6-P31x8DqlFLU068KSobqXKmTJyln7SwQGYSncA"
        val sealed = "BLwd0VtWFprecbQGtCzw1OOsA72uMcelC3qgXcUcNfxs3rbWDsjeZ3fRmEUSWTRVlfnlyHfbwgcdQJQafooN9QleP7YEw4BpesykiSgZsCKv5j1H42M0YP3EWVrd6fsszIJ-Z6MKrHuP6at6eIsTKgpdQNaVhwAmlDv5nYDV9-ru_NbgObEqe9eprUaBBw"
        val s = JSONObject(AccountCrypto.openInbox(dk, priv, sealed))
        assertEquals("00:1A:79:AA:BB:CC", s.getString("mac")); assertEquals("Привет", s.getString("note"))
    }
}
