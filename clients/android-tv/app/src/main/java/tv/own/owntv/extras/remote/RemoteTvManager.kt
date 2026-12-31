// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.extras.remote

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class RemoteTvManager(private val context: Context) : RemoteCommandHandler, RemoteStateProvider {

    private val prefs = context.applicationContext.getSharedPreferences("remote_tv_prefs", Context.MODE_PRIVATE)
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    val pairingManager = RemotePairingManager(SharedPrefsRemotePairingStore(context))
    private val discovery = RemoteDiscoveryManager(context)

    // Owner 16.11: on by default — «Только плеер» on the phone found no TV until this was switched on by hand.
    // Only the home network can reach it, and a phone must still enter the code the TV shows.
    // Older versions stored «off» as the default; turn it on once (owner 16.11: «Только плеер» never connected).
    private val _enabled = MutableStateFlow(
        if (!prefs.getBoolean("remote_enabled_migrated_v2", false)) {
            prefs.edit().putBoolean("remote_enabled", true).putBoolean("remote_enabled_migrated_v2", true).apply()
            true
        } else prefs.getBoolean("remote_enabled", true),
    )

    private val _pinPrompt = MutableStateFlow<String?>(null)
    /** A code to show on the TV screen because a phone asked to pair (owner 16.11). */
    val pinPrompt: StateFlow<String?> = _pinPrompt.asStateFlow()
    fun dismissPinPrompt() { _pinPrompt.value = null }
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _serverPort = MutableStateFlow<Int?>(null)
    val serverPort: StateFlow<Int?> = _serverPort.asStateFlow()

    private val _currentPin = MutableStateFlow<String?>(null)
    val currentPin: StateFlow<String?> = _currentPin.asStateFlow()

    private val _pinExpiresAtMs = MutableStateFlow(0L)
    val pinExpiresAtMs: StateFlow<Long> = _pinExpiresAtMs.asStateFlow()

    private val _pairedDevices = MutableStateFlow(pairingManager.getPairedDevices())
    val pairedDevices: StateFlow<List<PairedDevice>> = _pairedDevices.asStateFlow()

    // Callbacks to UI / Activity
    var keyEventDispatcher: ((Int) -> Boolean)? = null
    var togglePlayPause: (() -> Unit)? = null
    var seekBy: ((Long) -> Unit)? = null
    var zap: ((Int) -> Unit)? = null
    var toLive: (() -> Unit)? = null
    var tuneByNumber: ((Int) -> Unit)? = null
    var onSearchText: ((String) -> Boolean)? = null
    var onTune: ((channelId: Long?, streamUrl: String?, title: String?) -> Unit)? = null
    /** The web remote tunes by the channel itself, not by its name. */
    var onTuneChannel: ((Long) -> Unit)? = null
    var stateSupplier: (() -> RemoteState)? = null
    var favoritesSupplier: (() -> List<RemoteFavoriteItem>)? = null
    var logsSupplier: (() -> String)? = null

    // Owner 16.11: the beta is installed NEXT TO the normal app, and both answered on the network under the
    // same box name — the phone paired with the normal app, which shows no code on screen. Each says which it is.
    private val tvName: String
        get() {
            val box = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "TV" }
            return if (tv.own.owntv.BuildConfig.BETA) "Beta · $box" else box
        }

    private val server = RemoteTvServer(
        pairingManager = pairingManager,
        commandHandler = this,
        stateProvider = this,
        tvName = tvName,
        onCodeRequested = {
            // Asked from the server thread: the code goes to the screen state and to the journal.
            val pin = generateNewPin()
            _pinPrompt.value = pin
            runCatching { tv.own.owntv.player.LiveDiagnosticsLog.event("remote: a phone asked for a pairing code — shown on screen") }
        },
        onEvent = { line ->
            _lastEvent.value = line
            runCatching { tv.own.owntv.player.LiveDiagnosticsLog.event(line) }
        },
    )

    /** Owner 17.11: the last thing the phone remote did, shown in Settings → Phone remote — a photo is enough. */
    private val _lastEvent = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val lastEvent: kotlinx.coroutines.flow.StateFlow<String?> = _lastEvent

    init {
        if (_enabled.value) {
            startServer()
        }
    }

    fun setEnabled(value: Boolean) {
        if (_enabled.value == value) return
        _enabled.value = value
        prefs.edit().putBoolean("remote_enabled", value).apply()
        if (value) {
            startServer()
        } else {
            stopServer()
        }
    }

    fun generateNewPin(): String {
        val pin = pairingManager.generateNewCode()
        _currentPin.value = pin
        _pinExpiresAtMs.value = pairingManager.pinExpiresAtMs
        return pin
    }

    fun forgetDevice(deviceId: String) {
        pairingManager.forgetDevice(deviceId)
        _pairedDevices.value = pairingManager.getPairedDevices()
    }

    fun refreshDevices() {
        _currentPin.value = pairingManager.currentPin?.takeIf { pairingManager.pinRemainingSeconds() > 0 }
        _pairedDevices.value = pairingManager.getPairedDevices()
    }

    private fun startServer() {
        val port = server.start(0)
        _serverPort.value = port
        // In the journal, so a «TV not found» on the phone can be checked against what the TV really did.
        val started = if (port != null) "remote: server on port $port as «$tvName»" else "remote: server FAILED to start"
        if (port == null || _lastEvent.value == null) _lastEvent.value = started
        runCatching { tv.own.owntv.player.LiveDiagnosticsLog.event(started) }
        if (port != null) {
            discovery.advertise(tvName, port)
        }
    }

    private fun stopServer() {
        server.stop()
        pairingManager.invalidateCode()
        discovery.stopAdvertising()
        _serverPort.value = null
        _currentPin.value = null
        _pinExpiresAtMs.value = 0L
    }

    override fun handleCommand(command: RemoteCommand): Boolean {
        if (!_enabled.value) return false
        return execute(command)
    }

    /** Does it whether or not the phone remote is on: the web remote has a switch and a PIN of its own. */
    fun execute(command: RemoteCommand): Boolean = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main.immediate) {
        refreshDevices()
        when (command) {
            is RemoteCommand.Nav -> {
                val keyCode = when (command.key) {
                    RemoteNavKey.UP -> KeyEvent.KEYCODE_DPAD_UP
                    RemoteNavKey.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
                    RemoteNavKey.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
                    RemoteNavKey.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
                    RemoteNavKey.OK -> KeyEvent.KEYCODE_DPAD_CENTER
                    RemoteNavKey.BACK -> KeyEvent.KEYCODE_BACK
                    RemoteNavKey.HOME -> KeyEvent.KEYCODE_HOME
                    RemoteNavKey.MENU -> KeyEvent.KEYCODE_MENU
                }
                keyEventDispatcher?.invoke(keyCode) ?: false
            }
            is RemoteCommand.Media -> {
                when (command.key) {
                    RemoteMediaKey.PLAY_PAUSE -> {
                        togglePlayPause?.invoke()
                        true
                    }
                    RemoteMediaKey.REWIND_10 -> {
                        seekBy?.invoke(-10_000L)
                        true
                    }
                    RemoteMediaKey.FORWARD_10 -> {
                        seekBy?.invoke(10_000L)
                        true
                    }
                    RemoteMediaKey.REWIND_60 -> {
                        seekBy?.invoke(-60_000L)
                        true
                    }
                    RemoteMediaKey.FORWARD_60 -> {
                        seekBy?.invoke(60_000L)
                        true
                    }
                    RemoteMediaKey.VOLUME_UP -> {
                        audioManager?.adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            AudioManager.ADJUST_RAISE,
                            AudioManager.FLAG_SHOW_UI,
                        )
                        true
                    }
                    RemoteMediaKey.VOLUME_DOWN -> {
                        audioManager?.adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            AudioManager.ADJUST_LOWER,
                            AudioManager.FLAG_SHOW_UI,
                        )
                        true
                    }
                    RemoteMediaKey.VOLUME_MUTE -> {
                        audioManager?.adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            AudioManager.ADJUST_TOGGLE_MUTE,
                            AudioManager.FLAG_SHOW_UI,
                        )
                        true
                    }
                    RemoteMediaKey.CHANNEL_UP -> {
                        zap?.invoke(1)
                        true
                    }
                    RemoteMediaKey.CHANNEL_DOWN -> {
                        zap?.invoke(-1)
                        true
                    }
                    RemoteMediaKey.TO_LIVE -> {
                        toLive?.invoke()
                        true
                    }
                    RemoteMediaKey.ARCHIVE -> {
                        seekBy?.invoke(-300_000L)
                        true
                    }
                }
            }
            is RemoteCommand.Number -> {
                if (tuneByNumber != null) {
                    tuneByNumber?.invoke(command.digit)
                    true
                } else {
                    val keyCode = KeyEvent.KEYCODE_0 + command.digit.coerceIn(0, 9)
                    keyEventDispatcher?.invoke(keyCode) ?: false
                }
            }
            is RemoteCommand.Text -> {
                onSearchText?.invoke(command.query) ?: false
            }
            is RemoteCommand.Tune -> {
                val streamUrl = command.streamUrl
                if (streamUrl != null && !RemoteSecurity.shareableLink(streamUrl)) false
                else if (onTune == null || (command.streamUrl == null && command.title.isNullOrBlank())) false
                else { onTune?.invoke(null, command.streamUrl, command.title?.take(256)); true }
            }
        }
    }

    override fun getState(): RemoteState {
        return stateSupplier?.invoke() ?: RemoteState()
    }

    override fun getFavorites(): List<RemoteFavoriteItem> {
        return favoritesSupplier?.invoke() ?: emptyList()
    }

    override fun getDiagnosticLogs(): String {
        return logsSupplier?.invoke() ?: "YAiPlayer log: no report"
    }

    companion object {
        @Volatile
        private var instance: RemoteTvManager? = null

        fun get(context: Context): RemoteTvManager {
            return instance ?: synchronized(this) {
                instance ?: RemoteTvManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
