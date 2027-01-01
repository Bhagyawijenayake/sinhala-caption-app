import java.util.Properties

plugins {
    id("com.android.application") 
    kotlin("android")
    kotlin("plugin.compose")
}

val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.sinhalacaptions"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.sinhalacaptions"
        minSdk = 29
        targetSdk = 36
        versionCode = 11
        versionName = "0.6.4"
        buildConfigField("String", "UPDATE_URL", "\"${property("updateUrl")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Packs the face finder small, which halves the download.
    packaging { jniLibs { useLegacyPackaging = true } }
    buildFeatures { buildConfig = true; compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    if (signing.isNotEmpty()) signingConfigs.create("release") {
        storeFile = rootProject.file(signing.getProperty("file"))
        storePassword = signing.getProperty("password")
        keyAlias = signing.getProperty("alias")
        keyPassword = signing.getProperty("password")
    }
    buildTypes.getByName("release") {
        // Leaves unused library code out, which halves the download. Names stay readable in error reports.
        isMinifyEnabled = true
        // Phones only. Emulators use the debug build.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        signingConfig = signingConfigs.findByName("release")
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val media3 = "1.8.0"
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    // Finds faces on the phone itself. Its model is part of the app, so it also works without internet.
    implementation("com.google.mlkit:face-detection:16.1.7")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
