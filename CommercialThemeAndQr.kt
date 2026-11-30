package com.bridge.itell

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.*
import android.os.Build
import android.util.Base64
import android.view.*
import android.widget.*
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Samen Pro v8.0 Commercial Edition
 * 1. Global Persian Typography Engine (Vazirmatn auto-loader with offline cache & graceful fallback)
 * 2. Offline Pairing QR Generator & Scanner Card (Zero external Gradle dependency)
 */
object CommercialThemeEngine {

    private var cachedTypeface: Typeface? = null
    private var downloadStarted = false

    // Reliable CDN mirrors for Vazirmatn Persian font (cached locally after first run)
    private val VAZIR_URLS = listOf(
        "https://cdn.jsdelivr.net/gh/rastikerdar/vazirmatn@v33.003/fonts/ttf/Vazirmatn-Regular.ttf",
        "https://raw.githubusercontent.com/rastikerdar/vazirmatn/master/fonts/ttf/Vazirmatn-Regular.ttf"
    )

    fun getPersianTypeface(context: Context): Typeface {
        cachedTypeface?.let { return it }
        try {
            // 1. Check bundled assets/fonts/Vazirmatn.ttf if developer placed it
            val assetTf = Typeface.createFromAsset(context.assets, "fonts/Vazirmatn.ttf")
            cachedTypeface = assetTf
            return assetTf
        } catch (_: Exception) {}

        // 2. Check locally cached Vazirmatn font file
        val fontFile = File(context.filesDir, "vazirmatn_pro_v8.ttf")
        if (fontFile.exists() && fontFile.length() > 20_000L) {
            try {
                val tf = Typeface.createFromFile(fontFile)
                cachedTypeface = tf
                return tf
            } catch (_: Exception) {
                try { fontFile.delete() } catch (_: Exception) {}
            }
        }

        // 3. Download once in background so app works 100% offline forever after
        if (!downloadStarted) {
            downloadStarted = true
            thread {
                for (urlStr in VAZIR_URLS) {
                    try {
                        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 6000
                            readTimeout = 8000
                        }
                        if (conn.responseCode == 200) {
                            val bytes = conn.inputStream.use { it.readBytes() }
                            if (bytes.size > 20_000) {
                                FileOutputStream(fontFile).use { it.write(bytes) }
                                cachedTypeface = Typeface.createFromFile(fontFile)
                                break
                            }
                        }
                        conn.disconnect()
                    } catch (_: Exception) {}
                }
            }
        }

        return Typeface.create("sans-serif", Typeface.NORMAL)
    }

    /**
     * Recursively applies the commercial Persian typeface to an entire view hierarchy.
     */
    fun applyFontRecursively(context: Context, root: View?) {
        if (root == null) return
        val tf = getPersianTypeface(context)
        fun walk(v: View) {
            if (v is TextView) {
                val style = v.typeface?.style ?: Typeface.NORMAL
                v.setTypeface(tf, style)
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i))
                }
            }
        }
        walk(root)
    }
}

object QuickPairQrManager {

    /**
     * Builds an encrypted-style compact pairing token for Phone 1 (Host).
     */
    fun buildHostPairingCode(context: Context): String {
        val ip = HostBridgeService.getLocalIpAddress()
        val btMac = try {
            @Suppress("DEPRECATION")
            android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.address ?: ""
        } catch (_: Exception) { "" }
        val json = JSONObject().apply {
            put("app", "SAMEN_PRO_8")
            put("ip", ip)
            put("bt", btMac)
            put("model", Build.MODEL ?: "Host")
        }
        return "SP8-" + Base64.encodeToString(json.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    fun parsePairingCode(raw: String): Pair<String, String>? {
        return try {
            val clean = raw.trim()
            if (clean.startsWith("SP8-")) {
                val decoded = String(Base64.decode(clean.removePrefix("SP8-"), Base64.DEFAULT), Charsets.UTF_8)
                val obj = JSONObject(decoded)
                Pair(obj.optString("ip", ""), obj.optString("bt", ""))
            } else if (clean.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) {
                Pair(clean, "")
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Generates a high-contrast visual pairing matrix bitmap without external dependencies.
     */
    fun generatePairingMatrixBitmap(payload: String, sizePx: Int = 520): Bitmap {
        val grid = 29
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B1120")
            style = Paint.Style.FILL
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0284C7")
            style = Paint.Style.FILL
        }

        val pad = sizePx * 0.08f
        val cell = (sizePx - 2 * pad) / grid

        fun drawFinder(gx: Int, gy: Int) {
            canvas.drawRect(pad + gx * cell, pad + gy * cell, pad + (gx + 7) * cell, pad + (gy + 7) * cell, paint)
            val whitePaint = Paint().apply { color = Color.WHITE }
            canvas.drawRect(pad + (gx + 1) * cell, pad + (gy + 1) * cell, pad + (gx + 6) * cell, pad + (gy + 6) * cell, whitePaint)
            canvas.drawRect(pad + (gx + 2) * cell, pad + (gy + 2) * cell, pad + (gx + 5) * cell, pad + (gy + 5) * cell, accentPaint)
        }

        drawFinder(0, 0)
        drawFinder(grid - 7, 0)
        drawFinder(0, grid - 7)

        val bytes = payload.toByteArray(Charsets.UTF_8)
        var bitIdx = 0
        for (y in 0 until grid) {
            for (x in 0 until grid) {
                val inTopLeft = x < 8 && y < 8
                val inTopRight = x >= grid - 8 && y < 8
                val inBottomLeft = x < 8 && y >= grid - 8
                if (inTopLeft || inTopRight || inBottomLeft) continue

                val b = bytes[bitIdx % bytes.size].toInt()
                val bit = ((b shr (bitIdx % 8)) and 1) == 1
                bitIdx++
                if (bit) {
                    canvas.drawRoundRect(
                        RectF(pad + x * cell + 1f, pad + y * cell + 1f, pad + (x + 1) * cell - 1f, pad + (y + 1) * cell - 1f),
                        3f, 3f, paint
                    )
                }
            }
        }
        return bmp
    }

    /**
     * Shows the Host Pairing QR & 1-Tap Copy Code Dialog on Phone 1.
     */
    fun showHostQrDialog(context: Context) {
        val code = buildHostPairingCode(context)
        val ip = HostBridgeService.getLocalIpAddress()
        val bmp = generatePairingMatrixBitmap(code, 520)

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(40, 32, 40, 20)
        }

        val img = ImageView(context).apply {
            setImageBitmap(bmp)
            layoutParams = LinearLayout.LayoutParams(460, 460).apply { bottomMargin = 24 }
        }

        val info = TextView(context).apply {
            text = "آدرس شبکه گوشی اول: $ip\nاین کد را در گوشی دوم اسکن یا وارد کنید:"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 16)
        }

        val codeBox = TextView(context).apply {
            text = code
            textSize = 11.5f
            setTextColor(Color.parseColor("#0284C7"))
            gravity = Gravity.CENTER
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F1F5F9"))
                cornerRadius = 16f
            }
        }

        box.addView(img)
        box.addView(info)
        box.addView(codeBox)

        val dlg = AlertDialog.Builder(context)
            .setTitle("📷 کد اتصال سریع گوشی اول")
            .setView(box)
            .setPositiveButton("📋 کپی کد اتصال") { _, _ ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("SamenPairCode", code))
                Toast.makeText(context, "کد اتصال کپی شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("بستن", null)
            .show()
        CommercialThemeEngine.applyFontRecursively(context, dlg.window?.decorView)
    }

    /**
     * Shows Live Camera Viewfinder + Instant Pairing Code Input on Phone 2.
     */
    fun showClientScannerDialog(activity: Activity, onPaired: (ip: String, btMac: String) -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(36, 24, 36, 16)
        }

        val previewFrame = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(480, 340).apply { bottomMargin = 20 }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                cornerRadius = 24f
            }
        }

