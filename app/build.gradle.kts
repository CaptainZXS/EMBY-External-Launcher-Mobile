import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Application display name stays "EMBY External Launcher"; the version is carried
// in the signed Release APK filename label only.
val applicationVersionName = "2.0.6"

val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")
if (keystorePropertiesFile.exists()) {
    FileInputStream(keystorePropertiesFile).use { keystoreProperties.load(it) }
}

// Release signing credentials are kept out of git. Configure them in
// android/keystore.properties (gitignored) or through environment variables:
// EMBY_RELEASE_KEYSTORE, EMBY_RELEASE_STORE_PASSWORD,
// EMBY_RELEASE_KEY_ALIAS, EMBY_RELEASE_KEY_PASSWORD.
val releaseStoreFile = keystoreProperties.getProperty("storeFile")
    ?: System.getenv("EMBY_RELEASE_KEYSTORE")
val releaseStorePassword = keystoreProperties.getProperty("storePassword")
    ?: System.getenv("EMBY_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = keystoreProperties.getProperty("keyAlias")
    ?: System.getenv("EMBY_RELEASE_KEY_ALIAS")
val releaseKeyPassword = keystoreProperties.getProperty("keyPassword")
    ?: System.getenv("EMBY_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.mediaremote.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mediaremote.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 10
        versionName = applicationVersionName
    }

    signingConfigs {
        // Sign with all schemes so the APK is accepted by both modern devices
        // (v2/v3) and installers/verifiers that only check the v1 JAR signature.
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.8"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    // Standalone Media Server sources live entirely in the root "server" folder.
    sourceSets {
        getByName("main") {
            java.srcDir("../server/src/main/kotlin")
        }
    }
}

kotlin {
    sourceSets {
        getByName("main") {
            kotlin.srcDir("../server/src/main/kotlin")
        }
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        val outputName = when {
            variant.name == "release" && hasReleaseSigning -> "Emby External Laucher v$applicationVersionName.apk"
            variant.name == "release" -> "EMBY-External-Launcher-release-unsigned.apk"
            else -> "EMBY-External-Launcher-${variant.name}.apk"
        }
        variant.outputs.forEach { output ->
            val outputImpl = output as? com.android.build.api.variant.impl.VariantOutputImpl
            outputImpl?.outputFileName?.set(outputName)
        }
    }
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-stdlib:1.9.22")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation(platform("androidx.compose:compose-bom:2024.02.02"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("androidx.media3:media3-exoplayer:1.7.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.7.1")
    implementation("androidx.media3:media3-ui:1.7.1")
    // Remote controller protocol: exact null-safe JSON, coroutine WebSocket, QR decoding.
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
}
