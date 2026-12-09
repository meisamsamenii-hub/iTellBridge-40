package com.bridge.itell

import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor

/**
 * Samen Pro — Phase 5 Audio Engine.
 * فعال‌سازی افکت‌های صوتی سخت‌افزاری/سیستمی روی AudioRecord.
 * این روش از WebRTC APM (native) استفاده نمی‌کند تا وابستگی NDK اضافه نشود؛
 * در عوض از APIهای استاندارد Android (API 16+) استفاده می‌کند که روی J2 (API 22)
 * و S26 (API 34) هر دو کار می‌کند.
 */
object AudioEffectsHelper {

    data class Result(
        val aec: Boolean,
        val ns: Boolean,
        val agc: Boolean
    ) {
        fun summary(): String = "AEC=${if (aec) "ON" else "OFF"} NS=${if (ns) "ON" else "OFF"} AGC=${if (agc) "ON" else "OFF"}"
    }

    fun enable(record: AudioRecord): Result {
        val sid = record.audioSessionId
        var aecOk = false
        var nsOk = false
        var agcOk = false
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(sid)?.apply {
                    enabled = true
                    aecOk = enabled
                }
            }
        } catch (_: Exception) {}
        try {
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(sid)?.apply {
                    enabled = true
                    nsOk = enabled
                }
            }
        } catch (_: Exception) {}
        try {
            if (AutomaticGainControl.isAvailable()) {
                AutomaticGainControl.create(sid)?.apply {
                    enabled = true
                    agcOk = enabled
                }
            }
        } catch (_: Exception) {}
        return Result(aecOk, nsOk, agcOk)
    }
}
