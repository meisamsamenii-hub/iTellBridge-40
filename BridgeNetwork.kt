package com.bridge.itell

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * کمک‌گر کوچک برای پیدا کردن IP محلی گوشی اول (میزبان).
 * در گوشی اول با هات‌اسپات، IP محلی معمولاً 192.168.43.1 است.
 * این تابع همان منطق HostBridgeService.getLocalIpAddress را بدون وابستگی به سرویس اجرا می‌کند.
 */
object BridgeNetwork {
    fun localIp(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress ?: ""
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return ""
    }
}
