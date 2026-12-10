package com.example.mapscanner

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusView: TextView

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, MapScannerService::class.java).apply {
                putExtra(MapScannerService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(MapScannerService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            // 플로팅 패널을 띄운 뒤 홈 화면으로 이동해 바로 게임을 켤 수 있게 함
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "화면 캡처 권한이 거부되었습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }

        statusView = TextView(this).apply {
            textSize = 15f
            setPadding(0, 0, 0, 32)
        }

        val overlayBtn = Button(this).apply {
            text = "1. 다른 앱 위에 표시 권한 허용"
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }

        val accessibilityBtn = Button(this).apply {
            text = "2. 접근성(자동 스크롤) 권한 켜기"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val launchBtn = Button(this).apply {
            text = "3. 플로팅 맵 스캐너 실행"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "1번 오버레이 권한을 먼저 허용하세요.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (AutoScrollAccessibilityService.instance == null) {
                    Toast.makeText(this@MainActivity, "2번 접근성 서비스를 먼저 켜주세요.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val mpManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(mpManager.createScreenCaptureIntent())
            }
        }

        layout.addView(statusView)
        layout.addView(overlayBtn)
        layout.addView(accessibilityBtn)
        layout.addView(launchBtn)
        setContentView(layout)
    }

    override fun onResume() {
        super.onResume()
        val overlayOk = if (Settings.canDrawOverlays(this)) "✅ 허용됨" else "❌ 필요"
        val accessOk = if (AutoScrollAccessibilityService.instance != null) "✅ 켜짐" else "❌ 꺼짐"
        statusView.text = "권한 상태 확인\n• 오버레이 권한: $overlayOk\n• 접근성 권한: $accessOk"
    }
}
