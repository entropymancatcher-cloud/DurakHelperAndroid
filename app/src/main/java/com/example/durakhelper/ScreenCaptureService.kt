package com.example.durakhelper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import android.util.DisplayMetrics
import android.view.WindowManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

class ScreenCaptureService : Service() {
    companion object {
        const val ACTION_START = "com.example.durakhelper.START"
        const val ACTION_OCR_RESULT = "com.example.durakhelper.OCR_RESULT"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_TEXT = "recognized_text"
        const val EXTRA_COUNT = "block_count"
        const val EXTRA_CARDS = "recognized_cards"
        private const val CHANNEL_ID = "durak_capture"
        private const val NOTIFICATION_ID = 42
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val processing = AtomicBoolean(false)
    private var lastRun = 0L
    private var lastText = ""
    private var lastCardSummary = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) startCapture(intent)
        return START_NOT_STICKY
    }

    private fun startCapture(intent: Intent) {
        createNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Durak Helper")
            .setContentText("Анализирует изображение экрана")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (data == null) {
            stopSelf()
            return
        }

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, data)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        worker = HandlerThread("durak-screen-reader").also { it.start() }
        handler = Handler(worker!!.looper)
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader!!.setOnImageAvailableListener({ source ->
            val now = System.currentTimeMillis()
            if (now - lastRun < 900 || !processing.compareAndSet(false, true)) {
                source.acquireLatestImage()?.close()
                return@setOnImageAvailableListener
            }
            lastRun = now
            val frame = source.acquireLatestImage()
            if (frame == null) {
                processing.set(false)
                return@setOnImageAvailableListener
            }
            try {
                runOcr(imageToBitmap(frame))
            } catch (_: Exception) {
                processing.set(false)
            } finally {
                frame.close()
            }
        }, handler)

        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopCapture() }
        }, handler)
        virtualDisplay = projection?.createVirtualDisplay(
            "DurakHelperDisplay", width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, handler
        )
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer: ByteBuffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = y * rowStride
            for (x in 0 until width) {
                val i = row + x * pixelStride
                val r = bytes[i].toInt() and 0xFF
                val g = bytes[i + 1].toInt() and 0xFF
                val b = bytes[i + 2].toInt() and 0xFF
                val a = bytes[i + 3].toInt() and 0xFF
                pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val full = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val targetW = (width * 0.65f).toInt().coerceAtLeast(1)
        val targetH = (height * 0.65f).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(full, targetW, targetH, true).also {
            if (it !== full) full.recycle()
        }
    }

    private fun runOcr(bitmap: Bitmap) {
        val input = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(input)
            .addOnSuccessListener { result ->
                val text = result.text
                val cards = extractVisibleCards(text)
                val summary = if (cards.isEmpty()) "Не удалось подтвердить карты по распознанным символам." else cards.joinToString("  ")
                if (text != lastText || summary != lastCardSummary) {
                    lastText = text
                    lastCardSummary = summary
                    val broadcast = Intent(ACTION_OCR_RESULT).setPackage(packageName)
                        .putExtra(EXTRA_TEXT, text)
                        .putExtra(EXTRA_COUNT, result.textBlocks.size)
                        .putExtra(EXTRA_CARDS, summary)
                    sendBroadcast(broadcast)
                }
            }
            .addOnCompleteListener {
                bitmap.recycle()
                processing.set(false)
            }
    }

    private fun extractVisibleCards(text: String): List<String> {
        val pattern = Regex("(10|[6-9JQKAВКДТ])\\s*([♠♥♦♣])")
        return pattern.findAll(text.uppercase()).mapNotNull { match ->
            CardEngine.parse(match.groupValues[1], match.groupValues[2])?.toString()
        }.distinct().toList()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Захват экрана", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun stopCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        reader?.close()
        reader = null
        projection?.stop()
        projection = null
        worker?.quitSafely()
        worker = null
        handler = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        try { recognizer.close() } catch (_: Exception) {}
        stopCapture()
        super.onDestroy()
    }
}
