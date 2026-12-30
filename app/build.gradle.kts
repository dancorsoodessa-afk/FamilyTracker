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

// Firebase's Play Services Basement AAR contains broad @Keep consumer rules.
// They retain the unused legacy Google Sign-In package through Play Services Base.
// Exclude only that package from the three verified AndroidX @Keep rules.
// R8 -checkdiscard remains enabled and independently verifies class removal.
val patchLegacyGoogleSignInConsumerRule by tasks.registering {
    doLast {
        val excludedPackage = "com.google.android.gms.auth.api.signin.**"

        fun replaceAllRequired(source: String, pattern: Regex, replacement: String, label: String): String {
            val count = pattern.findAll(source).count()
            if (count == 0) {
                throw GradleException("Expected at least one $label rule in Play Services consumer rules; found none.")
            }
            return pattern.replace(source, replacement)
        }

        fun patchRuleText(raw: String): String {
            var content = raw.replace("\r\n", "\n")
            content = replaceAllRequired(
                content,
                Regex("(?m)^-keep @androidx\\.annotation\\.Keep class \\*$"),
                "-keep @androidx.annotation.Keep class !$excludedPackage",
                "AndroidX @Keep class"
            )
            content = replaceAllRequired(
                content,
                Regex("(?m)^-keepclassmembers class \\* implements android\\.os\\.Parcelable \\{$"),
                "-keepclassmembers class !$excludedPackage implements android.os.Parcelable {",
                "Parcelable CREATOR member"
            )
            content = replaceAllRequired(
                content,
                Regex("(?m)^-keepclasseswithmembers class \\* \\{\\n([ \\t]*@androidx\\.annotation\\.Keep <fields>;\\n)\\}"),
                "-keepclasseswithmembers class !$excludedPackage {\n\$1}",
                "AndroidX @Keep fields"
            )
            content = replaceAllRequired(
                content,
                Regex("(?m)^-keepclasseswithmembers class \\* \\{\\n([ \\t]*@androidx\\.annotation\\.Keep <methods>;\\n)\\}"),
                "-keepclasseswithmembers class !$excludedPackage {\n\$1}",
                "AndroidX @Keep methods"
            )
            if (Regex("(?m)^-keep @androidx\\.annotation\\.Keep class \\*$").containsMatchIn(content) ||
                Regex("(?m)^-keepclasseswithmembers class \\* \\{").containsMatchIn(content)
            ) {
                throw GradleException("A broad AndroidX @Keep rule remains; refusing to bypass R8 checks.")
            }
            return content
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
            throw GradleException("Resolved play-services-basement artifact is not an AAR.")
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
                        val patched = patchRuleText(String(bytes, Charsets.UTF_8))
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
        Files.move(temporaryAar.toPath(), aar.toPath(), StandardCopyOption.REPLACE_EXISTING)

        val transformedRuleFiles = fileTree(gradle.gradleUserHomeDir.resolve("caches")) {
            include("**/transformed/play-services-basement-18.12.0/proguard.txt")
        }.files
        if (transformedRuleFiles.isEmpty()) {
            throw GradleException("Gradle's transformed Play Services Basement consumer rules were not found.")
        }
        transformedRuleFiles.forEach { ruleFile ->
            ruleFile.writeText(patchRuleText(ruleFile.readText(Charsets.UTF_8)), Charsets.UTF_8)
        }

        // AndroidX annotation consumer rules are packaged separately from Play Services Basement.
        // Patch the actual transformed rule file consumed by R8 as well; otherwise its broad
        // @Keep rule can retain legacy Google Sign-In classes despite the Basement patch.
        // AndroidX annotation consumer rules are commonly packaged inside the resolved
        // annotation JAR, not emitted as a standalone transformed file by every AGP version.
        // Patch both transformed files (when present) and the original resolved archives
        // before R8 consumes them.
        val keepClassRule = Regex("""(?m)^-keep @androidx\.annotation\.Keep class \*$""")
        val keepFieldsRule = Regex("""(?m)^-keepclasseswithmembers class \* \{\n([ \t]*@androidx\.annotation\.Keep <fields>;\n)\}""")
        val keepMethodsRule = Regex("""(?m)^-keepclasseswithmembers class \* \{\n([ \t]*@androidx\.annotation\.Keep <methods>;\n)\}""")

        fun patchAnnotationText(original: String): Pair<String, Int> {
            var patched = original
            var count = 0
            val classMatches = keepClassRule.findAll(patched).count()
            if (classMatches > 0) {
                patched = keepClassRule.replace(patched, "-keep @androidx.annotation.Keep class !$excludedPackage")
                count += classMatches
            }
            val fieldMatches = keepFieldsRule.findAll(patched).count()
            if (fieldMatches > 0) {
                patched = keepFieldsRule.replace(patched, "-keepclasseswithmembers class !$excludedPackage {\n\$1}")
                count += fieldMatches
            }
            val methodMatches = keepMethodsRule.findAll(patched).count()
            if (methodMatches > 0) {
                patched = keepMethodsRule.replace(patched, "-keepclasseswithmembers class !$excludedPackage {\n\$1}")
                count += methodMatches
            }
            return patched to count
        }

        fun patchZipArchive(archive: File): Int {
            if (!archive.isFile || archive.extension !in setOf("jar", "aar", "zip")) return 0
            val temporary = File(archive.parentFile, archive.name + ".androidx-patched")
            var count = 0
            ZipFile(archive).use { input ->
                ZipOutputStream(temporary.outputStream().buffered()).use { output ->
                    val entries = input.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val bytes = input.getInputStream(entry).use { it.readBytes() }
                        val result = if (entry.name.endsWith("androidx-annotations.pro")) {
                            val (patched, changed) = patchAnnotationText(String(bytes, Charsets.UTF_8))
                            count += changed
                            patched.toByteArray(Charsets.UTF_8)
                        } else {
                            bytes
                        }
                        val outputEntry = ZipEntry(entry.name).apply {
                            if (entry.time >= 0L) time = entry.time
                        }
                        output.putNextEntry(outputEntry)
                        output.write(result)
                        output.closeEntry()
                    }
                }
            }
            if (count > 0) Files.move(temporary.toPath(), archive.toPath(), StandardCopyOption.REPLACE_EXISTING)
            else temporary.delete()
            return count
        }

        var patchedAnnotationRuleCount = 0
        val annotationRuleFiles = fileTree(gradle.gradleUserHomeDir.resolve("caches")) {
            include("**/androidx-annotations.pro")
        }.files
        annotationRuleFiles.forEach { ruleFile ->
            val (patched, changed) = patchAnnotationText(ruleFile.readText(Charsets.UTF_8))
            if (changed > 0) {
                ruleFile.writeText(patched, Charsets.UTF_8)
                patchedAnnotationRuleCount += changed
            }
        }

        configurations.getByName("releaseRuntimeClasspath").resolvedConfiguration.resolvedArtifacts
            .forEach { artifact ->
                patchedAnnotationRuleCount += patchZipArchive(artifact.file)
            }

        if (patchedAnnotationRuleCount == 0) {
            throw GradleException(
                "No broad AndroidX @Keep consumer rules were found in transformed files or resolved JAR/AAR archives. " +
                    "Refusing to continue without verifying the Google Sign-In exclusion."
            )
        }

        logger.lifecycle(
            "Excluded only com.google.android.gms.auth.api.signin from broad AndroidX @Keep rules " +
                "in Play Services Basement and AndroidX annotation consumer rules. " +
                "All other @Keep rules remain; R8 -checkdiscard remains enabled."
        )
    }
}

tasks.matching { it.name == "minifyReleaseWithR8" }.configureEach {
    dependsOn(patchLegacyGoogleSignInConsumerRule)
}
