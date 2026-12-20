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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

object CaptureState {
    @Volatile
    var isRunning: Boolean = false

    @Volatile
    var lastBitmap: Bitmap? = null

    @Volatile
    var lastWidth: Int = 0

    @Volatile
    var lastHeight: Int = 0

    @Volatile
    var lastTimestamp: String = ""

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
                while (pendingLogs.size > 30) {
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

        private const val CHANNEL_ID = "screen_capture_channel"
        private const val NOTIFICATION_ID = 1001
        private const val PREVIEW_MAX_SIDE = 720
        private const val DELAYED_CAPTURE_MS = 3000L
        private const val MAX_RETRY_COUNT = 12
        private const val RETRY_INTERVAL_MS = 150L
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private var isCapturing = false
    private var isForegroundStarted = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            CaptureState.emit("시스템에서 화면 공유가 중단되어 캡처 서비스를 종료합니다.")
            stopCaptureAndSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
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
                CaptureState.emit("화면 캡처 서비스를 중지했습니다.")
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
            val notification = buildNotification(getString(R.string.notif_text_ready))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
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
            CaptureState.emit("화면 캡처 서비스 연결 완료! [3초 뒤 캡처] 또는 상단 알림의 [지금 캡처]를 눌러 보세요.")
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

    private fun scheduleCapture(delayMs: Long) {
        if (!CaptureState.isRunning || imageReader == null) {
            CaptureState.emit("먼저 2번 [캡처 연결] 버튼으로 서비스를 시작해 주세요.")
            return
        }
        val handler = captureHandler ?: return
        if (isCapturing) {
            CaptureState.emit("이전 캡처가 진행 중입니다. 잠시 후 다시 눌러 주세요.")
            return
        }

        if (delayMs > 0L) {
            CaptureState.emit("3초 뒤 화면을 캡처합니다. 지금 다른 화면(홈 화면·게임)으로 전환해 보세요.")
        } else {
            CaptureState.emit("현재 화면 캡처를 시도합니다.")
        }

        handler.postDelayed({
            tryCaptureFrame(attempt = 0)
        }, delayMs)
    }

    private fun tryCaptureFrame(attempt: Int) {
        val reader = imageReader
        val handler = captureHandler
        if (!CaptureState.isRunning || reader == null || handler == null) {
            isCapturing = false
            return
        }

        isCapturing = true
        var image: Image? = null
        try {
            image = reader.acquireLatestImage()
            if (image == null) {
                if (attempt < MAX_RETRY_COUNT) {
                    handler.postDelayed({ tryCaptureFrame(attempt + 1) }, RETRY_INTERVAL_MS)
                } else {
                    isCapturing = false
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

            val fullBitmap = if (bitmapWidth != origWidth) {
                val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, origWidth, origHeight)
                rawBitmap.recycle()
                cropped
            } else {
                rawBitmap
            }

            val previewBitmap = scaleDownForPreview(fullBitmap, PREVIEW_MAX_SIDE)
            if (previewBitmap !== fullBitmap) {
                fullBitmap.recycle()
            }

            val timestamp = timeFormat.format(Date())
            CaptureState.lastBitmap = previewBitmap
            CaptureState.lastWidth = origWidth
            CaptureState.lastHeight = origHeight
            CaptureState.lastTimestamp = timestamp
            isCapturing = false

            updateNotification(getString(R.string.notif_text_done, origWidth, origHeight, timestamp))
            CaptureState.emit(
                logMessage = "화면 캡처 성공! 해상도 ${origWidth}×${origHeight} ($timestamp)",
                updatePreview = true
            )
            mainHandler.post {
                Toast.makeText(
                    applicationContext,
                    "화면 캡처 완료 (${origWidth}×${origHeight})",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (t: Throwable) {
            isCapturing = false
            CaptureState.emit("캡처 처리 오류: ${t::class.java.simpleName} - ${t.message}")
        } finally {
            image?.close()
        }
    }

    private fun scaleDownForPreview(source: Bitmap, maxSide: Int): Bitmap {
        val longest = max(source.width, source.height)
        if (longest <= maxSide) return source
        val ratio = maxSide.toFloat() / longest.toFloat()
        val targetW = (source.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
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

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_capture),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val captureIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ACTION_CAPTURE_NOW
        }
        val capturePendingIntent = PendingIntent.getService(
            this,
            1,
            captureIntent,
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(getString(R.string.notif_title_capturing))
            .setContentText(contentText)
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.notif_action_capture), capturePendingIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopPendingIntent)
            .build()
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun cleanupProjection() {
        CaptureState.isRunning = false
        isCapturing = false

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
        captureHandler?.removeCallbacksAndMessages(null)
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        super.onDestroy()
    }
}
