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

    suspend fun register(zones: List<SafeZoneEntity>) {
        // The service reads the current zone list from Room on every location fix.
        // Keep this argument for existing call sites and validate the same 100-zone limit.
        zones.filter { it.enabled && it.deletedAt == null }.take(100)

        if (!FamilyBackend(context).isSharingEnabled()) {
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

        ContextCompat.startForegroundService(
            context,
            Intent(context, LocationForegroundService::class.java)
        )
    }
}
