package ru.moyasemya.familytracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.google.android.gms.location.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class LocationForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fused: FusedLocationProviderClient
    @Volatile private var lastUploadedLocation: android.location.Location? = null
    @Volatile private var lastUploadedAt: Long = 0L
    private val uploadInProgress = AtomicBoolean(false)

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            val now = System.currentTimeMillis()
            val previous = lastUploadedLocation
            val movedMeters = previous?.distanceTo(location) ?: Float.MAX_VALUE

            // Send after meaningful movement, or once a minute as a freshness heartbeat.
            // Failed uploads are deliberately not marked successful: the next GPS fix retries.
            if (movedMeters < 75f && now - lastUploadedAt < 180_000L) return
            if (!uploadInProgress.compareAndSet(false, true)) return

            val snapshot = android.location.Location(location)
            scope.launch {
                try {
                    FamilyBackend(this@LocationForegroundService).uploadLocation(snapshot)
                    lastUploadedLocation = snapshot
                    lastUploadedAt = System.currentTimeMillis()
                } catch (_: Exception) {
                    // Do not log coordinates, tokens, or server response bodies.
                    // Keep the last successful timestamp unchanged so a later fix retries.
                } finally {
                    uploadInProgress.set(false)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val language = getSharedPreferences("family_preferences", MODE_PRIVATE)
            .getString("app_language", "ru") ?: "ru"
        AppLocalization.initialize(this, language)
        createChannel()
        fused = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!FamilyBackend(this).isSharingEnabled()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startForeground(4102, notification())
        val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 60000L)
            .setMinUpdateIntervalMillis(60_000L)
            .setMinUpdateDistanceMeters(50f)
            .setMaxUpdateDelayMillis(120000L)
            .setWaitForAccurateLocation(false)
            .build()
        try {
            fused.requestLocationUpdates(request, callback, mainLooper)
        } catch (_: SecurityException) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        fused.removeLocationUpdates(callback)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("family_location", AppLocalization.text("Геопозиция семьи"), NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "family_location") else Notification.Builder(this)
        return builder.setContentTitle(AppLocalization.text("Моя семья"))
            .setContentText(AppLocalization.text("Передача геопозиции включена"))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }
}
