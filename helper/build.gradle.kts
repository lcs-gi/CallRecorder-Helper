// Helper : enregistreur d'appels, installé à part (APK). Il détecte les appels, enregistre,
// identifie le correspondant puis remet chaque enregistrement à l'application CallRecorder.
import java.util.Properties

// Signature release : CallRecorder-Helper/keystore.properties (ignoré par git), keystore hors du dépôt.
// Sans ce fichier, ou avec -PdebugSigning, le Helper est signé avec la clé debug (développement).
val keystoreProps = Properties().apply {
    val file = project.file("../keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val useReleaseKey = keystoreProps.getProperty("storeFile") != null && !providers.gradleProperty("debugSigning").isPresent

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.callrecorder.helper"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.lcsgi.purecallrecorder.helper"
        minSdk = 26
        targetSdk = 36
        versionCode = 10000
        versionName = "1.0.0"
        // Empreintes SHA-256 acceptées pour l'application CallRecorder, en plus de la clé du Helper lui-même.
        // Séparées par des virgules : clé d'upload (builds release locaux de l'application), puis clés de signature
        // Play App Signing de la Play Console (classique et post-quantique), relevées le 2026-11-28. Voir README.
        buildConfigField(
            "String", "TRUSTED_APP_CERTS",
            "\"11:3B:71:26:AC:84:6B:20:A8:1D:49:00:1A:DB:1D:FD:81:3F:2F:6C:9F:1B:D8:40:16:E1:BA:5C:A4:99:02:F9," +
                "1D:6A:A8:F5:B1:86:89:43:AD:78:E9:56:C3:D2:0F:A0:20:55:CC:D6:A8:6F:E4:A3:14:37:C4:15:F0:DC:F3:46," +
                "52:66:24:94:C1:9E:E8:5F:C1:BD:88:E2:C2:74:25:9D:48:43:7E:B4:DE:2B:88:7B:60:88:48:5F:A9:BA:7D:B6\"",
        )
    }

    signingConfigs {
        if (useReleaseKey) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (useReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric : ressources Android disponibles dans les tests d'interface Compose.
        unitTests.isIncludeAndroidResources = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}


dependencies {
    implementation(project(":core"))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    // Tests d'interface Compose exécutés sur la JVM.
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.robolectric)
}
