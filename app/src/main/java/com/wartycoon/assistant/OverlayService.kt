package com.wartycoon.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class OverlayService : Service() {
    companion object {
        const val ACTION_START = "com.wartycoon.assistant.START"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "war_tycoon_helper"
        private const val NOTIFICATION_ID = 72
    }

    private var windowManager: WindowManager? = null
    private var panel: LinearLayout? = null
    private var statusView: TextView? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var screenWidth = 0
    private var screenHeight = 0
    private var lastUpdate = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            startForeground(NOTIFICATION_ID, buildNotification())
            showOverlay()
            beginCapture(intent)
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "War Tycoon Assistant", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("War Tycoon Assistant")
                .setContentText("تحلیل بصری صفحه فعال است")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("War Tycoon Assistant")
                .setContentText("تحلیل بصری صفحه فعال است")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .build()
        }
    }

    private fun showOverlay() {
        if (panel != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 14, 18, 14)
            setBackgroundColor(0xEE17212B.toInt())
        }
        statusView = TextView(this).apply {
            text = "WAR TYCOON • تحلیل مسیر\nدر حال آماده‌سازی…"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
        }
        val close = Button(this).apply {
            text = "بستن راهنما"
            setOnClickListener { stopSelf() }
        }
        content.addView(statusView)
        content.addView(close)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 20
            y = 120
        }
        panel = content
        windowManager?.addView(content, params)
    }

    private fun beginCapture(intent: Intent) {
        try {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            @Suppress("DEPRECATION")
            val resultData = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                intent.getParcelableExtra(EXTRA_RESULT_DATA)
            }
            if (resultData == null) {
                updateStatus("داده ضبط صفحه دریافت نشد.")
                stopSelf()
                return
            }
            val metrics = resources.displayMetrics
            screenWidth = metrics.widthPixels
            screenHeight = metrics.heightPixels
            val density = metrics.densityDpi

            worker = HandlerThread("WarTycoonScreenAnalyzer").also { it.start() }
            workerHandler = Handler(worker!!.looper)
            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
            imageReader?.setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    analyzeImage(image)
                } finally {
                    image.close()
                }
            }, workerHandler)

            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            }, workerHandler)
            virtualDisplay = projection?.createVirtualDisplay(
                "WarTycoonCapture",
                screenWidth,
                screenHeight,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface,
                null,
                workerHandler
            )
            updateStatus("صفحه دریافت شد؛ دنبال نشانه‌های سبز می‌گردم…")
        } catch (e: Exception) {
            updateStatus("خطا در شروع تحلیل صفحه: " + (e.message ?: "نامشخص"))
            stopSelf()
        }
    }

    private fun analyzeImage(image: Image) {
        val now = System.currentTimeMillis()
        if (now - lastUpdate < 650) return
        lastUpdate = now
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val data = ByteArray(buffer.remaining())
        buffer.get(data)

        var sumX = 0L
        var sumY = 0L
        var count = 0
        val step = 4
        val width = image.width
        val height = image.height
        var y = height / 8
        while (y < height * 7 / 8) {
            var x = 0
            while (x < width) {
                val index = y * rowStride + x * pixelStride
                if (index + 2 < data.size) {
                    val red = data[index].toInt() and 0xFF
                    val green = data[index + 1].toInt() and 0xFF
                    val blue = data[index + 2].toInt() and 0xFF
                    if (green > 105 && green > red * 1.35 && green > blue * 1.20 && red < 150) {
                        sumX += x
                        sumY += y
                        count++
                    }
                }
                x += step
            }
            y += step
        }

        if (count < 8) {
            updateStatus("نشانه سبز واضحی پیدا نشد. زاویه دید بازی را تغییر دهید.")
            return
        }
        val targetX = (sumX / count).toInt()
        val targetY = (sumY / count).toInt()
        val dx = targetX - width / 2
        val dy = targetY - height / 2
        val horizontal = when {
            dx < -width / 12 -> "چپ"
            dx > width / 12 -> "راست"
            else -> "وسط"
        }
        val vertical = when {
            dy < -height / 12 -> "بالا"
            dy > height / 12 -> "پایین"
            else -> "هم‌سطح"
        }
        val direction = if (horizontal == "وسط" && vertical == "هم‌سطح") {
            "نشانه نزدیک مرکز صفحه است"
        } else {
            "نشانه سبز: $vertical، $horizontal"
        }
        updateStatus("$direction\nقدرت نشانه: $count نمونه")
    }

    private fun updateStatus(message: String) {
        statusView?.post { statusView?.text = "WAR TYCOON • راهنمای مسیر\n$message" }
    }

    override fun onDestroy() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        worker?.quitSafely()
        panel?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        panel = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}