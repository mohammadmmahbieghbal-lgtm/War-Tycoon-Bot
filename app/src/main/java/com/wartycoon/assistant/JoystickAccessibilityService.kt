package com.wartycoon.assistant
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs
import kotlin.math.pow

class JoystickAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: JoystickAccessibilityService? = null
            private set
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var autoActive = false
    private var generation = 0
    private var currentStroke: GestureDescription.StrokeDescription? = null
    private var lastX = 0f
    private var lastY = 0f
    private var desiredOffset = 0f

    private fun recordState(value: String) {
        getSharedPreferences("service_diagnostics", MODE_PRIVATE).edit()
            .putString("last_state", value)
            .putLong("last_state_time", System.currentTimeMillis())
            .apply()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        recordState("CONNECTED")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        recordState("INTERRUPTED")
        stopAutoSteering()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        recordState("UNBOUND")
        if (instance === this) instance = null
        stopAutoSteering()
        return super.onUnbind(intent)
    }

    fun walkForwardForTest(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        stopAutoSteering()
        val metrics = resources.displayMetrics
        val startX = metrics.widthPixels * 0.16f
        val startY = metrics.heightPixels * 0.80f
        val endY = startY - (48f * metrics.density)
        val path = Path().apply { moveTo(startX, startY); lineTo(startX, endY) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 1200)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, mainHandler)
    }

    fun startAutoSteering(offsetRatio: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || autoActive) return false
        desiredOffset = offsetRatio.coerceIn(-0.30f, 0.30f)
        val metrics = resources.displayMetrics
        lastX = metrics.widthPixels * 0.16f
        lastY = metrics.heightPixels * 0.80f
        autoActive = true
        val token = ++generation
        val end = steeringEndpoint(desiredOffset)
        val path = Path().apply { moveTo(lastX, lastY); lineTo(end.first, end.second) }
        lastX = end.first
        lastY = end.second
        return dispatchAutoStroke(GestureDescription.StrokeDescription(path, 0, 600, true), token)
    }

    fun updateAutoSteering(offsetRatio: Float) {
        if (autoActive) {
            val target = offsetRatio.coerceIn(-0.30f, 0.30f)
            // Rate-limited, low-gain correction prevents rapid left-right reversals.
            val smoothed = desiredOffset * 0.82f + target * 0.18f
            desiredOffset += (smoothed - desiredOffset).coerceIn(-0.045f, 0.045f)
        }
    }

    fun stopAutoSteering() {
        if (!autoActive && currentStroke == null) return
        autoActive = false
        generation++
        currentStroke = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && lastX > 0f && lastY > 0f) {
            val path = Path().apply { moveTo(lastX, lastY); lineTo(lastX, lastY) }
            val release = GestureDescription.StrokeDescription(path, 0, 50)
            dispatchGesture(GestureDescription.Builder().addStroke(release).build(), null, mainHandler)
        }
    }

    private fun steeringEndpoint(offset: Float): Pair<Float, Float> {
        val metrics = resources.displayMetrics
        val maxHorizontal = 25f * metrics.density
        val forward = 42f * metrics.density
        val deadZone = if (abs(offset) < 0.14f) 0f else offset
        val shapedOffset = if (deadZone == 0f) 0f else {
            kotlin.math.sign(deadZone) * abs(deadZone).pow(1.25f)
        }
        val centerX = metrics.widthPixels * 0.16f
        val centerY = metrics.heightPixels * 0.80f
        val x = (centerX + shapedOffset * maxHorizontal).coerceIn(1f, metrics.widthPixels - 1f)
        val y = (centerY - forward).coerceIn(1f, metrics.heightPixels - 1f)
        return Pair(x, y)
    }

    private fun dispatchAutoStroke(stroke: GestureDescription.StrokeDescription, token: Int): Boolean {
        currentStroke = stroke
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                recordState("GESTURE_COMPLETED")
                if (autoActive && token == generation) continueAutoStroke(token)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                recordState("GESTURE_CANCELLED")
                if (token == generation) { autoActive = false; currentStroke = null }
            }
        }, mainHandler)
        recordState(if (accepted) "GESTURE_ACCEPTED" else "GESTURE_REJECTED")
        if (!accepted && token == generation) { autoActive = false; currentStroke = null }
        return accepted
    }

    private fun continueAutoStroke(token: Int) {
        if (!autoActive || token != generation) return
        val previous = currentStroke ?: run { autoActive = false; return }
        val end = steeringEndpoint(desiredOffset)
        val path = Path().apply { moveTo(lastX, lastY); lineTo(end.first, end.second) }
        lastX = end.first
        lastY = end.second
        dispatchAutoStroke(previous.continueStroke(path, 0, 600, true), token)
    }

    override fun onDestroy() {
        recordState("DESTROYED")
        stopAutoSteering()
        if (instance === this) instance = null
        super.onDestroy()
    }
}
