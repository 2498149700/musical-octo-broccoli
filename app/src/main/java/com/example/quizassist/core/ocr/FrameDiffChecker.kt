package com.example.quizassist.core.ocr

import android.graphics.Bitmap
import kotlin.math.abs

/** 缩略图帧差防抖：画面变化小于阈值时跳过 OCR，显著省电且防止悬浮窗闪烁 */
class FrameDiffChecker(private val diffThreshold: Float = 0.05f) {
    private var prevPixels: IntArray? = null

    fun hasChanged(bitmap: Bitmap): Boolean {
        val scaled = Bitmap.createScaledBitmap(bitmap, 32, 32, false)
        val cur = IntArray(32 * 32)
        scaled.getPixels(cur, 0, 32, 0, 0, 32, 32)
        if (scaled != bitmap) scaled.recycle()

        val prev = prevPixels
        prevPixels = cur
        if (prev == null) return true

        var changed = 0
        for (i in cur.indices) {
            val dr = abs(((cur[i] shr 16) and 0xFF) - ((prev[i] shr 16) and 0xFF))
            val dg = abs(((cur[i] shr 8) and 0xFF) - ((prev[i] shr 8) and 0xFF))
            val db = abs((cur[i] and 0xFF) - (prev[i] and 0xFF))
            if (dr + dg + db > 40) changed++
        }
        return (changed.toFloat() / cur.size) >= diffThreshold
    }
}
