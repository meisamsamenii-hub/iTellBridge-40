package com.bridge.itell

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class UssdAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instance: UssdAccessibilityService? = null

        @Volatile
        private var lastTextSent: String = ""

        @Volatile
        private var lastSentTimeMs: Long = 0L

        fun isConnected(): Boolean = instance != null

        fun replyToUssd(replyText: String): Boolean {
            val svc = instance ?: return false
            return svc.performUssdReply(replyText)
        }

        fun cancelUssd(): Boolean {
            val svc = instance ?: return false
            return svc.performUssdDismiss()
        }

        fun toggleMobileDataViaQuickSettings(onResult: (Boolean) -> Unit): Boolean {
            val svc = instance ?: return false
            return svc.performQuickSettingsDataToggle(onResult)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()?.lowercase() ?: ""
        val cls = event.className?.toString()?.lowercase() ?: ""

        val isPhonePkg = pkg.contains("phone") || pkg.contains("telecom") || pkg.contains("incall")
        val isDialog = cls.contains("alertdialog") || cls.contains("dialog") || cls.contains("ussd") || cls.contains("progress")
        if (!isPhonePkg && !isDialog) return

        val root = rootInActiveWindow ?: event.source ?: return
        val texts = mutableListOf<String>()
        var hasEditText = false
        var hasSendOrOkBtn = false

        fun traverse(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val nodeCls = node.className?.toString()?.lowercase() ?: ""
            if (nodeCls.contains("edittext")) {
                hasEditText = true
            }
            if (nodeCls.contains("button")) {
                val btnTxt = node.text?.toString()?.trim()?.lowercase() ?: ""
                if (btnTxt in setOf("ok", "send", "cancel", "dismiss", "تایید", "تأیید", "ارسال", "لغو", "بستن", "باشه")) {
                    hasSendOrOkBtn = true
                }
            } else {
                val t = node.text?.toString()?.trim()
                if (!t.isNullOrBlank() && t.length > 1) {
                    if (!texts.contains(t)) texts.add(t)
                }
            }
            for (i in 0 until node.childCount) {
                traverse(node.getChild(i))
            }
        }

        try {
            traverse(root)
        } catch (_: Exception) {
            return
        }

        if (!hasSendOrOkBtn && !hasEditText) return
        val combined = texts.joinToString("\n").trim()
        if (combined.isBlank()) return
        val lower = combined.lowercase()
        if (lower.contains("ussd code running") || lower.contains("در حال اجرا") || lower.contains("please wait")) {
            return
        }

        val now = System.currentTimeMillis()
        if (combined == lastTextSent && (now - lastSentTimeMs) < 3500L) return
        lastTextSent = combined
        lastSentTimeMs = now

        HostBridgeService.sendUssdResponseToClients(combined, hasEditText)
    }

    private fun performUssdReply(replyText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        var editNode: AccessibilityNodeInfo? = null
        var sendNode: AccessibilityNodeInfo? = null

        fun findNodes(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val cls = node.className?.toString()?.lowercase() ?: ""
            if (cls.contains("edittext") && editNode == null) {
                editNode = node
            }
            if (cls.contains("button")) {
                val txt = node.text?.toString()?.trim()?.lowercase() ?: ""
                if (txt.contains("send") || txt.contains("ok") || txt.contains("ارسال") || txt.contains("تایید") || txt.contains("تأیید")) {
                    sendNode = node
                }
            }
            for (i in 0 until node.childCount) {
                findNodes(node.getChild(i))
            }
        }

        return try {
            findNodes(root)
            val ed = editNode ?: return false
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, replyText)
            }
            ed.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            sendNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun performUssdDismiss(): Boolean {
        val root = rootInActiveWindow ?: return false
        var dismissNode: AccessibilityNodeInfo? = null

        fun findDismiss(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val cls = node.className?.toString()?.lowercase() ?: ""
            if (cls.contains("button")) {
                val txt = node.text?.toString()?.trim()?.lowercase() ?: ""
                if (txt.contains("cancel") || txt.contains("ok") || txt.contains("dismiss") || txt.contains("لغو") || txt.contains("تایید") || txt.contains("تأیید") || txt.contains("بستن") || txt.contains("باشه")) {
                    dismissNode = node
                }
            }
            for (i in 0 until node.childCount) {
                findDismiss(node.getChild(i))
            }
        }

        return try {
            findDismiss(root)
            dismissNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun performQuickSettingsDataToggle(onResult: (Boolean) -> Unit): Boolean {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        try {
            // باز کردن پنل تنظیمات سریع (Quick Settings)
            val expanded = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            if (!expanded) {
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            }

            fun searchAndClickDataTile(attempt: Int) {
                val root = rootInActiveWindow
                var clicked = false
                if (root != null) {
                    val keywords = listOf(
                        "mobile data", "cellular data", "data",
                        "داده تلفن همراه", "داده همراه", "اینترنت همراه", "داده"
                    )
                    fun walk(node: AccessibilityNodeInfo?) {
                        if (node == null || clicked) return
                        val desc = node.contentDescription?.toString()?.trim()?.lowercase() ?: ""
                        val txt = node.text?.toString()?.trim()?.lowercase() ?: ""
                        val combined = "$desc $txt"
                        val matched = keywords.any { kw -> combined.contains(kw) }
                        if (matched && !combined.contains("roaming") && !combined.contains("رومینگ") && !combined.contains("saver")) {
                            var target: AccessibilityNodeInfo? = node
                            while (target != null && !target.isClickable) {
                                target = target.parent
                            }
                            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                clicked = true
                                return
                            }
                        }
                        for (i in 0 until node.childCount) {
                            walk(node?.getChild(i))
                        }
                    }
                    try {
                        walk(root)
                    } catch (_: Exception) {}
                }

                if (clicked) {
                    // بستن پنل نوتیفیکیشن بعد از کلیک (و تایید دیالوگ احتمالی خاموش کردن دیتا در سامسونگ قدیمی)
                    handler.postDelayed({
                        try {
                            val dlgRoot = rootInActiveWindow
                            if (dlgRoot != null) {
                                fun confirmDialog(n: AccessibilityNodeInfo?) {
                                    if (n == null) return
                                    val c = n.className?.toString()?.lowercase() ?: ""
                                    if (c.contains("button")) {
                                        val t = n.text?.toString()?.trim()?.lowercase() ?: ""
                                        if (t in setOf("ok", "turn off", "disable", "تایید", "تأیید", "خاموش کردن", "بله")) {
                                            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                                        }
                                    }
                                    for (i in 0 until n.childCount) confirmDialog(n?.getChild(i))
                                }
                                confirmDialog(dlgRoot)
                            }
                        } catch (_: Exception) {}
                        handler.postDelayed({
                            try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (_: Exception) {}
                            try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (_: Exception) {}
                            onResult(true)
                        }, 350L)
                    }, 450L)
                } else if (attempt < 3) {
                    // در اندروید ۵ و ۶ اگر فقط نوار اعلان باز شده باشد، دوباره اکشن را صدا می‌زنیم تا Quick Settings باز شود
                    if (attempt == 1) {
                        try { performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) } catch (_: Exception) {}
                    }
                    handler.postDelayed({ searchAndClickDataTile(attempt + 1) }, 450L)
                } else {
                    try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (_: Exception) {}
                    onResult(false)
                }
            }

            handler.postDelayed({ searchAndClickDataTile(0) }, 800L)
            return true
        } catch (_: Exception) {
            return false
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}
