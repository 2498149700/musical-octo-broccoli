package com.example.quizassist.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.quizassist.QuizAssistApp
import com.example.quizassist.core.matcher.MatchLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 无障碍读屏服务：零 OCR 误差、毫秒级直取题干并更新悬浮窗答案 */
class QuizAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastText = ""

    companion object {
        @Volatile var instance: QuizAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        OverlayService.onTriggerCapture = { readCurrentScreenAndMatch() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 自动跟随翻题匹配（可配合开关控制）
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            val pkg = event.packageName?.toString().orEmpty()
            if (pkg == packageName) return
            readCurrentScreenAndMatch()
        }
    }

    fun readCurrentScreenAndMatch() {
        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<String>()
        collectTexts(root, texts)
        val candidate = texts
            .map { it.trim() }
            .filter { it.length >= 6 && !it.startsWith("答案") }
            .maxByOrNull { it.length }
            .orEmpty()

        if (candidate.isEmpty() || candidate == lastText) return
        lastText = candidate

        scope.launch {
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
        }
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (i in 0 until node.childCount) {
            collectTexts(node.getChild(i), out)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        scope.cancel()
    }
}