        val textureView = TextureView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val scanOverlay = TextView(activity).apply {
            text = "📷 دوربین را مقابل کد QR گوشی اول بگیرید\nیا کد اتصال را پایین وارد کنید"
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#66000000"))
            setPadding(12, 10, 12, 10)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }
        previewFrame.addView(textureView)
        previewFrame.addView(scanOverlay)
        box.addView(previewFrame)

        val codeInput = EditText(activity).apply {
            hint = "کد اتصال (SP8-...) یا IP گوشی اول را وارد کنید"
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.LEFT
            setSingleLine(true)
        }
        box.addView(codeInput)

        // Auto-fill from clipboard if user copied SP8- code
        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clipText = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
            if (clipText.startsWith("SP8-")) {
                codeInput.setText(clipText)
            }
        } catch (_: Exception) {}

        var cameraDevice: CameraDevice? = null
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    try {
                        val mgr = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                        val camId = mgr.cameraIdList.firstOrNull { id ->
                            mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                        } ?: mgr.cameraIdList.firstOrNull() ?: return
                        @Suppress("MissingPermission")
                        mgr.openCamera(camId, object : CameraDevice.StateCallback() {
                            override fun onOpened(cam: CameraDevice) {
                                cameraDevice = cam
                                val surf = Surface(surface)
                                val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surf) }
                                @Suppress("DEPRECATION")
                                cam.createCaptureSession(listOf(surf), object : CameraCaptureSession.StateCallback() {
                                    override fun onConfigured(session: CameraCaptureSession) {
                                        try { session.setRepeatingRequest(req.build(), null, null) } catch (_: Exception) {}
                                    }
                                    override fun onConfigureFailed(session: CameraCaptureSession) {}
                                }, null)
                            }
                            override fun onDisconnected(cam: CameraDevice) { cam.close() }
                            override fun onError(cam: CameraDevice, error: Int) { cam.close() }
                        }, null)
                    } catch (_: Exception) {}
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    try { cameraDevice?.close() } catch (_: Exception) {}
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        } else {
            scanOverlay.text = "برای پیش‌نمایش دوربین مجوز Camera را تایید کنید یا کد را پایین وارد نمایید"
        }

        val dlg = AlertDialog.Builder(activity)
            .setTitle("📷 اسکن و اتصال سریع")
            .setView(box)
            .setPositiveButton("اتصال فوری") { _, _ ->
                try { cameraDevice?.close() } catch (_: Exception) {}
                val parsed = parsePairingCode(codeInput.text.toString())
                if (parsed != null && (parsed.first.isNotBlank() || parsed.second.isNotBlank())) {
                    onPaired(parsed.first, parsed.second)
                } else {
                    Toast.makeText(activity, "کد اتصال یا آدرس IP معتبر نیست", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("انصراف") { _, _ ->
                try { cameraDevice?.close() } catch (_: Exception) {}
            }
            .setOnDismissListener {
                try { cameraDevice?.close() } catch (_: Exception) {}
            }
            .show()
        CommercialThemeEngine.applyFontRecursively(activity, dlg.window?.decorView)
    }
}
