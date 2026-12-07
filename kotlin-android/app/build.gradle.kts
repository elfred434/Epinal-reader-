plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "com.epinal.reader"
    compileSdk = 35
    // The same vendored EPUB.js/JSZip bundle used by the Flutter reader, without Flutter runtime.
    sourceSets.getByName("main").assets.srcDir("../../third_party/flutter_epub_viewer/lib/assets/webpage/bundle")
    defaultConfig {
        // Isolated prototype only. Never install this incomplete app as stable.
        applicationId = "com.epinal.reader.kotlinprototype"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.0.1-prototype"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(project(":core"))
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
