package ru.moyasemya.familytracker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ExistingWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class FamilyAppUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "FamilyTracker-Android")
            }
            val release = try {
                when (val status = connection.responseCode) {
                    HttpURLConnection.HTTP_NOT_FOUND -> return@withContext Result.success()
                    in 200..299 -> connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                    else -> {
                        if (status == 429 || status >= 500) return@withContext Result.retry()
                        return@withContext Result.success()
                    }
                }
            } finally {
                connection.disconnect()
            }

            val tag = release.optString("tag_name")
            val body = release.optString("body")
            val remoteVersionCode = Regex("""versionCode\s*=\s*(\d+)""")
                .find(body)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return@withContext Result.success()
            val currentVersionCode = if (Build.VERSION.SDK_INT >= 28) {
                applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0).longVersionCode
            } else {
                @Suppress("DEPRECATION")
                applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0).versionCode.toLong()
            }
            if (remoteVersionCode <= currentVersionCode || tag.isBlank()) return@withContext Result.success()

            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Обновления приложения", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return@withContext Result.success()

            val downloadIntent = PendingIntent.getActivity(
                applicationContext, 7101,
                Intent(applicationContext, MainActivity::class.java).setAction(ACTION_OPEN_UPDATE_DOWNLOAD),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val preferences = applicationContext.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
            val targetLanguage = FamilyLanguage.codeFor(
                preferences.getString("interface_language", "Русский (основной)") ?: "Русский (основной)"
            )
            val title = runCatching {
                FamilyLocalizer.translate(applicationContext, "Доступно обновление «Моя семья»", targetLanguage)
            }.getOrDefault("Доступно обновление «Моя семья»")
            val shortText = runCatching {
                FamilyLocalizer.translate(applicationContext, "Новая версия приложения: ", targetLanguage) +
                    tag + FamilyLocalizer.translate(applicationContext, ". Нажмите, чтобы скачать и установить.", targetLanguage)
            }.getOrDefault("Версия $tag. Нажмите, чтобы скачать и установить.")
            val longText = runCatching {
                FamilyLocalizer.translate(applicationContext, "Создатель выпустил новую версию ", targetLanguage) +
                    tag + FamilyLocalizer.translate(applicationContext, ". Нажмите, чтобы скачать APK. Установка потребует подтверждения Android.", targetLanguage)
            }.getOrDefault("Создатель выпустил новую версию $tag. Нажмите, чтобы скачать APK. Установка потребует подтверждения Android.")
            NotificationManagerCompat.from(applicationContext).notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(shortText)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(longText))
                    .setContentIntent(downloadIntent)
                    .setAutoCancel(true)
                    .build()
            )
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val RELEASE_API = "https://api.github.com/repos/dancorsoodessa-afk/FamilyTracker/releases/latest"
        const val DOWNLOAD_URL = "https://github.com/dancorsoodessa-afk/FamilyTracker/releases/latest/download/FamilyTracker.apk"
        const val ACTION_OPEN_UPDATE_DOWNLOAD = "ru.moyasemya.familytracker.action.OPEN_UPDATE_DOWNLOAD"
        private const val CHANNEL_ID = "family_app_updates"
        private const val NOTIFICATION_ID = 7101

        fun schedule(context: Context) {
            val work = WorkManager.getInstance(context)
            work.enqueueUniqueWork(
                "family_tracker_app_update_initial",
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<FamilyAppUpdateWorker>().build()
            )
            val request = PeriodicWorkRequestBuilder<FamilyAppUpdateWorker>(6, TimeUnit.HOURS).build()
            work.enqueueUniquePeriodicWork(
                "family_tracker_app_updates",
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
