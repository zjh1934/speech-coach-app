plugins {
    id("com.android.application")
}

// 包名、签名、版本号全部由 CI 固定：见 .github/workflows/build-apk.yml 与 android/debug.keystore
val ciVersionCode = (project.findProperty("ciVersionCode") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.yuanbao.speechcoach"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yuanbao.speechcoach"
        minSdk = 24
        targetSdk = 35
        versionCode = ciVersionCode
        versionName = "0.4.1.$ciVersionCode"
    }

    signingConfigs {
        create("fixed") {
            storeFile = file("../android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            signingConfig = signingConfigs.getByName("fixed")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// 零外部依赖：只用 Android 平台 API（MediaRecorder / HttpURLConnection / org.json）
