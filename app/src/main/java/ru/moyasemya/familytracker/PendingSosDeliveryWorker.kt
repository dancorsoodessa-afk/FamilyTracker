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

/** Delivers locally stored SOS events after network connectivity returns. */
class PendingSosDeliveryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = LocalFamilyDatabase.get(applicationContext).familyDao()
        val backend = FamilyBackend(applicationContext)
        repeat(MAX_BATCHES) {
            val pending = dao.pendingSosAlerts()
            if (pending.isEmpty()) return@withContext Result.success()
            for (alert in pending) {
                try {
                    val result = backend.sendQueuedSos(alert)
                    when (result.optString("push_status")) {
                        "accepted", "no_recipients" -> dao.deletePendingSos(alert.clientEventId)
                        else -> {
                            dao.recordSosFailure(
                                alert.clientEventId,
                                "Ожидается доставка SOS: ${result.optString("push_status")}"
                            )
                            return@withContext Result.retry()
                        }
                    }
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    dao.recordSosFailure(alert.clientEventId, error.message?.take(300) ?: "Ошибка отправки")
                    return@withContext Result.retry()
                }
            }
        }
        if (dao.pendingSosCount() > 0) enqueue(applicationContext)
        Result.success()
    }

    companion object {
        const val WORK_NAME = "family-pending-sos-delivery"
        private const val MAX_BATCHES = 10

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<PendingSosDeliveryWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
