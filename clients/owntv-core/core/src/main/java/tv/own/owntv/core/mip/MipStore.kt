// miptv (operator edition of YAiPlayer). Original code.
package tv.own.owntv.core.mip

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the device remembers about the operator login: token, login, expiry and the local rows made from the panel. */
class MipStore(context: Context) {
    data class Session(val token: String, val login: String)

    private val prefs = context.getSharedPreferences("mip_session_v1", Context.MODE_PRIVATE)
    private val _session = MutableStateFlow(read())
    val session: StateFlow<Session?> = _session

    private fun read(): Session? {
        val t = prefs.getString("token", null) ?: return null
        return Session(t, prefs.getString("login", "") ?: "")
    }

    /**
     * Owner 28.11: the session goes live only after the profiles are built ([publish] = true at the end of login).
     * Until then the sign-in screen stays on screen, so a failure shows its reason with the typed login kept.
     */
    fun signIn(token: String, login: String, publish: Boolean = true) {
        prefs.edit().putString("token", token).putString("login", login).apply()
        pendingToken = token
        if (publish) _session.value = read()
    }

    fun publish() { pendingToken = null; _session.value = read() }

    /** The token of a sign-in still being set up (not yet published). */
    @Volatile var pendingToken: String? = null
        private set

    /** Why the last sign-in failed or the session ended, shown once on the sign-in screen. */
    @Volatile var lastError: String? = null

    /** Before 1.0.4 one profile held both sources; now kept only to clean it up. */
    var profileId: Long
        get() = prefs.getLong("profile_id", -1L)
        set(v) { prefs.edit().putLong("profile_id", v).apply() }
    /** Owner 28.11: the playlist and the portal are separate profiles, never mixed in one channel list. */
    var playlistProfileId: Long
        get() = prefs.getLong("playlist_profile", -1L)
        set(v) { prefs.edit().putLong("playlist_profile", v).apply() }
    var portalProfileId: Long
        get() = prefs.getLong("portal_profile", -1L)
        set(v) { prefs.edit().putLong("portal_profile", v).apply() }
    /** A source made from the panel that has not been synced yet: it loads when its profile is entered. */
    fun pendingSync(sourceId: Long) = prefs.getBoolean("pending_$sourceId", false)
    fun setPendingSync(sourceId: Long, pending: Boolean) { prefs.edit().putBoolean("pending_$sourceId", pending).apply() }
    fun noticeShown(sourceId: Long) = prefs.getBoolean("notice_$sourceId", false)
    fun setNoticeShown(sourceId: Long) { prefs.edit().putBoolean("notice_$sourceId", true).apply() }
    var playlistSourceId: Long
        get() = prefs.getLong("playlist_source", -1L)
        set(v) { prefs.edit().putLong("playlist_source", v).apply() }
    var portalSourceId: Long
        get() = prefs.getLong("portal_source", -1L)
        set(v) { prefs.edit().putLong("portal_source", v).apply() }
    var expires: String
        get() = prefs.getString("expires", "") ?: ""
        set(v) { prefs.edit().putString("expires", v).apply() }
    /** The guide address the panel itself gives for the playlist (kept beside the one written in the playlist). */
    var panelEpg: String
        get() = prefs.getString("panel_epg", "") ?: ""
        set(v) { prefs.edit().putString("panel_epg", v).apply() }
    var paymentMessage: String
        get() = prefs.getString("payment_message", "") ?: ""
        set(v) { prefs.edit().putString("payment_message", v).apply() }

    /** The day (yyyy-mm-dd) the «subscription ends» warning was last shown: once a day is enough. */
    var expiryShownDay: String
        get() = prefs.getString("expiry_shown_day", "") ?: ""
        set(v) { prefs.edit().putString("expiry_shown_day", v).apply() }

    /**
     * The session ends, but the profiles and sources made from the panel stay known (owner 28.11: a stale 401 or a failed
     * sign-in used to wipe their ids, so the playlist and the channels were «lost» after signing in again).
     */
    fun endSession() {
        prefs.edit().remove("token").remove("login").apply()
        pendingToken = null
        _session.value = null
    }

    /** Everything made from the panel is forgotten — only after the profiles and sources were removed (sign-out). */
    /** The login whose profiles and sources are on the device: another login starts from scratch. */
    var dataLogin: String
        get() = dataPrefs.getString("login", "") ?: ""
        set(v) { dataPrefs.edit().putString("login", v).apply() }
    private val dataPrefs = context.getSharedPreferences("mip_data_owner_v1", Context.MODE_PRIVATE)

    fun clear() {
        prefs.edit().clear().apply()
        pendingToken = null
        _session.value = null
    }

    /** Login and password remembered on this device (owner 28.11: not typed again after every exit). */
    private val saved = context.getSharedPreferences("mip_saved_login_v1", Context.MODE_PRIVATE)
    val savedLogin: String get() = saved.getString("login", "") ?: ""
    val savedPassword: String get() = saved.getString("password", "") ?: ""
    fun remember(login: String, password: String) { saved.edit().putString("login", login).putString("password", password).apply() }
    fun forget() { saved.edit().clear().apply() }
}
