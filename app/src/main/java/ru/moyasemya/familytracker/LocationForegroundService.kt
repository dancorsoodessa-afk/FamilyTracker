package ru.moyasemya.familytracker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class LocationForegroundService : Service() {
    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var locationManager: LocationManager
    private val registeredProviders = mutableSetOf<String>()
    @Volatile private var lastUploadedLocation: Location? = null
    @Volatile private var lastUploadedAt: Long = 0L
    private val uploadInProgress = AtomicBoolean(false)
    private val zoneCheckInProgress = AtomicBoolean(false)

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleLocation(location)
        }

        @Suppress("DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit

        override fun onProviderEnabled(provider: String) = Unit

        override fun onProviderDisabled(provider: String) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        val language = getSharedPreferences("family_preferences", MODE_PRIVATE)
            .getString("app_language", "ru") ?: "ru"
        AppLocalization.initialize(this, language)
        createChannel()
        locationManager = getSystemService(LocationManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!FamilyBackend(this).isSharingEnabled()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startForeground(4102, notification())
        startLocationUpdates()
        return START_STICKY
    }

    private fun startLocationUpdates() {
        val hasFine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            locationManager.removeUpdates(locationListener)
            registeredProviders.clear()
            stopSelf()
            return
        }
        if (registeredProviders.isNotEmpty()) return

        val candidates = if (hasFine) {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        } else {
            listOf(LocationManager.NETWORK_PROVIDER)
        }
        try {
            candidates.filter { provider ->
                runCatching { locationManager.isProviderEnabled(provider) }.getOrDefault(false)
            }.forEach { provider ->
                locationManager.requestLocationUpdates(
                    provider,
                    30_000L,
                    5f,
                    locationListener,
                    mainLooper
                )
                registeredProviders += provider
            }
        } catch (_: SecurityException) {
            locationManager.removeUpdates(locationListener)
            registeredProviders.clear()
            stopSelf()
            return
        } catch (_: IllegalArgumentException) {
            // A device may not expose a network or GPS provider. Keep any provider
            // that was registered successfully and fail closed if none are available.
        }
        if (registeredProviders.isEmpty()) stopSelf()
    }

    private fun handleLocation(location: Location) {
        val snapshot = Location(location)

        if (zoneCheckInProgress.compareAndSet(false, true)) {
            scope.launch {
                try {
                    evaluateSafeZones(snapshot)
                } catch (_: Exception) {
                    // Keep local location processing alive; never log coordinates or zone data.
                } finally {
                    zoneCheckInProgress.set(false)
                }
            }
        }

        val now = System.currentTimeMillis()
        val previous = lastUploadedLocation
        val movedMeters = previous?.distanceTo(snapshot) ?: Float.MAX_VALUE
        // Publish after five metres of movement, or at least once every 30 seconds.
        // This keeps stationary participants visible without sending every duplicate fix.
        if (previous != null && movedMeters < 5f && now - lastUploadedAt < 30_000L) return
        if (!uploadInProgress.compareAndSet(false, true)) return

        scope.launch {
            try {
                FamilyBackend(this@LocationForegroundService).uploadLocation(snapshot)
                lastUploadedLocation = snapshot
                lastUploadedAt = System.currentTimeMillis()
            } catch (_: Exception) {
                // Keep the last successful timestamp unchanged so a later fix retries.
            } finally {
                uploadInProgress.set(false)
            }
        }
    }

    private suspend fun evaluateSafeZones(location: Location) {
        val backend = FamilyBackend(this)
        if (!backend.isSharingEnabled()) return
        val familyId = backend.familyId()?.takeIf { it.isNotBlank() } ?: return
        val backgroundGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        val appForeground = getSharedPreferences("family_runtime", MODE_PRIVATE)
            .getBoolean("app_foreground", false)
        if (!backgroundGranted && !appForeground) return
        val profileId = backend.deviceProfileId()
        val zones = LocalFamilyDatabase.get(this).familyDao().zones(familyId)
            .filter { isZoneAssignedToProfile(it, profileId) }
            .take(100)
        val preferences = getSharedPreferences("local_geofence_state", MODE_PRIVATE)
        val editor = preferences.edit()
        val activeKeys = zones.map { "inside:$familyId:${it.id}" }.toSet()
        var queuedAny = false
        val dao = LocalFamilyDatabase.get(this).familyDao()

        for (zone in zones) {
            val key = "inside:$familyId:${zone.id}"
            val distance = FloatArray(1)
            Location.distanceBetween(
                location.latitude,
                location.longitude,
                zone.latitude,
                zone.longitude,
                distance
            )
            val insideNow = distance[0] <= zone.radiusMeters.coerceIn(25f, 1000f)
            if (!preferences.contains(key)) {
                // Match the previous geofencing initial-trigger behavior: report an
                // initial ENTER only when the first location fix is already inside.
                editor.putBoolean(key, insideNow)
                if (insideNow && zone.notifyOnEnter) {
                    dao.enqueue(newZoneEvent(zone, "ZONE_ENTER", location))
                    queuedAny = true
                }
                continue
            }

            val wasInside = preferences.getBoolean(key, false)
            if (wasInside == insideNow) continue
            editor.putBoolean(key, insideNow)
            val transition = if (insideNow) "ZONE_ENTER" else "ZONE_EXIT"
            val shouldNotify = if (insideNow) zone.notifyOnEnter else zone.notifyOnExit
            if (shouldNotify) {
                dao.enqueue(newZoneEvent(zone, transition, location))
                queuedAny = true
            }
        }

        preferences.all.keys
            .filter { it.startsWith("inside:$familyId:") && it !in activeKeys }
            .forEach(editor::remove)
        editor.apply()

        if (queuedAny) {
            val request = OneTimeWorkRequestBuilder<PendingEventDeliveryWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(this).enqueueUniqueWork(
                PendingEventDeliveryWorker.WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
        }
    }

    private fun newZoneEvent(
        zone: SafeZoneEntity,
        transition: String,
        location: Location
    ): PendingFamilyEvent = PendingFamilyEvent(
        eventId = UUID.randomUUID().toString(),
        familyId = zone.familyId,
        type = transition,
        zoneId = zone.id,
        zoneName = zone.name,
        latitude = location.latitude,
        longitude = location.longitude,
        accuracyMeters = location.accuracy,
        occurredAt = System.currentTimeMillis()
    )

    override fun onDestroy() {
        if (::locationManager.isInitialized) locationManager.removeUpdates(locationListener)
        registeredProviders.clear()
        isRunning = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                "family_location",
                AppLocalization.text("Геопозиция семьи"),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, "family_location")
        } else {
            Notification.Builder(this)
        }
        return builder.setContentTitle(AppLocalization.text("Моя семья"))
            .setContentText(AppLocalization.text("Передача геопозиции включена"))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }
}
