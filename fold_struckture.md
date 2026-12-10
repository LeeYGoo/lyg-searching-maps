# Android Project Setup & Refactoring Specification (`lyg-searching-maps`)

## 1. AI Agent Execution Rules
You are an automated Android project setup agent working in the repository root (`lyg-searching-maps`). Execute the following tasks strictly in order without omitting or truncating any file content:

1. **Clean Up Loose Root Files:** Check the repository root directory. If any of the following misplaced files exist directly in the root, move them into a `_backup_old_files/` folder before creating new files:
   - `MainActivity.kt`, `MapScannerService.kt`, `AutoScrollAccessibilityService.kt`, `ImageUtils.kt`
   - `AndroidManifest.xml`, `accessibility_service_config.xml`, `strings.xml`, `build_apk.yml`
2. **Create Exact Directory Structure:** Create all directories and files defined in Section 2 and Section 3 with the exact file paths and full source code provided below. Do not summarize or abbreviate any code block.
3. **Verify Build Readiness:** Confirm that no `gradlew` binary is required because `.github/workflows/build_apk.yml` uses `gradle/actions/setup-gradle@v4` with Gradle `8.7`.
4. **Report Completion:** List all created files and verify that the directory tree matches Section 2.

---

## 2. Target Directory Structure

```text
lyg-searching-maps/
├── .github/
│   └── workflows/
│       └── build_apk.yml
├── app/
│   ├── build.gradle.kts
│   └── src/
│       └── main/
│           ├── AndroidManifest.xml
│           ├── java/com/example/mapscanner/
│           │   ├── MainActivity.kt
│           │   ├── MapScannerService.kt
│           │   ├── AutoScrollAccessibilityService.kt
│           │   └── ImageUtils.kt
│           └── res/
│               ├── values/
│               │   └── strings.xml
│               └── xml/
│                   └── accessibility_service_config.xml
├── .gitignore
├── build.gradle.kts
├── gradle.properties
└── settings.gradle.kts
```

---

## 3. File Specifications & Full Source Code

### 3.1 `.github/workflows/build_apk.yml`
```yaml
name: Build Android Debug APK

on:
  push:
    branches: [ "main" ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout repository
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'

      - name: Setup Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.7'

      - name: Build Debug APK
        run: gradle assembleDebug

      - name: Upload APK
        uses: actions/upload-artifact@v4
        with:
          name: map-scanner-apk
          path: app/build/outputs/apk/debug/app-debug.apk
```

### 3.2 `settings.gradle.kts`
```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "lyg-searching-maps"
include(":app")
```

### 3.3 `build.gradle.kts`
```kotlin
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}
```

### 3.4 `gradle.properties`
```properties
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
android.useAndroidX=true
kotlin.code.style=official
android.nonTransitiveRClass=true
```

### 3.5 `.gitignore`
```gitignore
*.iml
.gradle
/local.properties
/.idea
.DS_Store
/build
/captures
.externalNativeBuild
.cxx
_backup_old_files/
```

### 3.6 `app/build.gradle.kts`
```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.mapscanner"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.mapscanner"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
}
```

### 3.7 `app/src/main/res/values/strings.xml`
```xml
<resources>
    <string name="app_name">맵 닉네임 스캐너</string>
</resources>
```

### 3.8 `app/src/main/res/xml/accessibility_service_config.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<accessibility-service xmlns:android="[http://schemas.android.com/apk/res/android](http://schemas.android.com/apk/res/android)"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:canPerformGestures="true"
    android:description="@string/app_name"
    android:notificationTimeout="100" />
```

### 3.9 `app/src/main/AndroidManifest.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="[http://schemas.android.com/apk/res/android](http://schemas.android.com/apk/res/android)">

    <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.VIBRATE" />

    <application
        android:allowBackup="true"
        android:label="@string/app_name"
        android:theme="@style/Theme.MaterialComponents.DayNight.DarkActionBar">

        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <service
            android:name=".MapScannerService"
            android:enabled="true"
            android:exported="false"
            android:foregroundServiceType="mediaProjection" />

        <service
            android:name=".AutoScrollAccessibilityService"
            android:exported="true"
            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
            <intent-filter>
                <action android:name="android.accessibilityservice.AccessibilityService" />
            </intent-filter>
            <meta-data
                android:name="android.accessibilityservice"
                android:resource="@xml/accessibility_service_config" />
        </service>

    </application>
</manifest>
```

### 3.10 `app/src/main/java/com/example/mapscanner/MainActivity.kt`
```kotlin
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
```

### 3.11 `app/src/main/java/com/example/mapscanner/AutoScrollAccessibilityService.kt`
```kotlin
package com.example.mapscanner

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class AutoScrollAccessibilityService : AccessibilityService() {

    companion object {
        var instance: AutoScrollAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 600L
    ): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }

        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()

        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )

        if (!dispatched && cont.isActive) {
            cont.resume(false)
        }
    }
}
```

### 3.12 `app/src/main/java/com/example/mapscanner/ImageUtils.kt`
```kotlin
package com.example.mapscanner

