package com.leeygoo.searchingmaps.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.leeygoo.searchingmaps.MainActivity
import com.leeygoo.searchingmaps.R
import com.leeygoo.searchingmaps.ocr.ImageSimilarity
import com.leeygoo.searchingmaps.ocr.OcrOutcome
import com.leeygoo.searchingmaps.ocr.OcrProcessor
import com.leeygoo.searchingmaps.overlay.FloatingOverlayManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CaptureState {
    @Volatile
    var isRunning: Boolean = false

    @Volatile
    var isAutoScanning: Boolean = false

    @Volatile
    var isFloatingVisible: Boolean = false

    @Volatile
    var useFloatingOverlay: Boolean = true

    @Volatile
    var targetKeyword: String = ""

    @Volatile
    var ignoreWhitespace: Boolean = true

    @Volatile
    var useBrightTextFilter: Boolean = false

    @Volatile
    var stopOnMatch: Boolean = true

    @Volatile
    var similarityThreshold: Double = 95.0

    @Volatile
    var settleDelayMs: Long = 900L

    @Volatile
    var maxSwipes: Int = 60

    @Volatile
    var maxRows: Int = 10

    @Volatile
    var scanRow: Int = 0

    @Volatile
    var scanSwipeCount: Int = 0

    @Volatile
    var scanDirectionLabel: String = ""

    @Volatile
    var lastAutoScanSummary: String = ""

    @Volatile
    var lastBitmap: Bitmap? = null

    @Volatile
    var lastWidth: Int = 0

    @Volatile
    var lastHeight: Int = 0

    @Volatile
    var lastTimestamp: String = ""

    @Volatile
    var hasOcrResult: Boolean = false

    @Volatile
    var lastOcrKeyword: String = ""

    @Volatile
    var lastOcrLineCount: Int = 0

    @Volatile
    var lastMatchCount: Int = 0

    @Volatile
    var lastOcrFullText: String = ""

    @Volatile
    var lastOcrElapsedMs: Long = 0L

    @Volatile
    var lastUsedFilter: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingLogs = ArrayDeque<String>()
    private var listener: ((String?, Boolean) -> Unit)? = null

    fun setListener(callback: ((logMessage: String?, updatePreview: Boolean) -> Unit)?) {
        mainHandler.post {
            listener = callback
            if (callback != null) {
                while (pendingLogs.isNotEmpty()) {
                    callback.invoke(pendingLogs.removeFirst(), false)
                }
            }
        }
    }

    fun emit(logMessage: String? = null, updatePreview: Boolean = false) {
        mainHandler.post {
            val currentListener = listener
            if (currentListener != null) {
                currentListener.invoke(logMessage, updatePreview)
            } else if (!logMessage.isNullOrEmpty()) {
                pendingLogs.addLast(logMessage)
                while (pendingLogs.size > 60) {
                    pendingLogs.removeFirst()
                }
            }
        }
    }
}

