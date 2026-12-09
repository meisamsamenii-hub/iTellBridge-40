package com.bridge.itell

import android.content.Context
import android.util.Log
import java.io.File

object CrashLogger {
    fun install(context: Context) {
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val dir = appCtx.getExternalFilesDir(null) ?: appCtx.filesDir
                val file = File(dir, "SamenCrash.txt")
                file.writeText("Thread: ${thread.name}\n${Log.getStackTraceString(throwable)}\n")
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}