package ru.moyasemya.familytracker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Delivers locally persisted geofence events to the shared family dashboard
 * after connectivity returns. Event IDs make retries safe and prevent duplicates.
 */
class PendingEventDeliveryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = LocalFamilyDatabase.get(applicationContext).familyDao()
        val backend = FamilyBackend(applicationContext)
        if (!backend.isSharingEnabled()) {
            dao.cancelPendingEvents()
            return@withContext Result.success()
        }
        val pending = dao.pendingEvents()
        for (event in pending) {
            if (!backend.isSharingEnabled()) {
                dao.cancelPendingEvents()
                return@withContext Result.success()
            }
            try {
                val delivered = backend.sendPendingGeofenceEvent(event)
                if (!delivered) {
                    dao.cancelPendingEvents()
                    return@withContext Result.success()
                }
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
