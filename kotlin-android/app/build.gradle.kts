plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "com.epinal.reader"
    compileSdk = 35
    defaultConfig {
        // Isolated prototype only. Never install this incomplete app as stable.
        applicationId = "com.epinal.reader.kotlinprototype"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.0.1-prototype"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation(project(":core")) }
