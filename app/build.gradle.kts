import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "io.github.rohantare17.wisp"
    testOptions { unitTests { isIncludeAndroidResources = true } }
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.rohantare17.wisp"
        minSdk = 26
        targetSdk = 35
        versionCode = 84
        versionName = "13.1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    // On-device speech recognition (whisper.cpp), compiled from source in CI.
    System.getenv("NDK_VERSION")?.let { ndkVersion = it }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // Fixed signing key so each new build installs over the previous one. The key and its settings live only in
    // the private repo (keystore.properties); a public checkout builds with Android's own debug key instead.
    val keystoreProps = rootProject.file("keystore.properties")
    signingConfigs {
        if (keystoreProps.exists()) create("shared") {
            val p = Properties().apply { keystoreProps.inputStream().use { this.load(it) } }
            storeFile = file(p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug { if (keystoreProps.exists()) signingConfig = signingConfigs.getByName("shared") }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

tasks.withType<Test>().configureEach {
    // The Robolectric live test needs the network and a big download: only when LIVE=1.
    if (System.getenv("LIVE") != "1") { exclude("**/ParkChargeLiveTest*"); exclude("**/QaHunterTest*") }
    maxHeapSize = "2g"
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; events("failed") }
}

dependencies {
    // New app (docs/REVAMP.md): Compose, Navigation, ViewModel, coroutines, Hilt, DataStore.
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.datastore.preferences)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.coroutines.test)
    implementation("androidx.work:work-runtime:2.10.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // Reads the text on a photo of a parking sign, on the phone (bundled model: no account, nothing uploaded).
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // The Go map (12 Dec 2026): MapLibre draws free OpenFreeMap vector tiles on the GPU; no key, no account.
    implementation("org.maplibre.gl:android-sdk:13.7.1")
    testImplementation("junit:junit:4.13.2")
    // Real org.json on the test classpath (Android's is a stub there), so the live test can parse map answers.
    testImplementation("org.json:json:20240303")
    // Real Android classes (Context, JsonReader) for the live Park + charge test, so it runs the app's own code paths.
    testImplementation("org.robolectric:robolectric:4.14.1")
}
