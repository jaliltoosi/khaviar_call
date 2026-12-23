plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Backend base URL is injected at build time (override with -Pkhaviar.apiBaseUrl=...).
// No secrets or credentials are stored in the app; it only talks to this configured API.
val apiBaseUrl: String = (project.findProperty("khaviar.apiBaseUrl") as String?)
    ?: "https://api.khaviar.example/api/v1"
val debugApiBaseUrl: String = (project.findProperty("khaviar.debugApiBaseUrl") as String?)
    ?: "http://127.0.0.1:8010/api/v1"
// Comma separated STUN-only URLs (turn: is rejected by WebRtcConfig).
val stunUrls: String = (project.findProperty("khaviar.stunUrls") as String?)
    ?: "stun:stun.l.google.com:19302"

android {
    namespace = "com.khaviar.call"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.khaviar.call"
        minSdk = 24
        targetSdk = 35
        versionCode = 4
        versionName = "1.3.0"
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        buildConfigField("String", "STUN_URLS", "\"$stunUrls\"")
    }
    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", "\"$debugApiBaseUrl\"")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // WebRTC (org.webrtc) repackaged for Maven Central / Aliyun; minSdk 21 AAR with arm64-v8a, armeabi-v7a, x86, x86_64.
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
