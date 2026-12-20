package com.leeygoo.searchingmaps.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/**
 * 4단계 자동 스와이프 제스처 수행용 접근성 서비스입니다.
 * 실제 Android AccessibilityService가 바인딩되면 instance가 활성화됩니다.
 */
class MapAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: MapAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        CaptureState.emit("접근성 서비스 연결 완료! 자동 스와이프 기능을 사용할 수 있습니다.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 별도 화면 이벤트 읽기는 사용하지 않습니다.
    }

    override fun onInterrupt() {
        // 별도 정리 작업 없음
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /**
     * 시작 좌표에서 종료 좌표로 직선 드래그(스와이프) 제스처를 실행합니다.
     * 완료 또는 취소 시 메인 스레드에서 onComplete(성공 여부)를 호출합니다.
     */
    fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        onComplete: (Boolean) -> Unit
    ) {
        mainHandler.post {
            try {
                val safeDuration = durationMs.coerceIn(100L, 2000L)
                val path = Path().apply {
                    moveTo(startX, startY)
                    lineTo(endX, endY)
                }
                val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
                val gesture = GestureDescription.Builder()
                    .addStroke(stroke)
                    .build()

                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            onComplete(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            onComplete(false)
                        }
                    },
                    mainHandler
                )
                if (!dispatched) {
                    onComplete(false)
                }
            } catch (_: Throwable) {
                onComplete(false)
            }
        }
    }
}
