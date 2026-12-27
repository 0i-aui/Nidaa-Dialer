import java.util.Base64
import java.util.Properties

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
        versionCode = 14
        versionName = "0.8.0"
    }

    // Dedicated signing key, rotated once after the first key and its
    // passwords were found in repository history (Pachat seq 492-501:
    // Ahmed retired the old key; one uninstall/reinstall follows).
    // The keystore stays in this private repo so CI builds install
    // over previous builds, but its passwords are never tracked:
    // CI reads them from GitHub Secrets via the environment, local
    // builds from the git-ignored local.properties. Move the keystore
    // itself into Secrets before sharing/publishing or adding anyone.
    // Signing is optional at configuration time: pull-request builds
    // run with no Secrets and contents:read (Instinct, seq 519), so
    // they compile and test unsigned/debug-signed. Push builds get
    // the Secrets and sign with the stable key. A partial set of
    // secrets is a hard error, never a silent fallback.
    val signingSecrets: Triple<String, String, String>? = run {
        val localProps = Properties()
        val localFile = rootProject.file("local.properties")
        if (localFile.exists()) {
            localFile.inputStream().use { localProps.load(it) }
        }
        fun secret(env: String, prop: String): String? =
            System.getenv(env)?.takeIf { it.isNotBlank() }
                ?: localProps.getProperty(prop)?.takeIf { it.isNotBlank() }
        val store = secret("DIALER_STORE_PASSWORD", "dialer.storePassword")
        val alias = secret("DIALER_KEY_ALIAS", "dialer.keyAlias")
        val key = secret("DIALER_KEY_PASSWORD", "dialer.keyPassword")
        when {
            store == null && alias == null && key == null -> null
            store != null && alias != null && key != null ->
                Triple(store, alias, key)
            else -> throw GradleException(
                "Partial signing secrets: set all of DIALER_STORE_PASSWORD, " +
                    "DIALER_KEY_ALIAS, DIALER_KEY_PASSWORD (or the " +
                    "dialer.* local.properties keys), or none"
            )
        }
    }

    signingConfigs {
        if (signingSecrets != null) {
            create("stable") {
                val encoded = rootProject.file("signing/dialer.keystore.b64")
                val decoded = layout.buildDirectory
                    .file("signing/dialer.keystore").get().asFile
                decoded.parentFile.mkdirs()
                decoded.writeBytes(
                    Base64.getMimeDecoder().decode(encoded.readText())
                )
                storeFile = decoded
                storePassword = signingSecrets.first
                keyAlias = signingSecrets.second
                keyPassword = signingSecrets.third
            }
        }
    }

    buildTypes {
        debug {
            if (signingSecrets != null) {
                signingConfig = signingConfigs.getByName("stable")
            }
        }
        release {
            if (signingSecrets != null) {
                signingConfig = signingConfigs.getByName("stable")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    // This is a sideloaded Android 10 / Realme UI 1 build, not a Play Store
    // upload. Keep targetSdk 29 intentional without failing release lint on
    // Play-policy-only expiry guidance.
    lint {
        disable += "ExpiredTargetSdkVersion"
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
    implementation("androidx.documentfile:documentfile:1.0.1")
    testImplementation("junit:junit:4.13.2")
}
