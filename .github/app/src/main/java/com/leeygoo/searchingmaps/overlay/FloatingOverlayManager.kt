package com.leeygoo.searchingmaps.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.leeygoo.searchingmaps.service.CaptureState
import kotlin.math.abs

/**
 * 5단계 게임 화면 위 플로팅 컨트롤 버튼 관리자입니다.
 * - Service 컨텍스트에서도 테마 충돌 없이 표시되도록 기본 View + GradientDrawable로 구성합니다.
 * - 어떤 버튼 영역이든 끌면 위치가 이동하고, 짧게 누르면 해당 동작이 실행됩니다.
 */
class FloatingOverlayManager(
    private val context: Context,
    private val onStartAutoScan: () -> Unit,
    private val onStopAutoScan: () -> Unit,
    private val onSingleOcr: () -> Unit,
    private val onOpenApp: () -> Unit,
    private val onHideRequested: () -> Unit
) {
    companion object {
        private const val PREFS_NAME = "lyg_map_prefs"
        private const val KEY_POS_X = "floating_pos_x"
        private const val KEY_POS_Y = "floating_pos_y"
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var rootView: LinearLayout? = null
    private var mainActionBtn: TextView? = null
    private var miniStatusText: TextView? = null
    private var toggleExpandBtn: TextView? = null
    private var expandedPanel: LinearLayout? = null
    private var keywordLabel: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isExpanded = false
    private var isShown = false

    fun isShowing(): Boolean = isShown

    fun show(): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            return false
        }
        if (isShown && rootView != null) {
            refresh()
            return true
        }
        var shownOk = false
        val runnable = Runnable {
            if (!Settings.canDrawOverlays(context)) return@Runnable
            if (isShown && rootView != null) {
                refresh()
                shownOk = true
                return@Runnable
            }
            try {
                val (screenW, screenH) = getScreenSize()
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val defaultX = dp(12)
                val defaultY = dp(96)
                val savedX = prefs.getInt(KEY_POS_X, defaultX).coerceIn(0, (screenW - dp(80)).coerceAtLeast(0))
                val savedY = prefs.getInt(KEY_POS_Y, defaultY).coerceIn(0, (screenH - dp(48)).coerceAtLeast(0))

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = savedX
                    y = savedY
                }

                val view = buildOverlayView()
                windowManager.addView(view, params)
                rootView = view
                layoutParams = params
                isShown = true
                updateUiState()
                view.post { reclampInternal() }
                shownOk = true
            } catch (t: Throwable) {
                CaptureState.emit("플로팅 버튼 표시 오류: ${t::class.java.simpleName} - ${t.message}")
                cleanupReferences()
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run()
            return shownOk
        } else {
            mainHandler.post(runnable)
            return true
        }
    }

    fun hide() {
        val action = Runnable {
            val view = rootView
            if (view != null) {
                try {
                    windowManager.removeView(view)
                } catch (_: Throwable) {
                }
            }
            cleanupReferences()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
    }

    fun refresh() {
        mainHandler.post {
            if (isShown && rootView != null) {
                updateUiState()
                rootView?.post { reclampInternal() }
            }
        }
    }

    fun reclampToScreen() {
        mainHandler.post {
            if (isShown && rootView != null) {
                reclampInternal()
            }
        }
    }

    private fun cleanupReferences() {
        rootView = null
        mainActionBtn = null
        miniStatusText = null
        toggleExpandBtn = null
        expandedPanel = null
        keywordLabel = null
        layoutParams = null
        isExpanded = false
        isShown = false
    }

    private fun buildOverlayView(): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0.90f
            background = roundedBg(
                fillColor = Color.parseColor("#E0111827"),
                strokeColor = Color.parseColor("#80FFFFFF"),
                strokeWidthDp = 1,
                radiusDp = 18
            )
            setPadding(dp(6), dp(5), dp(6), dp(5))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnMain = createChipButton(
            text = "▶ 시작",
            fillHex = "#2563EB",
            padH = 12,
            padV = 6,
            bold = true
        )
        attachDragAndClick(btnMain) {
            if (CaptureState.isAutoScanning) {
                onStopAutoScan()
            } else {
                onStartAutoScan()
            }
        }
        mainActionBtn = btnMain

        val tvStatus = TextView(context).apply {
            setTextColor(Color.parseColor("#E5E7EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(6), 0, dp(4), 0)
            maxLines = 1
            visibility = View.GONE
        }
        attachDragAndClick(tvStatus) {
            toggleExpanded()
        }
        miniStatusText = tvStatus

        val btnToggle = createChipButton(
            text = "⋯",
            fillHex = "#33FFFFFF",
            padH = 9,
            padV = 6,
            bold = true
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(5)
            }
        }
        attachDragAndClick(btnToggle) {
            toggleExpanded()
        }
        toggleExpandBtn = btnToggle

        topRow.addView(btnMain)
        topRow.addView(tvStatus)
        topRow.addView(btnToggle)
        container.addView(topRow)

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(2), dp(6), dp(2), dp(2))
        }

        val tvKeyword = TextView(context).apply {
            setTextColor(Color.parseColor("#93C5FD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), 0, dp(2), dp(5))
        }
        attachDragAndClick(tvKeyword) {
            onOpenApp()
        }
        keywordLabel = tvKeyword
        panel.addView(tvKeyword)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnOcr = createChipButton(
            text = "OCR",
            fillHex = "#374151",
            padH = 10,
            padV = 5,
            bold = false
        )
        attachDragAndClick(btnOcr) {
            onSingleOcr()
        }

        val btnApp = createChipButton(
            text = "앱 열기",
            fillHex = "#374151",
            padH = 10,
            padV = 5,
            bold = false
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
            }
        }
        attachDragAndClick(btnApp) {
            onOpenApp()
        }

        val btnHide = createChipButton(
            text = "숨김",
            fillHex = "#4B5563",
            padH = 10,
            padV = 5,
            bold = false
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
            }
        }
        attachDragAndClick(btnHide) {
            onHideRequested()
        }

        btnRow.addView(btnOcr)
        btnRow.addView(btnApp)
        btnRow.addView(btnHide)
        panel.addView(btnRow)

        expandedPanel = panel
        container.addView(panel)

        attachDragAndClick(container) {
            // 빈 여백 탭은 무시
        }

        return container
    }

    private fun toggleExpanded() {
        isExpanded = !isExpanded
        updateUiState()
        rootView?.post { reclampInternal() }
    }

    private fun updateUiState() {
        val btnMain = mainActionBtn ?: return
        val tvStatus = miniStatusText ?: return
        val btnToggle = toggleExpandBtn ?: return
        val panel = expandedPanel ?: return
        val tvKw = keywordLabel ?: return

        val scanning = CaptureState.isAutoScanning
        if (scanning) {
            btnMain.text = "■ 정지"
            btnMain.background = roundedBg("#DC2626", "#66FFFFFF", 0, 14)
            tvStatus.text = "${CaptureState.scanRow}행·${CaptureState.scanSwipeCount}"
            tvStatus.visibility = View.VISIBLE
        } else {
            btnMain.text = "▶ 시작"
            btnMain.background = roundedBg("#2563EB", "#66FFFFFF", 0, 14)
            tvStatus.text = ""
            tvStatus.visibility = View.GONE
        }

        btnToggle.text = if (isExpanded) "‹" else "⋯"
        panel.visibility = if (isExpanded) View.VISIBLE else View.GONE

        val kw = CaptureState.targetKeyword.trim()
        tvKw.text = if (kw.length >= 2) "대상: $kw" else "대상: 미입력 (앱 열기에서 입력)"
    }

    private fun createChipButton(
        text: String,
        fillHex: String,
        padH: Int,
        padV: Int,
        bold: Boolean
    ): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            if (bold) {
                setTypeface(null, Typeface.BOLD)
            }
            gravity = Gravity.CENTER
            background = roundedBg(fillHex, "#00000000", 0, 14)
            setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
            isClickable = true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndClick(view: View, onClick: () -> Unit) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var isDragging = false

        view.setOnTouchListener { v, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val (maxX, maxY) = getMaxCoordinates()
                        lp.x = (startX + dx).coerceIn(0, maxX)
                        lp.y = (startY + dy).coerceIn(0, maxY)
                        updateViewLayoutSafely()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        v.performClick()
                        onClick()
                    } else {
                        savePosition(lp.x, lp.y)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    true
                }
                else -> false
            }
        }
    }

    private fun reclampInternal() {
        val lp = layoutParams ?: return
        val (maxX, maxY) = getMaxCoordinates()
        val newX = lp.x.coerceIn(0, maxX)
        val newY = lp.y.coerceIn(0, maxY)
        if (newX != lp.x || newY != lp.y) {
            lp.x = newX
            lp.y = newY
            updateViewLayoutSafely()
        }
    }

    private fun updateViewLayoutSafely() {
        val view = rootView ?: return
        val lp = layoutParams ?: return
        try {
            windowManager.updateViewLayout(view, lp)
        } catch (_: Throwable) {
        }
    }

    private fun getMaxCoordinates(): Pair<Int, Int> {
        val (screenW, screenH) = getScreenSize()
        val viewW = (rootView?.width ?: 0).takeIf { it > 0 } ?: dp(120)
        val viewH = (rootView?.height ?: 0).takeIf { it > 0 } ?: dp(48)
        return (screenW - viewW).coerceAtLeast(0) to (screenH - viewH).coerceAtLeast(0)
    }

    private fun getScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    private fun savePosition(x: Int, y: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_POS_X, x)
            .putInt(KEY_POS_Y, y)
            .apply()
    }

    private fun roundedBg(
        fillHex: String,
        strokeHex: String,
        strokeWidthDp: Int,
        radiusDp: Int
    ): GradientDrawable {
        return roundedBg(
            fillColor = Color.parseColor(fillHex),
            strokeColor = Color.parseColor(strokeHex),
            strokeWidthDp = strokeWidthDp,
            radiusDp = radiusDp
        )
    }

    private fun roundedBg(
        fillColor: Int,
        strokeColor: Int,
        strokeWidthDp: Int,
        radiusDp: Int
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeWidthDp > 0) {
                setStroke(dp(strokeWidthDp), strokeColor)
            }
        }
    }

    private fun dp(value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }
}
