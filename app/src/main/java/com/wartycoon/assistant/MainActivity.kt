package com.wartycoon.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var info: TextView
    private val captureRequest = 4102
    private var updateButton: Button? = null

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int, stroke: Int = Color.TRANSPARENT): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
            setBackgroundColor(Color.rgb(8, 15, 29))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = TextView(this).apply {
            text = "W"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(Color.rgb(20, 184, 126), 15)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(label("WAR TYCOON", 20f, Color.WHITE, true))
            addView(label("FIELD ASSISTANT  •  v0.3", 10f, Color.rgb(130, 153, 180), true))
        }
        topLine.addView(logo)
        topLine.addView(brand)
        content.addView(topLine)

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(20))
            background = rounded(Color.rgb(18, 34, 54), 22, Color.rgb(35, 67, 88))
        }
        val badge = TextView(this).apply {
            text = "●  SMART SCAN"
            textSize = 10f
            setTextColor(Color.rgb(72, 226, 169))
            typeface = Typeface.DEFAULT_BOLD
        }
        hero.addView(badge)
        val headline = label("مسیرت رو پیدا کن.", 25f, Color.WHITE, true)
        headline.setPadding(0, dp(10), 0, dp(5))
        hero.addView(headline)
        hero.addView(label("دستیار، نشانه‌های سبز روی صفحه بازی رو بررسی می‌کنه و جهت تقریبی رو بهت می‌گه.", 14f, Color.rgb(183, 199, 218)))
        val scanHint = label("●  پردازش تصویر فقط روی همین گوشی انجام می‌شود", 11f, Color.rgb(72, 226, 169))
        scanHint.setPadding(0, dp(14), 0, 0)
        hero.addView(scanHint)
        val heroParams = LinearLayout.LayoutParams(-1, -2)
        heroParams.topMargin = dp(25)
        content.addView(hero, heroParams)

        val section = label("کنترل دستیار", 16f, Color.WHITE, true)
        section.setPadding(dp(2), dp(24), 0, dp(12))
        content.addView(section)

        val start = Button(this).apply {
            text = "▶   شروع راهنمای هوشمند"
            textSize = 15f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(5, 28, 25))
            background = rounded(Color.rgb(61, 220, 157), 16)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { beginAssistant() }
        }
        content.addView(start, LinearLayout.LayoutParams(-1, dp(58)))

        val stop = Button(this).apply {
            text = "■   توقف راهنما"
            textSize = 14f
            isAllCaps = false
            setTextColor(Color.rgb(229, 238, 248))
            background = rounded(Color.rgb(29, 43, 62), 16)
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                info.text = "راهنما متوقف شد. هر وقت خواستی دوباره شروعش کن."
            }
        }
        val stopParams = LinearLayout.LayoutParams(-1, dp(52))
        stopParams.topMargin = dp(10)
        content.addView(stop, stopParams)

        val update = Button(this).apply {
            text = "↻   بررسی و نصب به‌روزرسانی"
            textSize = 14f
            isAllCaps = false
            setTextColor(Color.rgb(210, 239, 229))
            background = rounded(Color.rgb(22, 66, 61), 16, Color.rgb(45, 133, 105))
            setOnClickListener { checkForUpdates() }
        }
        val updateParams = LinearLayout.LayoutParams(-1, dp(52))
        updateParams.topMargin = dp(18)
        content.addView(update, updateParams)
        updateButton = update

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = rounded(Color.rgb(16, 27, 43), 17, Color.rgb(38, 57, 78))
        }
        statusCard.addView(label("وضعیت سیستم", 12f, Color.rgb(127, 153, 181), true))
        info = label("●  آماده‌به‌کار\nبرای شروع، دکمه سبز را بزن.", 14f, Color.WHITE)
        info.setPadding(0, dp(8), 0, 0)
        statusCard.addView(info)
        val statusParams = LinearLayout.LayoutParams(-1, -2)
        statusParams.topMargin = dp(18)
        content.addView(statusCard, statusParams)

        val footer = label("راهنمای کمکی است؛ کنترل حرکت و بازی دست خودته.", 11f, Color.rgb(117, 139, 164))
        footer.gravity = Gravity.CENTER
        footer.setPadding(0, dp(22), 0, dp(8))
        content.addView(footer)

        scroll.addView(content)
        rootLayout.addView(scroll)
        setContentView(rootLayout)
    }


    private fun checkForUpdates() {
        updateButton?.isEnabled = false
        info.text = "در حال بررسی نسخه جدید…"
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("https://api.github.com/repos/mohammadmmahbieghbal-lgtm/War-Tycoon-Bot/releases?per_page=1").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "WarTycoonAssistant")
                }
                if (connection.responseCode != 200) throw Exception("ارتباط با سرور به‌روزرسانی برقرار نشد.")
                val releases = org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
                if (releases.length() == 0) throw Exception("هنوز نسخه‌ای منتشر نشده است.")
                val json = releases.getJSONObject(0)
                val latestVersion = json.optString("tag_name").removePrefix("v")
                val assets = json.optJSONArray("assets") ?: throw Exception("فایل نصب در انتشار پیدا نشد.")
                var apkUrl: String? = null
                var expectedApkSize = -1L
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name").endsWith(".apk", true)) {
                        apkUrl = asset.optString("browser_download_url")
                        expectedApkSize = asset.optLong("size", -1L)
                        break
                    }
                }
                if (apkUrl.isNullOrBlank()) throw Exception("فایل APK نسخه جدید موجود نیست.")
                val currentVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
                if (latestVersion == currentVersion) {
                    runOnUiThread { info.text = "✓  برنامه به‌روز است. نسخه $currentVersion" }
                    return@Thread
                }

                runOnUiThread { info.text = "نسخه $latestVersion پیدا شد؛ اتصال به سرور دانلود…" }
                val downloadConnection = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30000
                    readTimeout = 120000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "WarTycoonAssistant")
                    setRequestProperty("Accept", "application/octet-stream")
                }
                val response = downloadConnection.responseCode
                if (response != HttpURLConnection.HTTP_OK) {
                    val detail = downloadConnection.errorStream?.bufferedReader()?.use { it.readText() }?.take(180)
                    throw Exception("سرور فایل را نداد (HTTP $response)" + if (detail.isNullOrBlank()) "" else ": $detail")
                }
                val contentLength = downloadConnection.contentLengthLong
                val apkPart = File(cacheDir, "war-tycoon-update.apk.part")
                val apkFile = File(cacheDir, "war-tycoon-update.apk")
                apkPart.delete()
                downloadConnection.inputStream.buffered().use { input ->
                    apkPart.outputStream().buffered().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastUiUpdate = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 700) {
                                lastUiUpdate = now
                                val percent = if (contentLength > 0) (downloaded * 100 / contentLength).toInt() else -1
                                runOnUiThread {
                                    info.text = if (percent >= 0) {
                                        "در حال دریافت نسخه $latestVersion… $percent٪"
                                    } else {
                                        "در حال دریافت نسخه $latestVersion… ${downloaded / 1024} کیلوبایت"
                                    }
                                }
                            }
                        }
                    }
                }
                downloadConnection.disconnect()
                if (!apkPart.exists() || apkPart.length() == 0L) throw Exception("فایل دانلودشده خالی است.")
                if (expectedApkSize > 0 && apkPart.length() != expectedApkSize) {
                    throw Exception("دانلود ناقص بود (${apkPart.length()} از $expectedApkSize بایت). دوباره تلاش کن.")
                }
                if (apkFile.exists()) apkFile.delete()
                if (!apkPart.renameTo(apkFile)) throw Exception("ذخیره فایل نصب در گوشی ناموفق بود.")

                runOnUiThread { info.text = "دانلود کامل شد؛ در حال بازکردن نصب‌کننده…" }
                val apkUri = FileProvider.getUriForFile(this, "$packageName.provider", apkFile)
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread {
                    info.text = "دانلود کامل شد؛ تأیید نصب نسخه جدید را انجام بده."
                    startActivity(installIntent)
                }
            } catch (e: Exception) {
                runOnUiThread { info.text = "به‌روزرسانی ناموفق بود: ${e.message ?: "خطای نامشخص"}" }
            } finally {
                connection?.disconnect()
                runOnUiThread { updateButton?.isEnabled = true }
            }
        }.start()
    }


    private fun beginAssistant() {
        try {
            if (!Settings.canDrawOverlays(this)) {
                info.text = "ابتدا اجازه نمایش روی برنامه‌های دیگر را فعال کن."
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return
            }
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            info.text = "در حال بازکردن پنجره اجازه ضبط صفحه…"
            startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
        } catch (e: Exception) {
            info.text = "شروع راهنما انجام نشد: ${e.javaClass.simpleName} — ${e.message ?: "خطای نامشخص"}"
        }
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
                info.text = "●  راهنمای هوشمند فعال شد!\nبازی را باز کن؛ نشانه‌های سبز تحلیل می‌شوند."
            } else {
                info.text = "اجازه ضبط صفحه داده نشد؛ تحلیل مسیر فعال نشد."
            }
        }
    }
}
