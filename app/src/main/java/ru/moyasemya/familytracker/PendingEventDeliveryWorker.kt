package ru.moyasemya.familytracker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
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

        // Drain in bounded batches: the DAO returns the oldest 100 pending rows.
        // The previous one-shot implementation sent only the first batch and then
        // reported success, leaving any remaining offline events stranded.
        var completedBatches = 0
        var failed = false
        while (completedBatches < MAX_BATCHES_PER_RUN) {
            val pending = dao.pendingEvents()
            if (pending.isEmpty()) return@withContext Result.success()

            for (event in pending) {
                if (!backend.isSharingEnabled()) {
                    dao.cancelPendingEvents()
                    return@withContext Result.success()
                }
                try {
                    backend.sendPendingGeofenceEvent(event)
                    dao.updateEvent(event.copy(deliveryState = "SENT", lastError = null))
                } catch (error: Exception) {
                    if (!backend.isSharingEnabled()) {
                        dao.cancelPendingEvents()
                        return@withContext Result.success()
                    }
                    dao.updateEvent(event.copy(
                        attemptCount = event.attemptCount + 1,
                        lastError = error.message?.take(300)
                    ))
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    failed = true
                }
            }
            // Failed rows stay pending; retry later instead of looping on them.
            if (failed) return@withContext Result.retry()
            completedBatches += 1
        }

        // Keep each WorkManager execution bounded. If more than 1,000 events
        // accumulated offline, append another connected-only worker to this chain.
        if (dao.pendingCount() > 0) {
            val continuation = OneTimeWorkRequestBuilder<PendingEventDeliveryWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                continuation
            )
        }
        Result.success()
    }

    companion object {
        const val WORK_NAME = "family-pending-event-delivery"
        private const val MAX_BATCHES_PER_RUN = 10
    }
}
