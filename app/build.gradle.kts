import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.ktmdash"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.ktmdash"
        minSdk = 31
        targetSdk = 35
        // CI sets VERSION_CODE (run number + 200) so each build installs over the last.
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "0.1.$versionCode"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Search keys live in local.properties (gitignored), never in source.
        val local = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        buildConfigField("String", "GOOGLE_PLACES_KEY", "\"${local.getProperty("GOOGLE_PLACES_KEY", "")}\"")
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
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    val compose = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(compose)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.maplibre.gl:android-sdk:11.8.8") // newer lines need Kotlin 2.2; this project is on 2.0

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // real org.json; Android's is a stub in JVM tests
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
