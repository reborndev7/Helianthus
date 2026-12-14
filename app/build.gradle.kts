import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.ktmdash"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.ktmdash"
        minSdk = 31
        targetSdk = 36
        // CI sets VERSION_CODE (run number + 200) so each build installs over the last.
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "0.1.$versionCode"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Every Android phone sold in years is 64-bit ARM; the other three CPU types only made the APK huge.
        ndk { abiFilters += "arm64-v8a" }

        // Search keys live in local.properties (gitignored), never in source.
        val local = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        buildConfigField("String", "GOOGLE_PLACES_KEY", "\"${local.getProperty("GOOGLE_PLACES_KEY", "")}\"")
        // Maps SDK for Android reads its key from the manifest.
        manifestPlaceholders["mapsKey"] = local.getProperty("GOOGLE_PLACES_KEY", "")
        // Live location sharing: the rider's Firebase Realtime Database and the page in web/. Blank hides nothing, it says so.
        buildConfigField("String", "FIREBASE_DB_URL", "\"${local.getProperty("FIREBASE_DB_URL", "")}\"")
        buildConfigField("String", "SHARE_PAGE_URL", "\"${local.getProperty("SHARE_PAGE_URL", "")}\"")
        buildConfigField("String", "GEOAPIFY_KEY", "\"${local.getProperty("GEOAPIFY_KEY", "")}\"")
    }

    signingConfigs {
        create("release") {
            storeFile = System.getenv("KEYSTORE_PATH")?.let { file(it) }
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            storeType = "pkcs12"
            keyAlias = "helianthus"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false // ponytail: R8 off for faster CI builds; APK ~3x bigger, turn back on for a store release
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true // Navigation SDK needs it
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// The Navigation SDK bundles its own Maps SDK; a second copy breaks the build.
configurations.all { exclude(group = "com.google.android.gms", module = "play-services-maps") }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    val compose = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(compose)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    // Google's turn-by-turn, map and voice guidance, used when a Google key is built in. Includes the Maps SDK.
    // 7.9.x pairs with AGP 8.13; 8.x needs AGP 9.
    implementation("com.google.android.libraries.navigation:navigation:7.9.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("org.maplibre.gl:android-sdk:11.8.8") // keyless builds only

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // real org.json; Android's is a stub in JVM tests
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
