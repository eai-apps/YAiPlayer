// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.account

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import tv.own.owntv.core.database.dao.ProfileDao
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.database.entity.ProfileSourceCrossRef
import tv.own.owntv.core.profile.ProfileManager
import tv.own.owntv.core.repository.SourceRepository
import tv.own.owntv.core.sync.work.CatalogSyncScheduler
import java.security.KeyPair
import java.util.UUID

/**
 * The main account on this device (owner 13.11): sign in / sign up with a login and password on the TV box or phone,
 * on the TV also by a code or QR confirmed on the phone/site; the account's profiles live INSIDE the account tile on the
 * chooser, next to Guest (no server), Radio and — on the phone — Remote. Profiles and sources sync both ways with the
 * account server (docs/SYNC_API.md §5, §13). Source secrets are encrypted here before they leave the device.
 */
class AccountService(
    private val api: AccountApi,
    private val store: AccountStore,
    private val profileDao: ProfileDao,
    private val sourceDao: SourceDao,
    private val sources: SourceRepository,
    private val profiles: ProfileManager,
    private val catalog: CatalogSyncScheduler,
    private val favorites: AccountFavorites,
    private val favoriteDao: tv.own.owntv.core.database.dao.FavoriteDao,
    /** For the new sources' defaults (channel icons from the guide on, as when added by hand). */
    private val settings: tv.own.owntv.core.settings.SettingsRepository? = null,
    private val watched: AccountWatched? = null,
    val settingsSync: AccountSettingsSync? = null,
    private val historyDao: tv.own.owntv.core.database.dao.HistoryDao? = null,
    private val playlistEdits: AccountPlaylistEdits? = null,
    private val reports: AccountSourceReports? = null,
) {
    val session = store.session
    private val mutex = Mutex()

    val signedIn get() = store.session.value != null
    val unlocked get() = store.dataKey != null
    fun accountProfileIds(): Set<Long> = store.profileLinks.values.toSet()

    /** A playlist / portal that came from the account (not added by hand on this device). */
    fun isAccountSource(localId: Long): Boolean = store.sourceLinks.values.any { it.localId == localId }

    /**
     * The person removed the playlist [localId] on this device (п.502). Called BEFORE the row goes: without it
     * the next pull puts the playlist back before the removal is ever sent.
     */
    fun userRemovesSource(localId: Long) {
        if (!signedIn) return
        val ids = UserRemovals.recordsOf(store.sourceLinks, localId)
        if (ids.isNotEmpty()) store.removedByUser = store.removedByUser + ids
    }

    /**
     * п.507: a sub-profile is its playlist. [lid] has just lost the last playlist of its own; if it is an
     * account profile it is queued and true comes back. The local row stays until the server has agreed,
     * otherwise the next pull would make it again.
     */
    fun queueEmptiedProfile(lid: Long): Boolean {
        if (!signedIn) return false
        val sid = store.profileLinks.entries.firstOrNull { it.value == lid }?.key ?: return false
        store.emptiedProfiles = store.emptiedProfiles + sid
        return true
    }

    /** The account profile the local playlist [localId] belongs to, as a local id. */
    fun homeProfileOf(localId: Long): Long? =
        store.sourceLinks.values.firstOrNull { it.localId == localId }?.let { store.profileLinks[it.profileServerId] }

    /** A playlist that is here only because the main profile shares it does not count as the profile's own. */
    suspend fun hasOwnSource(lid: Long): Boolean {
        val shared = store.sharedPairs
        return sourceDao.sourceIdsForProfile(lid).any { "$lid:$it" !in shared }
    }

    private suspend fun dropEmptiedProfiles(t: String, server: JSONArray, records: Map<String, JSONObject>, removed: Set<String>) {
        for (sid in store.emptiedProfiles) {
            var main = false
            var there = false
            for (i in 0 until server.length()) server.getJSONObject(i).let {
                if (it.getString("id") == sid) { there = true; main = it.optBoolean("isMain") }
            }
            val lid = store.profileLinks[sid]
            // A playlist this device could not open (no key) is not here but is still the profile's.
            val other = records.any { (id, r) ->
                id !in removed && r.optString("kind") == "source" && !r.optBoolean("deleted") && r.optString("profileId") == sid
            }
            if (there && !main && !other && lid != null && !hasOwnSource(lid)) {
                try {
                    api.obj("DELETE", "/v1/profiles/$sid", null, t)
                } catch (e: AccountApiException) {
                    if (e.status != 404 && e.code != "main_profile") throw e
                    if (e.code == "main_profile") { store.emptiedProfiles = store.emptiedProfiles - sid; continue }
                }
                profileDao.getById(lid)?.let { runCatching { profiles.delete(it) } }
                store.profileLinks = store.profileLinks - sid
            }
            store.emptiedProfiles = store.emptiedProfiles - sid
        }
    }

    /**
     * Local profiles (not the account's, not [guestId]) with no source at all: leftovers such as an empty
     * «Профиль» from an earlier first run. With the account on they are not shown on the chooser (owner 13.11);
     * a local profile that has playlists stays, so nobody loses what they set up before the update.
     */
    suspend fun emptyLocalProfileIds(profileIds: Collection<Long>, guestId: Long?): Set<Long> {
        val withSources = sourceDao.allLinks().map { it.profileId }.toSet()
        val account = accountProfileIds()
        return profileIds.filter { it != guestId && it !in account && it !in withSources }.toSet()
    }

    private fun token() = store.session.value?.token ?: throw AccountApiException(401, "unauthorized")

    // ---------- sign up / sign in ----------
    /** Returns the recovery code the person must write down (shown once). */
    suspend fun register(login: String, password: String, deviceName: String, deviceKind: String): String {
        val code = AccountCrypto.newRecoveryCode()
        val k = AccountCrypto.newAccountKeys(password, code)
        val keys = JSONObject().put("keySalt", k.keySalt).put("wrappedByPassword", k.wrappedByPassword)
            .put("wrappedByRecovery", k.wrappedByRecovery).put("publicKey", k.publicKey).put("wrappedPrivateKey", k.wrappedPrivateKey)
        val r = api.obj("POST", "/v1/auth/register", JSONObject()
            .put("login", login.trim().lowercase()).put("password", password).put("recoveryCode", code)
            .put("keys", keys).put("device", api.device(deviceName, deviceKind)).put("profileName", login.trim()))
        val acc = r.getJSONObject("account")
        store.signIn(r.getString("token"), acc.getString("login"), acc.getString("id"))
        store.dataKey = k.dataKey
        runCatching { sync() }
        return code
    }

    suspend fun login(login: String, password: String, deviceName: String, deviceKind: String) {
        val r = api.obj("POST", "/v1/auth/login", JSONObject()
            .put("login", login.trim().lowercase()).put("password", password).put("device", api.device(deviceName, deviceKind)))
        val acc = r.getJSONObject("account")
        store.signIn(r.getString("token"), acc.getString("login"), acc.getString("id"))
        store.dataKey = r.optJSONObject("keys")?.let { k ->
            runCatching { AccountCrypto.unlockWithPassword(k.getString("keySalt"), k.getString("wrappedByPassword"), password) }.getOrNull()
        }
        runCatching { sync() }
    }

    suspend fun recover(login: String, code: String, newPassword: String, deviceName: String, deviceKind: String) {
        val r = api.obj("POST", "/v1/auth/recover", JSONObject().put("login", login.trim().lowercase()).put("recoveryCode", code)
            .put("newPassword", newPassword).put("device", api.device(deviceName, deviceKind)))
        val acc = r.getJSONObject("account")
        store.signIn(r.getString("token"), acc.getString("login"), acc.getString("id"))
        val keys = r.optJSONObject("keys")
        val dk = keys?.let { runCatching { AccountCrypto.unlockWithRecovery(it.getString("wrappedByRecovery"), code) }.getOrNull() }
        if (dk != null) {
            val w = AccountCrypto.wrapByPassword(dk, newPassword)
            runCatching { api.obj("PUT", "/v1/keys", JSONObject().put("keySalt", w.keySalt).put("wrappedByPassword", w.wrappedByPassword), token()) }
        }
        store.dataKey = dk
        runCatching { sync() }
    }

    /** Opens the source passwords on this device with the account password or the recovery code. */
    suspend fun unlock(passwordOrCode: String, isRecoveryCode: Boolean): Boolean {
        val k = api.obj("GET", "/v1/keys", null, token())
        val dk = runCatching {
            if (isRecoveryCode) AccountCrypto.unlockWithRecovery(k.getString("wrappedByRecovery"), passwordOrCode)
            else AccountCrypto.unlockWithPassword(k.getString("keySalt"), k.getString("wrappedByPassword"), passwordOrCode)
        }.getOrNull() ?: return false
        store.dataKey = dk
        runCatching { sync() }
        return true
    }

    // ---------- TV: sign in by code / QR ----------
    class Pairing(val code: String, val url: String, val expiresInSec: Int, internal val pollToken: String, internal val keyPair: KeyPair)

    suspend fun startPairing(deviceName: String): Pairing {
        val kp = AccountCrypto.newDeviceKeyPair()
        val r = api.obj("POST", "/v1/pair/start", JSONObject().put("device", api.device(deviceName, "tv")).put("devicePub", AccountCrypto.publicRaw(kp.public)))
        return Pairing(r.getString("code"), r.getString("url"), r.optInt("expiresIn", 600), r.getString("pollToken"), kp)
    }

    /** "waiting", "expired" or "ok" (signed in, key handed over, first sync done). */
    suspend fun pollPairing(p: Pairing): String {
        val r = api.obj("POST", "/v1/pair/poll", JSONObject().put("pollToken", p.pollToken))
        val status = r.optString("status")
        if (status != "ok") return status
        val acc = r.getJSONObject("account")
        store.signIn(r.getString("token"), acc.optString("login"), acc.getString("id"))
        store.dataKey = r.optJSONObject("keys")?.optString("wrappedForDevice")?.ifBlank { null }?.let {
            runCatching { AccountCrypto.unwrapOnDevice(p.keyPair.private, it) }.getOrNull()
        }
        runCatching { sync() }
        return "ok"
    }

    /** On the phone: confirm a TV's code (or QR) and hand it the data key, so the TV opens the source passwords itself. */
    suspend fun confirmPairing(code: String, localProfileId: Long?) {
        val clean = code.uppercase().filter { it.isLetterOrDigit() }
        val info = api.obj("GET", "/v1/pair/$clean", null, token())
        val body = JSONObject().put("code", info.getString("code"))
        localProfileId?.let { lid -> store.profileLinks.entries.firstOrNull { it.value == lid }?.key }?.let { body.put("profileId", it) }
        val pub = info.optString("devicePub").ifBlank { null }
        val dk = store.dataKey
        if (pub != null && dk != null) body.put("wrappedForDevice", AccountCrypto.wrapForDevice(dk, pub))
        api.obj("POST", "/v1/pair/confirm", body, token())
    }

    // ---------- Telegram: link, sign in, new password (owner 24.12, п.259–261; docs/SYNC_API.md §15) ----------
    enum class TelegramPurpose(val wire: String) { LINK("link"), LOGIN("login"), RECOVER("recover") }
    class TelegramRequest(val purpose: TelegramPurpose, val botUrl: String, val expiresInSec: Int, internal val pollToken: String)

    /** [status]: "waiting", "denied", "expired" or "ok"; for RECOVER "ok" brings the right to set a new password once. */
    class TelegramAnswer(val status: String, val login: String? = null, val resetToken: String? = null)

    @Volatile private var serverVersion: List<Int>? = null

    /**
     * Telegram and the history came to the server with version 1.2. With an older one (or while it cannot be reached)
     * the app shows no Telegram buttons and sends no history, so there is never a button that only gives an error.
     */
    suspend fun serverKnowsTelegram(): Boolean = serverAtLeast(2)

    /** Server 1.[minor] or newer. */
    private suspend fun serverAtLeast(minor: Int): Boolean {
        val v = serverVersion ?: api.obj("GET", "/v1/health").optString("version").split('.').map { it.toIntOrNull() ?: 0 }
        val known = v.getOrElse(0) { 0 } > 1 || (v.getOrElse(0) { 0 } == 1 && v.getOrElse(1) { 0 } >= minor)
        // Only a «yes» is kept: the server may be renewed while the app is open.
        if (known) serverVersion = v
        return known
    }

    /** The address to open (or show as a QR); the bot asks «Да / Нет» there and [pollTelegram] hears the answer. */
    suspend fun startTelegram(purpose: TelegramPurpose, deviceName: String, deviceKind: String): TelegramRequest {
        val r = api.obj("POST", "/v1/auth/telegram/start", JSONObject().put("purpose", purpose.wire).put("device", api.device(deviceName, deviceKind)),
            if (purpose == TelegramPurpose.LINK) token() else null)
        return TelegramRequest(purpose, r.getString("botUrl"), r.optInt("expiresIn", 600), r.getString("pollToken"))
    }

    suspend fun pollTelegram(request: TelegramRequest): TelegramAnswer {
        val r = api.obj("POST", "/v1/auth/telegram/poll", JSONObject().put("pollToken", request.pollToken))
        val status = r.optString("status")
        if (status == "ok" && request.purpose == TelegramPurpose.LOGIN) {
            val acc = r.getJSONObject("account")
            store.signIn(r.getString("token"), acc.optString("login"), acc.getString("id"))
            // Telegram says who it is, not the password: the playlists' secrets are opened by the password, the code or
            // another device ([requestDataKey]).
            store.dataKey = null
            runCatching { sync() }
        }
        return TelegramAnswer(status, r.optString("login").ifBlank { null }, r.optString("resetToken").ifBlank { null })
    }

    /** The whole question: [onLink] gets the address to open, then this waits until the bot answers or the time is up. */
    suspend fun askTelegram(purpose: TelegramPurpose, deviceName: String, deviceKind: String, onLink: (String) -> Unit): TelegramAnswer {
        val request = startTelegram(purpose, deviceName, deviceKind)
        onLink(request.botUrl)
        val until = System.currentTimeMillis() + request.expiresInSec * 1000L
        while (System.currentTimeMillis() < until) {
            delay(2_500)
            val a = try { pollTelegram(request) } catch (e: AccountApiException) { if (e.status == 0) continue else throw e }
            if (a.status != "waiting") return a
        }
        return TelegramAnswer("expired")
    }

    /**
     * The new password after a yes in Telegram. The data key survives when this device still has it, or by the recovery
     * code; otherwise another signed-in device can hand it over.
     */
    suspend fun resetByTelegram(answer: TelegramAnswer, newPassword: String, recoveryCode: String?, deviceName: String, deviceKind: String) {
        val old = store.session.value
        val mine = store.dataKey.takeIf { old != null && old.login == answer.login }
        val body = JSONObject().put("resetToken", answer.resetToken).put("newPassword", newPassword).put("device", api.device(deviceName, deviceKind))
        mine?.let { AccountCrypto.wrapByPassword(it, newPassword) }?.let {
            body.put("keys", JSONObject().put("keySalt", it.keySalt).put("wrappedByPassword", it.wrappedByPassword))
        }
        val r = api.obj("POST", "/v1/auth/telegram/reset", body)
        val acc = r.getJSONObject("account")
        val dk = mine ?: recoveryCode?.takeIf { it.isNotBlank() }?.let { code ->
            runCatching { AccountCrypto.unlockWithRecovery(r.getJSONObject("keys").getString("wrappedByRecovery"), code) }.getOrNull()
        }
        if (old != null) runCatching { api.obj("POST", "/v1/auth/logout", null, old.token) }
        store.signIn(r.getString("token"), acc.getString("login"), acc.getString("id"))
        if (mine == null && dk != null) {
            val w = AccountCrypto.wrapByPassword(dk, newPassword)
            runCatching { api.obj("PUT", "/v1/keys", JSONObject().put("keySalt", w.keySalt).put("wrappedByPassword", w.wrappedByPassword), token()) }
        }
        store.dataKey = dk
        runCatching { sync() }
    }

    /** «@name» of the linked Telegram, null when none is linked. */
    suspend fun telegramLabel(): String? {
        val a = api.arr("/v1/auth/identities", token())
        return (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("type") == "telegram" }?.optString("label")?.ifBlank { "Telegram" }
    }

    suspend fun unlinkTelegram() { api.obj("DELETE", "/v1/auth/identities/telegram", null, token()) }

    // ---------- opening the playlists' secrets with the help of another device ----------
    class KeyRequest(val id: String, val deviceName: String, internal val devicePub: String)

    /** New devices of this account asking for the data key; empty while this device has none to give. */
    suspend fun keyRequests(): List<KeyRequest> {
        if (!unlocked) return emptyList()
        val a = api.arr("/v1/keys/requests", token())
        return (0 until a.length()).map { a.getJSONObject(it) }.map { KeyRequest(it.getString("id"), it.optString("deviceName"), it.getString("devicePub")) }
    }

    suspend fun grantKey(request: KeyRequest) {
        val dk = store.dataKey ?: return
        api.obj("POST", "/v1/keys/grant", JSONObject().put("id", request.id).put("wrappedForDevice", AccountCrypto.wrapForDevice(dk, request.devicePub)), token())
    }

    /** Asks the other devices for the data key and waits; true once one of them allowed it. */
    suspend fun requestDataKey(): Boolean {
        val kp = AccountCrypto.newDeviceKeyPair()
        val r = api.obj("POST", "/v1/keys/request", JSONObject().put("devicePub", AccountCrypto.publicRaw(kp.public)), token())
        val until = System.currentTimeMillis() + r.optInt("expiresIn", 600) * 1000L
        while (System.currentTimeMillis() < until) {
            delay(3_000)
            val a = try { api.obj("GET", "/v1/keys/request/${r.getString("id")}", null, token()) } catch (e: AccountApiException) {
                if (e.status == 0) continue else if (e.status == 404) return false else throw e
            }
            if (a.optString("status") != "ok") continue
            store.dataKey = AccountCrypto.unwrapOnDevice(kp.private, a.getString("wrappedForDevice"))
            runCatching { sync() }
            return true
        }
        return false
    }

    // ---------- sign out ----------
    /** Signs out; the account's profiles and their sources leave this device (they stay in the account). */
    suspend fun signOut() = mutex.withLock {
        runCatching { api.obj("POST", "/v1/auth/logout", null, token()) }
        removeLocalAccountData()
        clearStores()
    }

    private fun clearStores() { store.clear(); favorites.clear(); watched?.clear(); settingsSync?.clear(); playlistEdits?.clear() }

    private suspend fun removeLocalAccountData() {
        for (link in store.sourceLinks.values) sourceDao.getById(link.localId)?.let { runCatching { sources.deleteSource(it) } }
        for (id in store.profileLinks.values) profileDao.getById(id)?.let { runCatching { profiles.delete(it) } }
    }

    suspend fun createProfile(name: String) {
        api.obj("POST", "/v1/profiles", JSONObject().put("name", name.trim().take(40)), token())
        sync()
    }

    /**
     * Owner 13.12 (п.192): delete account profiles chosen on the «Ваш аккаунт» screen. The server marks the profile
     * and its records deleted; every other device drops them at its next sync. Returns how many were deleted; the
     * account's main profile is refused by the server (409 main_profile) and counted in [DeleteResult.main].
     */
    data class DeleteResult(val deleted: Int, val main: Int)

    suspend fun deleteProfiles(localIds: Collection<Long>): DeleteResult {
        var deleted = 0
        var main = 0
        val byLocal = store.profileLinks.entries.associate { it.value to it.key }
        for (lid in localIds) {
            val sid = byLocal[lid] ?: continue
            try {
                api.obj("DELETE", "/v1/profiles/$sid", null, token())
                deleted++
            } catch (e: AccountApiException) {
                if (e.code == "main_profile") main++ else if (e.status != 404) throw e
            }
        }
        if (deleted > 0) sync()
        return DeleteResult(deleted, main)
    }

    // ---------- automatic sync (owner 13.11: a playlist added on the phone must reach the TV by itself) ----------
    private var auto: Job? = null

    /**
     * Started once from the Application: a local change to sources goes up a few seconds later, and the account
     * is pulled at start and every [PULL_EVERY_MS] while the app runs (and whenever the chooser opens).
     */
    @OptIn(FlowPreview::class)
    fun startAuto(scope: CoroutineScope) {
        if (auto != null) return
        auto = scope.launch {
            launch {
                delay(START_DELAY_MS)
                while (true) { syncQuietly(); delay(PULL_EVERY_MS) }
            }
            launch {
                favoriteDao.observeChangeMarker().distinctUntilChanged().drop(1).debounce(PUSH_DEBOUNCE_MS).collect { syncQuietly() }
            }
            // Owner 24.12: what was watched goes up too — after watching, never during it (syncQuietly waits for that).
            historyDao?.let { dao -> launch { dao.observeChangeMarker().distinctUntilChanged().drop(1).debounce(PUSH_DEBOUNCE_MS).collect { syncQuietly() } } }
            sourceDao.observeAll()
                .map { list -> list.joinToString("|") { "${it.id}:${SourceRecords.fingerprint(it)}" } }
                .distinctUntilChanged()
                .drop(1)
                .debounce(PUSH_DEBOUNCE_MS)
                .collect { syncQuietly() }
        }
    }

    /** A sync whose failure (offline, signed out) only goes to the log. */
    suspend fun syncQuietly() {
        if (!signedIn) return
        // Never compete with playback on a weak box: wait until nothing is being watched (owner 13.11: lag).
        runCatching {
            val watch = org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.live.WatchSession>()
            if (watch.watching.value.isNotEmpty()) return
        }
        runCatching { sync() }.onFailure { Log.w(TAG, "auto sync: ${it.message}") }
    }

    // ---------- sync ----------
    data class Report(val profiles: Int, val added: Int, val updated: Int, val removed: Int, val pushed: Int, val locked: Int)

    suspend fun sync(): Report = mutex.withLock {
        val t = token()
        val dk = store.dataKey
        try {
            val serverProfiles = api.arr("/v1/profiles", t)
            var records = pullRecords(t)
            if (dk != null && takeInbox(t, dk, records)) records = pullRecords(t)
            val pulled = applyProfiles(serverProfiles)
            val (added, updated, removed) = applySources(records, dk)
            unmixProfiles(serverProfiles)
            applySharing(serverProfiles, records)
            runCatching { syncProfilePicks(t, serverProfiles, records) }.onFailure { Log.w(TAG, "profile picks: ${it.message}") }
            val removedHere = store.removedByUser
            val (pushed, locked) = push(t, dk)
            runCatching { dropEmptiedProfiles(t, serverProfiles, records, removedHere) }
                .onFailure { Log.w(TAG, "emptied profiles: ${it.message}") }
            val favPushed = runCatching { syncFavorites(t, records) }.onFailure {
                Log.w(TAG, "favorites: ${it.message}")
                tv.own.owntv.core.PerfJournal.add("account_fav failed: ${it.javaClass.simpleName}")
            }.getOrDefault(0)
            journalSync()
            runCatching { applyPlaylistEdits(records) }.onFailure { Log.w(TAG, "playlist edits: ${it.message}") }
            runCatching { syncWatched(t, records) }.onFailure { Log.w(TAG, "watched: ${it.message}") }
            runCatching { syncSettings(t, serverProfiles, records) }.onFailure { Log.w(TAG, "settings: ${it.message}") }
            runCatching { syncSourceReports(t, records) }.onFailure { Log.w(TAG, "source reports: ${it.message}") }
            Report(pulled, added, updated, removed, pushed + favPushed, locked).also { Log.i(TAG, "sync $it") }
        } catch (e: AccountApiException) {
            if (e.status == 401 || e.code == "account_blocked") { removeLocalAccountData(); clearStores() }
            throw e
        }
    }

    /** Hidden and reordered in the cabinet (п.385, п.386), applied to the profile it was done for. */
    private suspend fun applyPlaylistEdits(records: Map<String, JSONObject>) {
        val edits = playlistEdits ?: return
        val profileLinks = store.profileLinks
        val sourceLinks = store.sourceLinks
        for (r in records.values) {
            if (r.optString("kind") != "playlist_edit") continue
            val lid = profileLinks[r.optString("profileId")] ?: continue
            val source = r.optJSONObject("data")?.optString("source")
            val sourceLid = sourceLinks[source]?.localId ?: continue
            edits.apply(r, lid, sourceLid)
        }
    }

    private var lastSyncLine: String? = null

    /** One line for the diagnostic report (п.381): which playlists are in the account and which only on this device. */
    private suspend fun journalSync() {
        val links = store.sourceLinks
        val linked = links.values.mapTo(HashSet()) { it.localId }
        val all = sourceDao.observeAll().first()
        val line = "account_sync profiles=${store.profileLinks.size} inAccount=${all.count { it.id in linked }} " +
            "onlyHere=${all.filter { it.id !in linked }.map { it.id }} ids=${all.map { it.id }} keys=${store.dataKey != null}"
        if (line != lastSyncLine) tv.own.owntv.core.PerfJournal.add(line)
        lastSyncLine = line
    }

    private suspend fun pullRecords(t: String): Map<String, JSONObject> {
        val out = LinkedHashMap<String, JSONObject>()
        var cursor = 0L
        repeat(100) {
            val r = api.obj("GET", "/v1/sync?cursor=$cursor&limit=500", null, t)
            val arr = r.optJSONArray("records") ?: JSONArray()
            for (i in 0 until arr.length()) arr.getJSONObject(i).let { out[it.getString("id")] = it }
            cursor = r.optLong("cursor", cursor)
            if (!r.optBoolean("more")) return out
        }
        return out
    }

    private suspend fun applyProfiles(server: JSONArray): Int {
        val links = store.profileLinks.toMutableMap()
        val seen = HashSet<String>()
        for (i in 0 until server.length()) {
            val p = server.getJSONObject(i)
            val sid = p.getString("id")
            seen += sid
            val name = p.optString("name").ifBlank { "Профиль" }
            val local = links[sid]?.let { profileDao.getById(it) }
            if (local == null) {
                links[sid] = profiles.create(name, avatarId = i % 10, isKids = false, pin = null, fallbackName = name)
            } else if (local.name != name) {
                profileDao.update(local.copy(name = name))
            }
        }
        for ((sid, lid) in links.toMap()) if (sid !in seen) {
            profileDao.getById(lid)?.let { runCatching { profiles.delete(it) } }
            links.remove(sid)
        }
        store.profileLinks = links
        return seen.size
    }

    private suspend fun applySources(records: Map<String, JSONObject>, dk: ByteArray?): Triple<Int, Int, Int> {
        val links = store.sourceLinks.toMutableMap()
        val profileLinks = store.profileLinks
        var added = 0; var updated = 0; var removed = 0
        for ((id, r) in records) {
            if (r.optString("kind") != "source") continue
            val link = links[id]
            if (r.optBoolean("deleted")) {
                if (link != null) {
                    sourceDao.getById(link.localId)?.let { sources.deleteSource(it); removed++ }
                    links.remove(id)
                }
                continue
            }
            val sid = r.getString("profileId")
            val lid = profileLinks[sid] ?: continue
            val rev = r.optInt("rev")
            val data = r.optJSONObject("data") ?: JSONObject()
            val secret = r.optString("secret").ifBlank { null }?.let { s ->
                if (dk == null) null else runCatching { JSONObject(AccountCrypto.decryptSecret(dk, s)) }.getOrNull()
            } ?: if (r.optString("secret").isBlank()) JSONObject() else null
            val local = link?.let { sourceDao.getById(it.localId) }
            if (link != null && local == null && id in store.removedByUser) {
                // Removed here, the account does not know yet: keep it removed, [push] sends it. The newest
                // revision is taken, so that an edit made elsewhere does not turn the removal into a conflict.
                links[id] = link.copy(rev = rev)
                continue
            }
            if (local == null) {
                val e = SourceRecords.toEntity(data, secret) ?: continue
                val newId = sourceDao.insert(e)
                sourceDao.link(ProfileSourceCrossRef(profileId = lid, sourceId = newId))
                // Owner 16.11: a portal arriving from the account had «Иконки из телегида» off, unlike one
                // added by hand on this device. Same default now.
                runCatching { settings?.setGuideLogos(newId, true) }
                val saved = e.copy(id = newId)
                links[id] = AccountStore.SourceLink(newId, rev, SourceRecords.fingerprint(saved), sid)
                // Owner 17.11 / 28.12 (п.396): nothing is loaded from here. QuickActionsSync.startGuideOnEnter takes the
                // never-loaded playlists of the open profile — and of those only the chosen one.
                added++
            } else if (link.rev != rev) {
                // Moved to another profile in the bot (owner 24.12, п.272).
                if (link.profileServerId.isNotEmpty() && link.profileServerId != sid) {
                    profileLinks[link.profileServerId]?.let { sourceDao.unlink(it, local.id) }
                    sourceDao.link(ProfileSourceCrossRef(profileId = lid, sourceId = local.id))
                }
                val e = SourceRecords.toEntity(data, secret, base = local) ?: continue
                if (SourceRecords.fingerprint(e) != SourceRecords.fingerprint(local)) {
                    sourceDao.update(e)
                    val addressChanged = e.url != local.url || e.username != local.username || e.password != local.password || e.mac != local.mac
                    if (addressChanged && lid == activeProfileNow() && chosenNow(e.id)) runCatching { catalog.enqueueSync(e.id, reason = "account") }
                    updated++
                }
                links[id] = AccountStore.SourceLink(local.id, rev, SourceRecords.fingerprint(e), sid)
            }
        }
        store.sourceLinks = links
        return Triple(added, updated, removed)
    }

    /** [id] is what the open profile shows: the chosen playlist, or all of them. */
    private suspend fun chosenNow(id: Long): Boolean =
        runCatching { settings?.defaultSourceId?.first() }.getOrNull().let { it == null || it <= 0 || it == id }

    private suspend fun activeProfileNow(): Long? = runCatching { settings?.activeProfileIdNow() }.getOrNull()

    /** «Видит плейлисты главного профиля»: link the main profile's sources to that profile on this device. */
    private suspend fun applySharing(server: JSONArray, records: Map<String, JSONObject>) {
        val profileLinks = store.profileLinks
        var mainSid: String? = null
        for (i in 0 until server.length()) server.getJSONObject(i).let { if (it.optBoolean("isMain")) mainSid = it.getString("id") }
        val mainLocal = mainSid?.let { profileLinks[it] } ?: return
        val home = store.sourceLinks.values.associate { it.localId to it.profileServerId }
        // Only the main profile's OWN playlists are shared, never what was tied to it from other profiles.
        val mainSources = sourceDao.observeForProfile(mainLocal).first().filter { (home[it.id] ?: mainSid) == mainSid }
        // Write only what is missing: every write to the links wakes every channel list in the app (owner 13.11: lag).
        val existing = sourceDao.allLinks().mapTo(HashSet()) { it.profileId to it.sourceId }
        val shared = store.sharedPairs.toMutableSet()
        val leftOut = store.leftOutPairs
        for (i in 0 until server.length()) {
            val p = server.getJSONObject(i)
            if (p.optBoolean("isMain")) continue
            val lid = profileLinks[p.getString("id")] ?: continue
            // Chosen one by one (SYNC_API §16): the all-or-nothing sharing no longer speaks for this profile.
            if (records["ps_" + p.getString("id")]?.optBoolean("deleted") == false) {
                shared.removeAll { it.startsWith("$lid:") }
                continue
            }
            if (p.optBoolean("shareSources")) {
                for (src in mainSources) {
                    val pair = "$lid:${src.id}"
                    if (pair in leftOut) continue
                    if ((lid to src.id) !in existing) sourceDao.link(ProfileSourceCrossRef(profileId = lid, sourceId = src.id))
                    shared += pair
                }
            } else {
                // Owner 24.12 (п.262): sharing switched off takes the shared playlists out again.
                shared.filter { it.startsWith("$lid:") }.forEach { pair ->
                    pair.substringAfter(':').toLongOrNull()?.let { sourceDao.unlink(lid, it) }
                    shared -= pair
                }
            }
        }
        if (shared != store.sharedPairs) store.sharedPairs = shared
    }

    /**
     * Which playlists of other profiles each profile shows (owner 24.12, п.273; SYNC_API §16). A newer choice on the
     * server is applied here; a playlist added to or taken out of a profile on this device goes up.
     */
    private suspend fun syncProfilePicks(t: String, server: JSONArray, records: Map<String, JSONObject>) {
        if (!serverAtLeast(3)) return
        val sourceLinks = store.sourceLinks
        val ridByLocal = sourceLinks.entries.associate { it.value.localId to it.key }
        val picks = store.profilePicks.toMutableMap()
        val changes = JSONArray()
        val sent = HashMap<String, Pair<String, Set<String>>>() // record id → (profile, what is agreed once accepted)
        var relinked = false
        for (i in 0 until server.length()) {
            val p = server.getJSONObject(i)
            if (p.optBoolean("isMain")) continue
            val sid = p.getString("id")
            val lid = store.profileLinks[sid] ?: continue
            val id = "ps_$sid"
            val known = sourceLinks.filterValues { it.profileServerId != sid }.keys
            val here = sourceDao.sourceIdsForProfile(lid).mapNotNull(ridByLocal::get).filterTo(HashSet()) { it in known }
            val rec = records[id]?.takeUnless { it.optBoolean("deleted") }
            val items = rec?.optJSONObject("data")?.optJSONArray("sources") ?: JSONArray()
            val wanted = (0 until items.length()).mapTo(HashSet()) { items.getString(it) }
            val step = PickMerge.step(
                hasRecord = rec != null, rev = rec?.optInt("rev") ?: 0, wanted = wanted, known = known, here = here,
                agreed = picks[sid], leftOut = store.leftOutPairs.any { it.startsWith("$lid:") }, sharing = p.optBoolean("shareSources"),
                homes = here.mapNotNullTo(HashSet()) { sourceLinks[it]?.profileServerId }.size,
            )
            step.link.forEach { rid -> sourceDao.link(ProfileSourceCrossRef(profileId = lid, sourceId = sourceLinks.getValue(rid).localId)) }
            step.unlink.forEach { rid -> sourceDao.unlink(lid, sourceLinks.getValue(rid).localId) }
            relinked = relinked || step.link.isNotEmpty() || step.unlink.isNotEmpty()
            step.agreed?.let { picks[sid] = it }
            step.push?.let { set ->
                changes.put(JSONObject().put("id", id).put("profileId", sid).put("kind", "profile_sources")
                    .put("baseRev", rec?.optInt("rev") ?: records[id]?.optInt("rev") ?: 0).put("data", JSONObject().put("sources", JSONArray(set.sorted()))))
                sent[id] = sid to here
            }
        }
        store.profilePicks = picks
        if (relinked) tv.own.owntv.core.repository.ProfilePlaylists.changed()
        if (changes.length() == 0) return
        val applied = api.obj("POST", "/v1/sync", JSONObject().put("changes", changes), t).optJSONArray("applied") ?: return
        for (i in 0 until applied.length()) applied.getJSONObject(i).let { a ->
            sent[a.getString("id")]?.let { (sid, set) -> picks[sid] = PickMerge.write(a.getInt("rev"), set) }
        }
        store.profilePicks = picks
    }

    /** Taken out of the profile by the person on this device: sharing does not bring them back. */
    fun leaveOut(profileId: Long, sourceIds: Set<Long>) {
        store.leftOutPairs = store.leftOutPairs + sourceIds.map { "$profileId:$it" }
    }

    /** Once per device: profiles that got every other profile's playlists (п.262) have their own again. */
    private suspend fun unmixProfiles(server: JSONArray) {
        if (store.profilesUnmixed) return
        val home = store.sourceLinks.values.associate { it.localId to it.profileServerId }
        val sharing = HashSet<String>()
        var mainSid: String? = null
        for (i in 0 until server.length()) server.getJSONObject(i).let {
            if (it.optBoolean("isMain")) mainSid = it.getString("id")
            if (it.optBoolean("shareSources")) sharing += it.getString("id")
        }
        for ((sid, lid) in store.profileLinks) {
            val homes = sourceDao.sourceIdsForProfile(lid).mapNotNull { id -> home[id]?.let { id to it } }.toMap()
                .filterValues { !(sid in sharing && it == mainSid) }
            tv.own.owntv.core.repository.ProfilePlaylists.mixedIn(sid, homes).forEach { sourceDao.unlink(lid, it) }
        }
        store.profilesUnmixed = true
    }

    /** Favorites of the account's profiles, both ways (see [AccountFavorites]). Returns how many records went up. */
    private suspend fun syncFavorites(t: String, records: Map<String, JSONObject>): Int {
        val profileLinks = store.profileLinks
        val sourceLinks = store.sourceLinks
        for (r in records.values) {
            if (r.optString("kind") != "favorite" || r.optBoolean("deleted")) continue
            val lid = profileLinks[r.optString("profileId")] ?: continue
            val sourceLid = sourceLinks[r.optJSONObject("data")?.optString("source")]?.localId ?: continue
            runCatching { favorites.apply(r, lid, sourceLid) }.onFailure { Log.w(TAG, "favorite apply: ${it.message}") }
        }
        val ridByLocal = sourceLinks.entries.associate { it.value.localId to it.key }
        val changes = JSONArray()
        val pending = HashMap<String, JSONObject>()
        for ((sid, lid) in profileLinks) {
            for (s in sourceDao.observeForProfile(lid).first()) {
                val rid = ridByLocal[s.id] ?: continue
                val (id, change) = favorites.change(sid, lid, rid, s.id) ?: continue
                changes.put(change); pending[id] = change
            }
        }
        if (changes.length() == 0) return 0
        val r = api.obj("POST", "/v1/sync", JSONObject().put("changes", changes), t)
        val applied = r.optJSONArray("applied") ?: JSONArray()
        for (i in 0 until applied.length()) {
            val a = applied.getJSONObject(i)
            pending[a.getString("id")]?.let { favorites.accepted(a.getString("id"), a.getInt("rev"), it) }
        }
        return applied.length()
    }

    /**
     * Playlists added in the Telegram bot (record kind `inbox`): only a device with the data key can read them, so the
     * first one turns each into an ordinary `source` under a fixed id — a second device doing the same gets a conflict.
     */
    private suspend fun takeInbox(t: String, dk: ByteArray, records: Map<String, JSONObject>): Boolean {
        val inbox = records.values.filter { it.optString("kind") == "inbox" && !it.optBoolean("deleted") }
        if (inbox.isEmpty()) return false
        val wrapped = api.obj("GET", "/v1/keys", null, t).optString("wrappedPrivateKey").ifBlank { null } ?: return false
        val changes = JSONArray()
        for (r in inbox) runCatching {
            val secret = AccountCrypto.openInbox(dk, wrapped, r.getString("secret"))
            // «Изменить адрес» in the bot: the same playlist with a new address, so its favourites and history stay.
            val old = r.getJSONObject("data").optString("replaces").ifBlank { null }?.let(records::get)?.takeUnless { it.optBoolean("deleted") }
            val data = JSONObject((old?.optJSONObject("data") ?: JSONObject()).toString())
            r.getJSONObject("data").let { fresh -> fresh.keys().forEach { k -> if (k != "replaces") data.put(k, fresh.get(k)) } }
            changes.put(JSONObject().put("id", old?.getString("id") ?: (r.getString("id") + "-s"))
                .put("profileId", (old ?: r).getString("profileId")).put("kind", "source")
                .put("baseRev", old?.getInt("rev") ?: 0).put("data", data).put("secret", AccountCrypto.encryptSecret(dk, secret)))
            changes.put(JSONObject().put("id", r.getString("id")).put("profileId", r.getString("profileId")).put("kind", "inbox")
                .put("baseRev", r.getInt("rev")).put("deleted", true))
        }.onFailure { Log.w(TAG, "inbox: ${it.javaClass.simpleName}") }
        if (changes.length() == 0) return false
        api.obj("POST", "/v1/sync", JSONObject().put("changes", changes), t)
        return true
    }

    /** Watch history and resume positions, both ways (see [AccountWatched]). */
    private suspend fun syncWatched(t: String, records: Map<String, JSONObject>) {
        val w = watched ?: return
        if (!serverKnowsTelegram()) return
        var gone: List<JSONObject>? = null
        val ridByLocal = store.sourceLinks.entries.associate { it.value.localId to it.key }
        val rows = HashMap<Long, Map<Pair<Long, AccountWatched.Kind>, List<JSONObject>>>()
        val changes = JSONArray()
        for ((sid, lid) in store.profileLinks) for (s in sourceDao.observeForProfile(lid).first()) {
            val rid = ridByLocal[s.id] ?: continue
            val local = rows.getOrPut(s.id) { w.localRows(s.id) }
            for (kind in AccountWatched.Kind.entries) {
                val server = records[w.recordId(kind, sid, rid)]?.takeUnless { it.optBoolean("deleted") }
                w.sync(kind, sid, lid, rid, s.id, server, local[lid to kind].orEmpty()) { gone ?: w.localGone().also { gone = it } }?.let(changes::put)
            }
        }
        if (changes.length() > 0) api.obj("POST", "/v1/sync", JSONObject().put("changes", changes), t)
    }

    /** Each source's refresh settings from the site, and what this device knows about it (п.407, п.408). */
    private suspend fun syncSourceReports(t: String, records: Map<String, JSONObject>) {
        val r = reports ?: return
        if (!serverAtLeast(5)) return
        val links = store.sourceLinks
        r.applySettings(records, links.mapValues { it.value.localId })
        val pending = r.changes(records, links)
        if (pending.isEmpty()) return
        val changes = JSONArray().apply { pending.forEach { put(it.first) } }
        val applied = api.obj("POST", "/v1/sync", JSONObject().put("changes", changes), t).optJSONArray("applied") ?: return
        val ids = (0 until applied.length()).mapTo(HashSet()) { applied.getJSONObject(it).optString("id") }
        pending.forEach { (change, done) -> if (change.getString("id") in ids) done() }
    }

    /** Settings, when switched on (see [AccountSettingsSync]). */
    private suspend fun syncSettings(t: String, profiles: JSONArray, records: Map<String, JSONObject>) {
        val s = settingsSync?.takeIf { it.enabled } ?: return
        val main = (0 until profiles.length()).map { profiles.getJSONObject(it) }.firstOrNull { it.optBoolean("isMain") }?.getString("id") ?: return
        val server = records.values.firstOrNull { it.optString("kind") == "setting" && !it.optBoolean("deleted") && it.optString("profileId") == main }
        s.sync(main, server)?.let { api.obj("POST", "/v1/sync", JSONObject().put("changes", JSONArray().put(it)), t) }
    }

    /** Local changes in the account's profiles go up: new sources, edited ones, deleted ones. */
    private suspend fun push(t: String, dk: ByteArray?): Pair<Int, Int> {
        val links = store.sourceLinks.toMutableMap()
        val byLocal = links.entries.associateBy { it.value.localId }
        val changes = JSONArray()
        val pending = HashMap<String, Pair<Long, String>>() // recordId → (localId, fingerprint)
        var locked = 0
        for ((sid, lid) in store.profileLinks) {
            for (s in sourceDao.observeForProfile(lid).first()) {
                val rec = SourceRecords.toRecord(s) ?: continue
                val existing = byLocal[s.id]
                val fp = SourceRecords.fingerprint(s)
                if (existing != null && existing.value.fingerprint == fp) continue
                if (existing == null && links.values.any { it.localId == s.id }) continue
                val hasSecret = rec.secret.length() > 0
                if (hasSecret && dk == null) { locked++; continue }
                val id = existing?.key ?: UUID.randomUUID().toString()
                changes.put(JSONObject().put("id", id).put("profileId", existing?.value?.profileServerId ?: sid).put("kind", "source")
                    .put("data", rec.data).put("baseRev", existing?.value?.rev ?: 0).apply {
                        if (hasSecret) put("secret", AccountCrypto.encryptSecret(dk!!, rec.secret.toString()))
                    })
                pending[id] = s.id to fp
                if (existing == null) links[id] = AccountStore.SourceLink(s.id, 0, "", sid)
            }
        }
        for ((id, link) in links.toMap()) {
            if (id in pending || link.rev == 0) continue
            if (sourceDao.getById(link.localId) == null) {
                changes.put(JSONObject().put("id", id).put("profileId", link.profileServerId).put("kind", "source").put("deleted", true).put("baseRev", link.rev))
                pending[id] = -1L to ""
            }
        }
        var pushed = 0
        if (changes.length() > 0) {
            val r = api.obj("POST", "/v1/sync", JSONObject().put("changes", changes), t)
            val applied = r.optJSONArray("applied") ?: JSONArray()
            for (i in 0 until applied.length()) {
                val a = applied.getJSONObject(i)
                val id = a.getString("id")
                val (localId, fp) = pending[id] ?: continue
                if (localId < 0) links.remove(id) else links[id] = links.getValue(id).copy(rev = a.getInt("rev"), fingerprint = fp)
                pushed++
            }
            // conflicts: the next pull brings the server's version
            val conflicts = r.optJSONArray("conflicts") ?: JSONArray()
            for (i in 0 until conflicts.length()) {
                val id = conflicts.getJSONObject(i).getString("id")
                if (links[id]?.rev == 0) links.remove(id)
            }
        }
        store.sourceLinks = links.filterValues { it.rev > 0 || it.fingerprint.isNotEmpty() }
        store.removedByUser = UserRemovals.stillPending(store.removedByUser, links)
        return pushed to locked
    }

    private companion object {
        const val TAG = "AccountService"
        const val START_DELAY_MS = 5_000L
        const val PULL_EVERY_MS = 5 * 60_000L
        const val PUSH_DEBOUNCE_MS = 4_000L
    }
}
