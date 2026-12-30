import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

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
    // Keep the current Play Services base runtime required by Firebase Messaging.
    implementation("com.google.android.gms:play-services-base:18.11.1")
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
    // Location and safe-zone monitoring use Android LocationManager locally.
    // Firebase Messaging remains the only cloud messaging integration.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("org.maplibre.gl:android-sdk:11.8.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Firebase's Play Services basement AAR has an overbroad @Keep consumer rule.
// It keeps unused legacy Google Sign-In classes whenever MapLibre is present.
// Narrow that rule to all other packages; R8 -checkdiscard below still verifies
// that the legacy Sign-In classes are actually absent from the release DEX.
val patchLegacyGoogleSignInConsumerRule by tasks.registering {
    doLast {
        val originalRule = "-keepclasseswithmembers class * { @androidx.annotation.Keep <fields>; }"
        val patchedRule = "-keepclasseswithmembers class !com.google.android.gms.auth.api.signin.** { @androidx.annotation.Keep <fields>; }"

        fun patchRuleText(content: String): String {
            if (patchedRule in content) return content
            if (originalRule !in content) {
                throw GradleException("Expected Play Services @Keep consumer rule was not found; refusing to bypass R8 checks.")
            }
            return content.replace(originalRule, patchedRule)
        }

        val basementArtifact = configurations.getByName("releaseRuntimeClasspath")
            .resolvedConfiguration.resolvedArtifacts
            .firstOrNull {
                it.moduleVersion.id.group == "com.google.android.gms" &&
                    it.name == "play-services-basement" &&
                    it.moduleVersion.id.version == "18.12.0"
            } ?: throw GradleException("play-services-basement:18.12.0 was not resolved for release.")

        val aar = basementArtifact.file
        if (!aar.isFile || aar.extension != "aar") {
            throw GradleException("Resolved play-services-basement artifact is not an AAR: $aar")
        }

        val temporaryAar = File(aar.parentFile, aar.name + ".patched")
        var foundConsumerRules = false
        ZipFile(aar).use { input ->
            ZipOutputStream(temporaryAar.outputStream().buffered()).use { output ->
                val entries = input.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val bytes = input.getInputStream(entry).use { it.readBytes() }
                    val outputEntry = ZipEntry(entry.name).apply {
                        if (entry.time >= 0L) time = entry.time
                    }
                    output.putNextEntry(outputEntry)
                    if (entry.name == "proguard.txt") {
                        val original = String(bytes, Charsets.UTF_8)
                        val patched = patchRuleText(original)
                        foundConsumerRules = true
                        output.write(patched.toByteArray(Charsets.UTF_8))
                    } else {
                        output.write(bytes)
                    }
                    output.closeEntry()
                }
            }
        }
        if (!foundConsumerRules) {
            temporaryAar.delete()
            throw GradleException("play-services-basement AAR has no proguard.txt consumer rules.")
        }
        Files.move(
            temporaryAar.toPath(),
            aar.toPath(),
            StandardCopyOption.REPLACE_EXISTING
        )

        val transformedRuleFiles = fileTree(gradle.gradleUserHomeDir.resolve("caches")) {
            include("**/play-services-basement-18.12.0/proguard.txt")
        }.files
        transformedRuleFiles.forEach { ruleFile ->
            ruleFile.writeText(patchRuleText(ruleFile.readText(Charsets.UTF_8)), Charsets.UTF_8)
        }

        logger.lifecycle(
            "Narrowed the Play Services @Keep rule to exclude unused Google Sign-In classes; " +
                "R8 -checkdiscard remains enabled."
        )
    }
}

tasks.matching { it.name == "minifyReleaseWithR8" }.configureEach {
    dependsOn(patchLegacyGoogleSignInConsumerRule)
}
