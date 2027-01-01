package tv.own.owntv.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Observes network reachability so the UI can warn the user when they're offline (playback / sync
 * won't work). Emits the current state immediately and on every change.
 */
class ConnectivityObserver(private val context: Context) {

    private val cm: ConnectivityManager?
        get() = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private data class Snapshot(val online: Boolean, val metered: Boolean)

    /**
     * The last answer the system gave; null until the first one. Every question to ConnectivityManager is a call into
     * another process, and on a Chromecast it once took 39.8 s on the main thread (п.481): the whole interface stood
     * still. So the main thread reads this, and the system is only ever asked from a background thread.
     */
    private val snapshot = MutableStateFlow<Snapshot?>(null)
    @Volatile private var askedAt = 0L
    private val asking = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, WORKER_NAME).apply { isDaemon = true } }

    init {
        worker.execute {
            runCatching { ask() }
            // Kept for the life of the process: the answer is already here when a screen asks.
            runCatching {
                cm?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        snapshot.value = Snapshot(caps.hasInternet(), caps.isMetered())
                    }
                    override fun onLost(network: Network) { worker.execute { runCatching { ask() } } }
                })
            }
        }
    }

    private fun ask(): Snapshot {
        val manager = cm
        val caps = manager?.activeNetwork?.let { manager.getNetworkCapabilities(it) }
        return Snapshot(online = manager == null || caps?.hasInternet() == true, metered = caps?.isMetered() == true).also {
            askedAt = SystemClock.elapsedRealtime()
            snapshot.value = it
        }
    }

    private fun refreshInBackground() {
        if (SystemClock.elapsedRealtime() - askedAt < FRESH_MS) return
        if (!asking.compareAndSet(false, true)) return
        worker.execute { try { runCatching { ask() } } finally { asking.set(false) } }
    }

    /** On the main thread the remembered answer (refreshed behind it); anywhere else the system's own. */
    private fun current(): Snapshot? {
        if (Looper.myLooper() != Looper.getMainLooper()) return ask()
        refreshInBackground()
        return snapshot.value
    }

    /** [isMeteredNow] for a caller that can wait a moment: right after the start nothing is known yet. */
    suspend fun isMeteredSoon(): Boolean =
        (snapshot.value ?: withTimeoutOrNull(FIRST_ANSWER_MS) { snapshot.filterNotNull().first() })?.metered == true

    /**
     * A best-effort snapshot of whether the active network has validated internet.
     *
     * Both capabilities are required. `NET_CAPABILITY_INTERNET` only says the interface is *meant* to
     * carry internet — a TV with the Ethernet cable plugged into a dead router reports it forever.
     * `NET_CAPABILITY_VALIDATED` is the platform's own verdict that traffic actually reached the
     * outside, which is the thing the offline warning is about.
     */
    fun isOnlineNow(): Boolean {
        // Unknown (the first moments after the start) counts as online: a false warning is worse than a late one.
        return current()?.online ?: true
    }

    /**
     * Whether the network carrying traffic right now costs the user money — what the data saver acts
     * on. Unknown counts as unmetered: a wrong "yes" blocks playback on a connection that was working
     * a moment ago, which is the one outcome a saver setting must never produce by accident.
     */
    fun isMeteredNow(): Boolean {
        return current()?.metered ?: false
    }

    private fun NetworkCapabilities.isMetered(): Boolean = !hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

    /** [isMeteredNow] now, then again whenever the network carrying traffic changes (Wi-Fi ⇄ mobile). */
    val isMetered: Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(isMeteredNow()) }
            override fun onLost(network: Network) { trySend(isMeteredNow()) }
        }
        trySend(isMeteredNow())
        val manager = cm
        manager?.registerDefaultNetworkCallback(callback)
        awaitClose { runCatching { manager?.unregisterNetworkCallback(callback) } }
    }.flowOn(Dispatchers.IO).distinctUntilChanged()

    private fun NetworkCapabilities.hasInternet(): Boolean =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    val isOnline: Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            // Every branch answers with isOnlineNow(), for two reasons: it applies the same
            // two-capability test (a callback reporting plain reachability would overwrite the poll's
            // correct verdict), and it answers for the ACTIVE network. The request below matches every
            // network with internet, so on a TV with the Ethernet cable in AND Wi-Fi joined, reporting
            // the callback's own capabilities let the idle interface's state overwrite the one actually
            // carrying traffic — an offline banner over a working connection until the 20 s poll
            // corrected it.
            override fun onAvailable(network: Network) { trySend(isOnlineNow()) }
            override fun onLost(network: Network) { trySend(isOnlineNow()) }
            override fun onUnavailable() { trySend(false) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(isOnlineNow())
            }
        }
        trySend(isOnlineNow())
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val manager = cm
        manager?.registerNetworkCallback(request, callback)
        // Poll every 20s — on devices where a network interface stays "up" forever
        // (Ethernet without cable, some TV firmwares), callbacks never fire. This
        // ensures the offline banner still appears when internet is unreachable.
        val pollJob = launch { while (isActive) { delay(20_000); trySend(isOnlineNow()) } }
        awaitClose { pollJob.cancel(); runCatching { manager?.unregisterNetworkCallback(callback) } }
    }.flowOn(Dispatchers.IO).distinctUntilChanged()

    private companion object {
        const val WORKER_NAME = "connectivity"
        /** A remembered answer younger than this is not asked for again. */
        const val FRESH_MS = 5_000L
        const val FIRST_ANSWER_MS = 1_500L
    }
}
