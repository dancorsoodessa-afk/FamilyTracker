package ru.moyasemya.familytracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import android.os.IBinder
import java.util.LinkedHashSet

class SosAlertForegroundService : Service() {
    private val activeAlertIds = LinkedHashSet<String>()
    private val mutedAlertIds = LinkedHashSet<String>()
    private lateinit var preferences: SharedPreferences
    private var sosPlayer: MediaPlayer? = null
    private var missingSoundLogged = false
    private var foregroundStarted = false
    private var foregroundAlertId: String? = null
    private var languageTag = "ru"

    override fun onCreate() {
        super.onCreate()
        preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        languageTag = "ru"
        AppLocalization.initialize(this, languageTag)
        activeAlertIds.addAll(preferences.getStringSet(ACTIVE_IDS, emptySet()).orEmpty())
        mutedAlertIds.addAll(preferences.getStringSet(MUTED_IDS, emptySet()).orEmpty())
        activeAlertIds.removeAll(mutedAlertIds)
        persistState()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopAlert(intent.getStringExtra(EXTRA_ALERT_ID).orEmpty())
            ACTION_START -> {
                val alertId = intent.getStringExtra(EXTRA_ALERT_ID).orEmpty()
                languageTag = intent.getStringExtra(EXTRA_LANGUAGE)?.takeIf { it.isNotBlank() } ?: languageTag
                AppLocalization.setLanguage(languageTag)
                if (alertId.isNotBlank() && alertId !in mutedAlertIds) activeAlertIds.add(alertId)
                persistState()
            }
        }

        if (activeAlertIds.isEmpty()) {
            stopSosSound()
            if (foregroundStarted) stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
            foregroundAlertId = null
            stopSelf()
            return START_NOT_STICKY
        }

        updateNotifications()
        ensureSosSound()
        return START_STICKY
    }

    private fun stopAlert(alertId: String) {
        if (alertId.isBlank()) return
        activeAlertIds.remove(alertId)
        mutedAlertIds.add(alertId)
        while (mutedAlertIds.size > MAX_MUTED_IDS) mutedAlertIds.remove(mutedAlertIds.first())
        persistState()
        getSystemService(NotificationManager::class.java).cancel(notificationIdFor(alertId))
        if (foregroundAlertId == alertId) foregroundAlertId = null
    }

    private fun updateNotifications() {
        val manager = getSystemService(NotificationManager::class.java)
        val first = activeAlertIds.first()
        if (!foregroundStarted || foregroundAlertId != first) {
            if (foregroundStarted) manager.cancel(FOREGROUND_NOTIFICATION_ID)
            manager.cancel(notificationIdFor(first))
            startForeground(
                FOREGROUND_NOTIFICATION_ID,
                buildNotification(first),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
            foregroundStarted = true
            foregroundAlertId = first
        } else {
            manager.notify(FOREGROUND_NOTIFICATION_ID, buildNotification(first))
        }
        activeAlertIds.drop(1).forEach { id ->
            manager.notify(notificationIdFor(id), buildNotification(id))
        }
    }

    private fun buildNotification(alertId: String): Notification {
        val stopIntent = Intent(this, SosAlertForegroundService::class.java).apply {
            action = ACTION_STOP
            putExtra(EXTRA_ALERT_ID, alertId)
        }
        val stopPending = PendingIntent.getService(
            this,
            notificationIdFor(alertId),
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(AppLocalization.text("Сигнал SOS"))
    .setContentText(AppLocalization.text("Сигнал SOS! Нужна помощь."))
            .setContentIntent(openIntent)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(android.R.drawable.ic_media_pause, AppLocalization.text("Отключить звук"), stopPending)
            .build()
    }

    private fun ensureSosSound() {
        if (activeAlertIds.isEmpty() || sosPlayer?.isPlaying == true) return
        val soundResource = resources.getIdentifier("mayday_sos", "raw", packageName)
        if (soundResource == 0) {
            if (!missingSoundLogged) {
                Log.e("FamilyTrackerSOS", "Selected SOS audio is missing: app/src/main/res/raw/mayday_sos.mp3")
                missingSoundLogged = true
            }
            return
        }
        val player = runCatching { MediaPlayer.create(applicationContext, soundResource) }.getOrNull() ?: return
        runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setVolume(1.0f, 1.0f)
            player.isLooping = true
            player.setOnErrorListener { failedPlayer, _, _ ->
                if (sosPlayer === failedPlayer) sosPlayer = null
                runCatching { failedPlayer.release() }
                true
            }
            sosPlayer = player
            player.start()
        }.onFailure {
            if (sosPlayer === player) sosPlayer = null
            runCatching { player.release() }
        }
    }

    private fun stopSosSound() {
        val player = sosPlayer ?: return
        sosPlayer = null
        runCatching { if (player.isPlaying) player.stop() }
        runCatching { player.release() }
    }

    private fun persistState() {
        preferences.edit()
            .putStringSet(ACTIVE_IDS, activeAlertIds.toSet())
            .putStringSet(MUTED_IDS, mutedAlertIds.toSet())
            .apply()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                AppLocalization.text("Голосовые предупреждения SOS"),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = AppLocalization.text("Повторяющееся голосовое предупреждение о сигнале SOS")
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 250, 500, 250, 800)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopSosSound()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notificationIdFor(alertId: String): Int =
        1000 + (alertId.hashCode() and 0x000FFFFF)

    companion object {
        private const val PREFERENCES = "family_sos_alerts"
        private const val ACTIVE_IDS = "active_alert_ids"
        private const val MUTED_IDS = "muted_alert_ids"
        private const val CHANNEL_ID = "family_sos_voice_repeat"
        private const val FOREGROUND_NOTIFICATION_ID = 999
        private const val MAX_MUTED_IDS = 200
        const val ACTION_START = "ru.moyasemya.familytracker.action.START_SOS_VOICE"
        const val ACTION_STOP = "ru.moyasemya.familytracker.action.STOP_SOS_VOICE"
        const val EXTRA_ALERT_ID = "alert_id"
        const val EXTRA_LANGUAGE = "language"

        fun start(context: android.content.Context, alertId: String, language: String = "ru") {
            if (alertId.isBlank()) return
            val intent = Intent(context, SosAlertForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ALERT_ID, alertId)
                putExtra(EXTRA_LANGUAGE, language)
            }
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: android.content.Context, alertId: String) {
            if (alertId.isBlank()) return
            val intent = Intent(context, SosAlertForegroundService::class.java).apply {
                action = ACTION_STOP
                putExtra(EXTRA_ALERT_ID, alertId)
            }
            runCatching { context.startService(intent) }
        }
    }
}
