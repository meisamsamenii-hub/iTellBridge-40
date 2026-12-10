package com.bridge.itell

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Samen Pro 9.3 — نگهبان شبکهٔ محلی در حضور VPN (بخش هفتم).
 *
 * مشکل واقعی: وقتی روی S26 یک VPN روشن می‌شود، اندروید به‌طور پیش‌فرض ترافیک
 * برنامه را از تونل VPN عبور می‌دهد. بسته‌های UDP صوتی به IP محلی J2
 * (مثلاً 192.168.43.1) هم از تونل می‌روند و چون تونل آن subnet را route نمی‌کند،
 * صدا قطع می‌شود.
 *
 * راه‌حل استاندارد و بدون تغییر تنظیمات VPN کاربر:
 *   • شبکهٔ محلی (Wi-Fi/Hotspot) را پیدا می‌کنیم؛
 *   • سوکت صوتی را با Network.bindSocket به همان شبکه می‌بندیم (API 23+)؛
 *   • برای سوکت‌هایی که از قبل ساخته شده‌اند، bindProcessToNetwork را روی
 *     همان شبکه اعمال می‌کنیم تا ترافیک برنامه از تونل VPN دور بزند.
 *
 * نکته: هیچ تنظیم امنیتی VPN (Kill Switch، Split Tunneling، ...) تغییر نمی‌کند.
 * روی Android 5.1 (J2) این APIها وجود ندارند؛ آنجا فقط تشخیص و اتصال مجدد
 * انجام می‌شود که در گزارش به‌صراحت اعلام شده است.
 */
object LocalNetworkGuard {

    class Status(
        val localIp: String,
        val peerIp: String,
        val vpnActive: Boolean,
        val sameSubnet: Boolean,
        val canBind: Boolean,
        val detail: String
    )

