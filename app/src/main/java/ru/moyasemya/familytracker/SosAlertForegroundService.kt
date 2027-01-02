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
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.LinkedHashSet
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

class SosAlertForegroundService : Service() {
    private val activeAlertIds = LinkedHashSet<String>()
    private val mutedAlertIds = LinkedHashSet<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var preferences: SharedPreferences
    private var textToSpeech: TextToSpeech? = null
    private var speechReady = false
    private var foregroundStarted = false
    private var foregroundAlertId: String? = null
    private var languageTag = "ru"
    private var utteranceSequence = 0L

    override fun onCreate() {
        super.onCreate()
        preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        val savedLanguage = getSharedPreferences("family_preferences", MODE_PRIVATE)
            .getString("app_language", "ru")?.takeIf { it.isNotBlank() } ?: "ru"
        AppLocalization.initialize(this, savedLanguage)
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

    private fun startSpeechIfNeeded() {
        if (activeAlertIds.isEmpty() || textToSpeech != null) return
        val engineHolder = AtomicReference<TextToSpeech?>()
        val engine = runCatching {
            TextToSpeech(applicationContext) { status ->
                mainHandler.post {
                    val current = engineHolder.get() ?: return@post
                    if (textToSpeech !== current) return@post
                    if (status != TextToSpeech.SUCCESS) {
                        Log.e(TAG, "Android TextToSpeech initialization failed")
                        stopSpeech()
                        return@post
                    }
                    configureSpeech(current)
                }
            }
        }.getOrNull()

        if (engine == null) {
            Log.e(TAG, "Unable to create Android TextToSpeech engine")
            return
        }
        engineHolder.set(engine)
        textToSpeech = engine
    }

    private fun configureSpeech(engine: TextToSpeech) {
        val voices = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
        val offlineVoice = voices.firstOrNull {
            it.locale.language.equals("ru", ignoreCase = true) && !it.isNetworkConnectionRequired
        } ?: voices.firstOrNull {
            it.locale.language.equals(Locale.getDefault().language, ignoreCase = true) &&
                !it.isNetworkConnectionRequired
        } ?: voices.firstOrNull { !it.isNetworkConnectionRequired }

        if (voices.isNotEmpty() && offlineVoice == null) {
            Log.e(TAG, "No offline TextToSpeech voice is installed; SOS speech was not started")
            stopSpeech()
            return
        }

        val languageStatus = runCatching {
            if (offlineVoice != null) {
                engine.voice = offlineVoice
                engine.setLanguage(offlineVoice.locale)
            } else {
                engine.setLanguage(Locale.forLanguageTag("ru-RU"))
            }
        }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)

        if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
            languageStatus == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.e(TAG, "No supported Russian TextToSpeech voice is installed")
            stopSpeech()
            return
        }

        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            engine.setSpeechRate(0.9f)
            engine.setPitch(1.0f)
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                mainHandler.postDelayed({
                    if (textToSpeech === engine && activeAlertIds.isNotEmpty()) {
                        speakNext(engine)
                    }
                }, REPEAT_PAUSE_MS)
            }

            override fun onError(utteranceId: String?) {
                mainHandler.post {
                    if (textToSpeech === engine) {
                        Log.e(TAG, "Android TextToSpeech failed while speaking SOS alert")
                        stopSpeech()
                    }
                }
            }
        })

        speechReady = true
        speakNext(engine)
    }

    private fun speakNext(engine: TextToSpeech) {
        if (textToSpeech !== engine || !speechReady || activeAlertIds.isEmpty()) return
        val parameters = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val result = runCatching {
            engine.speak(
                SOS_PHRASE,
                TextToSpeech.QUEUE_FLUSH,
                parameters,
                "family-sos-" + (++utteranceSequence)
            )
        }.getOrDefault(TextToSpeech.ERROR)

        if (result == TextToSpeech.ERROR) {
            Log.e(TAG, "TextToSpeech rejected SOS speech request")
            stopSpeech()
        }
    }

    private fun stopSpeech() {
        val engine = textToSpeech
        textToSpeech = null
        speechReady = false
        if (engine != null) {
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
        }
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
                description = AppLocalization.text("Повторяющееся голосовое предупреждение SOS через системный синтез речи")
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 250, 500, 250, 800)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopSpeech()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notificationIdFor(alertId: String): Int =
        1000 + (alertId.hashCode() and 0x000FFFFF)

    companion object {
        private const val TAG = "FamilyTrackerSOS"
        private const val SOS_PHRASE = "Внимание, внимание"
        private const val PREFERENCES = "family_sos_alerts"
        private const val ACTIVE_IDS = "active_alert_ids"
        private const val MUTED_IDS = "muted_alert_ids"
        private const val CHANNEL_ID = "family_sos_voice_repeat"
        private const val FOREGROUND_NOTIFICATION_ID = 999
        private const val MAX_MUTED_IDS = 200
        private const val REPEAT_PAUSE_MS = 650L
        const val ACTION_START = "ru.moyasemya.familytracker.action.START_SOS_VOICE"
        const val ACTION_STOP = "ru.moyasemya.familytracker.action.STOP_SOS_VOICE"
        const val EXTRA_ALERT_ID = "alert_id"
        const val EXTRA_LANGUAGE = "language"

        fun isMuted(context: android.content.Context, alertId: String): Boolean {
            if (alertId.isBlank()) return false
            return context.applicationContext
                .getSharedPreferences(PREFERENCES, android.content.Context.MODE_PRIVATE)
                .getStringSet(MUTED_IDS, emptySet())
                .orEmpty()
                .contains(alertId)
        }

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
