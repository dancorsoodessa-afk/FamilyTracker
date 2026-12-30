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
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.LinkedHashSet

class SosAlertForegroundService : Service() {
    private val activeAlertIds = LinkedHashSet<String>()
    private val mutedAlertIds = LinkedHashSet<String>()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferences: SharedPreferences
    private var mediaPlayer: MediaPlayer? = null
    private var speechJob: Job? = null
    private var foregroundStarted = false
    private var foregroundAlertId: String? = null

    override fun onCreate() {
        super.onCreate()
        preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        AppLocalization.initialize(this, "ru")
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
                if (alertId.isNotBlank() && alertId !in mutedAlertIds) activeAlertIds.add(alertId)
                persistState()
            }
        }

        if (activeAlertIds.isEmpty()) {
            stopSpeech()
            if (foregroundStarted) stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
            foregroundAlertId = null
            stopSelf()
            return START_NOT_STICKY
        }

        updateNotifications()
        startSpeechIfNeeded()
        return START_STICKY
    }

    private fun startSpeechIfNeeded() {
        if (activeAlertIds.isEmpty() || mediaPlayer != null || speechJob?.isActive == true) return

        speechJob = serviceScope.launch {
            try {
                val audioFile = withContext(Dispatchers.IO) {
                    val target = File(cacheDir, SOS_AUDIO_FILE)
                    if (!target.isFile || target.length() !in MIN_WAV_BYTES..MAX_WAV_BYTES) {
                        target.delete()
                        val audio = GeminiSosAudioClient.generate(applicationContext)
                        val temporary = File(cacheDir, "$SOS_AUDIO_FILE.tmp")
                        temporary.outputStream().use { output -> output.write(audio) }
                        if (!temporary.renameTo(target)) {
                            temporary.copyTo(target, overwrite = true)
                            temporary.delete()
                        }
                    }
                    target
                }

                if (activeAlertIds.isEmpty()) return@launch

                val player = MediaPlayer()
                mediaPlayer = player
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                player.isLooping = true
                player.setOnPreparedListener { prepared ->
                    if (activeAlertIds.isNotEmpty()) {
                        runCatching { prepared.start() }
                            .onFailure { Log.e(TAG, "Gemini SOS audio playback failed", it) }
                    } else {
                        releasePlayer(prepared)
                    }
                }
                player.setOnErrorListener { failedPlayer, what, extra ->
                    Log.e(TAG, "Gemini SOS audio player error: $what/$extra")
                    if (mediaPlayer === failedPlayer) mediaPlayer = null
                    runCatching { failedPlayer.release() }
                    true
                }
                player.setDataSource(audioFile.absolutePath)
                player.prepareAsync()
            } catch (failure: Exception) {
                Log.e(TAG, "Gemini SOS voice generation failed", failure)
                mediaPlayer?.let(::releasePlayer)
                mediaPlayer = null
            } finally {
                speechJob = null
            }
        }
    }

    private fun releasePlayer(player: MediaPlayer) {
        if (mediaPlayer === player) mediaPlayer = null
        runCatching { player.setOnPreparedListener(null) }
        runCatching { player.setOnErrorListener(null) }
        runCatching { if (player.isPlaying) player.stop() }
        runCatching { player.release() }
    }

    private fun stopSpeech() {
        speechJob?.cancel()
        speechJob = null
        mediaPlayer?.let(::releasePlayer)
        mediaPlayer = null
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
            .setContentText(AppLocalization.text(SOS_PHRASE))
            .setContentIntent(openIntent)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(android.R.drawable.ic_media_pause, AppLocalization.text("Отключить звук"), stopPending)
            .build()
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
                description = AppLocalization.text("Повторяющееся голосовое предупреждение Gemini о сигнале SOS")
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 250, 500, 250, 800)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopSpeech()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notificationIdFor(alertId: String): Int =
        1000 + (alertId.hashCode() and 0x000FFFFF)

    companion object {
        private const val TAG = "SosGeminiVoice"
        private const val PREFERENCES = "family_sos_alerts"
        private const val ACTIVE_IDS = "active_alert_ids"
        private const val MUTED_IDS = "muted_alert_ids"
        private const val CHANNEL_ID = "family_sos_voice_repeat"
        private const val FOREGROUND_NOTIFICATION_ID = 999
        private const val MAX_MUTED_IDS = 200
        private const val SOS_PHRASE = "Внимание, внимание"
        private const val SOS_AUDIO_FILE = "gemini-sos-attention-ru.wav"
        private const val MIN_WAV_BYTES = 44L
        private const val MAX_WAV_BYTES = 4_500_000L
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
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { Log.e(TAG, "Unable to start SOS foreground service", it) }
        }

        fun stop(context: android.content.Context, alertId: String) {
            if (alertId.isBlank()) return
            val intent = Intent(context, SosAlertForegroundService::class.java).apply {
                action = ACTION_STOP
                putExtra(EXTRA_ALERT_ID, alertId)
            }
            runCatching { context.startService(intent) }
                .onFailure { Log.e(TAG, "Unable to stop SOS alert", it) }
        }
    }
}
