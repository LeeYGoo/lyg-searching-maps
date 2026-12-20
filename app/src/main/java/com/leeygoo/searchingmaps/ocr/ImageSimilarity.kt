package com.leeygoo.searchingmaps.ocr

import android.graphics.Bitmap
import kotlin.math.abs

/**
 * 4단계 맵 끝 판정용 화면 유사도 계산기입니다.
 * 상·하·좌·우 게임 HUD 영역을 제외한 중앙부만 64×64 회색조 서명으로 축소해 비교합니다.
 */
object ImageSimilarity {

    private const val SIGNATURE_SIZE = 64
    private const val CROP_LEFT_RATIO = 0.12f
    private const val CROP_RIGHT_RATIO = 0.12f
    private const val CROP_TOP_RATIO = 0.16f
    private const val CROP_BOTTOM_RATIO = 0.16f

    /**
     * 원본 Bitmap에서 HUD 여백을 제외한 중앙 영역을 64×64 밝기 배열(0..255)로 변환합니다.
     */
    fun computeSignature(source: Bitmap): IntArray {
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)

        val cropX = (srcW * CROP_LEFT_RATIO).toInt().coerceIn(0, srcW - 1)
        val cropY = (srcH * CROP_TOP_RATIO).toInt().coerceIn(0, srcH - 1)
        val cropW = (srcW * (1f - CROP_LEFT_RATIO - CROP_RIGHT_RATIO)).toInt().coerceIn(1, srcW - cropX)
        val cropH = (srcH * (1f - CROP_TOP_RATIO - CROP_BOTTOM_RATIO)).toInt().coerceIn(1, srcH - cropY)

        val signature = IntArray(SIGNATURE_SIZE * SIGNATURE_SIZE)
        var idx = 0
        for (gy in 0 until SIGNATURE_SIZE) {
            val py = (cropY + ((gy + 0.5f) * cropH / SIGNATURE_SIZE).toInt()).coerceIn(0, srcH - 1)
            for (gx in 0 until SIGNATURE_SIZE) {
                val px = (cropX + ((gx + 0.5f) * cropW / SIGNATURE_SIZE).toInt()).coerceIn(0, srcW - 1)
                val color = source.getPixel(px, py)
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF
                // 가중 밝기(Rec.601 근사)
                signature[idx++] = (r * 299 + g * 587 + b * 114) / 1000
            }
        }
        return signature
    }

    /**
     * 두 서명의 평균 절대 차이(MAD)를 유사도 백분율(0.0 ~ 100.0%)로 반환합니다.
     */
    fun similarityPercent(prev: IntArray, curr: IntArray): Double {
        if (prev.isEmpty() || prev.size != curr.size) return 0.0
        var totalDiff = 0L
        for (i in prev.indices) {
            totalDiff += abs(prev[i] - curr[i])
        }
        val mad = totalDiff.toDouble() / prev.size.toDouble()
        return ((1.0 - mad / 255.0) * 100.0).coerceIn(0.0, 100.0)
    }
}
