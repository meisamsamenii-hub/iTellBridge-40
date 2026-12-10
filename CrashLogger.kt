package com.bridge.itell

import android.content.Context
import android.util.Log
import java.io.File

object CrashLogger {
    @Volatile var lastCallState: String = "IDLE"
    @Volatile var lastServiceState: String = "unknown"

    fun install(context: Context) {
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val dir = appCtx.getExternalFilesDir(null) ?: appCtx.filesDir
                val file = File(dir, "SamenCrash.txt")
                val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.getDefault()).format(java.util.Date())
                val sb = StringBuilder()
                sb.append("=== Samen Pro Crash ===\n")
                sb.append("time: $ts\n")
                sb.append("thread: ${thread.name}\n")
                sb.append("callState: $lastCallState\n")
                sb.append("serviceState: $lastServiceState\n")
                sb.append("component: ${throwable.javaClass.name}\n")
                sb.append("message: ${throwable.message}\n")
                sb.append("stack:\n${Log.getStackTraceString(throwable)}\n")
                file.writeText(sb.toString())
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun logNonFatal(tag: String, t: Throwable) {
        try {
            android.util.Log.e("SamenPro", "$tag: ${t.javaClass.simpleName}: ${t.message}", t)
        } catch (_: Throwable) {}
    }
}