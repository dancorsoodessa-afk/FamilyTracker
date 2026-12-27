package ru.moyasemya.familytracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.google.android.gms.location.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class LocationForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fused: FusedLocationProviderClient
    private var lastUploadedLocation: android.location.Location? = null
    private var lastUploadedAt: Long = 0L
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            val now = System.currentTimeMillis()
            val movedMeters = lastUploadedLocation?.distanceTo(location) ?: Float.MAX_VALUE
            // Ignore GPS jitter and avoid sending unchanged coordinates to the server.
            if (movedMeters < 75f && now - lastUploadedAt < 180_000L) return
            lastUploadedLocation = android.location.Location(location)
            lastUploadedAt = now
            scope.launch {
                runCatching { FamilyBackend(this@LocationForegroundService).uploadLocation(location) }
                    .onFailure { error -> Log.e("FamilyLocation", "Не удалось отправить координаты на сервер: ${error.javaClass.simpleName}") }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        fused = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(4102, notification())
        val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 90000L)
            .setMinUpdateIntervalMillis(45000L)
            .setMinUpdateDistanceMeters(75f)
            .setMaxUpdateDelayMillis(180000L)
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
            val channel = NotificationChannel("family_location", "Геопозиция семьи", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "family_location") else Notification.Builder(this)
        return builder.setContentTitle("Моя семья")
            .setContentText("Передача геопозиции включена")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }
}