import android.graphics.Bitmap
import kotlin.math.sqrt

object ImageUtils {

    fun cropMapArea(
        source: Bitmap,
        topRatio: Float = 0.15f,
        bottomRatio: Float = 0.85f
    ): Bitmap {
        val width = source.width
        val height = source.height
        val yStart = (height * topRatio).toInt().coerceIn(0, height - 1)
        val yEnd = (height * bottomRatio).toInt().coerceIn(yStart + 1, height)
        return Bitmap.createBitmap(source, 0, yStart, width, yEnd - yStart)
    }

    fun computeMapSimilarity(
        bmp1: Bitmap,
        bmp2: Bitmap,
        topRatio: Float = 0.15f,
        bottomRatio: Float = 0.85f
    ): Float {
        if (bmp1.width != bmp2.width || bmp1.height != bmp2.height) return 0f

        val w = bmp1.width
        val h = bmp1.height
        val xStart = (w * 0.05f).toInt()
        val xWidth = (w * 0.90f).toInt()
        val yStart = (h * topRatio).toInt()
        val yHeight = (h * (bottomRatio - topRatio)).toInt()

        val crop1 = Bitmap.createBitmap(bmp1, xStart, yStart, xWidth, yHeight)
        val crop2 = Bitmap.createBitmap(bmp2, xStart, yStart, xWidth, yHeight)

        val targetW = 160
        val targetH = 90
        val small1 = Bitmap.createScaledBitmap(crop1, targetW, targetH, true)
        val small2 = Bitmap.createScaledBitmap(crop2, targetW, targetH, true)

        crop1.recycle()
        crop2.recycle()

        val size = targetW * targetH
        val pixels1 = IntArray(size)
        val pixels2 = IntArray(size)
        small1.getPixels(pixels1, 0, targetW, 0, 0, targetW, targetH)
        small2.getPixels(pixels2, 0, targetW, 0, 0, targetW, targetH)

        small1.recycle()
        small2.recycle()

        val gray1 = FloatArray(size)
        val gray2 = FloatArray(size)
        var sum1 = 0.0
        var sum2 = 0.0

        for (i in 0 until size) {
            val p1 = pixels1[i]
            val g1 = 0.299f * ((p1 shr 16) and 0xFF) +
                     0.587f * ((p1 shr 8) and 0xFF) +
                     0.114f * (p1 and 0xFF)
            gray1[i] = g1
            sum1 += g1

            val p2 = pixels2[i]
            val g2 = 0.299f * ((p2 shr 16) and 0xFF) +
                     0.587f * ((p2 shr 8) and 0xFF) +
                     0.114f * (p2 and 0xFF)
            gray2[i] = g2
            sum2 += g2
        }

        val mean1 = (sum1 / size).toFloat()
        val mean2 = (sum2 / size).toFloat()

        var numerator = 0.0
        var denom1 = 0.0
        var denom2 = 0.0

        for (i in 0 until size) {
            val d1 = gray1[i] - mean1
            val d2 = gray2[i] - mean2
            numerator += d1 * d2
            denom1 += d1 * d1
            denom2 += d2 * d2
        }

        val denominator = sqrt(denom1 * denom2)
        return if (denominator == 0.0) 0f else (numerator / denominator).toFloat()
    }
}
```

### 3.13 `app/src/main/java/com/example/mapscanner/MapScannerService.kt`
```kotlin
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

                    val cropped = ImageUtils.cropMapArea(
                        currentBmp, CROP_TOP_RATIO, CROP_BOTTOM_RATIO
                    )
                    val detectedTexts = recognizeTexts(cropped)
                    cropped.recycle()

                    val matches = detectedTexts.filter {
                        it.replace(" ", "").lowercase().contains(cleanKeyword)
                    }

                    if (matches.isNotEmpty()) {
                        triggerAlert()
                        val foundSummary = matches.joinToString(", ")

                        val waitDeferred = CompletableDeferred<Boolean>()
                        resumeSignal = waitDeferred

                        withContext(Dispatchers.Main) {
                            statusText.text = "🎯 발견($stepInfo):$foundSummary"
                            nextBtn.isEnabled = true
                        }

                        waitDeferred.await()
                    }

                    if (col >= MAX_COLS - 1) break

                    if (goingRight) {
                        accessibility.swipe(rightX, midY, leftX, midY, SWIPE_DURATION_MS)
                    } else {
                        accessibility.swipe(leftX, midY, rightX, midY, SWIPE_DURATION_MS)
                    }
                    delay(SCROLL_WAIT_MS)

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
```