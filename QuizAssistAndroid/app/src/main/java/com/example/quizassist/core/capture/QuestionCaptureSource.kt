package com.example.quizassist.core.capture

import kotlinx.coroutines.flow.Flow

enum class CaptureMode {
    FLOATING_CROP,
    ACCESSIBILITY,
    SCREEN_RECORD_OCR
}

data class RawQuestionEvent(
    val mode: CaptureMode,
    val fullText: String,
    val confidence: Float = 1.0f,
    val timestampMs: Long = System.currentTimeMillis()
)

interface QuestionCaptureSource {
    val mode: CaptureMode
    val events: Flow<RawQuestionEvent>
    suspend fun start()
    suspend fun stop()
    suspend fun captureOnce() {}
}
