package com.wartycoon.assistant

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        val title = TextView(this).apply { text = "WAR TYCOON ASSISTANT"; textSize = 23f }
        val info = TextView(this).apply {
            text = "نسخه آزمایشی 0.1\n\nاین نسخه پنجره راهنما را نمایش می‌دهد. تشخیص مسیر سبز در مرحله بعد اضافه می‌شود."
            textSize = 16f
            setPadding(0, 24, 0, 24)
        }
        val start = Button(this).apply {
            text = "فعال‌کردن پنجره شناور"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    startService(Intent(this@MainActivity, OverlayService::class.java))
                    info.text = "پنجره راهنما فعال شد."
                }
            }
        }
        val stop = Button(this).apply {
            text = "توقف پنجره شناور"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                info.text = "پنجره راهنما متوقف شد."
            }
        }
        layout.addView(title); layout.addView(info); layout.addView(start); layout.addView(stop)
        setContentView(layout)
    }
}
