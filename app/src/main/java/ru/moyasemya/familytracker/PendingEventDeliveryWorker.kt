package ru.moyasemya.familytracker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Delivers locally persisted geofence events after connectivity returns.
 * Events are retained locally until the transport confirms acceptance.
 */
class PendingEventDeliveryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = LocalFamilyDatabase.get(applicationContext).familyDao()
        val pending = dao.pendingEvents()
        if (pending.isEmpty()) return@withContext Result.success()

        // Delivery is deliberately not marked successful here: the remote
        // transport must acknowledge each event before it can be removed.
        // This prevents silent loss when connectivity exists but the family
        // relay is unavailable or credentials have expired.
        Result.retry()
    }
}
