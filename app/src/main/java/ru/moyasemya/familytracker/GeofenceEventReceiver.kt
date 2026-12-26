package ru.moyasemya.familytracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

class GeofenceEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val transition = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> "ZONE_ENTER"
            Geofence.GEOFENCE_TRANSITION_EXIT -> "ZONE_EXIT"
            else -> return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = LocalFamilyDatabase.get(context).familyDao()
                event.triggeringGeofences.orEmpty().forEach { fence ->
                    val zone = dao.zone(fence.requestId) ?: return@forEach
                    if (!zone.enabled) return@forEach
                    if (transition == "ZONE_ENTER" && !zone.notifyOnEnter) return@forEach
                    if (transition == "ZONE_EXIT" && !zone.notifyOnExit) return@forEach
                    val memberName = FamilyBackend(context).deviceProfileName()?.takeIf { it.isNotBlank() } ?: "Участник"
                    FamilyAlerts.zoneTransition(context, memberName, zone.name, transition == "ZONE_EXIT")
                    dao.enqueue(
                        PendingFamilyEvent(
                            eventId = UUID.randomUUID().toString(),
                            familyId = zone.familyId,
                            type = transition,
                            zoneId = zone.id,
                            zoneName = zone.name,
                            latitude = event.triggeringLocation?.latitude,
                            longitude = event.triggeringLocation?.longitude,
                            accuracyMeters = event.triggeringLocation?.accuracy,
                            occurredAt = System.currentTimeMillis()
                        )
                    )
                }
                val request = OneTimeWorkRequestBuilder<PendingEventDeliveryWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "family-pending-event-delivery", ExistingWorkPolicy.APPEND_OR_REPLACE, request
                )
            } finally {
                pending.finish()
            }
        }
    }
}
