package com.leeygoo.searchingmaps

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.leeygoo.searchingmaps.service.CaptureState
import com.leeygoo.searchingmaps.service.MapAccessibilityService
import com.leeygoo.searchingmaps.service.ScreenCaptureService
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "lyg_map_prefs"
        private const val KEY_KEYWORD = "target_keyword"
        private const val KEY_IGNORE_WHITESPACE = "ignore_whitespace"
        private const val KEY_BRIGHT_FILTER = "bright_text_filter"
        private const val KEY_STOP_ON_MATCH = "stop_on_match"
        private const val KEY_USE_FLOATING = "use_floating_overlay"
        private const val KEY_SIMILARITY_THRESHOLD = "similarity_threshold"
        private const val KEY_SETTLE_DELAY_MS = "settle_delay_ms"
        private const val KEY_MAX_SWIPES = "max_swipes"
        private const val KEY_MAX_ROWS = "max_rows"
    }

    private lateinit var etKeyword: EditText
    private lateinit var etSimilarityThreshold: EditText
    private lateinit var etSettleDelayMs: EditText
    private lateinit var etMaxSwipes: EditText
    private lateinit var etMaxRows: EditText

    private lateinit var cbIgnoreWhitespace: CheckBox
    private lateinit var cbBrightTextFilter: CheckBox
    private lateinit var cbStopOnMatch: CheckBox
    private lateinit var cbUseFloating: CheckBox

    private lateinit var tvStatusSummary: TextView
    private lateinit var tvNotificationStatus: TextView
    private lateinit var tvCaptureStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAutoScanStatus: TextView
    private lateinit var tvOcrResult: TextView
    private lateinit var tvOcrText: TextView
    private lateinit var tvCaptureInfo: TextView
    private lateinit var ivCapturePreview: ImageView
    private lateinit var tvLog: TextView
    private lateinit var scrollLog: ScrollView

    private lateinit var btnRequestNotification: Button
    private lateinit var btnTestCapture: Button
    private lateinit var btnOpenAccessibility: Button
    private lateinit var btnOpenOverlaySettings: Button
    private lateinit var btnStartTest: Button
    private lateinit var btnStopTest: Button
    private lateinit var btnShowFloating: Button
    private lateinit var btnHideFloating: Button
    private lateinit var btnAutoScanDelayed: Button
    private lateinit var btnAutoScanStop: Button
    private lateinit var btnSwipeTest: Button
    private lateinit var btnCaptureDelayed: Button
    private lateinit var btnCaptureNow: Button
    private lateinit var btnStopCapture: Button

    private var isSimulating = false
    private var isUiInitialized = false
    private var pendingShowFloatingAfterPermission = false
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val logLines = ArrayDeque<String>()

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                appendLog("알림 권한이 허용되었습니다.")
            } else {
                appendLog("알림 권한이 거부되었습니다. 설정 > 애플리케이션 > 알림에서 허용할 수 있습니다.")
            }
            refreshPermissionStatus()
        }

    private val mediaProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                startCaptureService(result.resultCode, result.data!!)
            } else {
                appendLog("화면 캡처 권한 요청이 취소되었거나 거부되었습니다.")
            }
            refreshPermissionStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_main)
            bindViews()
            restoreSettings()
            setupListeners()
            appendLog("5단계 앱이 실행되었습니다. 4번 권한 허용 후 [캡처 연결] 시 게임 위 플로팅 버튼이 표시됩니다.")
            refreshPermissionStatus()
            refreshCapturePreview()
            refreshAutoScanStatus()
            isUiInitialized = true
        } catch (t: Throwable) {
            isUiInitialized = false
            showErrorScreen("onCreate", t)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isUiInitialized) return
        try {
            CaptureState.setListener { logMessage, updatePreview ->
                if (!logMessage.isNullOrEmpty()) {
                    appendLog(logMessage)
                }
                if (updatePreview) {
                    refreshCapturePreview()
                }
                refreshPermissionStatus()
                refreshAutoScanStatus()
            }
            if (pendingShowFloatingAfterPermission && hasOverlayPermission()) {
                pendingShowFloatingAfterPermission = false
                if (CaptureState.isRunning && CaptureState.useFloatingOverlay) {
                    sendCaptureAction(ScreenCaptureService.ACTION_SHOW_FLOATING)
                }
            } else if (CaptureState.isRunning && CaptureState.isFloatingVisible) {
                sendCaptureAction(ScreenCaptureService.ACTION_UPDATE_FLOATING)
            }
            refreshPermissionStatus()
            refreshCapturePreview()
            refreshAutoScanStatus()
        } catch (t: Throwable) {
            showErrorScreen("onResume", t)
        }
    }

    override fun onPause() {
        if (isUiInitialized) {
            saveSettings()
        }
        CaptureState.setListener(null)
        super.onPause()
    }

    private fun showErrorScreen(stage: String, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val detail = buildString {
            appendLine("[발생 위치] $stage")
            appendLine("[기기/OS] ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("[예외 종류] ${error::class.java.name}")
            appendLine("[메시지] ${error.message}")
            appendLine()
            appendLine(sw.toString().take(3500))
        }

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(pad, pad, pad, pad)
        }

        val title = TextView(this).apply {
            text = "앱 실행 오류 진단 화면"
            textSize = 18f
            setTextColor(Color.parseColor("#FCA5A5"))
        }

        val guide = TextView(this).apply {
            text = "아래 [오류 복사] 버튼을 눌러 내용을 그대로 붙여 넣어 주세요."
            textSize = 13f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(0, pad / 2, 0, pad / 2)
        }

        val copyBtn = Button(this).apply {
            text = "오류 복사"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("crash_log", detail))
                Toast.makeText(this@MainActivity, "오류 내용을 복사했습니다.", Toast.LENGTH_SHORT).show()
            }
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val body = TextView(this).apply {
            text = detail
            textSize = 11f
            setTextColor(Color.parseColor("#F9FAFB"))
            setTextIsSelectable(true)
        }

        scroll.addView(body)
        root.addView(title)
        root.addView(guide)
        root.addView(copyBtn)
        root.addView(scroll)
        window.setContentView(root)
    }

    private fun bindViews() {
        etKeyword = findViewById(R.id.etKeyword)
        etSimilarityThreshold = findViewById(R.id.etSimilarityThreshold)
        etSettleDelayMs = findViewById(R.id.etSettleDelayMs)
        etMaxSwipes = findViewById(R.id.etMaxSwipes)
        etMaxRows = findViewById(R.id.etMaxRows)

        cbIgnoreWhitespace = findViewById(R.id.cbIgnoreWhitespace)
        cbBrightTextFilter = findViewById(R.id.cbBrightTextFilter)
        cbStopOnMatch = findViewById(R.id.cbStopOnMatch)
        cbUseFloating = findViewById(R.id.cbUseFloating)

        tvStatusSummary = findViewById(R.id.tvStatusSummary)
        tvNotificationStatus = findViewById(R.id.tvNotificationStatus)
        tvCaptureStatus = findViewById(R.id.tvCaptureStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvAutoScanStatus = findViewById(R.id.tvAutoScanStatus)
        tvOcrResult = findViewById(R.id.tvOcrResult)
        tvOcrText = findViewById(R.id.tvOcrText)
        tvCaptureInfo = findViewById(R.id.tvCaptureInfo)
        ivCapturePreview = findViewById(R.id.ivCapturePreview)
        tvLog = findViewById(R.id.tvLog)
        scrollLog = findViewById(R.id.scrollLog)

        btnRequestNotification = findViewById(R.id.btnRequestNotification)
        btnTestCapture = findViewById(R.id.btnTestCapture)
        btnOpenAccessibility = findViewById(R.id.btnOpenAccessibility)
        btnOpenOverlaySettings = findViewById(R.id.btnOpenOverlaySettings)
        btnStartTest = findViewById(R.id.btnStartTest)
        btnStopTest = findViewById(R.id.btnStopTest)
        btnShowFloating = findViewById(R.id.btnShowFloating)
        btnHideFloating = findViewById(R.id.btnHideFloating)
        btnAutoScanDelayed = findViewById(R.id.btnAutoScanDelayed)
        btnAutoScanStop = findViewById(R.id.btnAutoScanStop)
        btnSwipeTest = findViewById(R.id.btnSwipeTest)
        btnCaptureDelayed = findViewById(R.id.btnCaptureDelayed)
        btnCaptureNow = findViewById(R.id.btnCaptureNow)
        btnStopCapture = findViewById(R.id.btnStopCapture)
    }

    private fun restoreSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        etKeyword.setText(prefs.getString(KEY_KEYWORD, "").orEmpty())
        cbIgnoreWhitespace.isChecked = prefs.getBoolean(KEY_IGNORE_WHITESPACE, true)
        cbBrightTextFilter.isChecked = prefs.getBoolean(KEY_BRIGHT_FILTER, false)
        cbStopOnMatch.isChecked = prefs.getBoolean(KEY_STOP_ON_MATCH, true)
        cbUseFloating.isChecked = prefs.getBoolean(KEY_USE_FLOATING, true)

        val sim = prefs.getFloat(KEY_SIMILARITY_THRESHOLD, 95.0f).toDouble().coerceIn(80.0, 99.5)
        val settle = prefs.getLong(KEY_SETTLE_DELAY_MS, 900L).coerceIn(300L, 5000L)
        val maxSwipes = prefs.getInt(KEY_MAX_SWIPES, 60).coerceIn(5, 500)
        val maxRows = prefs.getInt(KEY_MAX_ROWS, 10).coerceIn(1, 50)

        etSimilarityThreshold.setText(String.format(Locale.US, "%.1f", sim))
        etSettleDelayMs.setText(settle.toString())
        etMaxSwipes.setText(maxSwipes.toString())
        etMaxRows.setText(maxRows.toString())

        syncOptionsToState()
    }

    private fun saveSettings() {
        syncOptionsToState()
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_KEYWORD, CaptureState.targetKeyword)
            .putBoolean(KEY_IGNORE_WHITESPACE, CaptureState.ignoreWhitespace)
            .putBoolean(KEY_BRIGHT_FILTER, CaptureState.useBrightTextFilter)
            .putBoolean(KEY_STOP_ON_MATCH, CaptureState.stopOnMatch)
            .putBoolean(KEY_USE_FLOATING, CaptureState.useFloatingOverlay)
            .putFloat(KEY_SIMILARITY_THRESHOLD, CaptureState.similarityThreshold.toFloat())
            .putLong(KEY_SETTLE_DELAY_MS, CaptureState.settleDelayMs)
            .putInt(KEY_MAX_SWIPES, CaptureState.maxSwipes)
            .putInt(KEY_MAX_ROWS, CaptureState.maxRows)
            .apply()
    }

    private fun syncOptionsToState() {
        CaptureState.targetKeyword = etKeyword.text?.toString()?.trim().orEmpty()
        CaptureState.ignoreWhitespace = cbIgnoreWhitespace.isChecked
        CaptureState.useBrightTextFilter = cbBrightTextFilter.isChecked
        CaptureState.stopOnMatch = cbStopOnMatch.isChecked
        CaptureState.useFloatingOverlay = cbUseFloating.isChecked

        val simRaw = etSimilarityThreshold.text?.toString()?.trim()?.toDoubleOrNull() ?: 95.0
        val settleRaw = etSettleDelayMs.text?.toString()?.trim()?.toLongOrNull() ?: 900L
        val maxSwipesRaw = etMaxSwipes.text?.toString()?.trim()?.toIntOrNull() ?: 60
        val maxRowsRaw = etMaxRows.text?.toString()?.trim()?.toIntOrNull() ?: 10

        CaptureState.similarityThreshold = simRaw.coerceIn(80.0, 99.5)
        CaptureState.settleDelayMs = settleRaw.coerceIn(300L, 5000L)
        CaptureState.maxSwipes = maxSwipesRaw.coerceIn(5, 500)
        CaptureState.maxRows = maxRowsRaw.coerceIn(1, 50)
    }

    private fun setupListeners() {
        etKeyword.doAfterTextChanged {
            CaptureState.targetKeyword = it?.toString()?.trim().orEmpty()
            if (CaptureState.isRunning && CaptureState.isFloatingVisible) {
                sendCaptureAction(ScreenCaptureService.ACTION_UPDATE_FLOATING)
            }
        }

        cbIgnoreWhitespace.setOnCheckedChangeListener { _, isChecked ->
            CaptureState.ignoreWhitespace = isChecked
            saveSettings()
            appendLog("공백 무시 옵션: ${if (isChecked) "켜짐" else "꺼짐"}")
        }

        cbBrightTextFilter.setOnCheckedChangeListener { _, isChecked ->
            CaptureState.useBrightTextFilter = isChecked
            saveSettings()
            appendLog("밝은 글자 강조 전처리: ${if (isChecked) "켜짐" else "꺼짐"}")
        }

        cbStopOnMatch.setOnCheckedChangeListener { _, isChecked ->
            CaptureState.stopOnMatch = isChecked
            saveSettings()
            appendLog("발견 시 자동 정지: ${if (isChecked) "켜짐" else "꺼짐"}")
        }

        cbUseFloating.setOnCheckedChangeListener { _, isChecked ->
            CaptureState.useFloatingOverlay = isChecked
            saveSettings()
            appendLog("플로팅 버튼 자동 표시: ${if (isChecked) "켜짐" else "꺼짐"}")
            if (CaptureState.isRunning) {
                if (isChecked) {
                    sendCaptureAction(ScreenCaptureService.ACTION_SHOW_FLOATING)
                } else {
                    sendCaptureAction(ScreenCaptureService.ACTION_HIDE_FLOATING)
                }
            }
        }

        btnRequestNotification.setOnClickListener {
            requestNotificationPermission()
        }

        btnTestCapture.setOnClickListener {
            saveSettings()
            requestMediaProjectionAndStart()
        }

        btnOpenAccessibility.setOnClickListener {
            openAccessibilitySettings()
        }

        btnOpenOverlaySettings.setOnClickListener {
            openOverlaySettings()
        }

        btnShowFloating.setOnClickListener {
            if (!hasOverlayPermission()) {
                appendLog("먼저 4번 [다른 앱 위에 표시] 권한을 허용해 주세요.")
                openOverlaySettings()
                return@setOnClickListener
            }
            if (!CaptureState.isRunning) {
                appendLog("먼저 2번 [캡처 연결] 버튼으로 화면 공유를 연결해 주세요.")
                return@setOnClickListener
            }
            sendCaptureAction(ScreenCaptureService.ACTION_SHOW_FLOATING)
        }

        btnHideFloating.setOnClickListener {
            if (CaptureState.isRunning) {
                sendCaptureAction(ScreenCaptureService.ACTION_HIDE_FLOATING)
            } else {
                appendLog("표시 중인 플로팅 버튼이 없습니다.")
            }
        }

        btnStartTest.setOnClickListener {
            runStartValidation()
            if (CaptureState.isRunning && CaptureState.isFloatingVisible) {
                sendCaptureAction(ScreenCaptureService.ACTION_UPDATE_FLOATING)
            }
        }

        btnStopTest.setOnClickListener {
            if (isSimulating) {
                isSimulating = false
                tvStatusSummary.text = getString(R.string.status_stopped)
                appendLog("키워드 준비 상태를 해제했습니다.")
            } else {
                appendLog("현재 적용된 준비 상태가 없습니다.")
            }
        }

        btnAutoScanDelayed.setOnClickListener {
            saveSettings()
            val kw = CaptureState.targetKeyword
            if (kw.length < 2) {
                appendLog("입력 오류: 자동 탐색을 하려면 키워드를 2글자 이상 입력해 주세요.")
                tvStatusSummary.text = getString(R.string.status_keyword_too_short)
                return@setOnClickListener
            }
            if (!CaptureState.isRunning) {
                appendLog("먼저 2번 [캡처 연결] 버튼으로 화면 공유를 연결해 주세요.")
                return@setOnClickListener
            }
            if (!MapAccessibilityService.isConnected()) {
                appendLog("접근성 서비스가 연결되지 않았습니다. 설정 > 접근성에서 껐다 다시 켜 주세요.")
                return@setOnClickListener
            }
            sendCaptureAction(ScreenCaptureService.ACTION_START_AUTOSCAN_DELAYED)
        }

        btnAutoScanStop.setOnClickListener {
            if (CaptureState.isAutoScanning) {
                sendCaptureAction(ScreenCaptureService.ACTION_STOP_AUTOSCAN)
            } else {
                appendLog("현재 실행 중인 자동 탐색이 없습니다.")
            }
        }

        btnSwipeTest.setOnClickListener {
            if (!MapAccessibilityService.isConnected()) {
                appendLog("접근성 서비스가 연결되지 않았습니다. 설정 > 접근성에서 껐다 다시 켜 주세요.")
                return@setOnClickListener
            }
            if (!CaptureState.isRunning) {
                appendLog("1회 스와이프 테스트도 먼저 2번 [캡처 연결]을 켜 둔 상태에서 진행해 주세요.")
                return@setOnClickListener
            }
            sendCaptureAction(ScreenCaptureService.ACTION_SWIPE_TEST_DELAYED)
        }

        btnCaptureDelayed.setOnClickListener {
            saveSettings()
            sendCaptureAction(ScreenCaptureService.ACTION_CAPTURE_DELAYED)
        }

        btnCaptureNow.setOnClickListener {
            saveSettings()
            sendCaptureAction(ScreenCaptureService.ACTION_CAPTURE_NOW)
        }

        btnStopCapture.setOnClickListener {
            if (CaptureState.isRunning) {
                sendCaptureAction(ScreenCaptureService.ACTION_STOP)
            } else {
                appendLog("실행 중인 화면 캡처 서비스가 없습니다.")
            }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (hasNotificationPermission()) {
                appendLog("알림 권한이 이미 허용되어 있습니다.")
            } else {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            appendLog("현재 Android 버전은 별도 알림 권한 팝업 없이 허용됩니다.")
        }
    }

    private fun requestMediaProjectionAndStart() {
        if (CaptureState.isRunning) {
            appendLog("화면 캡처 서비스가 이미 실행 중입니다.")
            if (CaptureState.useFloatingOverlay && hasOverlayPermission() && !CaptureState.isFloatingVisible) {
                sendCaptureAction(ScreenCaptureService.ACTION_SHOW_FLOATING)
            }
            return
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
        } catch (e: Exception) {
            appendLog("화면 캡처 권한 요청 오류: ${e.message}")
        }
    }

    private fun startCaptureService(resultCode: Int, data: Intent) {
        try {
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            appendLog("화면 캡처 권한 승인 완료! 캡처·OCR·플로팅 서비스를 시작합니다.")
        } catch (e: Exception) {
            appendLog("캡처 서비스 실행 실패: ${e.message}")
        }
    }

    private fun sendCaptureAction(action: String) {
        val allowsWhenStopped = action == ScreenCaptureService.ACTION_STOP ||
            action == ScreenCaptureService.ACTION_STOP_AUTOSCAN ||
            action == ScreenCaptureService.ACTION_HIDE_FLOATING
        if (!CaptureState.isRunning && !allowsWhenStopped) {
            appendLog("먼저 2번 [캡처 연결] 버튼으로 화면 공유 권한을 허용해 주세요.")
            return
        }
        try {
            val intent = Intent(this, ScreenCaptureService::class.java).apply {
                this.action = action
            }
            startService(intent)
        } catch (e: Exception) {
            appendLog("서비스 명령 전달 오류: ${e.message}")
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            appendLog("접근성 설정 화면을 열었습니다. 설치된 앱에서 '${getString(R.string.app_name)}'을 켜 주세요.")
        } catch (e: Exception) {
            appendLog("접근성 설정 화면을 열지 못했습니다: ${e.message}")
        }
    }

    private fun openOverlaySettings() {
        pendingShowFloatingAfterPermission =
            CaptureState.isRunning && CaptureState.useFloatingOverlay && !hasOverlayPermission()
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            appendLog("다른 앱 위에 표시 설정을 열었습니다. '${getString(R.string.app_name)}' 허용을 켜 주세요.")
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                appendLog("다른 앱 위에 표시 목록을 열었습니다. '${getString(R.string.app_name)}' 허용을 켜 주세요.")
            } catch (e: Exception) {
                pendingShowFloatingAfterPermission = false
                appendLog("다른 앱 위에 표시 설정을 열지 못했습니다: ${e.message}")
            }
        }
    }

    private fun runStartValidation() {
        saveSettings()
        val keyword = CaptureState.targetKeyword
        if (keyword.length < 2) {
            tvStatusSummary.text = getString(R.string.status_keyword_too_short)
            appendLog("입력 오류: 찾을 닉네임 키워드는 2글자 이상 입력해야 합니다.")
            return
        }

        val missing = mutableListOf<String>()
        if (!hasNotificationPermission()) missing.add("알림")
        if (!CaptureState.isRunning) missing.add("화면 캡처 연결")
        if (!MapAccessibilityService.isConnected()) missing.add("접근성 연결")
        if (!hasOverlayPermission()) missing.add("다른 앱 위에 표시")

        if (missing.isNotEmpty()) {
            val missingText = missing.joinToString(", ")
            tvStatusSummary.text = getString(R.string.status_missing_permissions, missingText)
            appendLog("키워드 '$keyword' 저장됨 (남은 준비: $missingText)")
            return
        }

        isSimulating = true
        tvStatusSummary.text = getString(R.string.status_step5_ready, keyword)
        appendLog(
            "5단계 준비 완료: '$keyword' (유사도 ${CaptureState.similarityThreshold}%, 대기 ${CaptureState.settleDelayMs}ms, 최대 ${CaptureState.maxSwipes}회/${CaptureState.maxRows}행)"
        )
    }

    private fun refreshPermissionStatus() {
        val notifOk = hasNotificationPermission()
        val captureRunning = CaptureState.isRunning
        val accSettingOn = isAccessibilityServiceEnabled()
        val accBound = MapAccessibilityService.isConnected()
        val overlayOk = hasOverlayPermission()

        val okColor = ContextCompat.getColor(this, R.color.status_ok)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)

        tvNotificationStatus.text = if (notifOk) {
            getString(R.string.perm_granted)
        } else {
            getString(R.string.perm_denied)
        }
        tvNotificationStatus.setTextColor(if (notifOk) okColor else warnColor)

        tvCaptureStatus.text = if (captureRunning) {
            getString(R.string.perm_confirmed)
        } else {
            getString(R.string.perm_unconfirmed)
        }
        tvCaptureStatus.setTextColor(if (captureRunning) okColor else warnColor)

        tvAccessibilityStatus.text = when {
            accBound -> getString(R.string.perm_enabled)
            accSettingOn -> getString(R.string.perm_enabled_unbound)
            else -> getString(R.string.perm_disabled)
        }
        tvAccessibilityStatus.setTextColor(if (accBound) okColor else warnColor)

        tvOverlayStatus.text = if (overlayOk) {
            getString(R.string.perm_granted)
        } else {
            getString(R.string.perm_denied)
        }
        tvOverlayStatus.setTextColor(if (overlayOk) okColor else warnColor)

        if (!isSimulating) {
            tvStatusSummary.text = if (notifOk && captureRunning && accBound && overlayOk) {
                getString(R.string.status_all_ready)
            } else {
                getString(R.string.status_idle)
            }
        }
    }

    private fun refreshAutoScanStatus() {
        val okColor = ContextCompat.getColor(this, R.color.status_ok)
        val defaultColor = ContextCompat.getColor(this, R.color.text_primary)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)

        if (CaptureState.isAutoScanning) {
            tvAutoScanStatus.text = getString(
                R.string.autoscan_status_running,
                CaptureState.scanRow,
                CaptureState.scanSwipeCount,
                CaptureState.maxSwipes,
                CaptureState.scanDirectionLabel.ifEmpty { "대기" }
            )
            tvAutoScanStatus.setTextColor(okColor)
        } else if (CaptureState.lastAutoScanSummary.isNotEmpty()) {
            tvAutoScanStatus.text = getString(
                R.string.autoscan_status_last,
                CaptureState.lastAutoScanSummary
            )
            tvAutoScanStatus.setTextColor(
                if (CaptureState.lastAutoScanSummary.contains("발견")) okColor else warnColor
            )
        } else {
            tvAutoScanStatus.text = getString(R.string.autoscan_status_idle)
            tvAutoScanStatus.setTextColor(defaultColor)
        }
    }

    private fun refreshCapturePreview() {
        val okColor = ContextCompat.getColor(this, R.color.status_ok)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)
        val defaultColor = ContextCompat.getColor(this, R.color.text_primary)

        val bitmap = CaptureState.lastBitmap
        if (bitmap != null && !bitmap.isRecycled) {
            val filterLabel = getString(
                if (CaptureState.lastUsedFilter) R.string.filter_bright else R.string.filter_raw
            )
            ivCapturePreview.setImageBitmap(bitmap)
            tvCaptureInfo.text = getString(
                R.string.capture_preview_info,
                CaptureState.lastWidth,
                CaptureState.lastHeight,
                CaptureState.lastTimestamp,
                filterLabel
            )
        } else {
            ivCapturePreview.setImageDrawable(null)
            tvCaptureInfo.text = getString(R.string.capture_preview_empty)
        }

        if (CaptureState.hasOcrResult) {
            val kw = CaptureState.lastOcrKeyword
            val lineCount = CaptureState.lastOcrLineCount
            val elapsed = CaptureState.lastOcrElapsedMs
            val matchCount = CaptureState.lastMatchCount

            if (kw.length >= 2) {
                if (matchCount > 0) {
                    tvOcrResult.text = getString(R.string.ocr_result_found, kw, matchCount, lineCount, elapsed)
                    tvOcrResult.setTextColor(okColor)
                } else {
                    tvOcrResult.text = getString(R.string.ocr_result_not_found, kw, lineCount, elapsed)
                    tvOcrResult.setTextColor(warnColor)
                }
            } else {
                tvOcrResult.text = getString(R.string.ocr_result_only_scan, lineCount, elapsed)
                tvOcrResult.setTextColor(defaultColor)
            }

            tvOcrText.text = CaptureState.lastOcrFullText.ifEmpty {
                getString(R.string.ocr_text_none)
            }
        } else {
            tvOcrResult.text = getString(R.string.ocr_result_empty)
            tvOcrResult.setTextColor(defaultColor)
            tvOcrText.text = getString(R.string.ocr_text_placeholder)
        }
    }

    private fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun hasOverlayPermission(): Boolean {
        return Settings.canDrawOverlays(this)
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val component = ComponentName(this, MapAccessibilityService::class.java)
        val fullName = component.flattenToString()
        val shortName = component.flattenToShortString()

        return enabledServices
            .split(':')
            .any { entry ->
                entry.equals(fullName, ignoreCase = true) ||
                    entry.equals(shortName, ignoreCase = true)
            }
    }

    private fun appendLog(message: String) {
        val timestamp = timeFormat.format(Date())
        logLines.addLast("[$timestamp] $message")
        while (logLines.size > 120) {
            logLines.removeFirst()
        }
        tvLog.text = logLines.joinToString("\n")
        tvLog.post {
            scrollLog.post {
                val child = scrollLog.getChildAt(0)
                if (child != null) {
                    scrollLog.scrollTo(0, child.bottom)
                } else {
                    scrollLog.fullScroll(View.FOCUS_DOWN)
                }
            }
        }
    }
}
