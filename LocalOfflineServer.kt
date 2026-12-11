package com.bridge.itell

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class LocalOfflineServer(
    private val port: Int = 8888,
    private val onClientConnected: (String) -> Unit,
    private val onPacketReceived: (String, String) -> Unit,
    private val onLog: (String) -> Unit = {}
) {
    @Volatile private var isRunning = false
    @Volatile private var netWatchRunning = false
    private var serverSocket: ServerSocket? = null
    private val clients = CopyOnWriteArrayList<PrintWriter>()

    /** آدرس محلی که سرور روی آن گوش می‌دهد؛ برای تشخیص تغییر شبکه. */
    @Volatile private var boundIp: String = ""

    fun start() {
        if (isRunning) return
        isRunning = true
        thread {
            while (isRunning) {
                try {
                    if (serverSocket == null || serverSocket?.isClosed == true) {
                        serverSocket = ServerSocket().apply {
                            reuseAddress = true
                            bind(InetSocketAddress(java.net.InetAddress.getByName("0.0.0.0"), port))
                        }
                        boundIp = BridgeNetwork.localIp()
                        onLog("listening on 0.0.0.0:$port (local=$boundIp)")
                    }
                    val client: Socket = serverSocket!!.accept()
                    client.tcpNoDelay = true
                    client.keepAlive = true
                    val remoteIp = client.inetAddress?.hostAddress ?: ""
                    val writer = PrintWriter(client.getOutputStream(), true)
                    clients.add(writer)
                    onClientConnected(remoteIp)
                    thread { listenToClient(client, writer, remoteIp) }
                } catch (e: Exception) {
                    if (!isRunning) break
                    // خطای موقت روی سوکت گوش‌دادن نباید سرور را برای همیشه خاموش کند.
                    onLog("listen error: ${e.javaClass.simpleName}; retry")
                    try { serverSocket?.close() } catch (_: Exception) {}
                    serverSocket = null
                    try { Thread.sleep(400L) } catch (_: Exception) { break }
                }
            }
        }
        startNetWatch()
    }

    /**
     * وقتی آدرس محلی گوشی اول عوض شود (هات‌اسپات بعد از تماس دوباره بالا بیاید)،
     * سوکت گوش‌دادن بازسازی می‌شود تا اتصال گوشی دوم دوباره برقرار شود.
     */
    private fun startNetWatch() {
        if (netWatchRunning) return
        netWatchRunning = true
        thread(name = "SamenHostNetWatch") {
            while (isRunning || netWatchRunning) {
                try {
                    val ip = BridgeNetwork.localIp()
                    if (isRunning && ip.isNotBlank() && boundIp.isNotBlank() && ip != boundIp) {
                        onLog("local ip changed $boundIp -> $ip; restarting listener")
                        boundIp = ip
                        try { serverSocket?.close() } catch (_: Exception) {}
                        serverSocket = null
                    }
                    Thread.sleep(2000L)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    try { Thread.sleep(2000L) } catch (_: InterruptedException) { break }
                }
            }
            netWatchRunning = false
        }
    }

    private fun listenToClient(socket: Socket, writer: PrintWriter, remoteIp: String) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                line?.let { onPacketReceived(it, remoteIp) }
            }
            onLog("client $remoteIp EOF (remote closed)")
        } catch (e: Exception) {
            onLog("client $remoteIp read ended: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            clients.remove(writer)
            try { socket.close() } catch (_: Exception) {}
            onLog("client $remoteIp disconnected")
        }
    }

    fun sendToAllClients(encryptedPayload: String) {
        thread {
            val dead = mutableListOf<PrintWriter>()
            for (writer in clients) {
                try {
                    writer.println(encryptedPayload)
                    if (writer.checkError()) dead.add(writer)
                } catch (_: Exception) {
                    dead.add(writer)
                }
            }
            clients.removeAll(dead.toSet())
        }
    }

    fun stop() {
        isRunning = false
        clients.clear()
        try { serverSocket?.close() } catch (_: Exception) {}
    }
}