    fun isVpnActive(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                cm.allNetworks.any { n ->
                    val caps = cm.getNetworkCapabilities(n)
                    caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                }
            } else {
                cm.allNetworkInfo.any { it.type == ConnectivityManager.TYPE_VPN && it.isConnected }
            }
        } catch (_: Exception) {
            false
        }
    }

    /** IP محلی رابط Wi-Fi (یا هات‌اسپات) — بدون در نظر گرفتن VPN. */
    fun wifiIp(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                for (n in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(n) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                        !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    ) continue
                    val lp = cm.getLinkProperties(n) ?: continue
                    lp.linkAddresses.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }
                        ?.let { return it.address.hostAddress ?: "" }
                }
            }
            @Suppress("DEPRECATION")
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            val ipInt = wm.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                return String.format(
                    "%d.%d.%d.%d",
                    ipInt and 0xff, (ipInt shr 8) and 0xff, (ipInt shr 16) and 0xff, (ipInt shr 24) and 0xff
                )
            }
            ""
        } catch (_: Exception) {
            ""
        }
    }

    /** شبکهٔ محلی مناسب برای مقصد مشخص (بر اساس subnet). */
    fun pickLocalNetwork(context: Context, peerIp: String?): Network? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return null
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val peer = parseIp(peerIp)
            var fallback: Network? = null
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val isLocalTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                if (!isLocalTransport) continue
                if (fallback == null) fallback = n
                val lp = cm.getLinkProperties(n) ?: continue
                for (la in lp.linkAddresses) {
                    val addr = la.address
                    if (addr !is Inet4Address) continue
                    if (peer != null && sameSubnet(addr.address, la.prefixLength, peer)) {
                        return n
                    }
                }
            }
            fallback
        } catch (_: Exception) {
            null
        }
    }

    /**
     * سوکت را به شبکهٔ محلی می‌بندد تا از تونل VPN عبور نکند.
     * خروجی: برچسب کوتاه وضعیت برای نمایش در UI و لاگ.
     */
    fun bindSocket(context: Context, socket: DatagramSocket?, peerIp: String?): String {
        val network = pickLocalNetwork(context, peerIp) ?: return "شبکه محلی یافت نشد"
        if (socket == null) return "سوکت آماده نیست"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            return try {
                network.bindSocket(socket)
                bindProcess(context, network)
                "سوکت به شبکه محلی بسته شد"
            } catch (t: Throwable) {
                "بستن سوکت به شبکه محلی ممکن نشد (${t.javaClass.simpleName})"
            }
        }
        return "Android ${Build.VERSION.RELEASE} از bindSocket پشتیبانی نمی‌کند"
    }

    /** ترافیک کل این فرایند را به شبکهٔ محلی می‌برد (دور زدن تونل VPN). */
    fun bindProcess(context: Context, network: Network? = null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val target = network ?: pickLocalNetwork(context, null)
            if (target != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    cm.bindProcessToNetwork(target)
                } else {
                    try {
                        val m = cm.javaClass.getMethod("setProcessDefaultNetwork", Network::class.java)
                        m.invoke(cm, target)
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        }
    }

    fun releaseProcess(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.bindProcessToNetwork(null)
        } catch (_: Exception) {
        }
    }

    fun status(context: Context, peerIp: String?): Status {
        val localIp = wifiIp(context)
        val vpn = isVpnActive(context)
        val peer = peerIp?.trim().orEmpty()
        val peerAddr = parseIp(peer)
        val localSame = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            var same = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                for (n in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(n) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    val lp = cm.getLinkProperties(n) ?: continue
                    for (la in lp.linkAddresses) {
                        val addr = la.address
                        if (addr !is Inet4Address) continue
                        if (peerAddr != null && sameSubnet(addr.address, la.prefixLength, peerAddr)) same = true
                    }
                }
            }
            same
        } catch (_: Exception) {
            false
        }
        val canBind = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
        val detail = when {
            localIp.isEmpty() -> "هیچ رابط Wi-Fi/هات‌اسپات فعالی پیدا نشد"
            vpn && canBind && localSame -> "VPN فعال است؛ ترافیک صوتی از شبکه محلی هدایت می‌شود (سالم)"
            vpn && canBind && !localSame -> "VPN فعال است و مقصد در subnet محلی نیست؛ IP را بررسی کنید"
            vpn && !canBind -> "VPN فعال است؛ این اندروید اجازهٔ bind ندارد (خطر قطع)"
            localSame -> "شبکه محلی سالم است"
            else -> "مقصد در subnet این گوشی نیست؛ ممکن است از مسیر دیگری برود"
        }
        return Status(localIp, peer, vpn, localSame, canBind, detail)
    }

    /**
     * پایش زندهٔ شبکهٔ Wi-Fi: قطع/وصل، تغییر IP و تغییر LinkProperties.
     * برای «اتصال مجدد خودکار» از این استفاده می‌شود.
     */
    fun startMonitor(context: Context, onChanged: (Status) -> Unit, peerIp: String?): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return null
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onChanged(status(context, peerIp))
                }

                override fun onLost(network: Network) {
                    onChanged(status(context, peerIp))
                }

                override fun onLinkPropertiesChanged(network: Network, lp: android.net.LinkProperties) {
                    onChanged(status(context, peerIp))
                }
            }
            cm.registerNetworkCallback(request, cb)
            cb
        } catch (_: Exception) {
            null
        }
    }

    fun stopMonitor(context: Context, token: Any?) {
        val cb = token as? ConnectivityManager.NetworkCallback ?: return
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------- helpers

    private fun parseIp(ip: String?): ByteArray? {
        if (ip.isNullOrBlank()) return null
        return try {
            val addr = InetAddress.getByName(ip)
            if (addr is Inet4Address) addr.address else null
        } catch (_: Exception) {
            null
        }
    }

    private fun sameSubnet(local: ByteArray, prefix: Int, peer: ByteArray): Boolean {
        if (local.size != 4 || peer.size != 4) return false
        val bits = prefix.coerceIn(0, 32)
        var remaining = bits
        var i = 0
        while (i < 4 && remaining > 0) {
            val take = if (remaining >= 8) 8 else remaining
            val mask = (0xFF shl (8 - take)) and 0xFF
            if ((local[i].toInt() and mask) != (peer[i].toInt() and mask)) return false
            remaining -= take
            i++
        }
        return true
    }
}
