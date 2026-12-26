import java.util.Properties

plugins {
    id("com.android.application")
}

android {
    namespace = "com.cvencent.fnmusic.zeekr.car"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cvencent.fnmusic.zeekr.car"
        minSdk = 26
        targetSdk = 35
        versionCode = 101
        versionName = "1.0.1"
        resourceConfigurations += listOf("zh", "en")
    }

    val localProps = rootProject.file("local.properties")
    val keyProps = Properties()
    if (localProps.exists()) {
        localProps.inputStream().use { keyProps.load(it) }
    }
    val storeFilePath = keyProps.getProperty("release.storeFile")

    signingConfigs {
        if (storeFilePath != null && rootProject.file(storeFilePath).exists()) {
            create("release") {
                storeFile = rootProject.file(storeFilePath)
                storePassword = keyProps.getProperty("release.storePassword")
                keyAlias = keyProps.getProperty("release.keyAlias")
                keyPassword = keyProps.getProperty("release.keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signingConfigs.names.contains("release")) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            // 与 release 使用同一签名，便于实车覆盖升级
            if (signingConfigs.names.contains("release")) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.media:media:1.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
