package com.example.quizassist.service

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.quizassist.QuizAssistApp
import com.example.quizassist.core.matcher.MatchLevel
import com.example.quizassist.core.ocr.FrameDiffChecker
import com.example.quizassist.core.ocr.MlKitChineseOcrEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Android 14+ 录屏 OCR 前台服务：定时抽帧 + 帧差防抖 + ML Kit 中文识别 + 本地三级匹配 */
class ScreenCaptureService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var scanJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ocrEngine by lazy { MlKitChineseOcrEngine() }
    private val diffChecker = FrameDiffChecker(0.05f)

    companion object {
        private const val CHANNEL_ID = "quiz_capture_ch"
        private const val NOTIF_ID = 1002
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (code == Activity.RESULT_OK && data != null) {
            startProjection(code, data)
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "录屏 OCR 服务", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("录屏 OCR 自动识题中")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    private fun startProjection(code: Int, data: Intent) {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)

        val metrics = resources.displayMetrics
        val w = metrics.widthPixels
        val h = metrics.heightPixels
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "QuizOcrDisplay", w, h, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )

        scanJob?.cancel()
        scanJob = scope.launch {
            while (isActive) {
                delay(800)
                val img = imageReader?.acquireLatestImage() ?: continue
                try {
                    val plane = img.planes[0]
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * w
                    val bmp = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888)
                    bmp.copyPixelsFromBuffer(plane.buffer)
                    val cropped = Bitmap.createBitmap(bmp, 0, 0, w, h)
                    bmp.recycle()

                    if (!diffChecker.hasChanged(cropped)) {
                        cropped.recycle()
                        continue
                    }

                    val text = ocrEngine.recognize(cropped)
                    cropped.recycle()
                    if (text.length < 4) continue

                    val res = QuizAssistApp.instance.matcher.match(text)
                    if (res.level != MatchLevel.MISS) {
                        OverlayService.uiState.value = OverlayUiState(
                            status = "录屏 OCR 命中",
                            answer = res.question?.answerText.orEmpty(),
                            scorePct = (res.score * 100).toInt(),
                            elapsedMs = res.elapsedMs
                        )
                    }
                } finally {
                    img.close()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scanJob?.cancel()
        scope.cancel()
        virtualDisplay?.release()
        imageReader?.close()
        projection?.stop()
        ocrEngine.close()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
