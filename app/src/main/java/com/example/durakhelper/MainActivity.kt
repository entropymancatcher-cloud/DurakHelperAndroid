package com.example.durakhelper

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private val requestCapture = 7001
    private lateinit var status: TextView
    private lateinit var recognized: TextView
    private lateinit var cardsView: TextView
    private lateinit var startButton: Button

    private val resultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val text = intent?.getStringExtra(ScreenCaptureService.EXTRA_TEXT).orEmpty()
            val count = intent?.getIntExtra(ScreenCaptureService.EXTRA_COUNT, 0) ?: 0
            val cards = intent?.getStringExtra(ScreenCaptureService.EXTRA_CARDS) ?: "Ожидание анализа карт..."
            runOnUiThread {
                cardsView.text = "Найденные карты\n$cards"
                recognized.text = if (text.isBlank()) "Текст на экране не найден." else "Диагностика OCR (не список карт):\n$text\n\nТекстовых блоков: $count"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        val filter = IntentFilter(ScreenCaptureService.ACTION_OCR_RESULT)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(resultReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(resultReceiver, filter)
        }
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 28, 22, 22)
            setBackgroundColor(0xFF101820.toInt())
        }
        val title = TextView(this).apply {
            text = "Durak Helper"
            textSize = 25f
            setTextColor(0xFFFFFFFF.toInt())
        }
        status = TextView(this).apply {
            text = "Статус: ожидание запуска"
            textSize = 15f
            setTextColor(0xFFB7C7D0.toInt())
            setPadding(0, 12, 0, 18)
        }
        startButton = Button(this).apply {
            text = "Начать анализ экрана"
            setOnClickListener { requestScreenCapture() }
        }
        val stopButton = Button(this).apply {
            text = "Остановить анализ"
            setOnClickListener {
                stopService(Intent(this@MainActivity, ScreenCaptureService::class.java))
                status.text = "Статус: остановлено"
                startButton.isEnabled = true
            }
        }
        val info = TextView(this).apply {
            text = "Android покажет системное окно записи экрана. Подтверди захват, затем переключись в Дурак Онлайн."
            textSize = 14f
            setTextColor(0xFFE5BD68.toInt())
            setPadding(0, 16, 0, 16)
        }
        cardsView = TextView(this).apply {
            text = "Найденные карты\nПока нет подтверждённых карт."
            textSize = 21f
            setTextColor(0xFF72E6A3.toInt())
            setPadding(0, 18, 0, 12)
        }
        val heading = TextView(this).apply {
            text = "Диагностика экрана"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 14, 0, 8)
        }
        recognized = TextView(this).apply {
            text = "Здесь появится текст, найденный на экране. Это диагностический этап OCR, а не готовое распознавание карт."
            textSize = 15f
            setTextColor(0xFFEAF1F4.toInt())
        }
        val scroll = ScrollView(this).apply { addView(recognized) }
        page.addView(title)
        page.addView(status)
        page.addView(startButton, match())
        page.addView(stopButton, match())
        page.addView(info)
        page.addView(cardsView)
        page.addView(heading)
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(page)
    }

    private fun match() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun requestScreenCapture() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), requestCapture)
    }

    @Deprecated("MediaProjection consent result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestCapture) {
            if (resultCode == RESULT_OK && data != null) {
                val service = Intent(this, ScreenCaptureService::class.java).apply {
                    action = ScreenCaptureService.ACTION_START
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
                status.text = "Статус: экран анализируется"
                startButton.isEnabled = false
            } else {
                status.text = "Статус: разрешение на захват не выдано"
            }
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(resultReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }
}
