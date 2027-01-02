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
        if (intent.action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_DATE_CHANGED,
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
            )
        ) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Restore local calendar alarms even when the family account is not configured.
                runCatching { PersonalCalendarAlarms.restoreAll(context) }
                if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
                    intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
                ) return@launch
                val backend = FamilyBackend(context)
                val familyId = backend.familyId() ?: return@launch
                if (backend.deviceProfileId().isNullOrBlank()) return@launch

                // Keep incoming SOS monitoring active after reboot when this device
                // still has a valid family session and device identity.
                if (backend.hasSession() && backend.hasDeviceProfile()) {
                    runCatching { SosMonitorService.start(context) }
                }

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
