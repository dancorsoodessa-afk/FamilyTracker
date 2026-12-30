package ru.moyasemya.familytracker

import android.app.AlarmManager
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            intent.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching { restorePersonalCalendarReminders(context) }
                val backend = FamilyBackend(context)
                val familyId = backend.familyId() ?: return@launch
                if (backend.deviceProfileId().isNullOrBlank()) return@launch

                // Restore geofences independently so one failure does not prevent
                // the location service from being restarted.
                runCatching { GeofenceRegistration(context).restore(familyId) }

                val backgroundLocationGranted = Build.VERSION.SDK_INT < 29 ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACCESS_BACKGROUND_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                if (backend.isSharingEnabled() && backgroundLocationGranted) {
                    runCatching {
                        ContextCompat.startForegroundService(
                            context,
                            Intent(context, LocationForegroundService::class.java)
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
