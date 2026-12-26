plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.bufferbrowser"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.bufferbrowser"
        minSdk = 26
        targetSdk = 35
        // 시험할 때만 -PverCode, -PupdateUrl로 바꾼다.
        versionCode = (findProperty("verCode") as String?)?.toInt() ?: 22
        versionName = "0.$versionCode"
        val updateUrl = findProperty("updateUrl") ?: "https://raw.githubusercontent.com/vmaooam/remoweb/release/"
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
    }
    buildFeatures.buildConfig = true
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    val media3 = "1.9.2"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.webkit:webkit:1.14.0")
    testImplementation("junit:junit:4.13.2")
}
