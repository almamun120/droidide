plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.droidide"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.droidide"
        minSdk = 24
        targetSdk = 34
        versionCode = 12
        versionName = "5.4"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
