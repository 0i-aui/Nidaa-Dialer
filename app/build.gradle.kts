import java.util.Base64
import java.util.Properties
import java.security.KeyStore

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
        versionCode = 19
        versionName = "1.4.0"
    }

    // Dedicated signing key, rotated once after the first key and its
    // passwords were found in repository history (Pachat seq 492-501:
    // Ahmed retired the old key; one uninstall/reinstall follows).
    // The keystore itself lives in the DIALER_KEYSTORE_B64 GitHub Secret
    // (CI) so CI builds install over previous builds; its passwords are
    // likewise never tracked. Local builds may keep a git-ignored
    // signing/dialer.keystore.b64 file or set the same environment
    // variable. Never commit keystore material again.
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

    // Keystore bytes: DIALER_KEYSTORE_B64 environment variable first
    // (GitHub Secret in CI), then the legacy git-ignored in-repo file.
    val signingKeystoreBytes: () -> ByteArray = {
        val fromEnv = System.getenv("DIALER_KEYSTORE_B64")?.takeIf { it.isNotBlank() }
        if (fromEnv != null) {
            Base64.getMimeDecoder().decode(fromEnv)
        } else {
            val encoded = rootProject.file("signing/dialer.keystore.b64")
            if (!encoded.isFile) {
                throw GradleException(
                    "Signing keystore material is missing: set DIALER_KEYSTORE_B64 " +
                        "or provide signing/dialer.keystore.b64"
                )
            }
            Base64.getMimeDecoder().decode(encoded.readText())
        }
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (signingSecrets != null) {
            create("stable") {
                val decoded = layout.buildDirectory
                    .file("signing/dialer.keystore").get().asFile
                decoded.parentFile.mkdirs()
                decoded.writeBytes(signingKeystoreBytes())
                storeFile = decoded
                storePassword = signingSecrets.first
                keyAlias = signingSecrets.second
                keyPassword = signingSecrets.third
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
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

    // Run this task in CI before assembleRelease so a bad GitHub Secret is
    // reported as store-password, alias, or key-password failure instead of
    // the opaque Android signing error emitted much later by the APK task.
    tasks.register("verifyReleaseSigning") {
        doLast {
            val secrets = signingSecrets
                ?: throw GradleException(
                    "Release signing is not configured: set DIALER_STORE_PASSWORD, " +
                        "DIALER_KEY_ALIAS, and DIALER_KEY_PASSWORD"
                )
            val keystoreBytes = try {
                signingKeystoreBytes()
            } catch (e: GradleException) {
                throw e
            } catch (e: IllegalArgumentException) {
                throw GradleException("Signing keystore is not valid base64", e)
            }
            // The release keystore is intentionally JKS so store and key
            // passwords are deterministic and compatible with Android Gradle.
            val keyStore = KeyStore.getInstance("JKS")
            try {
                keyStore.load(keystoreBytes.inputStream(), secrets.first.toCharArray())
            } catch (e: Exception) {
                throw GradleException("Invalid DIALER_STORE_PASSWORD or unreadable keystore", e)
            }
            if (!keyStore.containsAlias(secrets.second)) {
                throw GradleException(
                    "Invalid DIALER_KEY_ALIAS: '${secrets.second}' was not found in the keystore"
                )
            }
            try {
                val key = keyStore.getKey(secrets.second, secrets.third.toCharArray())
                if (key == null) throw GradleException("DIALER_KEY_PASSWORD returned no private key")
            } catch (e: GradleException) {
                throw e
            } catch (e: Exception) {
                throw GradleException(
                    "Invalid DIALER_KEY_PASSWORD for alias '${secrets.second}'", e
                )
            }
            logger.lifecycle("Release signing preflight passed for alias '${secrets.second}'")
        }
    }
    // An unsigned release APK cannot be installed; never let
    // assembleRelease silently produce one without signing secrets.
    tasks.matching { it.name == "assembleRelease" }.configureEach {
        dependsOn("verifyReleaseSigning")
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
