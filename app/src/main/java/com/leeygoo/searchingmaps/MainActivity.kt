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
    }

    private lateinit var etKeyword: EditText
    private lateinit var cbIgnoreWhitespace: CheckBox
    private lateinit var cbBrightTextFilter: CheckBox
    private lateinit var tvStatusSummary: TextView
    private lateinit var tvNotificationStatus: TextView
    private lateinit var tvCaptureStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvOcrResult: TextView
    private lateinit var tvOcrText: TextView
    private lateinit var tvCaptureInfo: TextView
    private lateinit var ivCapturePreview: ImageView
    private lateinit var tvLog: TextView
    private lateinit var scrollLog: ScrollView

    private lateinit var btnRequestNotification: Button
    private lateinit var btnTestCapture: Button
    private lateinit var btnOpenAccessibility: Button
    private lateinit var btnStartTest: Button
    private lateinit var btnStopTest: Button
    private lateinit var btnCaptureDelayed: Button
    private lateinit var btnCaptureNow: Button
    private lateinit var btnStopCapture: Button

    private var isSimulating = false
    private var isUiInitialized = false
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
            appendLog("3단계 앱이 실행되었습니다. 키워드 입력 후 [캡처 연결] → [3초 뒤 OCR]을 테스트해 보세요.")
            refreshPermissionStatus()
            refreshCapturePreview()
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
            }
            refreshPermissionStatus()
            refreshCapturePreview()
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
        cbIgnoreWhitespace = findViewById(R.id.cbIgnoreWhitespace)
        cbBrightTextFilter = findViewById(R.id.cbBrightTextFilter)
        tvStatusSummary = findViewById(R.id.tvStatusSummary)
        tvNotificationStatus = findViewById(R.id.tvNotificationStatus)
        tvCaptureStatus = findViewById(R.id.tvCaptureStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvOcrResult = findViewById(R.id.tvOcrResult)
        tvOcrText = findViewById(R.id.tvOcrText)
        tvCaptureInfo = findViewById(R.id.tvCaptureInfo)
        ivCapturePreview = findViewById(R.id.ivCapturePreview)
        tvLog = findViewById(R.id.tvLog)
        scrollLog = findViewById(R.id.scrollLog)

        btnRequestNotification = findViewById(R.id.btnRequestNotification)
        btnTestCapture = findViewById(R.id.btnTestCapture)
        btnOpenAccessibility = findViewById(R.id.btnOpenAccessibility)
        btnStartTest = findViewById(R.id.btnStartTest)
        btnStopTest = findViewById(R.id.btnStopTest)
        btnCaptureDelayed = findViewById(R.id.btnCaptureDelayed)
        btnCaptureNow = findViewById(R.id.btnCaptureNow)
        btnStopCapture = findViewById(R.id.btnStopCapture)
    }

    private fun restoreSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedKeyword = prefs.getString(KEY_KEYWORD, "").orEmpty()
        val savedIgnoreWs = prefs.getBoolean(KEY_IGNORE_WHITESPACE, true)
        val savedBright = prefs.getBoolean(KEY_BRIGHT_FILTER, false)

        etKeyword.setText(savedKeyword)
        cbIgnoreWhitespace.isChecked = savedIgnoreWs
        cbBrightTextFilter.isChecked = savedBright

        syncOptionsToState()
    }

    private fun saveSettings() {
        syncOptionsToState()
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_KEYWORD, CaptureState.targetKeyword)
            .putBoolean(KEY_IGNORE_WHITESPACE, CaptureState.ignoreWhitespace)
            .putBoolean(KEY_BRIGHT_FILTER, CaptureState.useBrightTextFilter)
            .apply()
    }

    private fun syncOptionsToState() {
        CaptureState.targetKeyword = etKeyword.text?.toString()?.trim().orEmpty()
        CaptureState.ignoreWhitespace = cbIgnoreWhitespace.isChecked
        CaptureState.useBrightTextFilter = cbBrightTextFilter.isChecked
    }

    private fun setupListeners() {
        etKeyword.doAfterTextChanged {
            CaptureState.targetKeyword = it?.toString()?.trim().orEmpty()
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

        btnStartTest.setOnClickListener {
            runStartValidation()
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
            appendLog("화면 캡처 서비스가 이미 실행 중입니다. [3초 뒤 OCR] 또는 상단 알림 [지금 OCR]을 눌러 보세요.")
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
            appendLog("화면 캡처 권한 승인 완료! 캡처·OCR 서비스를 시작합니다.")
        } catch (e: Exception) {
            appendLog("캡처 서비스 실행 실패: ${e.message}")
        }
    }

    private fun sendCaptureAction(action: String) {
        if (!CaptureState.isRunning && action != ScreenCaptureService.ACTION_STOP) {
            appendLog("먼저 2번 [캡처 연결] 버튼으로 화면 공유 권한을 허용해 주세요.")
            return
        }
        try {
            val intent = Intent(this, ScreenCaptureService::class.java).apply {
                this.action = action
            }
            startService(intent)
        } catch (e: Exception) {
            appendLog("캡처·OCR 명령 전달 오류: ${e.message}")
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
        if (!isAccessibilityServiceEnabled()) missing.add("접근성")

        if (missing.isNotEmpty()) {
            val missingText = missing.joinToString(", ")
            tvStatusSummary.text = getString(R.string.status_missing_permissions, missingText)
            appendLog("키워드 '$keyword' 저장됨 (남은 준비: $missingText)")
            return
        }

        isSimulating = true
        tvStatusSummary.text = getString(R.string.status_step3_ready, keyword)
        appendLog("3단계 준비 완료: '$keyword' 탐지가 준비되었습니다. [3초 뒤 OCR] 또는 상단 알림 [지금 OCR]을 눌러 보세요.")
    }

    private fun refreshPermissionStatus() {
        val notifOk = hasNotificationPermission()
        val captureRunning = CaptureState.isRunning
        val accOk = isAccessibilityServiceEnabled()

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

        tvAccessibilityStatus.text = if (accOk) {
            getString(R.string.perm_enabled)
        } else {
            getString(R.string.perm_disabled)
        }
        tvAccessibilityStatus.setTextColor(if (accOk) okColor else warnColor)

        if (!isSimulating) {
            tvStatusSummary.text = if (notifOk && captureRunning && accOk) {
                getString(R.string.status_all_ready)
            } else {
                getString(R.string.status_idle)
            }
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
        while (logLines.size > 80) {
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
