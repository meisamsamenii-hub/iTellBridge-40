package com.bridge.itell

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.concurrent.thread

data class DiscoveredHost(val ip: String, val name: String, val battery: Int, val operator: String)

class DiscoveryManager {
    companion object {
        const val DISCOVERY_PORT = 8889

        fun findWifiNetwork(context: Context): Network? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return null
            return try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                @Suppress("DEPRECATION")
                cm.allNetworks.firstOrNull { net ->
                    val caps = cm.getNetworkCapabilities(net)
                    caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    @Volatile private var broadcasting = false
    @Volatile private var listening = false
    private var listenSocket: DatagramSocket? = null

    fun startHostBroadcast(getBattery: () -> Int, getOperator: () -> String, getIp: () -> String) {
        if (broadcasting) return
        broadcasting = true
        thread {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply { broadcast = true }
                val bcastAddr = InetAddress.getByName("255.255.255.255")
                while (broadcasting) {
                    val ip = getIp()
                    val payload = JSONObject().apply {
                        put("app", "ITELL_BRIDGE_V3")
                        put("ip", ip)
                        put("name", Build.MODEL ?: "Android Host")
                        put("battery", getBattery())
                        put("operator", getOperator())
                    }.toString().toByteArray(Charsets.UTF_8)

                    try {
                        socket.send(DatagramPacket(payload, payload.size, bcastAddr, DISCOVERY_PORT))
                    } catch (_: Exception) {
                    }
                    try {
                        val parts = ip.split(".")
                        if (parts.size == 4) {
                            val subBcast = InetAddress.getByName("${parts[0]}.${parts[1]}.${parts[2]}.255")
                            socket.send(DatagramPacket(payload, payload.size, subBcast, DISCOVERY_PORT))
                        }
                    } catch (_: Exception) {
                    }
                    Thread.sleep(2500)
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }
    }

    fun stopHostBroadcast() {
        broadcasting = false
    }

    fun startClientDiscovery(onHostFound: (DiscoveredHost) -> Unit) {
        startClientDiscovery(null, onHostFound)
    }

    fun startClientDiscovery(context: Context?, onHostFound: (DiscoveredHost) -> Unit) {
        if (listening) return
        listening = true
        thread {
            try {
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(java.net.InetAddress.getByName("0.0.0.0"), DISCOVERY_PORT))
                }
                if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                    try {
                        findWifiNetwork(context)?.bindSocket(sock)
                    } catch (_: Exception) {}
                }
                listenSocket = sock
                val buf = ByteArray(1024)
                while (listening) {
                    val packet = DatagramPacket(buf, buf.size)
                    listenSocket?.receive(packet)
                    val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    try {
                        val json = JSONObject(msg)
                        if (json.optString("app") == "ITELL_BRIDGE_V3") {
                            val senderIp = packet.address?.hostAddress ?: ""
                            val claimedIp = json.optString("ip", "")
                            val ip = when {
                                senderIp.startsWith("192.168.") || senderIp.startsWith("172.") || senderIp.startsWith("10.") -> senderIp
                                claimedIp.isNotBlank() -> claimedIp
                                else -> senderIp
                            }
                            if (ip.isNotBlank()) {
                                onHostFound(
                                    DiscoveredHost(
                                        ip = ip,
                                        name = json.optString("name", "گوشی میزبان"),
                                        battery = json.optInt("battery", -1),
                                        operator = json.optString("operator", "سیم‌کارت")
                                    )
                                )
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun stopClientDiscovery() {
        listening = false
        try { listenSocket?.close() } catch (_: Exception) {}
        listenSocket = null
    }
}
