import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ahmedsameh.realm3dialer"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.ahmedsameh.realm3dialer"
        // Android 10 trial target (project name unchanged). minSdk and targetSdk are both
        // pinned to API 29 for this MVP; whether raising targetSdk later
        // changes dialer/recording behavior is an explicit Cue-feasibility
        // question, so it is not changed here by assumption.
        minSdk = 29
        targetSdk = 29
        versionCode = 7
        versionName = "0.2.2"
    }

    // Stable dedicated signing key kept in this private repo (option B,
    // Ahmed, Pachat seq 480): CI debug keys differ per runner, which
    // forced an uninstall before every update. Move to GitHub Secrets
    // before sharing/publishing or adding anyone to the repo.
    signingConfigs {
        create("stable") {
            val encoded = rootProject.file("signing/dialer.keystore.b64")
            val decoded = layout.buildDirectory
                .file("signing/dialer.keystore").get().asFile
            decoded.parentFile.mkdirs()
            decoded.writeBytes(
                Base64.getMimeDecoder().decode(encoded.readText())
            )
            storeFile = decoded
            storePassword = "uyGZKvlC2cdWJNjilfnABjIJwMtYLnCA"
            keyAlias = "dialer"
            keyPassword = "uyGZKvlC2cdWJNjilfnABjIJwMtYLnCA"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("stable")
        }
        release {
            signingConfig = signingConfigs.getByName("stable")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
}
