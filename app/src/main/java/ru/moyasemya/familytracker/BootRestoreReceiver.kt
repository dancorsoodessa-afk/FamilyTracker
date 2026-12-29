package ru.moyasemya.familytracker

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = SecureSessionPreferences.get(context)
                val familyId = prefs.getString("family_id", null)
                if (!familyId.isNullOrBlank()) GeofenceRegistration(context).restore(familyId)

                val sharingWasEnabled = prefs.getBoolean("location_sharing_requested", false)
                val hasSession = !prefs.getString("access_token", null).isNullOrBlank()
                val hasDevice = !prefs.getString("device_profile_id", null).isNullOrBlank() &&
                    !prefs.getString("device_profile_key", null).isNullOrBlank()
                val locationGranted =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                val locationEnabled = context.getSystemService(LocationManager::class.java).isLocationEnabled

                if (sharingWasEnabled && hasSession && hasDevice && locationGranted && locationEnabled) {
                    try {
                        ContextCompat.startForegroundService(context, Intent(context, LocationForegroundService::class.java))
                        prefs.edit().putBoolean("location_resume_pending", false).apply()
                    } catch (_: IllegalStateException) {
                        prefs.edit().putBoolean("location_resume_pending", true).apply()
                    } catch (_: SecurityException) {
                        prefs.edit().putBoolean("location_resume_pending", true).apply()
                    }
                } else if (sharingWasEnabled) {
                    prefs.edit().putBoolean("location_resume_pending", true).apply()
                }
            } finally {
                pending.finish()
            }
        }
    }
}
