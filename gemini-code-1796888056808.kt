package com.example.mapscanner

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.ImageReader
import android.media.ToneGenerator
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MapScannerService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "map_scanner_channel"
        private const val NOTIFICATION_ID = 1001

        // 스캔 파라미터
        private const val MAX_COLS = 30
        private const val MAX_ROWS = 30
        private const val EDGE_SIMILARITY_THRESHOLD = 0.95f
        private const val SWIPE_DURATION_MS = 600L
        private const val SCROLL_WAIT_MS = 850L
        private const val CROP_TOP_RATIO = 0.15f
        private const val CROP_BOTTOM_RATIO = 0.85f
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayLayout: LinearLayout
    private lateinit var overlayParams: WindowManager.LayoutParams

    private lateinit var statusText: TextView
    private lateinit var keywordInput: EditText
    private lateinit var startStopBtn: Button
    private lateinit var nextBtn: Button

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private var screenWidth = 0
    private var screenHeight = 0
    private var screenDensity = 0

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var scanJob: Job? = null
    private var resumeSignal: CompletableDeferred<Boolean>? = null

    // ML Kit 한국어 텍스트 인식기
    private val textRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi

        setupOverlayUI()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 14+ 규칙: MediaProjection 획득 전에 반드시 startForeground 먼저 호출
        startForegroundNotification()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == Activity.RESULT_OK && resultData != null && mediaProjection == null) {
            val mpManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mpManager.getMediaProjection(resultCode, resultData)?.apply {
                registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        stopSelf()
                    }
                }, null)
            }
            setupVirtualDisplay()
        }

        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "맵 닉네임 스캐너 실행 중",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("맵 닉네임 스캐너 활성")
            .setContentText("게임 화면 위의 플로팅 창에서 검색을 시작하세요.")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun setupVirtualDisplay() {
        imageReader = ImageReader.newInstance(
            screenWidth,
            screenHeight,
            PixelFormat.RGBA_8888,
            2
        )
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "MapScannerCapture",
            screenWidth,
            screenHeight,
            screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )
    }

    /**
     * 게임 위에 띄울 플로팅 컨트롤 패널을 코드로 구성합니다.
     */
    private fun setupOverlayUI() {
        overlayLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 22, 28, 22)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DD1E222A"))
                cornerRadius = 24f
                setStroke(2, Color.parseColor("#4A90E2"))
            }
        }

        // 상단 드래그 핸들 + 종료 버튼 줄
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleText = TextView(this).apply {
            text = "✥ 닉네임 맵 스캐너"
            setTextColor(Color.WHITE)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val closeBtn = TextView(this).apply {
            text = " ✕ "
            setTextColor(Color.parseColor("#FF6B6B"))
            textSize = 15f
            setOnClickListener { stopSelf() }
        }
        headerRow.addView(titleText)
        headerRow.addView(closeBtn)

        statusText = TextView(this).apply {
            text = "키워드(2글자 이상) 입력 후 시작"
            setTextColor(Color.parseColor("#A8E6CF"))
            textSize = 12f
            setPadding(0, 8, 0, 10)
        }

        keywordInput = EditText(this).apply {
            hint = "찾을 닉네임 키워드"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 13f
            isSingleLine = true
            // 오버레이에서 키보드 입력을 받기 위해 터치 시 포커스 허용
            setOnTouchListener { _, _ ->
                enableOverlayFocus(true)
                false
            }
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        startStopBtn = Button(this).apply {
            text = "시작"
            textSize = 12f
            setOnClickListener {
                enableOverlayFocus(false)
                if (scanJob?.isActive == true) {
                    stopScanning()
                } else {
                    startScanning()
                }
            }
        }

        nextBtn = Button(this).apply {
            text = "다음 계속"
            textSize = 12f
            isEnabled = false
            setOnClickListener {
                isEnabled = false
                resumeSignal?.complete(true)
            }
        }

        btnRow.addView(startStopBtn)
        btnRow.addView(nextBtn)

        overlayLayout.addView(headerRow)
        overlayLayout.addView(statusText)
        overlayLayout.addView(keywordInput)
        overlayLayout.addView(btnRow)

        overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 180
        }

        // 패널 드래그 이동 지원
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        titleText.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = overlayParams.x
                    initialY = overlayParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    overlayParams.x = initialX + (event.rawX - touchX).toInt()
                    overlayParams.y = initialY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(overlayLayout, overlayParams)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(overlayLayout, overlayParams)
    }

    /**
     * EditText 입력 시 소프트 키보드를 띄우고, 스캔 중에는 게임 터치를 방해하지 않도록 포커스를 해제합니다.
     */
    private fun enableOverlayFocus(focusable: Boolean) {
        overlayParams.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        windowManager.updateViewLayout(overlayLayout, overlayParams)
    }

    private fun startScanning() {
        val keyword = keywordInput.text.toString().trim()
        if (keyword.length < 2) {
            Toast.makeText(this, "키워드를 2글자 이상 입력하세요.", Toast.LENGTH_SHORT).show()
            return
        }

        val accessibility = AutoScrollAccessibilityService.instance
        if (accessibility == null) {
            Toast.makeText(this, "접근성 서비스가 꺼져 있습니다. 설정에서 켜주세요.", Toast.LENGTH_LONG).show()
            return
        }

        startStopBtn.text = "중지"
        nextBtn.isEnabled = false

        scanJob = serviceScope.launch(Dispatchers.Default) {
            runZigzagScanLoop(keyword, accessibility)
        }
    }

    private fun stopScanning() {
        scanJob?.cancel()
        resumeSignal?.cancel()
        startStopBtn.text = "시작"
        nextBtn.isEnabled = false
        statusText.text = "탐색 중지됨"
    }

    /**
     * Python 프로토타입과 동일한 지그재그 + 경계 감지 탐색 루프
     */
    private suspend fun runZigzagScanLoop(
        keyword: String,
        accessibility: AutoScrollAccessibilityService
    ) {
        val cleanKeyword = keyword.replace(" ", "").lowercase()

        val leftX = screenWidth * 0.2f
        val rightX = screenWidth * 0.8f
        val midX = screenWidth * 0.5f
        val topY = screenHeight * 0.25f
        val bottomY = screenHeight * 0.75f
        val midY = screenHeight * 0.5f

        var currentBmp = captureScreenBitmap() ?: run {
            withContext(Dispatchers.Main) {
                statusText.text = "화면 캡처 실패"
                stopScanning()
            }
            return
        }

        var goingRight = true
        var scannedCount = 0

        try {
            for (row in 0 until MAX_ROWS) {
                val dirSymbol = if (goingRight) "→" else "←"

                for (col in 0 until MAX_COLS) {
                    scannedCount++
                    val stepInfo = "행${row + 1}-칸${col + 1}[$dirSymbol]"

                    withContext(Dispatchers.Main) {
                        statusText.text = "$stepInfo 스캔 중..."
                    }

                    // 1. 상/하단 UI 제외 크롭 후 ML Kit 한국어 OCR 수행
                    val cropped = ImageUtils.cropMapArea(
                        currentBmp, CROP_TOP_RATIO, CROP_BOTTOM_RATIO
                    )
                    val detectedTexts = recognizeTexts(cropped)
                    cropped.recycle()

                    val matches = detectedTexts.filter {
                        it.replace(" ", "").lowercase().contains(cleanKeyword)
                    }

                    // 2. 일치하는 닉네임 발견 시 알림 + 일시정지
                    if (matches.isNotEmpty()) {
                        triggerAlert()
                        val foundSummary = matches.joinToString(", ")

                        val waitDeferred = CompletableDeferred<Boolean>()
                        resumeSignal = waitDeferred

                        withContext(Dispatchers.Main) {
                            statusText.text = "🎯 발견($stepInfo): $foundSummary"
                            nextBtn.isEnabled = true
                        }

                        // 사용자가 '다음 계속'을 누를 때까지 대기
                        waitDeferred.await()
                    }

                    if (col >= MAX_COLS - 1) break

                    // 3. 가로 스와이프 실행
                    if (goingRight) {
                        accessibility.swipe(rightX, midY, leftX, midY, SWIPE_DURATION_MS)
                    } else {
                        accessibility.swipe(leftX, midY, rightX, midY, SWIPE_DURATION_MS)
                    }
                    delay(SCROLL_WAIT_MS)

                    // 4. 이동 후 화면 캡처 및 유사도 비교로 가로 경계 판별
                    val nextBmp = captureScreenBitmap() ?: continue
                    val hSim = ImageUtils.computeMapSimilarity(
                        currentBmp, nextBmp, CROP_TOP_RATIO, CROP_BOTTOM_RATIO
                    )

                    if (hSim >= EDGE_SIMILARITY_THRESHOLD) {
                        nextBmp.recycle()
                        withContext(Dispatchers.Main) {
                            statusText.text = "🧱 가로 끝 도달 → 아래 줄 이동"
                        }
                        break
                    } else {
                        currentBmp.recycle()
                        currentBmp = nextBmp
                    }
                }

                if (row >= MAX_ROWS - 1) break

                // 5. 다음 행(아래쪽)으로 스와이프 후 세로 경계 판별
                accessibility.swipe(midX, bottomY, midX, topY, SWIPE_DURATION_MS)
                delay(SCROLL_WAIT_MS)

                val nextRowBmp = captureScreenBitmap() ?: break
                val vSim = ImageUtils.computeMapSimilarity(
                    currentBmp, nextRowBmp, CROP_TOP_RATIO, CROP_BOTTOM_RATIO
                )

                if (vSim >= EDGE_SIMILARITY_THRESHOLD) {
                    nextRowBmp.recycle()
                    withContext(Dispatchers.Main) {
                        statusText.text = "🏁 전체 맵 탐색 완료 (${scannedCount}구역)"
                        startStopBtn.text = "시작"
                        nextBtn.isEnabled = false
                    }
                    return
                }

                currentBmp.recycle()
                currentBmp = nextRowBmp
                goingRight = !goingRight
            }
        } finally {
            if (!currentBmp.isRecycled) currentBmp.recycle()
        }
    }

    /**
     * ImageReader에서 최신 프레임을 추출하고 rowStride 패딩을 보정해 Bitmap으로 변환합니다.
     */
    private fun captureScreenBitmap(): Bitmap? {
        val image = imageReader?.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * screenWidth

            val paddedBmp = Bitmap.createBitmap(
                screenWidth + rowPadding / pixelStride,
                screenHeight,
                Bitmap.Config.ARGB_8888
            )
            paddedBmp.copyPixelsFromBuffer(buffer)

            val cleanBmp = Bitmap.createBitmap(paddedBmp, 0, 0, screenWidth, screenHeight)
            paddedBmp.recycle()
            cleanBmp
        } finally {
            image.close()
        }
    }

    /**
     * ML Kit Task를 코루틴으로 변환해 텍스트 블록 목록을 반환합니다.
     */
    private suspend fun recognizeTexts(bitmap: Bitmap): List<String> =
        suspendCancellableCoroutine { cont ->
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            textRecognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val lines = visionText.textBlocks.flatMap { block ->
                        block.lines.map { it.text }
                    }
                    if (cont.isActive) cont.resume(lines)
                }
                .addOnFailureListener { e ->
                    if (cont.isActive) cont.resumeWithException(e)
                }
        }

    /**
     * 닉네임 발견 시 진동 + 비프음 알림을 울립니다.
     */
    private fun triggerAlert() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(400)
            }

            ToneGenerator(AudioManager.STREAM_ALARM, 90).startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        scanJob?.cancel()
        serviceScope.cancel()
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        if (::overlayLayout.isInitialized) {
            windowManager.removeView(overlayLayout)
        }
        super.onDestroy()
    }
}