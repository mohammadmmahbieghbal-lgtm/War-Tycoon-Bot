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
import kotlin.math.sqrt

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
            updateStatus("صفحه دریافت شد؛ دنبال مسیر سبز می‌گردم…")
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

        // Sample a coarse grid and ignore the extreme top/bottom HUD areas.
        val step = 4
        val width = image.width
        val height = image.height
        val startY = height / 10
        val endY = height * 9 / 10
        val columns = (width + step - 1) / step
        val rows = ((endY - startY) + step - 1) / step
        if (columns <= 0 || rows <= 0) return

        val mask = BooleanArray(columns * rows)
        for (gy in 0 until rows) {
            val y = startY + gy * step
            if (y >= endY) continue
            for (gx in 0 until columns) {
                val x = gx * step
                if (x >= width) continue
                val index = y * rowStride + x * pixelStride
                if (index + 2 >= data.size) continue
                val red = data[index].toInt() and 0xFF
                val green = data[index + 1].toInt() and 0xFF
                val blue = data[index + 2].toInt() and 0xFF
                mask[gy * columns + gx] =
                    green > 105 && green > red * 1.35 && green > blue * 1.20 && red < 150
            }
        }

        // Keep the largest connected green region instead of averaging unrelated green UI pixels.
        val visited = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var bestCount = 0
        var bestSumX = 0L
        var bestSumY = 0L

        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var componentCount = 0
            var componentSumX = 0L
            var componentSumY = 0L

            while (head < tail) {
                val current = queue[head++]
                val gx = current % columns
                val gy = current / columns
                componentCount++
                componentSumX += (gx * step + step / 2).coerceAtMost(width - 1)
                componentSumY += (startY + gy * step + step / 2).coerceAtMost(height - 1)

                for (oy in -1..1) {
                    for (ox in -1..1) {
                        if (ox == 0 && oy == 0) continue
                        val nx = gx + ox
                        val ny = gy + oy
                        if (nx !in 0 until columns || ny !in 0 until rows) continue
                        val next = ny * columns + nx
                        if (mask[next] && !visited[next]) {
                            visited[next] = true
                            queue[tail++] = next
                        }
                    }
                }
            }

            if (componentCount > bestCount) {
                bestCount = componentCount
                bestSumX = componentSumX
                bestSumY = componentSumY
            }
        }

        if (bestCount < 8) {
            updateStatus("مسیر سبز واضحی پیدا نشد. زاویه دید یا روشنایی صفحه را تغییر دهید.")
            return
        }

        val targetX = (bestSumX / bestCount).toInt()
        val targetY = (bestSumY / bestCount).toInt()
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
            "نشانه سبز نزدیک مرکز صفحه است"
        } else {
            "نشانه سبز: $vertical، $horizontal"
        }
        val confidence = when {
            bestCount >= 80 -> "زیاد"
            bestCount >= 25 -> "متوسط"
            else -> "کم"
        }
        val distance = sqrt((dx.toDouble() * dx) + (dy.toDouble() * dy)).toInt()
        updateStatus("$direction\nوضوح تشخیص: $confidence • $bestCount نمونه\nفاصله از مرکز: $distance پیکسل")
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
