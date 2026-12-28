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
import java.security.MessageDigest

/** Maintains a stable per-device geofence set across periodic syncs and process restarts. */
class GeofenceRegistration(private val context: Context) {
    private val client = LocationServices.getGeofencingClient(context)
    private val prefs = context.getSharedPreferences("family_geofence_registration", Context.MODE_PRIVATE)

    suspend fun restore(familyId: String) {
        val zones = LocalFamilyDatabase.get(context).familyDao().zones(familyId)
        // Android can discard registrations after reboot or app replacement. Force a fresh restore.
        register(zones, force = true)
    }

    suspend fun register(zones: List<SafeZoneEntity>, force: Boolean = false) {
        val pendingIntent = receiverPendingIntent()
        val sharing = FamilyBackend(context).isSharingEnabled()
        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val backgroundGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        val canRegister = sharing && (fineGranted || coarseGranted) && backgroundGranted
        val enabledZones = if (canRegister) zones.filter { it.enabled }.take(100) else emptyList()
        val fingerprint = GeofenceRegistrationFingerprint.create(enabledZones, canRegister)
        if (!force && prefs.getString(KEY_FINGERPRINT, null) == fingerprint) return

        // Replace the complete set only when its effective definition changes.
        // This prevents the 60-second refresh loop from repeatedly triggering INITIAL_TRIGGER_ENTER.
        val removed = runCatching { client.removeGeofences(pendingIntent).await() }.isSuccess
        if (enabledZones.isEmpty()) {
            if (removed) prefs.edit().putString(KEY_FINGERPRINT, fingerprint).apply()
            else prefs.edit().remove(KEY_FINGERPRINT).apply()
            return
        }

        val geofences = enabledZones.map { zone ->
            Geofence.Builder()
                .setRequestId(zone.id)
                .setCircularRegion(zone.latitude, zone.longitude, zone.radiusMeters.coerceIn(25f, 1000f))
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                .setLoiteringDelay(30_000)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .build()
        }
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_DWELL)
            .addGeofences(geofences)
            .build()
        client.addGeofences(request, pendingIntent).await()
        // Persist only after Google Play Services confirms the complete registration.
        prefs.edit().putString(KEY_FINGERPRINT, fingerprint).apply()
    }

    private fun receiverPendingIntent(): PendingIntent {
        val intent = Intent(context, GeofenceEventReceiver::class.java)
        // GeofencingClient must attach transition extras; MUTABLE is required here.
        // The explicit intent targets our non-exported receiver, limiting its scope.
        return PendingIntent.getBroadcast(
            context, 7319, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    private companion object {
        const val KEY_FINGERPRINT = "registered_geofence_fingerprint"
    }
}


internal object GeofenceRegistrationFingerprint {
    fun create(zones: List<SafeZoneEntity>, enabled: Boolean): String {
        val definition = buildString {
            append(if (enabled) "enabled\n" else "disabled\n")
            zones.sortedBy { it.id }.forEach { zone ->
                append(zone.id).append('|')
                append(zone.familyId).append('|')
                append(zone.latitude).append('|')
                append(zone.longitude).append('|')
                append(zone.radiusMeters).append('\n')
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(definition.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
