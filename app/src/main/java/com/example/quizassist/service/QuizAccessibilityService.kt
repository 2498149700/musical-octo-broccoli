package com.example.quizassist.service

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.quizassist.QuizAssistApp
import com.example.quizassist.core.matcher.MatchLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 无障碍读屏服务：零 OCR 误差、毫秒级直取题干并更新悬浮窗答案（带防崩溃与防抖保护） */
class QuizAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastText = ""
    private var lastReadTime = 0L

    companion object {
        @Volatile var instance: QuizAccessibilityService? = null
            private set
        private const val TAG = "QuizA11y"
        private const val MIN_READ_INTERVAL_MS = 350L
        private const val MAX_DEPTH = 24
        private const val MAX_NODES = 400
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        OverlayService.onTriggerCapture = { readCurrentScreenAndMatch(force = true) }
        Log.i(TAG, "Accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (event == null) return
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            ) {
                val pkg = event.packageName?.toString().orEmpty()
                if (pkg == packageName || pkg == "com.android.settings" || pkg == "com.android.systemui") return
                val now = System.currentTimeMillis()
                if (now - lastReadTime < MIN_READ_INTERVAL_MS) return
                lastReadTime = now
                readCurrentScreenAndMatch(force = false)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "onAccessibilityEvent error ignored", t)
        }
    }

    fun readCurrentScreenAndMatch(force: Boolean = false) {
        try {
            val root = rootInActiveWindow ?: return
            val texts = mutableListOf<String>()
            val visited = intArrayOf(0)
            collectTexts(root, texts, 0, visited)
            val candidate = texts
                .map { it.trim() }
                .filter { it.length >= 6 && !it.startsWith("答案") }
                .maxByOrNull { it.length }
                .orEmpty()

            if (candidate.isEmpty() || (!force && candidate == lastText)) return
            lastText = candidate

            scope.launch {
                try {
                    val res = QuizAssistApp.instance.matcher.match(candidate)
                    OverlayService.uiState.value = when (res.level) {
                        MatchLevel.L1_HASH -> OverlayUiState(
                            status = "精确哈希秒出",
                            answer = res.question?.answerText.orEmpty(),
                            scorePct = 100,
                            elapsedMs = res.elapsedMs
                        )
                        MatchLevel.L2_FTS_FUZZY -> OverlayUiState(
                            status = "模糊匹配命中",
                            answer = res.question?.answerText.orEmpty(),
                            scorePct = (res.score * 100).toInt(),
                            elapsedMs = res.elapsedMs
                        )
                        MatchLevel.MISS -> OverlayUiState(
                            status = "未命中本地题库",
                            answer = "可切至录屏 OCR 或检查题库",
                            scorePct = (res.score * 100).toInt(),
                            elapsedMs = res.elapsedMs
                        )
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "match error ignored", t)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "readCurrentScreenAndMatch error ignored", t)
        }
    }

    private fun collectTexts(
        node: AccessibilityNodeInfo?,
        out: MutableList<String>,
        depth: Int,
        visited: IntArray
    ) {
        if (node == null || depth > MAX_DEPTH || visited[0] >= MAX_NODES) return
        visited[0]++
        try {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
            val count = node.childCount
            for (i in 0 until count) {
                if (visited[0] >= MAX_NODES) break
                collectTexts(node.getChild(i), out, depth + 1, visited)
            }
        } catch (_: Throwable) {
            // 忽略界面切换瞬间节点失效导致的异常
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        scope.cancel()
    }
}
