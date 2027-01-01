// miptv (operator edition of YAiPlayer). Original code.
package tv.own.owntv.core.mip

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import tv.own.owntv.core.database.dao.ProfileDao
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.profile.ProfileManager
import tv.own.owntv.core.repository.SourceRepository
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sync.work.CatalogSyncScheduler
import java.io.IOException
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private const val ADOPT_EVERY_MS = 6 * 60 * 60 * 1000L

/** Something to show the user: the operator's notice ([noticeId]), or the subscription warning (noticeId = null). */
data class MipMessage(val noticeId: Long?, val title: String, val body: String)

/** A message from the operator (panel «Уведомления»), shown once until read. */
data class MipNotice(val id: Long, val kind: String, val title: String, val body: String)

/** Login failed: [network] = no connection, otherwise the panel refused ([message] is its Russian text). */
class MipException(val network: Boolean, message: String) : Exception(message) {
    /** The panel's own words (Russian), or blank — the screen then shows its translated generic text. */
    val panelText: String get() = if (network) "" else message.orEmpty()
}

/**
 * miptv has exactly one way in: the login and password the operator created in the panel (miptv). There are no
 * guest and no own playlists or portals; the playlist and the Stalker portal come from the panel and are written into
 * one local profile, so the rest of the app (channels, guide, VOD, radio, remote) works exactly as in YAiPlayer.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
class MipService(
    private val http: OkHttpClient,
    private val store: MipStore,
    private val profileDao: ProfileDao,
    private val sourceDao: SourceDao,
    private val sources: SourceRepository,
    private val profiles: ProfileManager,
    private val catalog: CatalogSyncScheduler,
    private val settings: SettingsRepository,
    /** Names shown to the user, already translated (the service has no Context). */
    private val profileName: String,
    private val playlistName: String,
    private val portalName: String,
    /** Favorites travel between the devices of one login through the panel (owner 28.11, 96я46). */
    private val favorites: tv.own.owntv.core.account.AccountFavorites? = null,
    private val favoriteDao: tv.own.owntv.core.database.dao.FavoriteDao? = null,
) {
    val session = store.session
    val signedIn get() = store.session.value != null
    val expires get() = store.expires
    val paymentMessage get() = store.paymentMessage

    private val mutex = Mutex()
    private val json = "application/json".toMediaType()

    private suspend fun call(method: String, path: String, body: JSONObject? = null, token: String? = null): Any? =
        withContext(Dispatchers.IO) {
            val rb = Request.Builder().url(MipConfig.BASE + path)
            if (token != null) rb.header("Authorization", "Bearer $token")
            rb.method(method, if (method == "GET") null else (body?.toString() ?: "{}").toRequestBody(json))
            val res = try { http.newCall(rb.build()).execute() } catch (e: IOException) {
                throw MipException(true, e.message ?: "network")
            }
            res.use { r ->
                val text = r.body.string()
                if (!r.isSuccessful) {
                    val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull().orEmpty()
                    // Only the CURRENT session is ended by a 401; a late answer to an old token must not touch the new one.
                    if (r.code == 401 && token != null && (token == store.session.value?.token || token == store.pendingToken)) {
                        store.lastError = detail.ifBlank { null }; store.endSession()
                    }
                    throw MipException(false, detail)
                }
                when {
                    text.isBlank() -> null
                    text.trimStart().startsWith("[") -> JSONArray(text)
                    else -> JSONObject(text)
                }
            }
        }

    /** Signs in and builds the profiles and their sources from the panel. Throws [MipException]. */
    suspend fun login(login: String, password: String, device: String) {
        // Remembered right away: whatever happens next, the fields are not empty again (owner 28.11).
        store.remember(login.trim(), password)
        store.lastError = null
        val res = call("POST", "/api/app/login", JSONObject().put("login", login.trim()).put("password", password).put("device", device)) as? JSONObject
            ?: throw MipException(false, "")
        // Another login than the one whose lists are on the device: start from scratch (never show someone else's lists).
        if (store.dataLogin.isNotBlank() && store.dataLogin != login.trim()) wipeLocal()
        store.dataLogin = login.trim()
        store.signIn(res.getString("token"), login.trim(), publish = false)
        try {
            refresh()
        } catch (e: Exception) {
            // Without the profiles the app has nothing to show: stay on the sign-in screen with the reason.
            store.endSession()
            throw (e as? MipException) ?: MipException(false, e.message ?: e.javaClass.simpleName)
        }
        if (store.pendingToken == null) throw MipException(false, "")
        store.publish()
    }

    /** Why the last sign-in failed or the session ended; read once by the sign-in screen. */
    fun takeLastError(): String? = store.lastError.also { store.lastError = null }

    /** What the device remembers for the sign-in screen (empty when the user chose «forget»). */
    val savedLogin get() = store.savedLogin
    val savedPassword get() = store.savedPassword

    /** The profiles made from the panel: the playlist first, then the portal (ids, -1 = none). */
    val playlistProfileId get() = store.playlistProfileId
    val portalProfileId get() = store.portalProfileId
    val portalSourceId get() = store.portalSourceId
    fun ownsProfile(id: Long) = id >= 0 && (id == store.playlistProfileId || id == store.portalProfileId)

    /**
     * Pulls the panel's config (playlist, portal, expiry) and brings the local profiles in line with it.
     * Owner 28.11: the playlist and the Stalker portal are two separate profiles, never one mixed list;
     * nothing else (no guest, no profiles of YAiPlayer) is kept on the device.
     */
    suspend fun refresh() {
        val later = mutableListOf<suspend () -> Unit>()
        mutex.withLock { refreshLocked(later) }
        // Owner 28.11: sign-in took 3 minutes — deleting the old data (guest, 1.0.4 profiles, orphan guides) is slow and
        // is not needed to enter, so it runs after the sign-in, in the background.
        if (later.isNotEmpty()) cleaner.launch { mutex.withLock { for (job in later) runCatching { job() } } }
    }

    private val cleaner = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    private val favLock = Mutex()

    init {
        // Whenever the favorites change (or a session appears) — a few seconds later — bring them in line with the panel.
        if (favorites != null && favoriteDao != null) cleaner.launch {
            kotlinx.coroutines.flow.combine(store.session, favoriteDao.observeChangeMarker()) { s, _ -> s?.token }
                .debounce(4000)
                .collect { if (it != null) runCatching { syncFavorites() } }
        }
    }

    /**
     * Favorites of the playlist and of the portal profile, both ways (owner 28.11, 96я46): what the panel holds for this
     * login arrives first, then what changed here goes up. A conflict (another device wrote meanwhile) is merged and retried once.
     */
    suspend fun syncFavorites() {
        val fav = favorites ?: return
        favLock.withLock {
            val token = store.session.value?.token ?: return
            val pairs = listOf(
                Triple("playlist", store.playlistProfileId, store.playlistSourceId),
                Triple("portal", store.portalProfileId, store.portalSourceId),
            ).filter { it.second >= 0 && it.third >= 0 }
            if (pairs.isEmpty()) return
            suspend fun pull() {
                val arr = call("GET", "/api/app/favorites", null, token) as? JSONArray ?: return
                val byId = (0 until arr.length()).map { arr.getJSONObject(it) }.associateBy { it.getString("id") }
                for ((key, pid, sid) in pairs) byId[fav.recordId(key, key)]?.let { fav.apply(it, pid, sid) }
            }
            pull()
            for (round in 0..1) {
                var conflict = false
                for ((key, pid, sid) in pairs) {
                    val (id, c) = fav.change(key, pid, key, sid) ?: continue
                    try {
                        val res = call("PUT", "/api/app/favorites/$id", JSONObject().put("baseRev", c.optInt("baseRev")).put("data", c.getJSONObject("data")), token) as? JSONObject
                        fav.accepted(id, res?.optInt("rev") ?: continue, c)
                    } catch (e: MipException) {
                        if (e.network) throw e
                        conflict = true
                    }
                }
                if (!conflict) break
                pull()
            }
        }
    }

    private suspend fun refreshLocked(later: MutableList<suspend () -> Unit>) {
        val token = store.session.value?.token ?: store.pendingToken ?: return
        val cfg = call("GET", "/api/app/config", null, token) as? JSONObject ?: throw MipException(false, "")
        store.expires = cfg.optString("expires")
        store.paymentMessage = cfg.optString("payment_message")
        dropLegacyProfile(later)
        val playlist = cfg.optString("playlist_url").takeIf { it.isNotBlank() && it != "null" }
        val portal = cfg.optString("portal_url").takeIf { it.isNotBlank() && it != "null" }
        val mac = cfg.optString("mac").takeIf { it.isNotBlank() && it != "null" }
        val epg = cfg.optString("epg_url").takeIf { it.isNotBlank() && it != "null" }?.let { if (it.startsWith("/")) MipConfig.BASE + it else it }
        store.panelEpg = epg.orEmpty()
        val active = settings.activeProfileId.first()

        val playlistPid = if (playlist != null) ensureProfile(store.playlistProfileId, playlistName, avatar = 0).also { store.playlistProfileId = it } else -1L
        val portalPid = if (portal != null && mac != null) ensureProfile(store.portalProfileId, portalName, avatar = 1).also { store.portalProfileId = it } else -1L
        // The profile that will be on screen loads first; the other one loads when it is entered (no two big syncs at once).
        val firstPid = when {
            ownsProfile(active) && (active == playlistPid || active == portalPid) -> active
            playlistPid >= 0 -> playlistPid
            else -> portalPid
        }
        if (playlistPid >= 0) syncPlaylist(playlistPid, playlist!!, epg, now = playlistPid == firstPid)
        else { val sid = store.playlistSourceId; val pid0 = store.playlistProfileId; store.playlistSourceId = -1; store.playlistProfileId = -1L
            later += { dropSource(sid); dropProfile(pid0) } }
        if (portalPid >= 0) syncPortal(portalPid, portal!!, mac!!, cfg, now = portalPid == firstPid)
        else { val sid = store.portalSourceId; val pid0 = store.portalProfileId; store.portalSourceId = -1; store.portalProfileId = -1L
            later += { dropSource(sid); dropProfile(pid0) } }
        if (firstPid >= 0 && firstPid != active) settings.setActiveProfile(firstPid)
        // Anything else (the guest of the base app, a profile left from an earlier sign-in) goes.
        if (playlistPid >= 0 || portalPid >= 0) later += {
            for (p in profileDao.getAllOnce()) if (p.id != playlistPid && p.id != portalPid) runCatching { profiles.delete(p) }
        }
        later += { purgeOrphanGuides() }
        if (playlistPid >= 0) later += { adoptPlaylistGuide() }
    }

    /**
     * 96я57 (owner 28.11): devices set up before 1.0.14 have only the panel's cinema-hall guide on the playlist, so most
     * channels showed no programme. Read just the first line of the playlist for its own guide address (url-tvg), add it,
     * and load the guide once — no full re-sync of the channels.
     */
    suspend fun adoptPlaylistGuide() {
        val url = store.playlistSourceId.takeIf { it >= 0 }?.let { sourceDao.getById(it) }?.url ?: return
        adoptLock.withLock {
            // The first line of the playlist is read at most every few hours, not at every opening.
            val now = android.os.SystemClock.elapsedRealtime()
            val fresh = adoptedUrl == url && now - adoptedAt < ADOPT_EVERY_MS
            if (!fresh && adoptPlaylistGuideNow()) { adoptedAt = now; adoptedUrl = url }
        }
    }

    private val adoptLock = Mutex()
    @Volatile private var adoptedAt = 0L
    @Volatile private var adoptedUrl: String? = null

    /** True when the playlist answered (whatever it named); false = try again next time. */
    private suspend fun adoptPlaylistGuideNow(): Boolean {
        val source = store.playlistSourceId.takeIf { it >= 0 }?.let { sourceDao.getById(it) } ?: return false
        val have = source.epgUrl.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val head = withContext(Dispatchers.IO) {
            runCatching {
                val rq = Request.Builder().url(source.url)
                    .header("User-Agent", source.userAgent?.takeIf { it.isNotBlank() } ?: "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 miptv")
                    .build()
                http.newCall(rq).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    val stream = r.body.byteStream()
                    val buf = ByteArray(16384); var n = 0
                    while (n < buf.size) { val k = stream.read(buf, n, buf.size - n); if (k <= 0) break; n += k }
                    String(buf, 0, n, Charsets.UTF_8).removePrefix("\uFEFF")
                        .lineSequence().firstOrNull { it.contains("#EXTM3U") }
                }
            }.getOrNull()
        } ?: return false
        val urls = Regex("(?:url-tvg|x-tvg-url|tvg-url)\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(head)
            .flatMap { it.groupValues[1].split(',') }
            .map { it.trim() }.filter { it.startsWith("http") }.distinct().toList()
        if (urls.isEmpty()) return true
        // The playlist's own guide goes FIRST (it covers the TV channels); the panel's cinema-hall guide stays after it.
        val koin0 = org.koin.core.context.GlobalContext.get()
        val listed = runCatching { koin0.get<tv.own.owntv.core.epg.EpgSourceStore>().getAll() }.getOrDefault(emptyList())
        // The operator moved the guide to another address: the old one stayed in the field for good, was downloaded every day
        // and its programmes showed beside the new ones. It goes — but only once the new guide has loaded, so the channels
        // are never without a programme in between.
        val panel = store.panelEpg
        val stale = if (panel.isBlank()) emptyList() else have.filter { it !in urls && it != panel && !it.startsWith(MipConfig.BASE) }
        val dropStale = stale.isNotEmpty() && listed.any { it.url in urls && it.lastSyncAt != null }
        val merged = (urls + have.filter { it !in urls && !(dropStale && it in stale) }).joinToString(",")
        if (merged != source.epgUrl) sourceDao.update(source.copy(epgUrl = merged))
        // Every feed must also be on the EPG list and loaded: before, the address only sat in the playlist's field and
        // nothing downloaded it (the list showed just the panel's cinema-hall guide, 43 channels).
        runCatching {
            val koin = org.koin.core.context.GlobalContext.get()
            val epgStore = koin.get<tv.own.owntv.core.epg.EpgSourceStore>()
            val scheduler = koin.get<tv.own.owntv.core.sync.work.EpgSyncScheduler>()
            for (url in merged.split(',')) {
                val g = epgStore.ensure(source.name, url, source.userAgent)
                if (g.lastSyncAt == null) scheduler.enqueueSync(g.id, "playlist", policy = androidx.work.ExistingWorkPolicy.KEEP)
            }
            if (dropStale) {
                listed.filter { !it.builtin && it.url in stale }.forEach { epgStore.remove(it.id) }
                purgeOrphanGuides()
            }
        }
        // While an old address still waits for the new guide to load, look again at the next opening.
        return stale.isEmpty() || dropStale
    }

    /**
     * [entered] without making the person wait: it reads the playlist's first line from the network, and the chooser used to
     * stand still until that answered — «Плейлист» and «Продолжить» opened late, on a slow server very late.
     */
    fun enteredInBackground(profileId: Long) { cleaner.launch { runCatching { entered(profileId) } } }

    /** The profile was entered from the chooser: its source loads now if it has not been loaded yet. */
    suspend fun entered(profileId: Long) {
        val sid = when (profileId) {
            store.playlistProfileId -> store.playlistSourceId
            store.portalProfileId -> store.portalSourceId
            else -> -1L
        }
        if (sid >= 0 && sid == store.playlistSourceId) runCatching { adoptPlaylistGuide() }
        if (sid >= 0 && store.pendingSync(sid)) {
            store.setPendingSync(sid, false)
            runCatching { catalog.enqueueSync(sid, reason = "mip") }
        } else if (sid >= 0) {
            // Owner 29.11: a source is refreshed (channels + its own guide) when it is opened, once a day — not in the
            // background while the other one is in use. Skipped when the person chose «offer once a day» instead.
            runCatching {
                val koin = org.koin.core.context.GlobalContext.get()
                val offer = koin.get<tv.own.owntv.core.settings.SettingsRepository>().dailyRefreshOffer.first()
                val source = sourceDao.getById(sid)
                if (!offer && source != null && !tv.own.owntv.core.sync.syncedToday(source.lastSyncAt, System.currentTimeMillis())) {
                    koin.get<tv.own.owntv.core.sync.AutoRefresh>().refreshNow(listOf(source))
                } else {
                    // Already refreshed today: the light refresh of a switch-on, for the source that was opened (owner 24.12).
                    koin.get<tv.own.owntv.core.sync.AutoRefresh>().check(includeStartup = false)
                }
            }
        }
    }

    /**
     * When the TV guide of [profileId]'s source was last updated (owner 28.11: shown on Home next to «Плейлист» /
     * «Сталкер-портал»); null = not loaded yet.
     */
    suspend fun guideUpdatedAt(profileId: Long): Long? {
        val sid = when (profileId) {
            store.playlistProfileId -> store.playlistSourceId
            store.portalProfileId -> store.portalSourceId
            else -> return null
        }
        val source = sourceDao.getById(sid) ?: return null
        val koin = org.koin.core.context.GlobalContext.get()
        val guides = runCatching { koin.get<tv.own.owntv.core.epg.EpgSourceStore>().getAll() }.getOrNull() ?: return null
        val repo = runCatching { koin.get<tv.own.owntv.core.repository.EpgRepository>() }.getOrNull() ?: return null
        val urls = repo.guideUrls(source).toSet() +
            (if (source.type == tv.own.owntv.core.model.SourceType.STALKER) setOf(tv.own.owntv.core.repository.EpgRepository.stalkerGuideUrl(source.id)) else emptySet())
        return guides.filter { !it.builtin && it.url in urls }.mapNotNull { it.lastSyncAt }.maxOrNull()
    }

    /** True once per source: its first load (channels + whole guide) is about to run (see firstLoadNotice). */
    fun takeFirstLoadNotice(profileId: Long): Boolean {
        val sid = when (profileId) {
            store.playlistProfileId -> store.playlistSourceId
            store.portalProfileId -> store.portalSourceId
            else -> -1L
        }
        if (sid < 0 || store.noticeShown(sid)) return false
        store.setNoticeShown(sid)
        return true
    }

    private suspend fun ensureProfile(known: Long, name: String, avatar: Int): Long {
        val existing = known.takeIf { it >= 0 }?.let { profileDao.getById(it) }
        if (existing != null) {
            if (existing.name != name) profileDao.update(existing.copy(name = name))
            return existing.id
        }
        return profiles.create(name, avatarId = avatar, isKids = false, pin = null, fallbackName = name)
    }

    /** Before 1.0.4 one profile «MIP» held both the playlist and the portal: its sources and itself go. */
    private fun dropLegacyProfile(later: MutableList<suspend () -> Unit>) {
        val legacy = store.profileId.takeIf { it >= 0 } ?: return
        if (legacy == store.playlistProfileId || legacy == store.portalProfileId) { store.profileId = -1; return }
        val a = store.playlistSourceId; val b = store.portalSourceId
        store.playlistSourceId = -1; store.portalSourceId = -1
        later += { dropSource(a); dropSource(b) }
        store.profileId = -1
        // The profile itself is removed with the other foreign ones once the new profiles exist.
    }

    private suspend fun dropSource(id: Long) {
        if (id < 0) return
        sourceDao.getById(id)?.let { runCatching { sources.deleteSource(it) } }
    }

    private suspend fun dropProfile(id: Long): Long {
        if (id >= 0) profileDao.getById(id)?.let { runCatching { profiles.delete(it) } }
        return -1L
    }

    private suspend fun start(sourceId: Long, now: Boolean) {
        if (now) { store.setPendingSync(sourceId, false); runCatching { catalog.enqueueSync(sourceId, reason = "mip") } }
        else store.setPendingSync(sourceId, true)
    }

    private suspend fun syncPlaylist(pid: Long, url: String, epg: String?, now: Boolean) {
        val old = store.playlistSourceId.takeIf { it >= 0 }?.let { sourceDao.getById(it) }
        if (old == null) {
            val s = sources.addM3uSource(pid, playlistName, url, epgUrl = epg)
            store.playlistSourceId = s.id
            start(s.id, now)
        } else if (old.url != url) {
            sourceDao.update(old.copy(url = url, epgUrl = epg))
            start(old.id, now)
        } else if (epg != null && epg !in old.epgUrl.orEmpty().split(',').map { it.trim() }) {
            // The playlist's own guide (adopted from its url-tvg at sync, 96я57) stays; only the panel's address is added.
            val kept = old.epgUrl.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith(MipConfig.BASE) }
            sourceDao.update(old.copy(epgUrl = (kept + epg).joinToString(",")))
            start(old.id, now)
        }
    }

    private suspend fun syncPortal(pid: Long, url: String, mac: String, cfg: JSONObject, now: Boolean) {
        val old = store.portalSourceId.takeIf { it >= 0 }?.let { sourceDao.getById(it) }
        fun f(k: String) = cfg.optString(k).takeIf { it.isNotBlank() && it != "null" }
        if (old == null) {
            val s = sources.addStalkerSource(
                pid, portalName, url, mac,
                serialNumber = f("serial"), deviceId = f("device_id"), deviceId2 = f("device_id2"),
                login = f("portal_login"),
            )
            store.portalSourceId = s.id
            start(s.id, now)
        } else if (old.url != url || old.mac != mac || old.username != f("portal_login")) {
            sourceDao.update(old.copy(url = url, mac = mac, username = f("portal_login"),
                stalkerSerialNumber = f("serial"), stalkerDeviceId = f("device_id"), stalkerDeviceId2 = f("device_id2")))
            start(old.id, now)
        }
    }

    suspend fun notices(lang: String = "ru"): List<MipNotice> {
        val token = store.session.value?.token ?: return emptyList()
        val arr = call("GET", "/api/app/notices?lang=$lang", null, token) as? JSONArray ?: return emptyList()
        return (0 until arr.length()).map { i ->
            arr.getJSONObject(i).let { MipNotice(it.getLong("id"), it.optString("kind"), it.optString("title"), it.optString("body")) }
        }
    }

    /** A message to the operator (problem with a channel or a film, a wish). Throws [MipException]; shows in the panel's «Сообщения от абонентов». */
    suspend fun sendFeedback(kind: String, target: String, text: String, version: String, lang: String, log: String = "") {
        val token = store.session.value?.token ?: throw MipException(false, "")
        val body = JSONObject().put("kind", kind).put("target", target).put("text", text).put("version", version).put("lang", lang)
        if (log.isNotBlank()) body.put("log", log.take(390_000))
        call("POST", "/api/app/feedback", body, token)
    }

    suspend fun markRead(id: Long) { runCatching { call("POST", "/api/app/notices/$id/read", null, store.session.value?.token) } }

    /**
     * Signs out: the panel session ends, the profiles with their sources are removed from this device.
     * [forget] = also forget the remembered login and password (owner 28.11: by default they stay).
     */
    /**
     * [mode]: 0 = sign out, the lists, the guide and the login stay (quick sign-in, nothing loads again);
     * 1 = also forget the login and password; 2 = delete everything made from the panel on this device.
     */
    suspend fun logout(mode: Int = 0) {
        // The session ends FIRST (owner 28.11: a stale request used to answer «Сессия недействительна» on the sign-in screen
        // after a deliberate sign-out); the panel is told with the token that was current.
        val token = store.session.value?.token
        store.lastError = null
        store.endSession()
        if (token != null) runCatching { call("POST", "/api/app/logout", null, token) }
        store.lastError = null
        if (mode >= 1) store.forget()
        if (mode >= 2) { store.dataLogin = ""; wipeLocal() }
    }

    /** Removes the profiles, the sources and the guides made from the panel (the rest of the device is untouched). */
    private suspend fun wipeLocal() = mutex.withLock {
        val playlistSource = store.playlistSourceId; val portalSource = store.portalSourceId
        val ids = listOf(store.playlistProfileId, store.portalProfileId, store.profileId)
        store.clear()
        favorites?.clear()
        dropSource(playlistSource); dropSource(portalSource)
        for (pid in ids) dropProfile(pid)
        purgeOrphanGuides()
    }

    /** When the channels and the video club (movies, series) of [profileId]'s source were last loaded; null = not yet. */
    suspend fun libraryUpdatedAt(profileId: Long): Long? {
        val sid = when (profileId) {
            store.playlistProfileId -> store.playlistSourceId
            store.portalProfileId -> store.portalSourceId
            else -> return null
        }
        return sourceDao.getById(sid)?.lastSyncAt
    }

    /** The guides of deleted portals go with them (owner 28.11: four copies of one guide made everything lag). */
    private suspend fun purgeOrphanGuides() {
        runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.repository.EpgRepository>().purgeOrphanPortalGuides() }
    }

    /** The error log to the operator (panel «Журналы ошибок»). Throws [MipException]. */
    suspend fun sendLog(report: String, version: String) {
        val token = store.session.value?.token ?: throw MipException(false, "")
        call("POST", "/api/app/logs", JSONObject().put("report", report.takeLast(300_000)).put("version", version), token)
    }

    /** What is to be shown now: the subscription warning (once a day, 5 days before the end and after it) and unread notices. */
    suspend fun messages(context: android.content.Context): List<MipMessage> {
        val out = mutableListOf<MipMessage>()
        val today = LocalDate.now()
        runCatching { LocalDate.parse(store.expires.take(10)) }.getOrNull()?.let { end ->
            val days = ChronoUnit.DAYS.between(today, end)
            if (days <= 5 && store.expiryShownDay != today.toString()) {
                val expired = days < 0
                val body = context.getString(if (expired) tv.own.owntv.core.R.string.mip_expired_body else tv.own.owntv.core.R.string.mip_expiry_body, end.toString())
                out += MipMessage(
                    null,
                    context.getString(if (expired) tv.own.owntv.core.R.string.mip_expired_title else tv.own.owntv.core.R.string.mip_expiry_title),
                    listOf(body, store.paymentMessage).filter { it.isNotBlank() }.joinToString("\n\n"),
                )
            }
        }
        runCatching { notices(java.util.Locale.getDefault().language.takeIf { it == "uk" } ?: "ru") }.getOrDefault(emptyList())
            .forEach { out += MipMessage(it.id, it.title, it.body) }
        return out
    }

    suspend fun shown(message: MipMessage) {
        if (message.noticeId != null) markRead(message.noticeId) else store.expiryShownDay = LocalDate.now().toString()
    }
}
