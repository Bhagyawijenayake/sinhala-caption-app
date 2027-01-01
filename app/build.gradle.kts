import java.util.Properties

plugins {
    id("com.android.application") 
    kotlin("android")
    kotlin("plugin.compose")
}

fun keyFile(name: String) = Properties().apply {
    rootProject.file(name).takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val signing = keyFile("keystore.properties")
/** Google Play signs the app itself. This key only proves that an upload comes from us. */
val uploading = keyFile("upload.properties")

android {
    namespace = "app.sinhalacaptions"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.sinhalacaptions"
        minSdk = 29
        targetSdk = 36
        versionCode = 13
        versionName = "0.6.6"
        buildConfigField("String", "UPDATE_URL", "\"${property("updateUrl")}\"")
        buildConfigField("boolean", "SELF_UPDATE", "true")
        buildConfigField("String", "PRIVACY_URL", "\"${property("privacyUrl")}\"")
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
    if (uploading.isNotEmpty()) signingConfigs.create("upload") {
        storeFile = rootProject.file(uploading.getProperty("file"))
        storePassword = uploading.getProperty("password")
        keyAlias = uploading.getProperty("alias")
        keyPassword = uploading.getProperty("password")
    }
    buildTypes.getByName("release") {
        // Leaves unused library code out, which halves the download. Names stay readable in error reports.
        isMinifyEnabled = true
        // Phones only. Emulators use the debug build.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        signingConfig = signingConfigs.findByName("release")
    }
    // For Google Play, which does not allow an app to update itself. src/play takes the permission for that away.
    buildTypes.create("play") {
        initWith(buildTypes.getByName("release"))
        buildConfigField("boolean", "SELF_UPDATE", "false")
        buildConfigField("String", "UPDATE_URL", "\"\"")
        signingConfig = signingConfigs.findByName("upload")
        matchingFallbacks += "release"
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
