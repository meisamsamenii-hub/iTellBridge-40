package com.bridge.itell

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Samen Pro — MediaPlaybackGuard
 *
 * جلوگیری از پخش خودکار موسیقی روی هندزفری بلوتوث پس از رد یا پایان تماس.
 * قوانین:
 *  1. هنگام زنگ خوردن موسیقی خودکار شروع نشود.
 *  2. هنگام رد تماس فرمان Play صادر نشود.
 *  3. پس از پایان مکالمه فرمان Play صادر نشود.
 *  4. هنگام آزادشدن Audio Focus موسیقی Resume نشود.
 *  5. تغییر مسیر از HFP به A2DP باعث شروع پخش نشود.
 *
 * پیاده‌سازی: در طول تماس Audio Focus به‌صورت EXCLUSIVE نگه داشته می‌شود و پس از
 * پایان تماس با تأخیر آزاد می‌شود تا سیستم فرصت Resume خودکار به MediaSession قبلی
 * نداشته باشد. همچنین AudioManager به حالت NORMAL برمی‌گردد.
 */
object MediaPlaybackGuard {

    private const val TAG = "SamenMediaGuard"
    private val handler = Handler(Looper.getMainLooper())
    private var inCall = false
    private var releaseRunnable: Runnable? = null

    fun onCallStarted(context: Context) {
        inCall = true
        releaseRunnable?.let { handler.removeCallbacks(it) }
        releaseRunnable = null
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener { }
                    .build()
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            }
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            Log.d(TAG, "call started: focus acquired, mode=COMMUNICATION")
        } catch (t: Throwable) {
            CrashLogger.logNonFatal("MediaPlaybackGuard.onCallStarted", t)
        }
    }

    fun onCallEnded(context: Context) {
        inCall = false
        // تأخیر طولانی برای جلوگیری از Resume خودکار MediaSession قبلی.
        val r = Runnable {
            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    try {
                        val attrs = android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                        val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                            .setAudioAttributes(attrs)
                            .setOnAudioFocusChangeListener { }
                            .build()
                        // یک درخواست گذرا برای مسدود کردن Resume خودکار، سپس آزادسازی.
                        am.requestAudioFocus(req)
                        Thread.sleep(300)
                        am.abandonAudioFocusRequest(req)
                    } catch (_: Throwable) {}
                } else {
                    @Suppress("DEPRECATION")
                    am.abandonAudioFocus(null)
                }
                am.mode = AudioManager.MODE_NORMAL
                Log.d(TAG, "call ended: focus released, mode=NORMAL")
            } catch (t: Throwable) {
                CrashLogger.logNonFatal("MediaPlaybackGuard.onCallEnded", t)
            }
        }
        releaseRunnable = r
        handler.postDelayed(r, 2500L)
    }

    fun isInCall(): Boolean = inCall
}