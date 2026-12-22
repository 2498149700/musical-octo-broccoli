package com.example.quizassist.service

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

data class OverlayUiState(
    val status: String = "待命 · 点此识题",
    val answer: String = "",
    val scorePct: Int = 0,
    val elapsedMs: Long = 0
)

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var rootView: LinearLayout? = null
    private var statusView: TextView? = null
    private var answerView: TextView? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    companion object {
        private const val CHANNEL_ID = "quiz_overlay_ch"
        private const val NOTIF_ID = 1001
        val uiState = MutableStateFlow(OverlayUiState())
        val isRunning = MutableStateFlow(false)
        var onTriggerCapture: (() -> Unit)? = null
    }

    override fun onCreate() {
        super.onCreate()
        isRunning.value = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundCompat()
        initOverlay()
        observeState()
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "悬浮窗识题服务", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("题目速查 Pro 运行中")
            .setContentText("点击悬浮窗识题，点击右上角 ✕ 关闭")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initOverlay() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 320
        }

        val bg = GradientDrawable().apply {
            setColor(0xE60F172A.toInt())
            cornerRadius = 32f
            setStroke(2, 0x33FFFFFF)
        }

        val tvStatus = TextView(this).apply {
            text = "待命 · 点此识题"
            textSize = 11f
            setTextColor(Color.parseColor("#93C5FD"))
        }

        val btnClose = TextView(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(24, 0, 0, 0)
            setOnClickListener { stopSelf() }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tvStatus, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnClose)
        }

        val tvAnswer = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(Color.WHITE)
            maxWidth = 640
            setPadding(0, 6, 0, 0)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(28, 18, 22, 18)
            addView(headerRow)
            addView(tvAnswer)
        }

        var sx = 0
        var sy = 0
        var tx = 0f
        var ty = 0f
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = params.x; sy = params.y
                    tx = event.rawX; ty = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - tx).toInt()
                    val dy = (event.rawY - ty).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        params.x = sx + dx
                        params.y = sy + dy
                        windowManager.updateViewLayout(container, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        uiState.value = uiState.value.copy(status = "正在识别匹配…")
                        onTriggerCapture?.invoke()
                    }
                    true
                }
                else -> false
            }
        }

        statusView = tvStatus
        answerView = tvAnswer
        rootView = container
        windowManager.addView(container, params)
    }

    private fun observeState() {
        scope.launch {
            uiState.collect { st ->
                statusView?.text = if (st.elapsedMs > 0) "${st.status} · ${st.elapsedMs}ms (${st.scorePct}%)" else st.status
                answerView?.text = st.answer
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning.value = false
        scope.cancel()
        rootView?.let { runCatching { windowManager.removeView(it) } }
        rootView = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