class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.leeygoo.searchingmaps.action.START_CAPTURE"
        const val ACTION_CAPTURE_NOW = "com.leeygoo.searchingmaps.action.CAPTURE_NOW"
        const val ACTION_CAPTURE_DELAYED = "com.leeygoo.searchingmaps.action.CAPTURE_DELAYED"
        const val ACTION_START_AUTOSCAN_NOW = "com.leeygoo.searchingmaps.action.START_AUTOSCAN_NOW"
        const val ACTION_START_AUTOSCAN_DELAYED = "com.leeygoo.searchingmaps.action.START_AUTOSCAN_DELAYED"
        const val ACTION_STOP_AUTOSCAN = "com.leeygoo.searchingmaps.action.STOP_AUTOSCAN"
        const val ACTION_SWIPE_TEST_DELAYED = "com.leeygoo.searchingmaps.action.SWIPE_TEST_DELAYED"
        const val ACTION_SHOW_FLOATING = "com.leeygoo.searchingmaps.action.SHOW_FLOATING"
        const val ACTION_HIDE_FLOATING = "com.leeygoo.searchingmaps.action.HIDE_FLOATING"
        const val ACTION_UPDATE_FLOATING = "com.leeygoo.searchingmaps.action.UPDATE_FLOATING"
        const val ACTION_STOP = "com.leeygoo.searchingmaps.action.STOP_CAPTURE"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CAPTURE_CHANNEL_ID = "screen_capture_channel"
        private const val MATCH_CHANNEL_ID = "keyword_match_channel"
        private const val CAPTURE_NOTIFICATION_ID = 1001
        private const val MATCH_NOTIFICATION_ID = 2001

        private const val DELAYED_START_MS = 3000L
        private const val FLOATING_START_DELAY_MS = 250L
        private const val RESIZE_SETTLE_MS = 250L
        private const val MAX_RETRY_COUNT = 12
        private const val AUTO_RETRY_AFTER_SWIPE = 5
        private const val RETRY_INTERVAL_MS = 150L

        private const val SWIPE_DURATION_MS = 500L
        private const val EDGE_CONFIRM_COUNT = 2
        private const val MAX_GESTURE_FAILS = 2

        private const val H_START_RATIO = 0.74f
        private const val H_END_RATIO = 0.26f
        private const val V_START_RATIO = 0.68f
        private const val V_END_RATIO = 0.32f
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private var displayWidth = 0
    private var displayHeight = 0
    private var displayDensity = 0

    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val ocrProcessor = OcrProcessor()
    private var floatingOverlay: FloatingOverlayManager? = null

    @Volatile
    private var isProcessing = false
    private var isForegroundStarted = false

    @Volatile
    private var scanSessionId = 0
    private var prevSignature: IntArray? = null
    private var horizontalDir = 1
    private var movingVertically = false
    private var unchangedStreak = 0
    private var gestureFailStreak = 0

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopAutoScanInternal("시스템 화면 공유 중단", showToastMsg = false)
            CaptureState.emit("시스템에서 화면 공유가 중단되어 캡처 서비스를 종료합니다.")
            stopCaptureAndSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        val thread = HandlerThread("ScreenCaptureThread")
        thread.start()
        captureThread = thread
        captureHandler = Handler(thread.looper)

        floatingOverlay = FloatingOverlayManager(
            context = this,
            onStartAutoScan = { scheduleAutoScan(FLOATING_START_DELAY_MS) },
            onStopAutoScan = { stopAutoScanInternal("플로팅 버튼으로 중지됨", showToastMsg = true) },
            onSingleOcr = { scheduleSingleCapture(FLOATING_START_DELAY_MS) },
            onOpenApp = { openMainActivity() },
            onHideRequested = { hideFloatingOverlay(notifyUser = true) }
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        floatingOverlay?.reclampToScreen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> handleStart(intent)
            ACTION_CAPTURE_NOW -> scheduleSingleCapture(0L)
            ACTION_CAPTURE_DELAYED -> scheduleSingleCapture(DELAYED_START_MS)
            ACTION_START_AUTOSCAN_NOW -> scheduleAutoScan(0L)
            ACTION_START_AUTOSCAN_DELAYED -> scheduleAutoScan(DELAYED_START_MS)
            ACTION_STOP_AUTOSCAN -> stopAutoScanInternal("사용자 요청으로 중지됨", showToastMsg = true)
            ACTION_SWIPE_TEST_DELAYED -> scheduleSwipeTest(DELAYED_START_MS)
            ACTION_SHOW_FLOATING -> showFloatingOverlay(notifyIfNoPerm = true)
            ACTION_HIDE_FLOATING -> hideFloatingOverlay(notifyUser = false)
            ACTION_UPDATE_FLOATING -> floatingOverlay?.refresh()
            ACTION_STOP -> {
                stopAutoScanInternal("서비스 종료", showToastMsg = false)
                CaptureState.emit("화면 캡처·OCR 서비스를 중지했습니다.")
                stopCaptureAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent?) {
        if (intent == null) {
            CaptureState.emit("캡처 시작 정보(Intent)가 비어 있습니다.")
            stopCaptureAndSelf()
            return
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData = getIntentExtraCompat(intent, EXTRA_RESULT_DATA)

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            CaptureState.emit("화면 캡처 권한 결과가 올바르지 않습니다. 다시 연결해 주세요.")
            stopCaptureAndSelf()
            return
        }

        if (CaptureState.isRunning && mediaProjection != null) {
            if (CaptureState.useFloatingOverlay) {
                showFloatingOverlay(notifyIfNoPerm = false)
            }
            CaptureState.emit("화면 캡처 서비스가 이미 실행 중입니다.")
            return
        }

        try {
            val notification = buildCaptureNotification(getString(R.string.notif_text_ready), scanning = false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    CAPTURE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(CAPTURE_NOTIFICATION_ID, notification)
            }
            isForegroundStarted = true

            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                CaptureState.emit("MediaProjection 객체를 생성하지 못했습니다.")
                stopCaptureAndSelf()
                return
            }

            mediaProjection = projection
            projection.registerCallback(projectionCallback, captureHandler)

            setupVirtualDisplay(projection)
            CaptureState.isRunning = true

            if (CaptureState.useFloatingOverlay && Settings.canDrawOverlays(this)) {
                showFloatingOverlay(notifyIfNoPerm = false)
                CaptureState.emit("캡처 연결 완료! 게임 화면 위 플로팅 버튼이 표시되었습니다.")
            } else if (CaptureState.useFloatingOverlay) {
                CaptureState.emit("캡처 연결 완료! 플로팅 버튼을 쓰려면 4번 [다른 앱 위에 표시] 권한을 켜 주세요.")
            } else {
                CaptureState.emit("캡처 연결 완료! [플로팅 표시] 또는 [3초 뒤 자동 탐색]으로 시작하세요.")
            }
        } catch (t: Throwable) {
            CaptureState.emit("캡처 서비스 시작 오류: ${t::class.java.simpleName} - ${t.message}")
            stopCaptureAndSelf()
        }
    }

    private fun showFloatingOverlay(notifyIfNoPerm: Boolean) {
        if (!CaptureState.isRunning) {
            CaptureState.emit("먼저 2번 [캡처 연결]을 켜 주세요.")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            CaptureState.isFloatingVisible = false
            if (notifyIfNoPerm) {
                CaptureState.emit("4번 [다른 앱 위에 표시] 권한이 꺼져 있습니다.")
                showToast("다른 앱 위에 표시 권한을 먼저 허용해 주세요.")
            }
            return
        }
        val shown = floatingOverlay?.show() == true
        CaptureState.isFloatingVisible = shown
        if (shown) {
            CaptureState.emit("플로팅 버튼을 화면에 표시했습니다. (끌어서 이동 가능)")
        }
    }

    private fun hideFloatingOverlay(notifyUser: Boolean) {
        floatingOverlay?.hide()
        CaptureState.isFloatingVisible = false
        CaptureState.emit("플로팅 버튼을 숨겼습니다.")
        if (notifyUser) {
            showToast("플로팅 숨김 (앱에서 다시 표시 가능)")
        }
    }

    private fun openMainActivity() {
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            startActivity(intent)
        } catch (t: Throwable) {
            CaptureState.emit("앱 화면 열기 실패: ${t.message}")
        }
    }

    private fun setupVirtualDisplay(projection: MediaProjection) {
        val (width, height, density) = getScreenMetrics()
        val safeWidth = width.coerceAtLeast(1)
        val safeHeight = height.coerceAtLeast(1)

        imageReader?.close()
        virtualDisplay?.release()

        val reader = ImageReader.newInstance(safeWidth, safeHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        displayWidth = safeWidth
        displayHeight = safeHeight
        displayDensity = density

        virtualDisplay = projection.createVirtualDisplay(
            "LygMapCaptureDisplay",
            safeWidth,
            safeHeight,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler
        )
    }

    private fun ensureDisplayMatchesOrientation(): Boolean {
        val vd = virtualDisplay ?: return false
        val (rawW, rawH, density) = getScreenMetrics()
        val safeW = rawW.coerceAtLeast(1)
        val safeH = rawH.coerceAtLeast(1)

        if (safeW == displayWidth && safeH == displayHeight && density == displayDensity) {
            return false
        }

        return try {
            val oldReader = imageReader
            val newReader = ImageReader.newInstance(safeW, safeH, PixelFormat.RGBA_8888, 2)
            vd.resize(safeW, safeH, density)
            vd.setSurface(newReader.surface)
            imageReader = newReader
            displayWidth = safeW
            displayHeight = safeH
            displayDensity = density
            oldReader?.close()
            prevSignature = null
            floatingOverlay?.reclampToScreen()
            CaptureState.emit("화면 회전 감지: 캡처 해상도를 ${safeW}×${safeH}로 자동 조정했습니다.")
            true
        } catch (t: Throwable) {
            CaptureState.emit("회전 해상도 조정 생략: ${t::class.java.simpleName} - ${t.message}")
            false
        }
    }

    private fun scheduleSwipeTest(delayMs: Long) {
        val handler = captureHandler ?: return
        val acc = MapAccessibilityService.instance
        if (acc == null) {
            CaptureState.emit("접근성 서비스가 연결되어 있지 않습니다. 설정 > 접근성 > 지도 키워드 탐색기를 껐다 다시 켜 주세요.")
            showToast("접근성 서비스 재연결이 필요합니다.")
            return
        }
        CaptureState.emit("3초 뒤 화면을 우측으로 1회 스와이프(손가락 우→좌)합니다. 게임 지도로 이동해 보세요.")
        handler.postDelayed({
            val (w, h, _) = getScreenMetrics()
            val startX = w * H_START_RATIO
            val endX = w * H_END_RATIO
            val y = h * 0.50f
            acc.performSwipe(startX, y, endX, y, SWIPE_DURATION_MS) { success ->
                if (success) {
                    CaptureState.emit("1회 스와이프 테스트 완료 (${w}×${h}, X: ${startX.toInt()}→${endX.toInt()})")
                    showToast("1회 스와이프 완료")
                } else {
                    CaptureState.emit("1회 스와이프 실패 또는 취소됨 (화면 보호/팝업 여부 확인)")
                    showToast("스와이프 실패")
                }
            }
        }, delayMs)
    }

    private fun scheduleSingleCapture(delayMs: Long) {
        if (!CaptureState.isRunning || imageReader == null) {
            CaptureState.emit("먼저 2번 [캡처 연결] 버튼으로 서비스를 시작해 주세요.")
            return
        }
        if (CaptureState.isAutoScanning) {
            CaptureState.emit("자동 탐색 중에는 먼저 [정지]를 눌러 주세요.")
            showToast("자동 탐색 중입니다. 먼저 정지해 주세요.")
            return
        }
        val handler = captureHandler ?: return
        if (isProcessing) {
            CaptureState.emit("이전 캡처·OCR 작업이 진행 중입니다. 잠시 후 다시 눌러 주세요.")
            return
        }

        isProcessing = true
        val keyword = CaptureState.targetKeyword.trim()
        if (delayMs >= 1000L) {
            val label = if (keyword.length >= 2) "'$keyword' 검색" else "전체 글자 인식"
            CaptureState.emit("3초 뒤 단일 화면 OCR($label)을 실행합니다. 게임 화면으로 전환해 보세요.")
        } else {
            CaptureState.emit("현재 화면 단일 캡처 및 한국어 OCR을 시작합니다.")
        }

        handler.postDelayed({
            if (ensureDisplayMatchesOrientation()) {
                handler.postDelayed({ tryCaptureSingleOcr(attempt = 0) }, RESIZE_SETTLE_MS)
            } else {
                tryCaptureSingleOcr(attempt = 0)
            }
        }, delayMs)
    }

    private fun scheduleAutoScan(delayMs: Long) {
        if (!CaptureState.isRunning || imageReader == null) {
            CaptureState.emit("먼저 2번 [캡처 연결] 버튼으로 화면 공유를 연결해 주세요.")
            showToast("먼저 [캡처 연결]을 눌러 주세요.")
            return
        }
        val keyword = CaptureState.targetKeyword.trim()
        if (keyword.length < 2) {
            CaptureState.emit("자동 탐색을 시작하려면 2글자 이상 키워드를 입력해 주세요.")
            showToast("먼저 앱에서 키워드를 2글자 이상 입력해 주세요.")
            return
        }
        if (MapAccessibilityService.instance == null) {
            CaptureState.emit("접근성 서비스가 연결되어 있지 않습니다. 설정 > 접근성 > 지도 키워드 탐색기를 껐다 다시 켜 주세요.")
            showToast("접근성 서비스 재연결이 필요합니다.")
            return
        }
        if (CaptureState.isAutoScanning) {
            CaptureState.emit("이미 자동 탐색이 실행 중입니다.")
            return
        }
        val handler = captureHandler ?: return

        val mySession = ++scanSessionId
        CaptureState.isAutoScanning = true
        CaptureState.scanRow = 1
        CaptureState.scanSwipeCount = 0
        CaptureState.scanDirectionLabel = "우측"
        prevSignature = null
        horizontalDir = 1
        movingVertically = false
        unchangedStreak = 0
        gestureFailStreak = 0
        isProcessing = false

        val guide = if (delayMs >= 1000L) {
            "3초 뒤 '${keyword}' 자동 탐색을 시작합니다! 지금 게임 지도 화면으로 전환하세요."
        } else {
            "'${keyword}' 자동 탐색을 시작합니다!"
        }
        CaptureState.emit(guide, updatePreview = true)
        floatingOverlay?.refresh()
        showToast(if (delayMs >= 1000L) "3초 뒤 자동 탐색 시작!" else "'${keyword}' 자동 탐색 시작!")
        updateCaptureNotification(
            getString(R.string.notif_text_autoscan, keyword, "시작 준비 중"),
            scanning = true
        )

        handler.postDelayed({
            if (!isSessionActive(mySession)) return@postDelayed
            if (ensureDisplayMatchesOrientation()) {
                handler.postDelayed({ captureAutoScanFrame(mySession, attempt = 0, afterSwipe = false) }, RESIZE_SETTLE_MS)
            } else {
                captureAutoScanFrame(mySession, attempt = 0, afterSwipe = false)
            }
        }, delayMs)
    }

    private fun isSessionActive(sessionId: Int): Boolean {
        return CaptureState.isRunning && CaptureState.isAutoScanning && sessionId == scanSessionId
    }

    private fun stopAutoScanInternal(reason: String, showToastMsg: Boolean) {
        val wasScanning = CaptureState.isAutoScanning
        scanSessionId++
        CaptureState.isAutoScanning = false
        isProcessing = false
        prevSignature = null
        movingVertically = false
        unchangedStreak = 0
        gestureFailStreak = 0

        if (wasScanning) {
            val timestamp = timeFormat.format(Date())
            CaptureState.lastAutoScanSummary = "$reason (${CaptureState.scanRow}행 · ${CaptureState.scanSwipeCount}회 · $timestamp)"
            CaptureState.emit("자동 탐색 종료: ${CaptureState.lastAutoScanSummary}", updatePreview = true)
            floatingOverlay?.refresh()
            if (CaptureState.isRunning) {
                updateCaptureNotification(
                    "탐색 종료: $reason ($timestamp)",
                    scanning = false
                )
            }
            if (showToastMsg) {
                showToast("자동 탐색 중지: $reason")
            }
        }
    }

    private fun tryCaptureSingleOcr(attempt: Int) {
        val reader = imageReader
        val handler = captureHandler
        if (!CaptureState.isRunning || reader == null || handler == null) {
            isProcessing = false
            return
        }

        val captured = acquireBitmap(reader)
        if (captured == null) {
            if (attempt < MAX_RETRY_COUNT) {
                handler.postDelayed({ tryCaptureSingleOcr(attempt + 1) }, RETRY_INTERVAL_MS)
            } else {
                isProcessing = false
                CaptureState.emit("새 화면 프레임을 가져오지 못했습니다. 화면을 살짝 움직인 뒤 다시 시도해 주세요.")
            }
            return
        }

        val origWidth = captured.width
        val origHeight = captured.height
        val keyword = CaptureState.targetKeyword.trim()

        ocrProcessor.recognize(
            source = captured,
            keyword = keyword,
            ignoreWhitespace = CaptureState.ignoreWhitespace,
            useBrightTextFilter = CaptureState.useBrightTextFilter,
            onSuccess = { outcome ->
                handleOcrSuccess(origWidth, origHeight, outcome, fromAutoScan = false)
                recycleSafely(captured)
            },
            onFailure = { error ->
                isProcessing = false
                recycleSafely(captured)
                CaptureState.emit("OCR 인식 오류: ${error::class.java.simpleName} - ${error.message}")
            }
        )
    }

    private fun captureAutoScanFrame(sessionId: Int, attempt: Int, afterSwipe: Boolean) {
        if (!isSessionActive(sessionId)) return
        val reader = imageReader
        val handler = captureHandler
        if (reader == null || handler == null) {
            stopAutoScanInternal("캡처 장치 없음", showToastMsg = true)
            return
        }

        val captured = acquireBitmap(reader)
        if (captured == null) {
            val maxTry = if (afterSwipe) AUTO_RETRY_AFTER_SWIPE else MAX_RETRY_COUNT
            if (attempt < maxTry) {
                handler.postDelayed({ captureAutoScanFrame(sessionId, attempt + 1, afterSwipe) }, RETRY_INTERVAL_MS)
            } else if (afterSwipe && prevSignature != null) {
                CaptureState.emit("스와이프 후 새 프레임 없음 — 화면 변화 없음(유사도 100%)으로 처리합니다.")
                handleUnchangedScreen(sessionId, 100.0)
            } else {
                stopAutoScanInternal("초기 화면 캡처 실패", showToastMsg = true)
            }
            return
        }

        val currSig = try {
            ImageSimilarity.computeSignature(captured)
        } catch (t: Throwable) {
            recycleSafely(captured)
            stopAutoScanInternal("유사도 계산 오류: ${t.message}", showToastMsg = true)
            return
        }

        val previous = prevSignature
        if (previous != null) {
            val sim = ImageSimilarity.similarityPercent(previous, currSig)
            val threshold = CaptureState.similarityThreshold
            if (sim >= threshold) {
                recycleSafely(captured)
                handleUnchangedScreen(sessionId, sim)
                return
            }

            prevSignature = currSig
            unchangedStreak = 0
            if (movingVertically) {
                movingVertically = false
                horizontalDir = -horizontalDir
                CaptureState.scanRow += 1
                CaptureState.scanDirectionLabel = if (horizontalDir > 0) "우측" else "좌측"
                floatingOverlay?.refresh()
                CaptureState.emit(
                    String.format(
                        Locale.getDefault(),
                        "다음 행(%d행) 이동 완료 (유사도 %.1f%%) — 방향 전환: %s",
                        CaptureState.scanRow,
                        sim,
                        CaptureState.scanDirectionLabel
                    )
                )
            } else {
                CaptureState.emit(
                    String.format(
                        Locale.getDefault(),
                        "이동 확인 (유사도 %.1f%%) — OCR 분석 중",
                        sim
                    )
                )
            }
        } else {
            prevSignature = currSig
            CaptureState.emit("시작 화면(1행) 캡처 완료 — OCR 분석 중")
        }

        val origWidth = captured.width
        val origHeight = captured.height
        val keyword = CaptureState.targetKeyword.trim()
        isProcessing = true

        ocrProcessor.recognize(
            source = captured,
            keyword = keyword,
            ignoreWhitespace = CaptureState.ignoreWhitespace,
            useBrightTextFilter = CaptureState.useBrightTextFilter,
            onSuccess = { outcome ->
                val h = captureHandler
                if (h == null) {
                    isProcessing = false
                    recycleSafely(captured)
                    return@recognize
                }
                h.post {
                    if (!isSessionActive(sessionId)) {
                        isProcessing = false
                        recycleSafely(captured)
                        return@post
                    }
                    handleOcrSuccess(origWidth, origHeight, outcome, fromAutoScan = true)
                    recycleSafely(captured)

                    if (CaptureState.stopOnMatch && outcome.keyword.length >= 2 && outcome.matches.isNotEmpty()) {
                        stopAutoScanInternal("키워드 '${outcome.keyword}' 발견!", showToastMsg = true)
                        return@post
                    }
                    dispatchNextAutoSwipe(sessionId)
                }
            },
            onFailure = { error ->
                val h = captureHandler
                if (h == null) {
                    isProcessing = false
                    recycleSafely(captured)
                    return@recognize
                }
                h.post {
                    isProcessing = false
                    recycleSafely(captured)
                    if (!isSessionActive(sessionId)) return@post
                    CaptureState.emit("OCR 오류 (계속 진행): ${error::class.java.simpleName} - ${error.message}")
                    dispatchNextAutoSwipe(sessionId)
                }
            }
        )
    }

    private fun handleUnchangedScreen(sessionId: Int, similarity: Double) {
        if (!isSessionActive(sessionId)) return
        unchangedStreak += 1
        val formattedSim = String.format(Locale.getDefault(), "%.1f%%", similarity)

        if (unchangedStreak < EDGE_CONFIRM_COUNT) {
            CaptureState.emit("화면 정지 의심 (유사도 $formattedSim, $unchangedStreak/$EDGE_CONFIRM_COUNT) — 1회 재확인")
            dispatchNextAutoSwipe(sessionId)
            return
        }

        unchangedStreak = 0
        if (movingVertically) {
            stopAutoScanInternal("맵 하단 끝 감지 완료", showToastMsg = true)
        } else {
            if (CaptureState.scanRow >= CaptureState.maxRows) {
                stopAutoScanInternal("최대 탐색 행(${CaptureState.maxRows}행) 도달", showToastMsg = true)
                return
            }
            movingVertically = true
            CaptureState.scanDirectionLabel = "아래 행 이동"
            CaptureState.emit("수평 끝 확인 (유사도 $formattedSim) — 아래 행으로 이동합니다.")
            dispatchNextAutoSwipe(sessionId)
        }
    }

    private fun dispatchNextAutoSwipe(sessionId: Int) {
        if (!isSessionActive(sessionId)) return
        val handler = captureHandler ?: return

        if (CaptureState.scanSwipeCount >= CaptureState.maxSwipes) {
            stopAutoScanInternal("최대 이동 횟수(${CaptureState.maxSwipes}회) 도달", showToastMsg = true)
            return
        }

        val acc = MapAccessibilityService.instance
        if (acc == null) {
            stopAutoScanInternal("접근성 서비스 연결 끊김", showToastMsg = true)
            return
        }

        if (ensureDisplayMatchesOrientation()) {
            handler.postDelayed({ dispatchNextAutoSwipe(sessionId) }, RESIZE_SETTLE_MS)
            return
        }

        val (w, h, _) = getScreenMetrics()
        val startX: Float
        val endX: Float
        val startY: Float
        val endY: Float
        val dirLabel: String

        if (movingVertically) {
            startX = w * 0.50f
            endX = w * 0.50f
            startY = h * V_START_RATIO
            endY = h * V_END_RATIO
            dirLabel = "하단 이동"
        } else if (horizontalDir > 0) {
            startX = w * H_START_RATIO
            endX = w * H_END_RATIO
            startY = h * 0.50f
            endY = h * 0.50f
            dirLabel = "우측"
        } else {
            startX = w * H_END_RATIO
            endX = w * H_START_RATIO
            startY = h * 0.50f
            endY = h * 0.50f
            dirLabel = "좌측"
        }

        CaptureState.scanSwipeCount += 1
        CaptureState.scanDirectionLabel = dirLabel
        floatingOverlay?.refresh()
        updateCaptureNotification(
            getString(R.string.notif_text_autoscan, CaptureState.targetKeyword, dirLabel),
            scanning = true
        )
        CaptureState.emit(updatePreview = false)

        drainStaleFrames()

        acc.performSwipe(startX, startY, endX, endY, SWIPE_DURATION_MS) { success ->
            if (!isSessionActive(sessionId)) return@performSwipe
            if (!success) {
                gestureFailStreak += 1
                if (gestureFailStreak >= MAX_GESTURE_FAILS) {
                    stopAutoScanInternal("스와이프 제스처 연속 실패", showToastMsg = true)
                    return@performSwipe
                }
                CaptureState.emit("스와이프 취소/실패 ($gestureFailStreak/$MAX_GESTURE_FAILS) — 재시도합니다.")
            } else {
                gestureFailStreak = 0
            }

            handler.postDelayed(
                { captureAutoScanFrame(sessionId, attempt = 0, afterSwipe = true) },
                CaptureState.settleDelayMs
            )
        }
    }

    private fun drainStaleFrames() {
        val reader = imageReader ?: return
        try {
            var img = reader.acquireLatestImage()
            while (img != null) {
                img.close()
                img = reader.acquireLatestImage()
            }
        } catch (_: Throwable) {
        }
    }

    private fun acquireBitmap(reader: ImageReader): Bitmap? {
        var image: Image? = null
        return try {
            image = reader.acquireLatestImage() ?: return null
            val origWidth = image.width
            val origHeight = image.height
            val plane = image.planes[0]
            val buffer = plane.buffer
            buffer.rewind()
            val pixelStride = plane.pixelStride.coerceAtLeast(1)
            val rowStride = plane.rowStride
            val rowPadding = (rowStride - pixelStride * origWidth).coerceAtLeast(0)
            val bitmapWidth = origWidth + rowPadding / pixelStride

            val rawBitmap = Bitmap.createBitmap(bitmapWidth, origHeight, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)

            if (bitmapWidth != origWidth) {
                val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, origWidth, origHeight)
                rawBitmap.recycle()
                cropped
            } else {
                rawBitmap
            }
        } catch (t: Throwable) {
            CaptureState.emit("캡처 처리 오류: ${t::class.java.simpleName} - ${t.message}")
            null
        } finally {
            image?.close()
        }
    }

    private fun recycleSafely(bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            try {
                bitmap.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    private fun handleOcrSuccess(
        origWidth: Int,
        origHeight: Int,
        outcome: OcrOutcome,
        fromAutoScan: Boolean
    ) {
        val timestamp = timeFormat.format(Date())
        CaptureState.lastBitmap = outcome.annotatedPreview
        CaptureState.lastWidth = origWidth
        CaptureState.lastHeight = origHeight
        CaptureState.lastTimestamp = timestamp
        CaptureState.hasOcrResult = true
        CaptureState.lastOcrKeyword = outcome.keyword
        CaptureState.lastOcrLineCount = outcome.lines.size
        CaptureState.lastMatchCount = outcome.matches.size
        CaptureState.lastOcrFullText = outcome.lines.joinToString("\n")
        CaptureState.lastOcrElapsedMs = outcome.elapsedMs
        CaptureState.lastUsedFilter = outcome.usedBrightTextFilter
        isProcessing = false

        val filterLabel = if (outcome.usedBrightTextFilter) "밝은 글자 강조" else "원본"
        if (outcome.keyword.length >= 2) {
            if (outcome.matches.isNotEmpty()) {
                val sampleLine = outcome.matches.first().text
                if (!fromAutoScan) {
                    updateCaptureNotification(
                        getString(R.string.notif_text_done_match, outcome.keyword, outcome.matches.size, timestamp),
                        scanning = false
                    )
                }
                showMatchAlertNotification(outcome.keyword, outcome.matches.size, sampleLine, timestamp)
                CaptureState.emit(
                    logMessage = "키워드 발견! '${outcome.keyword}' ${outcome.matches.size}건 (총 ${outcome.lines.size}줄, ${outcome.elapsedMs}ms, $filterLabel)",
                    updatePreview = true
                )
                showToast("키워드 발견: '${outcome.keyword}' (${outcome.matches.size}건)")
            } else {
                if (!fromAutoScan) {
                    updateCaptureNotification(
                        getString(R.string.notif_text_done_miss, outcome.keyword, outcome.lines.size, timestamp),
                        scanning = false
                    )
                    showToast("미발견: '${outcome.keyword}' 없음 (${outcome.lines.size}줄)")
                }
                CaptureState.emit(
                    logMessage = "미발견: '${outcome.keyword}' 없음 (총 ${outcome.lines.size}줄, ${outcome.elapsedMs}ms, $filterLabel)",
                    updatePreview = true
                )
            }
        } else {
            if (!fromAutoScan) {
                updateCaptureNotification(
                    getString(R.string.notif_text_done_scan, outcome.lines.size, timestamp),
                    scanning = false
                )
                showToast("OCR 완료: ${outcome.lines.size}줄 인식됨")
            }
            CaptureState.emit(
                logMessage = "전체 OCR 완료: ${outcome.lines.size}줄 인식 (키워드 2글자 미만, ${outcome.elapsedMs}ms, $filterLabel)",
                updatePreview = true
            )
        }
    }

    private fun showToast(text: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
        }
    }

    private fun getScreenMetrics(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), resources.configuration.densityDpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }
    }

    private fun getIntentExtraCompat(intent: Intent, key: String): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(key)
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val captureChannel = NotificationChannel(
                CAPTURE_CHANNEL_ID,
                getString(R.string.notif_channel_capture),
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(captureChannel)

            val matchChannel = NotificationChannel(
                MATCH_CHANNEL_ID,
                getString(R.string.notif_channel_match),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
            }
            manager.createNotificationChannel(matchChannel)
        }
    }

    private fun buildCaptureNotification(contentText: String, scanning: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopServiceIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopServicePendingIntent = PendingIntent.getService(
            this,
            2,
            stopServiceIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (scanning) {
            getString(
                R.string.notif_title_autoscan,
                CaptureState.scanRow,
                CaptureState.scanSwipeCount,
                CaptureState.maxSwipes
            )
        } else {
            getString(R.string.notif_title_capturing)
        }

        val builder = NotificationCompat.Builder(this, CAPTURE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (scanning) {
            val stopScanIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ACTION_STOP_AUTOSCAN
            }
            val stopScanPendingIntent = PendingIntent.getService(
                this,
                3,
                stopScanIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.notif_action_stop_scan), stopScanPendingIntent)
            builder.addAction(0, getString(R.string.notif_action_stop), stopServicePendingIntent)
        } else {
            val autoScanIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ACTION_START_AUTOSCAN_NOW
            }
            val autoScanPendingIntent = PendingIntent.getService(
                this,
                4,
                autoScanIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val ocrIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ACTION_CAPTURE_NOW
            }
            val ocrPendingIntent = PendingIntent.getService(
                this,
                1,
                ocrIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.notif_action_autoscan), autoScanPendingIntent)
            builder.addAction(0, getString(R.string.notif_action_ocr), ocrPendingIntent)
            builder.addAction(0, getString(R.string.notif_action_stop), stopServicePendingIntent)
        }

        return builder.build()
    }

    private fun updateCaptureNotification(contentText: String, scanning: Boolean) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(CAPTURE_NOTIFICATION_ID, buildCaptureNotification(contentText, scanning))
    }

    private fun showMatchAlertNotification(
        keyword: String,
        matchCount: Int,
        sampleLine: String,
        timestamp: String
    ) {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = getString(R.string.match_notif_title, keyword, matchCount)
        val body = getString(R.string.match_notif_text, sampleLine.take(60), timestamp)

        val notification = NotificationCompat.Builder(this, MATCH_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(MATCH_NOTIFICATION_ID, notification)
    }

    private fun cleanupProjection() {
        floatingOverlay?.hide()
        CaptureState.isFloatingVisible = false
        CaptureState.isRunning = false
        CaptureState.isAutoScanning = false
        scanSessionId++
        isProcessing = false
        prevSignature = null

        val mp = mediaProjection
        val vd = virtualDisplay
        val ir = imageReader
        mediaProjection = null
        virtualDisplay = null
        imageReader = null

        try {
            mp?.unregisterCallback(projectionCallback)
        } catch (_: Throwable) {
        }
        try {
            vd?.release()
        } catch (_: Throwable) {
        }
        try {
            ir?.close()
        } catch (_: Throwable) {
        }
        try {
            mp?.stop()
        } catch (_: Throwable) {
        }
    }

    private fun stopCaptureAndSelf() {
        cleanupProjection()
        if (isForegroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundStarted = false
        }
        stopSelf()
        CaptureState.emit(updatePreview = true)
    }

    override fun onDestroy() {
        cleanupProjection()
        ocrProcessor.close()
        captureHandler?.removeCallbacksAndMessages(null)
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        floatingOverlay = null
        super.onDestroy()
    }
}
