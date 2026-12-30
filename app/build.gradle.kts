import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")
android {
    namespace = "ru.moyasemya.familytracker"
    compileSdk = 35
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    defaultConfig {
        applicationId = "ru.moyasemya.familytracker"
        minSdk = 29
        targetSdk = 35
        versionCode = System.getenv("APP_VERSION_CODE")?.toIntOrNull() ?: 10
        versionName = System.getenv("APP_VERSION_NAME")?.takeIf { it.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")) } ?: "0.9.1"
        buildConfigField("String", "APP_VERSION_NAME", "\"\${versionName}\"")
        buildConfigField("int", "APP_VERSION_CODE", versionCode.toString())
    }
    val releaseStoreFile = System.getenv("ANDROID_KEYSTORE_PATH")
    val releaseStorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
    signingConfigs { create("release") {
        if (!releaseStoreFile.isNullOrBlank()) { storeFile = file(releaseStoreFile); storePassword = releaseStorePassword; keyAlias = releaseKeyAlias; keyPassword = releaseKeyPassword }
    } }
    buildTypes { getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        if (!releaseStoreFile.isNullOrBlank() && !releaseStorePassword.isNullOrBlank() && !releaseKeyAlias.isNullOrBlank() && !releaseKeyPassword.isNullOrBlank()) signingConfig = signingConfigs.getByName("release")
    } }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-messaging")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    // Shared Play Services runtime required by Location and Firebase Messaging.
    // Its AAR includes legacy Parcelable compatibility classes; no Sign-In API is used.
    implementation("com.google.android.gms:play-services-base:18.11.1")
    // Let play-services-base select its tested Basement version (18.12.0).
    // Pinning Basement 18.12.1 activates conflicting consumer R8 rules with MapLibre 11.8.0.
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("org.maplibre.gl:android-sdk:11.8.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

val verifyMaydaySosAudio by tasks.registering {
    val sourceFile = layout.projectDirectory.file("src/main/res/raw/mayday_sos.mp3")
    doLast {
        val firebaseConfig = layout.projectDirectory.file("google-services.json").asFile
        check(firebaseConfig.isFile) {
            "Firebase Android configuration is missing: app/google-services.json"
        }
        val audio = sourceFile.asFile
        check(audio.isFile) {
            "Required original SOS audio is missing: app/src/main/res/raw/mayday_sos.mp3"
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(audio.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        check(digest == "3ea6c0c9b3931b107342bf0333f8d37c07441708103d58dc91a72c079de5ab37") {
            "SOS audio is not the approved MayDay meloboom.mp3 file"
        }
    }
}

// Never produce a release APK with a missing or substituted SOS sound.
tasks.configureEach {
    if (name == "preReleaseBuild") dependsOn(verifyMaydaySosAudio)
}
