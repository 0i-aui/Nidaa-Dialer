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
        versionCode = 6
        versionName = "0.2.1"
    }

    buildTypes {
        release {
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
