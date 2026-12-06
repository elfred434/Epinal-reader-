plugins {
    id("com.android.application")
    id("dev.flutter.flutter-gradle-plugin")
}
android {
    namespace = "com.epinal.reader"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        applicationId = "com.epinal.reader"
        minSdk = 24
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
        manifestPlaceholders["appLabel"] = if (System.getenv("EPINAL_PREVIEW") == "1") "Épinal Romans Test" else "Épinal"
    }
    signingConfigs {
        create("release") {
            val path = System.getenv("KEYSTORE_PATH")
            if (path != null) {
                storeFile = file(path)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
                storeType = "PKCS12"
            }
        }
    }
    buildTypes {
        debug {
            // Opt-in, isolated preview; never changes the released application id.
            if (System.getenv("EPINAL_PREVIEW") == "1") applicationIdSuffix = ".romanstest"
        }
        release {
            if (System.getenv("EPINAL_PREVIEW") == "1") {
                applicationIdSuffix = ".romanstest"
                signingConfig = signingConfigs.getByName("release")
            } else {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}
flutter { source = "../.." }
dependencies {
    implementation("androidx.core:core:1.15.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")
}
