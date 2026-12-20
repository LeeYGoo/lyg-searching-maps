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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.leeygoo.searchingmaps.service.MapAccessibilityService
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var etKeyword: EditText
    private lateinit var tvStatusSummary: TextView
    private lateinit var tvNotificationStatus: TextView
    private lateinit var tvCaptureStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvLog: TextView
    private lateinit var scrollLog: ScrollView

    private lateinit var btnRequestNotification: Button
    private lateinit var btnTestCapture: Button
    private lateinit var btnOpenAccessibility: Button
    private lateinit var btnStartTest: Button
    private lateinit var btnStopTest: Button

    private var isMediaProjectionConfirmed = false
    private var isSimulating = false
    private var isUiInitialized = false
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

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
                isMediaProjectionConfirmed = true
                appendLog("화면 캡처 권한 허용이 확인되었습니다. (실제 캡처 서비스 연결은 다음 단계)")
            } else {
                isMediaProjectionConfirmed = false
                appendLog("화면 캡처 권한 요청이 취소되었거나 거부되었습니다.")
            }
            refreshPermissionStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_main)
            bindViews()
            setupListeners()
            appendLog("1단계 앱이 실행되었습니다. 위에서부터 권한 상태를 확인해 보세요.")
            refreshPermissionStatus()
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
            refreshPermissionStatus()
        } catch (t: Throwable) {
            showErrorScreen("onResume", t)
        }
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
        tvStatusSummary = findViewById(R.id.tvStatusSummary)
        tvNotificationStatus = findViewById(R.id.tvNotificationStatus)
        tvCaptureStatus = findViewById(R.id.tvCaptureStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvLog = findViewById(R.id.tvLog)
        scrollLog = findViewById(R.id.scrollLog)

        btnRequestNotification = findViewById(R.id.btnRequestNotification)
        btnTestCapture = findViewById(R.id.btnTestCapture)
        btnOpenAccessibility = findViewById(R.id.btnOpenAccessibility)
        btnStartTest = findViewById(R.id.btnStartTest)
        btnStopTest = findViewById(R.id.btnStopTest)
    }

    private fun setupListeners() {
        btnRequestNotification.setOnClickListener {
            requestNotificationPermission()
        }

        btnTestCapture.setOnClickListener {
            requestMediaProjectionCheck()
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
                appendLog("탐색 테스트를 정지했습니다.")
            } else {
                appendLog("현재 실행 중인 테스트가 없습니다.")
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

    private fun requestMediaProjectionCheck() {
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
        } catch (e: Exception) {
            appendLog("화면 캡처 권한 요청 중 오류가 발생했습니다: ${e.message}")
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
        val keyword = etKeyword.text.toString().trim()
        if (keyword.length < 2) {
            tvStatusSummary.text = getString(R.string.status_keyword_too_short)
            appendLog("입력 오류: 찾을 닉네임 키워드는 2글자 이상 입력해야 합니다.")
            return
        }

        val missing = mutableListOf<String>()
        if (!hasNotificationPermission()) missing.add("알림")
        if (!isMediaProjectionConfirmed) missing.add("화면 캡처")
        if (!isAccessibilityServiceEnabled()) missing.add("접근성")

        if (missing.isNotEmpty()) {
            val missingText = missing.joinToString(", ")
            tvStatusSummary.text = getString(R.string.status_missing_permissions, missingText)
            appendLog("권한 미완료: $missingText 권한을 먼저 확인해 주세요.")
            return
        }

        isSimulating = true
        tvStatusSummary.text = getString(R.string.status_step1_ready, keyword)
        appendLog("1단계 점검 완료: '$keyword' 탐색 준비가 끝났습니다. (실제 캡처·OCR·스와이프는 다음 단계 연결)")
    }

    private fun refreshPermissionStatus() {
        val notifOk = hasNotificationPermission()
        val accOk = isAccessibilityServiceEnabled()

        val okColor = ContextCompat.getColor(this, R.color.status_ok)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)

        tvNotificationStatus.text = if (notifOk) {
            getString(R.string.perm_granted)
        } else {
            getString(R.string.perm_denied)
        }
        tvNotificationStatus.setTextColor(if (notifOk) okColor else warnColor)

        tvCaptureStatus.text = if (isMediaProjectionConfirmed) {
            getString(R.string.perm_confirmed)
        } else {
            getString(R.string.perm_unconfirmed)
        }
        tvCaptureStatus.setTextColor(if (isMediaProjectionConfirmed) okColor else warnColor)

        tvAccessibilityStatus.text = if (accOk) {
            getString(R.string.perm_enabled)
        } else {
            getString(R.string.perm_disabled)
        }
        tvAccessibilityStatus.setTextColor(if (accOk) okColor else warnColor)

        if (!isSimulating) {
            tvStatusSummary.text = if (notifOk && isMediaProjectionConfirmed && accOk) {
                getString(R.string.status_all_ready)
            } else {
                getString(R.string.status_idle)
            }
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
        val line = "[$timestamp] $message"
        val current = tvLog.text?.toString().orEmpty()
        tvLog.text = if (current.isEmpty()) line else "$current\n$line"
        scrollLog.post { scrollLog.fullScroll(View.FOCUS_DOWN) }
    }
}
