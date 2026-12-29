plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.bufferbrowser.awake"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.bufferbrowser.awake"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.$versionCode"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
