package com.leeygoo.searchingmaps.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlin.math.max
import kotlin.math.roundToInt

data class OcrMatch(
    val text: String,
    val boundingBox: Rect?
)

data class OcrOutcome(
    val keyword: String,
    val lines: List<String>,
    val matches: List<OcrMatch>,
    val annotatedPreview: Bitmap,
    val elapsedMs: Long,
    val usedBrightTextFilter: Boolean
)

/**
 * 3단계 ML Kit 한국어 OCR 처리기입니다.
 * - 원본 또는 밝은 글자(흰색 닉네임) 강조 전처리 이미지로 글자를 인식합니다.
 * - 2글자 이상 키워드에 대해 대소문자/공백 무시 매칭을 수행합니다.
 * - 미리보기 이미지에 일반 텍스트(하늘색)와 일치 항목(초록색) 박스를 그려 반환합니다.
 */
class OcrProcessor {

    companion object {
        private const val OCR_MAX_SIDE = 1920
        private const val PREVIEW_MAX_SIDE = 720
        private const val BRIGHT_VALUE_MIN = 195
        private const val BRIGHT_SAT_MAX = 85
    }

    @Volatile
    private var recognizer: TextRecognizer? = null

    private fun getOrCreateRecognizer(): TextRecognizer {
        return recognizer ?: synchronized(this) {
            recognizer ?: TextRecognition.getClient(
                KoreanTextRecognizerOptions.Builder().build()
            ).also { recognizer = it }
        }
    }

    fun recognize(
        source: Bitmap,
        keyword: String,
        ignoreWhitespace: Boolean,
        useBrightTextFilter: Boolean,
        onSuccess: (OcrOutcome) -> Unit,
        onFailure: (Throwable) -> Unit
    ) {
        val startMs = System.currentTimeMillis()
        val trimmedKeyword = keyword.trim()

        val scaledForOcr = scaleDown(source, OCR_MAX_SIDE)
        val ocrInput = if (useBrightTextFilter) {
            buildBrightTextMask(scaledForOcr)
        } else {
            scaledForOcr
        }
        val previewBase = scaleDown(source, PREVIEW_MAX_SIDE)

        val inputImage = InputImage.fromBitmap(ocrInput, 0)
        val ocrW = ocrInput.width.coerceAtLeast(1)
        val ocrH = ocrInput.height.coerceAtLeast(1)

        getOrCreateRecognizer().process(inputImage)
            .addOnSuccessListener { visionText ->
                try {
                    val outcome = buildOutcome(
                        visionText = visionText,
                        previewBase = previewBase,
                        ocrW = ocrW,
                        ocrH = ocrH,
                        keyword = trimmedKeyword,
                        ignoreWhitespace = ignoreWhitespace,
                        useBrightTextFilter = useBrightTextFilter,
                        elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
                    )
                    onSuccess(outcome)
                } catch (t: Throwable) {
                    onFailure(t)
                }
            }
            .addOnFailureListener { error ->
                onFailure(error)
            }
    }

    private fun buildOutcome(
        visionText: Text,
        previewBase: Bitmap,
        ocrW: Int,
        ocrH: Int,
        keyword: String,
        ignoreWhitespace: Boolean,
        useBrightTextFilter: Boolean,
        elapsedMs: Long
    ): OcrOutcome {
        val annotated = Bitmap.createBitmap(
            previewBase.width.coerceAtLeast(1),
            previewBase.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(annotated)
        canvas.drawBitmap(previewBase, 0f, 0f, null)

        val scaleX = annotated.width.toFloat() / ocrW.toFloat()
        val scaleY = annotated.height.toFloat() / ocrH.toFloat()

        val normalPaint = Paint().apply {
            color = Color.parseColor("#38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = max(1.5f, annotated.width / 360f)
            isAntiAlias = true
        }

        val matchPaint = Paint().apply {
            color = Color.parseColor("#22C55E")
            style = Paint.Style.STROKE
            strokeWidth = max(3.5f, annotated.width / 160f)
            isAntiAlias = true
        }

        val lines = mutableListOf<String>()
        val matches = mutableListOf<OcrMatch>()
        val shouldMatch = keyword.length >= 2
        val normalizedKeyword = normalize(keyword, ignoreWhitespace)

        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val rawText = line.text.trim()
                if (rawText.isEmpty()) continue
                lines.add(rawText)

                val box = line.boundingBox
                val isMatch = shouldMatch &&
                    normalize(rawText, ignoreWhitespace).contains(normalizedKeyword, ignoreCase = true)

                if (box != null) {
                    val left = box.left * scaleX
                    val top = box.top * scaleY
                    val right = box.right * scaleX
                    val bottom = box.bottom * scaleY
                    canvas.drawRect(left, top, right, bottom, if (isMatch) matchPaint else normalPaint)
                }

                if (isMatch) {
                    matches.add(OcrMatch(rawText, box))
                }
            }
        }

        return OcrOutcome(
            keyword = keyword,
            lines = lines,
            matches = matches,
            annotatedPreview = annotated,
            elapsedMs = elapsedMs,
            usedBrightTextFilter = useBrightTextFilter
        )
    }

    private fun normalize(text: String, ignoreWhitespace: Boolean): String {
        return if (ignoreWhitespace) {
            text.filterNot { it.isWhitespace() }
        } else {
            text
        }
    }

    private fun buildBrightTextMask(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        for (i in pixels.indices) {
            val px = pixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val cMax = maxOf(r, g, b)
            val cMin = minOf(r, g, b)
            val sat = if (cMax == 0) 0 else ((cMax - cMin) * 255) / cMax

            // 밝고 채도가 낮은 픽셀(흰색/연회색 닉네임)을 검은 글씨로, 나머지를 흰 배경으로 변환
            pixels[i] = if (cMax >= BRIGHT_VALUE_MIN && sat <= BRIGHT_SAT_MAX) {
                Color.BLACK
            } else {
                Color.WHITE
            }
        }

        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun scaleDown(source: Bitmap, maxSide: Int): Bitmap {
        val longest = max(source.width, source.height)
        if (longest <= maxSide) return source
        val ratio = maxSide.toFloat() / longest.toFloat()
        val targetW = (source.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    fun close() {
        val current = synchronized(this) {
            val r = recognizer
            recognizer = null
            r
        }
        try {
            current?.close()
        } catch (_: Throwable) {
        }
    }
}
