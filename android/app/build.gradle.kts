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
        versionCode = 102
        versionName = "1.0.2"
        testInstrumentationRunner = "com.cvencent.fnmusic.zeekr.car.PlaybackChecks"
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

    // Instrument the exact release build only when explicitly requested on a local test device.
    if (providers.gradleProperty("checkRelease").isPresent) testBuildType = "release"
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
            applicationIdSuffix = ".debug"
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
