package com.wartycoon.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var info: TextView
    private val captureRequest = 4102

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        val title = TextView(this).apply {
            text = "WAR TYCOON ASSISTANT"
            textSize = 23f
        }
        info = TextView(this).apply {
            text = "نسخه 0.2 آزمایشی\n\nبرای تحلیل مسیرهای سبز، اجازه نمایش روی برنامه‌های دیگر و ضبط صفحه لازم است. تصویر فقط روی گوشی پردازش می‌شود."
            textSize = 16f
            setPadding(0, 24, 0, 24)
        }
        val start = Button(this).apply {
            text = "شروع راهنمای هوشمند"
            setOnClickListener { beginAssistant() }
        }
        val stop = Button(this).apply {
            text = "توقف راهنما"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                info.text = "راهنما متوقف شد."
            }
        }
        layout.addView(title)
        layout.addView(info)
        layout.addView(start)
        layout.addView(stop)
        setContentView(layout)
    }

    private fun beginAssistant() {
        if (!Settings.canDrawOverlays(this)) {
            info.text = "ابتدا اجازه نمایش روی برنامه‌های دیگر را فعال کنید."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        info.text = "در پنجره بعدی اجازه ضبط صفحه را تأیید کنید."
        startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
    }

    @Deprecated("Deprecated by Android; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == captureRequest) {
            if (resultCode == RESULT_OK && data != null) {
                val serviceIntent = Intent(this, OverlayService::class.java).apply {
                    action = OverlayService.ACTION_START
                    putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(OverlayService.EXTRA_RESULT_DATA, data)
                }
                startForegroundService(serviceIntent)
                info.text = "راهنما فعال شد. بازی را باز کنید؛ مسیرهای سبز تحلیل می‌شوند."
            } else {
                info.text = "اجازه ضبط صفحه داده نشد؛ تحلیل مسیر فعال نشد."
            }
        }
    }
}