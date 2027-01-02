package ru.moyasemya.familytracker

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

internal fun isZoneAssignedToProfile(zone: SafeZoneEntity, profileId: String?): Boolean {
    if (zone.targetProfileIds.isBlank()) return true
    if (profileId.isNullOrBlank()) return false
    return profileId in zone.targetProfileIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Safe zones are evaluated locally from Android LocationManager updates.
 * No Google Play geofencing service or network call is required to detect transitions.
 */
class GeofenceRegistration(private val context: Context) {
    suspend fun restore(familyId: String) {
        val zones = LocalFamilyDatabase.get(context).familyDao().zones(familyId)
        register(zones)
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun register(zones: List<SafeZoneEntity>) {
        // The service reads the current zone list from Room on every location fix.

        if (!FamilyBackend(context).isSharingEnabled()) {
            // Do not emit transitions for movement that occurred while sharing was disabled.
            context.getSharedPreferences("local_geofence_state", Context.MODE_PRIVATE)
                .edit().clear().apply()
            context.stopService(Intent(context, LocationForegroundService::class.java))
            return
        }

        val hasLocationPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasLocationPermission) return

        if (Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return

        if (!LocationForegroundService.isRunning) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, LocationForegroundService::class.java)
            )
        }
    }
}
