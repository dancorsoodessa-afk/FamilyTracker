package ru.moyasemya.familytracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps incoming family SOS checks alive while the app is not visible.
 * This is a remote-messaging foreground service, not a location service.
 */
class SosMonitorService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val language = getSharedPreferences("family_preferences", MODE_PRIVATE)
            .getString("app_language", "ru")?.takeIf { it.isNotBlank() } ?: "ru"
        AppLocalization.initialize(this, language)
        createNotificationChannel()
        startForegroundCompat()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val backend = FamilyBackend(applicationContext)
        if (!backend.hasSession() || !backend.hasDeviceProfile() || backend.familyId().isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (monitorJob?.isActive != true) {
            monitorJob = serviceScope.launch {
                monitorIncomingSos()
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Моя семья")
            .setContentText(
                AppLocalization.text("Защита семьи активна") + " · " +
                    AppLocalization.text("Проверка сигналов SOS")
            )
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setShowWhen(false)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private suspend fun monitorIncomingSos() {
        val backend = FamilyBackend(applicationContext)
        val preferences = getSharedPreferences("family_preferences", MODE_PRIVATE)

        while (serviceScope.isActive) {
            val language = preferences.getString("app_language", "ru")
                ?.takeIf { it.isNotBlank() } ?: "ru"
            try {
                if (!backend.hasSession() || !backend.hasDeviceProfile() || backend.familyId().isNullOrBlank()) {
                    stopSelf()
                    return
                }

                // Refresh expiring auth before the device-scoped RPC.
                check(!backend.realtimeAccessToken().isNullOrBlank()) {
                    "Сессия семейного аккаунта недоступна"
                }

                val ownProfileId = backend.deviceProfileId()
                val alerts = backend.loadSosAlerts()
                for (index in 0 until alerts.length()) {
                    val row = alerts.optJSONObject(index) ?: continue
                    val alertId = row.optString("id").takeIf { it.isNotBlank() && it != "null" }
                        ?: continue
                    val senderProfileId = row.optString("profile_id")
                        .takeIf { it.isNotBlank() && it != "null" }
                    if (senderProfileId != null && senderProfileId != ownProfileId &&
                        !SosAlertForegroundService.isMuted(applicationContext, alertId)
                    ) {
                        SosVoiceAlert.start(applicationContext, alertId, language)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "SOS polling failed; retrying", error)
            }

            delay(POLL_INTERVAL_MS)
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    AppLocalization.text("Защита семьи"),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = AppLocalization.text("Фоновая проверка входящих сигналов SOS")
                    setShowBadge(false)
                }
            )
        }
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "FamilySosMonitor"
        private const val CHANNEL_ID = "family_sos_monitor"
        private const val NOTIFICATION_ID = 998
        private const val POLL_INTERVAL_MS = 15_000L

        fun start(context: Context) {
            val backend = FamilyBackend(context.applicationContext)
            if (!backend.hasSession() || !backend.hasDeviceProfile() || backend.familyId().isNullOrBlank()) {
                return
            }
            val intent = Intent(context, SosMonitorService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                Log.e(TAG, "Unable to start background SOS monitoring", it)
            }
        }
    }
}
