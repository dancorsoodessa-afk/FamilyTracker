package ru.moyasemya.familytracker

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Downloads only the latest published, signed release and asks Android to install it.
 * Android performs the final signature/package checks and always shows its confirmation UI.
 */
object FamilyAppUpdater {
    private const val RELEASE_API =
        "https://api.github.com/repos/dancorsoodessa-afk/FamilyTracker/releases/latest"
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L
    private const val APK_NAME = "FamilyTracker.apk"
    private const val VERSION_NAME = "version.json"

    suspend fun checkAndInstall(context: Context): String =
        withContext(Dispatchers.IO) { checkAndInstallBlocking(context) }

    private fun checkAndInstallBlocking(context: Context): String {
        val packageManager = context.packageManager
        val installed = packageManager.getPackageInfoCompat(context.packageName)
        val installedVersion = installed.longVersionCodeCompat()

        val release = try {
            readJson(RELEASE_API)
        } catch (error: Exception) {
            if (error.message?.contains("HTTP 404") == true) return "Пока нет опубликованных обновлений."
            throw error
        }
        if (release.optBoolean("draft", true) || release.optBoolean("prerelease", true)) {
            return "Пока нет опубликованного обновления."
        }
        val assets = release.optJSONArray("assets")
            ?: return "В выпуске нет файлов обновления."
        var apkUrl: String? = null
        var versionUrl: String? = null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            when (asset.optString("name")) {
                APK_NAME -> apkUrl = asset.optString("browser_download_url").takeIf(String::isNotBlank)
                VERSION_NAME -> versionUrl = asset.optString("browser_download_url").takeIf(String::isNotBlank)
            }
        }
        if (apkUrl == null || versionUrl == null) {
            return "Выпуск найден, но подписанный APK или сведения о версии отсутствуют."
        }

        val metadata = readJson(versionUrl)
        val targetVersion = metadata.optLong("versionCode", -1L)
        val expectedCertificate = metadata.optString("signingCertSha256").lowercase()
        if (targetVersion <= installedVersion) return "У вас уже установлена последняя версия."
        if (targetVersion <= 0L || !expectedCertificate.matches(Regex("[0-9a-f]{64}"))) {
            return "Не удалось проверить подпись обновления. Установка отменена."
        }

        val installedCertificate = certificateSha256(installed.signingInfo?.apkContentsSigners)
            ?: return "Не удалось определить подпись установленного приложения."
        if (installedCertificate != expectedCertificate) {
            return "Подпись обновления отличается от установленной версии. Установка отменена, данные не затронуты."
        }

        val updateDirectory = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updateDirectory, APK_NAME)
        val temporaryFile = File(updateDirectory, "$APK_NAME.download")
        try {
            download(apkUrl, temporaryFile)
            if (!apkFile.delete() && apkFile.exists()) {
                throw IllegalStateException("Не удалось заменить временный файл обновления.")
            }
            if (!temporaryFile.renameTo(apkFile)) {
                throw IllegalStateException("Не удалось сохранить скачанный APK.")
            }
        } finally {
            temporaryFile.delete()
        }

        val archive = packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES
        ) ?: run {
            apkFile.delete()
            return "Скачанный файл не является корректным APK."
        }
        if (archive.packageName != context.packageName ||
            archive.longVersionCodeCompat() != targetVersion
        ) {
            apkFile.delete()
            return "Версия или имя пакета APK не совпадает с опубликованным выпуском."
        }
        val archiveCertificate = certificateSha256(archive.signingInfo?.apkContentsSigners)
        if (archiveCertificate != installedCertificate || archiveCertificate != expectedCertificate) {
            apkFile.delete()
            return "Контрольная проверка подписи не пройдена. Установка отменена."
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "Разрешите установку приложений для «Моя семья» в открывшихся настройках, затем нажмите «Обновить приложение» ещё раз."
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.files",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return "Обновление скачано и проверено. Подтвердите установку в системном окне Android."
    }

    private fun readJson(address: String): JSONObject {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "FamilyTracker-Android")
        }
        return try {
            val status = connection.responseCode
            if (status !in 200..299) throw IllegalStateException("Сервер обновлений ответил: HTTP $status")
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 128 * 1024) throw IllegalStateException("Слишком большой файл сведений о версии.")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            JSONObject(bytes.toString(Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }

    private fun download(address: String, destination: File) {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20000
            readTimeout = 60000
            setRequestProperty("User-Agent", "FamilyTracker-Android")
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IllegalStateException("Не удалось скачать APK: HTTP $status")
            val declaredLength = connection.contentLengthLong
            if (declaredLength > MAX_APK_BYTES) throw IllegalStateException("Размер APK превышает допустимый предел.")
            connection.inputStream.use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_APK_BYTES) throw IllegalStateException("Размер APK превышает допустимый предел.")
                        output.write(buffer, 0, count)
                    }
                    if (total == 0L || (declaredLength >= 0 && total != declaredLength)) {
                        throw IllegalStateException("APK скачан не полностью.")
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun certificateSha256(signatures: Array<android.content.pm.Signature>?): String? {
        val certificate = signatures?.firstOrNull()?.toByteArray() ?: return null
        return MessageDigest.getInstance("SHA-256").digest(certificate)
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    @Suppress("DEPRECATION")
    private fun PackageManager.getPackageInfoCompat(packageName: String): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }

    @Suppress("DEPRECATION")
    private fun PackageInfo.longVersionCodeCompat(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else versionCode.toLong()
}
