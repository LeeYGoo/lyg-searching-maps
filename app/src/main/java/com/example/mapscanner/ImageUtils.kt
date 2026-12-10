package com.example.mapscanner

import android.graphics.Bitmap
import kotlin.math.sqrt

object ImageUtils {

    /**
     * 상단/하단 고정 UI 영역을 잘라낸 순수 맵 영역 비트맵을 반환합니다.
     */
    fun cropMapArea(
        source: Bitmap,
        topRatio: Float = 0.15f,
        bottomRatio: Float = 0.85f
    ): Bitmap {
        val width = source.width
        val height = source.height
        val yStart = (height * topRatio).toInt().coerceIn(0, height - 1)
        val yEnd = (height * bottomRatio).toInt().coerceIn(yStart + 1, height)
        return Bitmap.createBitmap(source, 0, yStart, width, yEnd - yStart)
    }

    /**
     * 두 화면의 중앙 맵 영역을 저해상도 그레이스케일로 축소 후
     * 정규화 상관계수(0.0 ~ 1.0)로 유사도를 계산합니다. (0.95 이상이면 맵 경계 도달로 판단)
     */
    fun computeMapSimilarity(
        bmp1: Bitmap,
        bmp2: Bitmap,
        topRatio: Float = 0.15f,
        bottomRatio: Float = 0.85f
    ): Float {
        if (bmp1.width != bmp2.width || bmp1.height != bmp2.height) return 0f

        val w = bmp1.width
        val h = bmp1.height
        val xStart = (w * 0.05f).toInt()
        val xWidth = (w * 0.90f).toInt()
        val yStart = (h * topRatio).toInt()
        val yHeight = (h * (bottomRatio - topRatio)).toInt()

        val crop1 = Bitmap.createBitmap(bmp1, xStart, yStart, xWidth, yHeight)
        val crop2 = Bitmap.createBitmap(bmp2, xStart, yStart, xWidth, yHeight)

        // 미세 애니메이션(병력 이동, 물결 등) 간섭을 줄이기 위해 160x90으로 축소
        val targetW = 160
        val targetH = 90
        val small1 = Bitmap.createScaledBitmap(crop1, targetW, targetH, true)
        val small2 = Bitmap.createScaledBitmap(crop2, targetW, targetH, true)

        crop1.recycle()
        crop2.recycle()

        val size = targetW * targetH
        val pixels1 = IntArray(size)
        val pixels2 = IntArray(size)
        small1.getPixels(pixels1, 0, targetW, 0, 0, targetW, targetH)
        small2.getPixels(pixels2, 0, targetW, 0, 0, targetW, targetH)

        small1.recycle()
        small2.recycle()

        val gray1 = FloatArray(size)
        val gray2 = FloatArray(size)
        var sum1 = 0.0
        var sum2 = 0.0

        for (i in 0 until size) {
            val p1 = pixels1[i]
            val g1 = 0.299f * ((p1 shr 16) and 0xFF) +
                     0.587f * ((p1 shr 8) and 0xFF) +
                     0.114f * (p1 and 0xFF)
            gray1[i] = g1
            sum1 += g1

            val p2 = pixels2[i]
            val g2 = 0.299f * ((p2 shr 16) and 0xFF) +
                     0.587f * ((p2 shr 8) and 0xFF) +
                     0.114f * (p2 and 0xFF)
            gray2[i] = g2
            sum2 += g2
        }

        val mean1 = (sum1 / size).toFloat()
        val mean2 = (sum2 / size).toFloat()

        var numerator = 0.0
        var denom1 = 0.0
        var denom2 = 0.0

        for (i in 0 until size) {
            val d1 = gray1[i] - mean1
            val d2 = gray2[i] - mean2
            numerator += d1 * d2
            denom1 += d1 * d1
            denom2 += d2 * d2
        }

        val denominator = sqrt(denom1 * denom2)
        return if (denominator == 0.0) 0f else (numerator / denominator).toFloat()
    }
}
