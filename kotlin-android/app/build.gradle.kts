plugins { id("com.android.application"); kotlin("android") }
// Explicit opt-in only. The default remains the isolated debug prototype.
val upgradeOption = providers.gradleProperty("epinalTestUpgrade").orNull
val upgradeBuild = upgradeOption?.toIntOrNull()
if (upgradeOption != null && (upgradeBuild == null || upgradeBuild < 7 || upgradeBuild > 2100000000)) {
    throw GradleException("Invalid test upgrade versionCode")
}
android {
    namespace = "com.epinal.reader"
    compileSdk = 35
    // The same vendored EPUB.js/JSZip bundle used by the Flutter reader, without Flutter runtime.
    sourceSets.getByName("main").assets.srcDir("../../third_party/flutter_epub_viewer/lib/assets/webpage/bundle")
    defaultConfig {
        // Never uses the stable applicationId. Only the explicit test-upgrade build shares test storage.
        applicationId = if (upgradeBuild == null) "com.epinal.reader.kotlinprototype" else "com.epinal.reader.romanstest"
        minSdk = 24
        targetSdk = 35
        versionCode = upgradeBuild ?: 1
        versionName = if (upgradeBuild == null) "0.0.1-prototype" else "0.0.$upgradeBuild-kotlin-test"
        manifestPlaceholders["appLabel"] = if (upgradeBuild == null) "Épinal Kotlin — prototype" else "Épinal Romans Test · Kotlin expérimental"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core:1.15.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
