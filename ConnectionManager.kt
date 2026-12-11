package com.bridge.itell

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Connection Engine — فاز ۴.
 * state machine اتصال با heartbeat، reconnect backoff، discovery مداوم، VPN handling.
 */
object ConnectionManager {

    enum class State { DISCONNECTED, DISCOVERING, CONNECTING, AUTHENTICATING, CONNECTED, DEGRADED, RECONNECTING, SWITCHING_TRANSPORT, ERROR }

    enum class TransportType { NONE, WIFI, HOTSPOT, BLUETOOTH }

    data class Endpoint(val ip: String = "", val btMac: String = "", val name: String = "")

    // ---------- State ----------
    @Volatile var state: State = State.DISCONNECTED
        private set
    @Volatile var transport: TransportType = TransportType.NONE
        private set
    @Volatile var currentEndpoint: Endpoint? = null
        private set

    private val uiHandler = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<(State, TransportType) -> Unit>()

    @Volatile var onLog: ((String) -> Unit)? = null

    fun addListener(l: (State, TransportType) -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: (State, TransportType) -> Unit) { synchronized(listeners) { listeners.remove(l) } }

    private fun setState(s: State, t: TransportType = transport) {
        val prev = state
        state = s
        transport = t
        onLog?.invoke("state $prev -> $s (transport=$t)")
        synchronized(listeners) { listeners.forEach { it(s, t) } }
    }

    // ---------- Heartbeat ----------
    private const val HEARTBEAT_INTERVAL_MS = 5000L
    private const val HEARTBEAT_TIMEOUT_MS = 20000L
    private var lastPongMs = 0L
    private var missedPongs = 0
    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            if (state == State.CONNECTED) {
                sendPing()
                onLog?.invoke("ping sent; lastPongAge=${if (lastPongMs > 0) (System.currentTimeMillis() - lastPongMs) else -1}ms missed=$missedPongs")
                val now = System.currentTimeMillis()
                if (lastPongMs > 0 && (now - lastPongMs) > HEARTBEAT_TIMEOUT_MS) {
                    missedPongs++
                    onLog?.invoke("heartbeat miss #$missedPongs (age=${now - lastPongMs}ms)")
                    if (missedPongs >= 4) {
                        onLog?.invoke("heartbeat FAILED -> reconnect")
                        onHeartbeatFailed()
                    }
                }
                uiHandler.postDelayed(this, HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    private var sendPing: () -> Unit = {}
    private var onHeartbeatFailed: () -> Unit = { triggerReconnect() }

    fun setPingSender(sender: () -> Unit) { sendPing = sender }
    fun setHeartbeatFailedHandler(h: () -> Unit) { onHeartbeatFailed = h }

    fun onPongReceived() {
        lastPongMs = System.currentTimeMillis()
        missedPongs = 0
    }

    fun startHeartbeat() {
        lastPongMs = System.currentTimeMillis()
        missedPongs = 0
        uiHandler.removeCallbacks(heartbeatRunnable)
        uiHandler.post(heartbeatRunnable)
    }

    fun stopHeartbeat() {
        uiHandler.removeCallbacks(heartbeatRunnable)
    }

    // ---------- Reconnect backoff ----------
    private val backoffSteps = longArrayOf(1000, 2000, 4000, 8000, 16000)
    private val retryCount = AtomicInteger(0)
    private var reconnectRunnable: Runnable? = null

    fun triggerReconnect() {
        if (state == State.RECONNECTING || state == State.DISCONNECTED) return
        onLog?.invoke("triggerReconnect from $state")
        setState(State.RECONNECTING)
        stopHeartbeat()
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        val idx = retryCount.get().coerceAtMost(backoffSteps.size - 1)
        val delay = backoffSteps[idx]
        val r = Runnable {
            if (state != State.RECONNECTING) return@Runnable
            attemptReconnect()
        }
        reconnectRunnable = r
        uiHandler.postDelayed(r, delay)
    }

    private var attemptReconnect: () -> Unit = {}
    fun setReconnectAttempter(a: () -> Unit) { attemptReconnect = a }

    fun onReconnectSuccess(endpoint: Endpoint, t: TransportType) {
        retryCount.set(0)
        currentEndpoint = endpoint
        setState(State.CONNECTED, t)
        startHeartbeat()
    }

    fun onReconnectFailure() {
        val c = retryCount.incrementAndGet()
        if (c >= 10) {
            setState(State.DISCONNECTED)
            retryCount.set(0)
        } else {
            scheduleReconnect()
        }
    }

    fun cancelReconnect() {
        reconnectRunnable?.let { uiHandler.removeCallbacks(it) }
        reconnectRunnable = null
        retryCount.set(0)
    }

    // ---------- Discovery ----------
    private var discoveryRunnable: Runnable? = null
    private const val DISCOVERY_INTERVAL_MS = 3000L
    private var discoveryCallback: ((List<Endpoint>) -> Unit)? = null

    fun startDiscovery(cb: (List<Endpoint>) -> Unit) {
        discoveryCallback = cb
        if (state == State.DISCONNECTED || state == State.DISCOVERING) {
            setState(State.DISCOVERING)
        }
        val r = object : Runnable {
            override fun run() {
                if (state == State.DISCONNECTED || state == State.DISCOVERING || state == State.RECONNECTING) {
                    discoveryCallback?.invoke(emptyList()) // placeholder; real impl calls transports
                    uiHandler.postDelayed(this, DISCOVERY_INTERVAL_MS)
                }
            }
        }
        discoveryRunnable = r
        uiHandler.post(r)
    }

    fun stopDiscovery() {
        discoveryRunnable?.let { uiHandler.removeCallbacks(it) }
        discoveryRunnable = null
        discoveryCallback = null
    }

    // ---------- Connection lifecycle ----------
    fun onConnected(endpoint: Endpoint, t: TransportType) {
        cancelReconnect()
        currentEndpoint = endpoint
        onLog?.invoke("onConnected endpoint=$endpoint transport=$t")
        setState(State.CONNECTED, t)
        startHeartbeat()
    }

    fun onAuthenticating(endpoint: Endpoint, t: TransportType) {
        onLog?.invoke("onAuthenticating endpoint=$endpoint transport=$t")
        setState(State.AUTHENTICATING, t)
    }

    fun onDegraded(reason: String) {
        onLog?.invoke("onDegraded reason=$reason")
        if (state == State.CONNECTED) setState(State.DEGRADED)
    }

    fun onSwitchingTransport(t: TransportType) {
        onLog?.invoke("onSwitchingTransport -> $t")
        setState(State.SWITCHING_TRANSPORT, t)
    }

    fun onError(code: String) {
        onLog?.invoke("onError code=$code")
        setState(State.ERROR)
    }

    fun onDisconnected() {
        onLog?.invoke("onDisconnected (state=$state)")
        stopHeartbeat()
        currentEndpoint = null
        if (state != State.DISCONNECTED) {
            triggerReconnect()
        }
    }

    fun reset() {
        stopHeartbeat()
        cancelReconnect()
        stopDiscovery()
        currentEndpoint = null
        setState(State.DISCONNECTED, TransportType.NONE)
    }

    // ---------- VPN ----------
    fun isVpnActive(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val networks = cm.allNetworks
            for (n in networks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true
            }
            false
        } catch (_: Exception) { false }
    }

    // ---------- Transport priority ----------
    fun transportPriority(): List<TransportType> =
        listOf(TransportType.WIFI, TransportType.HOTSPOT, TransportType.BLUETOOTH)
}
