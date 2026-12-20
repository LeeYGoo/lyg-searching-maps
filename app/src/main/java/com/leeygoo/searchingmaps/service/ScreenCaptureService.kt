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
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.leeygoo.searchingmaps.MainActivity
import com.leeygoo.searchingmaps.R
import com.leeygoo.searchingmaps.ocr.OcrOutcome
import com.leeygoo.searchingmaps.ocr.OcrProcessor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CaptureState {
    @Volatile
    var isRunning: Boolean = false

    @Volatile
    var targetKeyword: String = ""

    @Volatile
    var ignoreWhitespace: Boolean = true

    @Volatile
    var useBrightTextFilter: Boolean = false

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
                while (pendingLogs.size > 40) {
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
        const val ACTION_STOP = "com.leeygoo.searchingmaps.action.STOP_CAPTURE"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CAPTURE_CHANNEL_ID = "screen_capture_channel"
        private const val MATCH_CHANNEL_ID = "keyword_match_channel"
        private const val CAPTURE_NOTIFICATION_ID = 1001
        private const val MATCH_NOTIFICATION_ID = 2001
        private const val DELAYED_CAPTURE_MS = 3000L
        private const val RESIZE_SETTLE_MS = 250L
        private const val MAX_RETRY_COUNT = 12
        private const val RETRY_INTERVAL_MS = 150L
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

    @Volatile
    private var isProcessing = false
    private var isForegroundStarted = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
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
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> handleStart(intent)
            ACTION_CAPTURE_NOW -> scheduleCapture(0L)
            ACTION_CAPTURE_DELAYED -> scheduleCapture(DELAYED_CAPTURE_MS)
            ACTION_STOP -> {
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
            CaptureState.emit("화면 캡처 서비스가 이미 실행 중입니다.")
            return
        }

        try {
            val notification = buildCaptureNotification(getString(R.string.notif_text_ready))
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
            CaptureState.emit("캡처·OCR 서비스 연결 완료! 키워드 입력 후 [3초 뒤 OCR] 또는 상단 알림 [지금 OCR]을 눌러 보세요.")
        } catch (t: Throwable) {
            CaptureState.emit("캡처 서비스 시작 오류: ${t::class.java.simpleName} - ${t.message}")
            stopCaptureAndSelf()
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
            CaptureState.emit("화면 회전 감지: 캡처 해상도를 ${safeW}×${safeH}로 자동 조정했습니다.")
            true
        } catch (t: Throwable) {
            CaptureState.emit("회전 해상도 조정 생략: ${t::class.java.simpleName} - ${t.message}")
            false
        }
    }

    private fun scheduleCapture(delayMs: Long) {
        if (!CaptureState.isRunning || imageReader == null) {
            CaptureState.emit("먼저 2번 [캡처 연결] 버튼으로 서비스를 시작해 주세요.")
            return
        }
        val handler = captureHandler ?: return
        if (isProcessing) {
            CaptureState.emit("이전 캡처·OCR 작업이 진행 중입니다. 잠시 후 다시 눌러 주세요.")
            return
        }

        isProcessing = true
        val keyword = CaptureState.targetKeyword.trim()
        if (delayMs > 0L) {
            val label = if (keyword.length >= 2) "'$keyword' 검색" else "전체 글자 인식"
            CaptureState.emit("3초 뒤 화면을 캡처해 OCR($label)을 실행합니다. 게임 화면으로 전환해 보세요.")
        } else {
            CaptureState.emit("현재 화면 캡처 및 한국어 OCR을 시작합니다.")
        }

        handler.postDelayed({
            if (ensureDisplayMatchesOrientation()) {
                handler.postDelayed({ tryCaptureAndRunOcr(attempt = 0) }, RESIZE_SETTLE_MS)
            } else {
                tryCaptureAndRunOcr(attempt = 0)
            }
        }, delayMs)
    }

    private fun tryCaptureAndRunOcr(attempt: Int) {
        val reader = imageReader
        val handler = captureHandler
        if (!CaptureState.isRunning || reader == null || handler == null) {
            isProcessing = false
            return
        }

        var image: Image? = null
        var fullBitmap: Bitmap? = null
        try {
            image = reader.acquireLatestImage()
            if (image == null) {
                if (attempt < MAX_RETRY_COUNT) {
                    handler.postDelayed({ tryCaptureAndRunOcr(attempt + 1) }, RETRY_INTERVAL_MS)
                } else {
                    isProcessing = false
                    CaptureState.emit("새 화면 프레임을 가져오지 못했습니다. 화면을 살짝 움직인 뒤 다시 시도해 주세요.")
                }
                return
            }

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

            fullBitmap = if (bitmapWidth != origWidth) {
                val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, origWidth, origHeight)
                rawBitmap.recycle()
                cropped
            } else {
                rawBitmap
            }
        } catch (t: Throwable) {
            isProcessing = false
            CaptureState.emit("캡처 처리 오류: ${t::class.java.simpleName} - ${t.message}")
            return
        } finally {
            image?.close()
        }

        val captured = fullBitmap ?: run {
            isProcessing = false
            return
        }
        val origWidth = captured.width
        val origHeight = captured.height
        val keyword = CaptureState.targetKeyword.trim()
        val ignoreWhitespace = CaptureState.ignoreWhitespace
        val useBrightFilter = CaptureState.useBrightTextFilter

        ocrProcessor.recognize(
            source = captured,
            keyword = keyword,
            ignoreWhitespace = ignoreWhitespace,
            useBrightTextFilter = useBrightFilter,
            onSuccess = { outcome ->
                handleOcrSuccess(origWidth, origHeight, outcome)
            },
            onFailure = { error ->
                isProcessing = false
                CaptureState.emit("OCR 인식 오류: ${error::class.java.simpleName} - ${error.message}")
            }
        )
    }

    private fun handleOcrSuccess(origWidth: Int, origHeight: Int, outcome: OcrOutcome) {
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
                updateCaptureNotification(
                    getString(R.string.notif_text_done_match, outcome.keyword, outcome.matches.size, timestamp)
                )
                showMatchAlertNotification(outcome.keyword, outcome.matches.size, sampleLine, timestamp)
                CaptureState.emit(
                    logMessage = "키워드 발견! '${outcome.keyword}' ${outcome.matches.size}건 (총 ${outcome.lines.size}줄, ${outcome.elapsedMs}ms, $filterLabel)",
                    updatePreview = true
                )
                showToast("키워드 발견: '${outcome.keyword}' (${outcome.matches.size}건)")
            } else {
                updateCaptureNotification(
                    getString(R.string.notif_text_done_miss, outcome.keyword, outcome.lines.size, timestamp)
                )
                CaptureState.emit(
                    logMessage = "미발견: '${outcome.keyword}' 없음 (총 ${outcome.lines.size}줄, ${outcome.elapsedMs}ms, $filterLabel)",
                    updatePreview = true
                )
                showToast("미발견: '${outcome.keyword}' 없음 (${outcome.lines.size}줄)")
            }
        } else {
            updateCaptureNotification(getString(R.string.notif_text_done_scan, outcome.lines.size, timestamp))
            CaptureState.emit(
                logMessage = "전체 OCR 완료: ${outcome.lines.size}줄 인식 (키워드 2글자 미만, ${outcome.elapsedMs}ms, $filterLabel)",
                updatePreview = true
            )
            showToast("OCR 완료: ${outcome.lines.size}줄 인식됨")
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

    private fun buildCaptureNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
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

        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CAPTURE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(getString(R.string.notif_title_capturing))
            .setContentText(contentText)
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.notif_action_ocr), ocrPendingIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopPendingIntent)
            .build()
    }

    private fun updateCaptureNotification(contentText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(CAPTURE_NOTIFICATION_ID, buildCaptureNotification(contentText))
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
        CaptureState.isRunning = false
        isProcessing = false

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
        super.onDestroy()
    }
}
