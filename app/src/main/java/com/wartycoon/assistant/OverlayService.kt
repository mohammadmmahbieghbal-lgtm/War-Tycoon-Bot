package com.wartycoon.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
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
    private var autoButton: Button? = null
    private var autoDriveEnabled = false
    private var hasUsableRoute = false
    private var latestRouteOffsetRatio = 0f
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var screenWidth = 0
    private var screenHeight = 0
    private var lastUpdate = 0L
    private var smoothedTargetOffset = 0f
    private var hasSmoothedTarget = false
    private var routeMissingFrames = 0
    private var autoPausedForObstacle = false
    private var obstacleClearFrames = 0
    private var destinationX = -1
    private var destinationY = -1
    private var destinationStableFrames = 0
    private var obstacleFrames = 0
    private var previousRouteCandidateX = -1
    private var stableRouteFrames = 0
    private var previousControlError = 0f
    private var filteredSteeringCommand = 0f
    private var hasPreviousControlError = false
    private val connectionHandler = Handler(android.os.Looper.getMainLooper())
    private var connectionAttempts = 0
    private var waitingForAccessibility = false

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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showOverlay() {
        if (panel != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.rgb(12, 25, 39))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(49, 91, 105))
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val liveDot = TextView(this).apply {
            text = "●"
            textSize = 15f
            setTextColor(Color.rgb(62, 225, 158))
        }
        val heading = TextView(this).apply {
            text = "  WAR TYCOON"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        val dragHint = TextView(this).apply {
            text = "  ⠿"
            textSize = 18f
            setTextColor(Color.rgb(125, 151, 174))
        }
        header.addView(liveDot)
        header.addView(heading)
        header.addView(dragHint)
        card.addView(header)

        val divider = android.view.View(this).apply {
            setBackgroundColor(Color.rgb(43, 66, 83))
        }
        val dividerParams = LinearLayout.LayoutParams(-1, dp(1))
        dividerParams.topMargin = dp(9)
        dividerParams.bottomMargin = dp(9)
        card.addView(divider, dividerParams)

        statusView = TextView(this).apply {
            text = "در حال آماده‌سازی راهنما…"
            textSize = 13f
            setTextColor(Color.rgb(215, 230, 240))
            setPadding(dp(2), dp(3), dp(2), dp(7))
            minWidth = dp(190)
        }
        card.addView(statusView)

        val walkTest = Button(this).apply {
            text = "تست حرکت رو به جلو (۱ ثانیه)"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.rgb(5, 28, 25))
            background = GradientDrawable().apply {
                setColor(Color.rgb(61, 220, 157))
                cornerRadius = dp(11).toFloat()
            }
            setOnClickListener {
                val controller = JoystickAccessibilityService.instance
                if (controller == null) {
                    showAccessibilityConnectionHelp()
                } else {
                    val accepted = controller.walkForwardForTest()
                    updateStatus(if (accepted) {
                        "حرکت آزمایشی ارسال شد؛ اگر کاراکتر حرکت نکرد، محل جوی‌استیک را با تصویر بازی تنظیم می‌کنیم."
                    } else {
                        "گوشی حرکت آزمایشی را نپذیرفت؛ دوباره تلاش کن."
                    })
                }
            }
        }
        val walkParams = LinearLayout.LayoutParams(-1, dp(42))
        walkParams.bottomMargin = dp(8)
        card.addView(walkTest, walkParams)

        autoButton = Button(this).apply {
            text = "▶  شروع حرکت خودکار"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(31, 112, 91))
                cornerRadius = dp(11).toFloat()
            }
            setOnClickListener { toggleAutoDrive() }
        }
        val autoParams = LinearLayout.LayoutParams(-1, dp(42))
        autoParams.bottomMargin = dp(8)
        card.addView(autoButton, autoParams)

        val close = Button(this).apply {
            text = "توقف راهنما"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(31, 53, 69))
                cornerRadius = dp(11).toFloat()
            }
            setOnClickListener { stopSelf() }
        }
        card.addView(close, LinearLayout.LayoutParams(-1, dp(40)))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(110)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX - (event.rawX - downX).toInt()
                    params.y = startY + (event.rawY - downY).toInt()
                    try { windowManager?.updateViewLayout(card, params) } catch (_: Exception) {}
                    true
                }
                else -> true
            }
        }

        panel = card
        windowManager?.addView(card, params)
    }

    private fun isJoystickAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = ComponentName(this, JoystickAccessibilityService::class.java)
        return enabled.split(':').any { flattened ->
            val component = ComponentName.unflattenFromString(flattened)
            component?.packageName == expected.packageName &&
                component.className == expected.className
        }
    }

    private fun accessibilityDiagnostic(): String {
        val prefs = getSharedPreferences("service_diagnostics", Context.MODE_PRIVATE)
        val state = prefs.getString("last_state", "NO_CALLBACK") ?: "NO_CALLBACK"
        val time = prefs.getLong("last_state_time", 0L)
        val age = if (time > 0L) ((System.currentTimeMillis() - time) / 1000L).coerceAtLeast(0L) else -1L
        return if (age >= 0L) "وضعیت آخر سرویس: $state (حدود $age ثانیه قبل)" else "هنوز هیچ اتصال ثبت‌شده‌ای از سرویس دریافت نشده است."
    }

    private fun showAccessibilityConnectionHelp() {
        if (!isJoystickAccessibilityEnabled()) {
            updateStatus("سرویس دسترس‌پذیری خاموش است؛ آن را در تنظیمات فعال کن.")
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        } else {
            updateStatus("دسترسی روشن است، اما اتصال سرویس در دسترس نیست.\n${accessibilityDiagnostic()}\nسرویس را در تنظیمات یک‌بار خاموش و روشن کن.")
        }
    }

    private fun toggleAutoDrive() {
        if (autoDriveEnabled || waitingForAccessibility) {
            autoDriveEnabled = false
            waitingForAccessibility = false
            connectionHandler.removeCallbacksAndMessages(null)
            JoystickAccessibilityService.instance?.stopAutoSteering()
            updateAutoButton()
            updateStatus("حرکت خودکار متوقف شد.")
            return
        }
        if (!hasUsableRoute) {
            updateStatus("ابتدا خط سبز مأموریت را واضح در صفحه ببین تا مسیر تأیید شود.")
            return
        }
        val controller = JoystickAccessibilityService.instance
        if (controller == null) {
            if (!isJoystickAccessibilityEnabled()) {
                showAccessibilityConnectionHelp()
            } else {
                waitForAccessibilityConnection()
            }
            return
        }
        startAutoDriveWith(controller)
    }

    private fun startAutoDriveWith(controller: JoystickAccessibilityService) {
        autoPausedForObstacle = false
        obstacleClearFrames = 0
        val started = controller.startAutoSteering(latestRouteOffsetRatio)
        autoDriveEnabled = started
        updateAutoButton()
        updateStatus(
            if (started) "اتصال جوی‌استیک برقرار شد؛ حرکت خودکار فعال است."
            else "سرویس وصل است اما اندروید فرمان لمس را نپذیرفت. بازی را در پیش‌زمینه بیاور و دوباره شروع کن."
        )
    }

    private fun waitForAccessibilityConnection() {
        waitingForAccessibility = true
        connectionAttempts = 0
        updateAutoButton()
        updateStatus("دسترسی فعال است؛ در حال برقراری اتصال سرویس کنترل…")
        val retry = object : Runnable {
            override fun run() {
                if (!waitingForAccessibility) return
                val controller = JoystickAccessibilityService.instance
                if (controller != null) {
                    waitingForAccessibility = false
                    if (hasUsableRoute) startAutoDriveWith(controller)
                    else {
                        updateAutoButton()
                        updateStatus("سرویس متصل شد؛ خط سبز را در صفحه واضح کن و دوباره شروع را بزن.")
                    }
                    return
                }
                connectionAttempts++
                if (connectionAttempts >= 20) {
                    waitingForAccessibility = false
                    updateAutoButton()
                    updateStatus("اتصال سرویس برقرار نشد.\n${accessibilityDiagnostic()}\nدر تنظیمات دسترس‌پذیری سرویس را خاموش و روشن کن.")
                    return
                }
                connectionHandler.postDelayed(this, 500)
            }
        }
        connectionHandler.postDelayed(retry, 500)
    }

    private fun updateAutoButton() {
        autoButton?.post {
            autoButton?.text = when {
                waitingForAccessibility -> "…  در حال اتصال سرویس"
                !autoDriveEnabled -> "▶  شروع حرکت خودکار"
                autoPausedForObstacle -> "⏸  توقف موقت؛ بررسی مسیر"
                else -> "■  توقف حرکت خودکار"
            }
        }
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
        if (now - lastUpdate < 500) return
        lastUpdate = now

        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val data = ByteArray(buffer.remaining())
        buffer.get(data)

        // Analyze a coarse grid while ignoring the extreme HUD areas.
        val step = 4
        val width = image.width
        val height = image.height
        val startY = height / 10
        val endY = height * 9 / 10
        val columns = (width + step - 1) / step
        val rows = ((endY - startY) + step - 1) / step
        if (columns <= 0 || rows <= 0) return

        // Detect a closed red barrier by its shape, not by isolated red pixels.
        // This reduces false positives from HUD accents and scenery.
        var redGatePixels = 0
        var corridorPixels = 0
        var barrierRows = 0
        var previousBarrierRow = false
        var horizontalEdgeRows = 0
        var previousRowLuma = -1
        for (sy in (height * 32 / 100) until (height * 76 / 100) step 8) {
            var lumaSum = 0L
            var samples = 0
            var redInRow = 0
            for (sx in (width * 34 / 100) until (width * 66 / 100) step 8) {
                val pixelIndex = sy * rowStride + sx * pixelStride
                if (pixelIndex + 2 >= data.size) continue
                val r = data[pixelIndex].toInt() and 0xFF
                val g = data[pixelIndex + 1].toInt() and 0xFF
                val b = data[pixelIndex + 2].toInt() and 0xFF
                corridorPixels++
                if (r > 135 && r > g * 1.55 && r > b * 1.40) {
                    redGatePixels++
                    redInRow++
                }
                lumaSum += (r * 3 + g * 6 + b).toLong()
                samples++
            }
            val barrierRow = samples >= 3 && redInRow.toFloat() / samples >= 0.55f
            if (barrierRow && previousBarrierRow) barrierRows++
            previousBarrierRow = barrierRow
            if (samples > 0) {
                val rowLuma = (lumaSum / samples).toInt()
                if (previousRowLuma >= 0 && abs(rowLuma - previousRowLuma) > 34) horizontalEdgeRows++
                previousRowLuma = rowLuma
            }
        }
        val redRatio = if (corridorPixels > 0) redGatePixels.toFloat() / corridorPixels else 0f
        val possibleClosedGate = barrierRows >= 1 && redRatio > 0.18f
        val possibleStairs = horizontalEdgeRows >= 3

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

        // Find compact, approximately circular green components as destination markers.
        val markerVisited = BooleanArray(mask.size)
        val markerQueue = IntArray(mask.size)
        var markerX = -1
        var markerY = -1
        var markerScore = Float.NEGATIVE_INFINITY
        for (start in mask.indices) {
            if (!mask[start] || markerVisited[start]) continue
            var head = 0
            var tail = 0
            markerQueue[tail++] = start
            markerVisited[start] = true
            var count = 0
            var minX = columns
            var maxX = -1
            var minY = rows
            var maxY = -1
            var sumX = 0L
            var sumY = 0L
            while (head < tail) {
                val current = markerQueue[head++]
                val gx = current % columns
                val gy = current / columns
                count++
                minX = minOf(minX, gx)
                maxX = maxOf(maxX, gx)
                minY = minOf(minY, gy)
                maxY = maxOf(maxY, gy)
                sumX += gx
                sumY += gy
                for (oy in -1..1) for (ox in -1..1) {
                    if (ox == 0 && oy == 0) continue
                    val nx = gx + ox
                    val ny = gy + oy
                    if (nx !in 0 until columns || ny !in 0 until rows) continue
                    val next = ny * columns + nx
                    if (mask[next] && !markerVisited[next]) {
                        markerVisited[next] = true
                        markerQueue[tail++] = next
                    }
                }
            }
            val boxW = maxX - minX + 1
            val boxH = maxY - minY + 1
            if (count < 18 || boxW < 6 || boxH < 6) continue
            val ratio = boxW.toFloat() / boxH.toFloat()
            val fill = count.toFloat() / (boxW * boxH).toFloat()
            if (ratio !in 0.65f..1.45f || maxOf(boxW, boxH) > (columns * 0.24f).toInt()) continue
            if (fill !in 0.12f..0.92f) continue
            val score = (1f - abs(1f - ratio)) * 0.65f + fill * 0.35f
            if (score > markerScore) {
                markerScore = score
                markerX = (((sumX / count) * step) + step / 2).toInt().coerceIn(0, width - 1)
                markerY = (startY + ((sumY / count) * step) + step / 2).toInt().coerceIn(0, height - 1)
            }
        }
        if (markerX >= 0 && markerY >= 0) {
            val closeToPrevious = destinationX >= 0 &&
                abs(markerX - destinationX) < width * 0.08f &&
                abs(markerY - destinationY) < height * 0.10f
            destinationStableFrames = if (closeToPrevious) destinationStableFrames + 1 else 1
            destinationX = markerX
            destinationY = markerY
        } else {
            destinationStableFrames = 0
            destinationX = -1
            destinationY = -1
        }

        // Track the largest connected green component across three vertical bands.
        val visited = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var bestCount = 0
        var bestMaxGy = -1
        var bestScore = Float.NEGATIVE_INFINITY
        var bestSumX = 0L
        var bestSumY = 0L
        var bestBandX = LongArray(3)
        var bestBandCount = IntArray(3)

        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var componentCount = 0
            var componentMaxGy = -1
            var componentSumX = 0L
            var componentSumY = 0L
            val bandX = LongArray(3)
            val bandCount = IntArray(3)

            while (head < tail) {
                val current = queue[head++]
                val gx = current % columns
                val gy = current / columns
                val px = (gx * step + step / 2).coerceAtMost(width - 1)
                val py = (startY + gy * step + step / 2).coerceAtMost(height - 1)
                componentCount++
                if (gy > componentMaxGy) componentMaxGy = gy
                componentSumX += px
                componentSumY += py
                val band = (gy * 3 / rows).coerceIn(0, 2)
                bandX[band] += px.toLong()
                bandCount[band]++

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

            // Prefer a low (nearby) component, but keep following the previously
            // selected route instead of jumping to another green line on screen.
            val candidateX = if (bandCount[2] >= 3) {
                (bandX[2] / bandCount[2]).toInt()
            } else {
                (componentSumX / componentCount).toInt()
            }
            val nearness = (componentMaxGy.toFloat() / (rows - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
            val continuity = if (hasSmoothedTarget) {
                val previousX = width / 2f + smoothedTargetOffset
                (1f - abs(candidateX - previousX) / width.toFloat()).coerceIn(0f, 1f)
            } else {
                nearness
            }
            val score = if (hasSmoothedTarget) {
                nearness * 0.40f + continuity * 0.60f
            } else {
                nearness
            }
            // Ignore tiny green noise; use component size only as a close-score tie-breaker.
            if (componentCount >= 12 &&
                (score > bestScore || (score == bestScore && componentCount > bestCount))) {
                bestCount = componentCount
                bestMaxGy = componentMaxGy
                bestScore = score
                bestSumX = componentSumX
                bestSumY = componentSumY
                bestBandX = bandX
                bestBandCount = bandCount
            }
        }

        if (bestCount < 8) {
            routeMissingFrames++
            hasUsableRoute = false
            if (autoDriveEnabled && routeMissingFrames >= 2 && !autoPausedForObstacle) {
                JoystickAccessibilityService.instance?.stopAutoSteering()
                autoPausedForObstacle = true
                obstacleClearFrames = 0
                updateAutoButton()
            }
            stableRouteFrames = 0
            previousRouteCandidateX = -1
            hasPreviousControlError = false
            val markerMessage = if (destinationStableFrames >= 3) {
                "دایره سبز مقصد شناسایی شد؛ موقعیت افقی: ${(destinationX * 100 / width).coerceIn(0, 100)}٪ عرض صفحه. ارتفاع واقعی/طبقه از یک تصویر قطعی نیست.\n"
            } else {
                "دایره سبز مقصد هنوز تأیید نشده است.\n"
            }
            if (routeMissingFrames >= 4) {
                updateStatus(
                    markerMessage +
                    "خط سبز مسیر چند لحظه دیده نشده است.\\n" +
                    "ممکن است مسیر از دید خارج یا موقتاً پوشیده شده باشد.\\n" +
                    "پایان مأموریت تأیید نشده؛ نشانگر مقصد را بررسی کن."
                )
            } else {
                updateStatus(markerMessage + "خط سبز پیدا نشد؛ دوربین بازی را طوری تنظیم کن که مسیر دیده شود.")
            }
            hasSmoothedTarget = false
            return
        }

        routeMissingFrames = 0
        val centerX = width / 2
        val hasNear = bestBandCount[2] >= 3
        val hasMiddle = bestBandCount[1] >= 3
        val hasFar = bestBandCount[0] >= 3
        val bandCenter = IntArray(3) { index ->
            if (bestBandCount[index] > 0) (bestBandX[index] / bestBandCount[index]).toInt() else -1
        }
        val nearX = if (hasNear) bandCenter[2] else (bestSumX / bestCount).toInt()
        val middleX = if (hasMiddle) bandCenter[1] else nearX
        val farX = if (hasFar) bandCenter[0] else middleX

        // A stable visual waypoint is calculated ahead of the nearest path segment.
        // This is guidance only and does not inject touch input into the game.
        // Look slightly ahead on the corridor instead of chasing only the nearest pixels.
        val targetX = (nearX * 0.45f + middleX * 0.35f + farX * 0.20f).toInt()
        val rawOffset = targetX - centerX
        smoothedTargetOffset = if (!hasSmoothedTarget) {
            rawOffset.toFloat().also { hasSmoothedTarget = true }
        } else {
            smoothedTargetOffset * 0.65f + rawOffset * 0.35f
        }
        val offset = smoothedTargetOffset.toInt()
        val routeShift = farX - nearX
        if (previousRouteCandidateX >= 0 && abs(nearX - previousRouteCandidateX) < width * 0.06f) {
            stableRouteFrames++
        } else {
            stableRouteFrames = 1
        }
        previousRouteCandidateX = nearX

        // Conservative proportional steering. Avoid a noisy derivative term:
        // at variable capture rates it can reverse the joystick and create circular motion.
        val normalizedError = (offset / (width / 2f)).coerceIn(-1f, 1f)
        previousControlError = normalizedError
        hasPreviousControlError = true
        val proportionalCommand = (normalizedError * 0.42f).coerceIn(-0.30f, 0.30f)
        val filteredCommand = if (stableRouteFrames <= 1) proportionalCommand
            else filteredSteeringCommand * 0.78f + proportionalCommand * 0.22f
        val maxCommandStep = 0.08f
        filteredSteeringCommand += (filteredCommand - filteredSteeringCommand)
            .coerceIn(-maxCommandStep, maxCommandStep)

        val position = when {
            nearX < centerX - width / 12 -> "مسیر نزدیک در سمت چپ است"
            nearX > centerX + width / 12 -> "مسیر نزدیک در سمت راست است"
            else -> "مسیر نزدیک روبه‌رو است"
        }
        val routeTurn = when {
            !(hasNear && hasFar) -> "برای پیش‌بینی پیچ، بخش بیشتری از خط باید دیده شود"
            routeShift < -width / 14 -> "پیش‌بینی مسیر: پیچ به چپ"
            routeShift > width / 14 -> "پیش‌بینی مسیر: پیچ به راست"
            else -> "پیش‌بینی مسیر: تقریباً مستقیم"
        }
        val steeringHint = when {
            offset < -width / 18 -> "نقطه راهنما سمت چپ است؛ مسیر را به چپ دنبال کن"
            offset > width / 18 -> "نقطه راهنما سمت راست است؛ مسیر را به راست دنبال کن"
            else -> "نقطه راهنما نزدیک مرکز است؛ مستقیم ادامه بده"
        }
        val confidence = when {
            bestCount >= 80 && hasNear && hasMiddle && hasFar -> "زیاد"
            bestCount >= 25 && hasNear -> "متوسط"
            else -> "کم"
        }

        val nearRouteMissing = !hasNear && hasMiddle && hasFar
        val possibleWall = nearRouteMissing && horizontalEdgeRows >= 2
        val obstacleDetected = possibleClosedGate || possibleWall

        if (obstacleDetected) {
            obstacleFrames++
            hasUsableRoute = false
            if (autoDriveEnabled && !autoPausedForObstacle) {
                JoystickAccessibilityService.instance?.stopAutoSteering()
                autoPausedForObstacle = true
                obstacleClearFrames = 0
                updateAutoButton()
            }
            val obstacleLabel = if (possibleClosedGate) "درِ بسته یا مانع قرمز" else "مانع یا دیوار احتمالی"
            updateStatus("$obstacleLabel در مسیر جلو تشخیص داده شد. حرکت متوقف می‌ماند تا مسیر دوباره واضح دیده شود.")
            return
        }
        obstacleFrames = 0
        hasUsableRoute = confidence != "کم" && stableRouteFrames >= 2
        latestRouteOffsetRatio = filteredSteeringCommand.coerceIn(-0.30f, 0.30f)
        if (autoDriveEnabled) {
            if (!hasUsableRoute) {
                if (!autoPausedForObstacle) {
                    JoystickAccessibilityService.instance?.stopAutoSteering()
                    autoPausedForObstacle = true
                    obstacleClearFrames = 0
                    updateAutoButton()
                }
            } else if (autoPausedForObstacle) {
                obstacleClearFrames++
                if (obstacleClearFrames >= 3) {
                    val resumed = JoystickAccessibilityService.instance
                        ?.startAutoSteering(latestRouteOffsetRatio) == true
                    if (resumed) {
                        autoPausedForObstacle = false
                        obstacleClearFrames = 0
                        updateStatus("مسیر دوباره واضح شد؛ حرکت خودکار از مسیر سبز ادامه یافت.")
                    } else {
                        updateStatus("مسیر پیدا شد، اما کنترل جوی‌استیک وصل نیست؛ حرکت همچنان متوقف است.")
                    }
                } else {
                    updateStatus("مانع رد شده یا از دید خارج شده؛ در حال تأیید دوباره مسیر… ($obstacleClearFrames/3)")
                }
            } else {
                JoystickAccessibilityService.instance?.updateAutoSteering(latestRouteOffsetRatio)
            }
        }
        val distance = sqrt(
            (nearX - centerX).toDouble() * (nearX - centerX) +
            (height - (bestSumY / bestCount).toInt()).toDouble().let { it * it }
        ).toInt()

        val destinationStatus = if (destinationStableFrames >= 3) {
            val horizontal = when {
                destinationX < centerX - width / 12 -> "سمت چپ"
                destinationX > centerX + width / 12 -> "سمت راست"
                else -> "تقریباً روبه‌رو"
            }
            val vertical = when {
                destinationY < height * 0.38f -> "بالای تصویر؛ ممکن است روی طبقه یا سکوی مرتفع باشد"
                destinationY > height * 0.68f -> "پایین تصویر؛ احتمالاً نزدیک‌تر به سطح دید است"
                else -> "در بخش میانی تصویر؛ ارتفاع واقعی از تصویر قطعی نیست"
            }
            "مقصد احتمالی: دایره سبز، $horizontal. $vertical.\n"
        } else {
            "دایره سبز مقصد هنوز با اطمینان تأیید نشده است.\n"
        }
        updateStatus(
            "$destinationStatus$position\n$routeTurn\n$steeringHint\n" +
            "نقطه راهنمای مسیر: ${((targetX * 100) / width).coerceIn(0, 100)}٪ عرض صفحه\n" +
            (if (possibleStairs) "نشانه‌های پله یا لبه افقی دیده شد؛ سرعت و مسیر را با احتیاط بررسی کن.\n" else "") +
            (if (autoPausedForObstacle) "حرکت خودکار موقتاً متوقف است؛ برای ادامه باید مسیر ۳ فریم واضح باشد.\n" else "") +
            "وضوح تشخیص مسیر: $confidence • $bestCount نمونه • پایداری: $stableRouteFrames فریم\n" +
            "فاصله تقریبی از مرکز: $distance پیکسل"
        )
    }

    private fun updateStatus(message: String) {
        statusView?.post { statusView?.text = "WAR TYCOON • راهنمای مسیر\n$message" }
    }

    override fun onDestroy() {
        autoDriveEnabled = false
        JoystickAccessibilityService.instance?.stopAutoSteering()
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
