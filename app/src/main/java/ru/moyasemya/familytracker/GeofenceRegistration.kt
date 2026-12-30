package ru.moyasemya.familytracker

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.tasks.await

internal fun isZoneAssignedToProfile(zone: SafeZoneEntity, profileId: String?): Boolean {
    if (zone.targetProfileIds.isBlank()) return true
    if (profileId.isNullOrBlank()) return false
    return profileId in zone.targetProfileIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

class GeofenceRegistration(private val context: Context) {
    private val client = LocationServices.getGeofencingClient(context)

    suspend fun restore(familyId: String) {
        val zones = LocalFamilyDatabase.get(context).familyDao().zones(familyId)
        // Always remove stale registrations too, including when the local zone list is empty.
        register(zones)
    }

    suspend fun register(zones: List<SafeZoneEntity>) {
        val pendingIntent = receiverPendingIntent()
        // Replace the complete set so deleted or edited zones cannot remain registered.
        runCatching { client.removeGeofences(pendingIntent).await() }
        // A stale registration must never outlive the device's explicit sharing consent.
        if (!FamilyBackend(context).isSharingEnabled()) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        if (Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) return

        val ownProfileId = FamilyBackend(context).deviceProfileId()
        val geofences = zones.filter { zone ->
            zone.enabled && isZoneAssignedToProfile(zone, ownProfileId)
        }.take(100).map { zone ->
            Geofence.Builder()
                .setRequestId(zone.id)
                .setCircularRegion(zone.latitude, zone.longitude, zone.radiusMeters.coerceIn(25f, 1000f))
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                .setLoiteringDelay(30_000)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .build()
        }
        if (geofences.isEmpty()) return
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_DWELL)
            .addGeofences(geofences)
            .build()
        client.addGeofences(request, pendingIntent).await()
    }

    private fun receiverPendingIntent(): PendingIntent {
        val intent = Intent(context, GeofenceEventReceiver::class.java)
        // GeofencingClient must attach transition extras; MUTABLE is required here.
        // The explicit intent targets our non-exported receiver, limiting its scope.
        // GeofencingClient must append transition/location extras to this explicit broadcast PendingIntent.
        // FLAG_MUTABLE is therefore required by the Play Services geofence contract, not an accidental omission.
        return PendingIntent.getBroadcast(
            context, 7319, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }
}
