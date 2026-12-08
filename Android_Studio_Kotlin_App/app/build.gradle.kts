plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "eu.remk.study"
    compileSdk = 36

    defaultConfig {
        applicationId = "eu.remk.study"
        minSdk = 26
        targetSdk = 36
        versionCode = 106
        versionName = "6.2.0"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("STUDY_KEYSTORE_PATH") ?: "remk_study_upload.jks"
            val ksFile = file(ksPath)
            if (ksFile.exists()) {
                storeFile = ksFile
                storePassword = System.getenv("STUDY_KEYSTORE_PASS") ?: "RemkStudy2026!"
                keyAlias = System.getenv("STUDY_KEY_ALIAS") ?: "remk_study_key"
                keyPassword = System.getenv("STUDY_KEY_PASS") ?: "RemkStudy2026!"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val relCfg = signingConfigs.getByName("release")
            if (relCfg.storeFile != null && relCfg.storeFile!!.exists()) {
                signingConfig = relCfg
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
}
