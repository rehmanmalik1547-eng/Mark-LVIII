plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.marklviii.jarvis"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.marklviii.jarvis"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
}
