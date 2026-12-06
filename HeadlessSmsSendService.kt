package com.bridge.itell

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import org.json.JSONObject

/**
 * Allows quick-reply SMS from system phone/notification UI to route directly through Host SIM (J2)
 */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
                val extras = intent.extras
                val message = extras?.getString(Intent.EXTRA_TEXT) ?: ""
                val recipient = intent.data?.schemeSpecificPart ?: ""
                if (recipient.isNotBlank() && message.isNotBlank()) {
                    val cmd = JSONObject()
                        .put("type", "CMD_SEND_SMS")
                        .put("to", recipient)
                        .put("body", message)
                        .toString()
                    ClientBridgeService.sendEncrypted(cmd)
                    NativeSmsMirror.mirrorOutgoingSmsToSystem(this, recipient, message, System.currentTimeMillis())
                }
            }
        } catch (_: Exception) {}
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
