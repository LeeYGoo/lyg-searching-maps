dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")

    // Kotlin Coroutines (비동기 캡처/OCR/제스처 제어)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Google ML Kit 한국어 텍스트 인식 (한글 + 영문 + 숫자 동시 인식)
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
}