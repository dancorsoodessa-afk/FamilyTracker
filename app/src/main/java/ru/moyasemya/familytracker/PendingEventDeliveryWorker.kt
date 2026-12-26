package ru.moyasemya.familytracker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Delivers locally persisted geofence events after connectivity returns.
 * The relay is the existing family chat transport; event source-of-truth
 * remains on the originating device until the relay accepts the message.
 */
class PendingEventDeliveryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = LocalFamilyDatabase.get(applicationContext).familyDao()
        val backend = FamilyBackend(applicationContext)
        val pending = dao.pendingEvents()
        for (event in pending) {
            try {
                backend.sendPendingGeofenceEvent(event)
                dao.updateEvent(event.copy(deliveryState = "SENT", lastError = null))
            } catch (error: Exception) {
                dao.updateEvent(event.copy(
                    attemptCount = event.attemptCount + 1,
                    lastError = error.message?.take(300)
                ))
                return@withContext Result.retry()
            }
        }
        Result.success()
    }
}
