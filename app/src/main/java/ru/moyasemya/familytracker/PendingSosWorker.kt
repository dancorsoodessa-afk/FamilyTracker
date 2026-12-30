package ru.moyasemya.familytracker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Delivers locally encrypted SOS records as soon as a network is available.
 * The server uses clientSosId as an idempotency key, so retries cannot create
 * duplicate emergency records.
 */
class PendingSosWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = LocalFamilyDatabase.get(applicationContext).familyDao()
        val backend = FamilyBackend(applicationContext)
        val pending = dao.pendingSosAlerts()

        for (alert in pending) {
            if (backend.userId() != alert.authUserId ||
                backend.deviceProfileId() != alert.profileId
            ) {
                dao.recordSosFailure(
                    alert.clientSosId,
                    "Ожидает входа в исходный семейный профиль"
                )
                continue
            }

            try {
                val message = LocalDataCipher.decrypt(alert.messageCiphertext)
                val latitude = alert.latitudeCiphertext
                    ?.let(LocalDataCipher::decrypt)?.toDoubleOrNull()
                val longitude = alert.longitudeCiphertext
                    ?.let(LocalDataCipher::decrypt)?.toDoubleOrNull()
                val result = backend.sendSos(
                    message = message,
                    clientSosId = alert.clientSosId,
                    latitude = latitude,
                    longitude = longitude
                )
                when (result.optString("push_status")) {
                    "accepted" -> dao.deletePendingSos(alert.clientSosId)
                    "no_recipients" -> {
                        dao.recordSosFailure(
                            alert.clientSosId,
                            "Ожидает активного push-устройства члена семьи"
                        )
                        return@withContext Result.retry()
                    }
                    else -> {
                        dao.recordSosFailure(
                            alert.clientSosId,
                            "Доставка SOS не подтверждена: ${result.optString("push_status")}"
                        )
                        return@withContext Result.retry()
                    }
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                dao.recordSosFailure(
                    alert.clientSosId,
                    error.message?.take(500) ?: "Не удалось отправить сигнал SOS"
                )
                return@withContext Result.retry()
            }
        }
        Result.success()
    }
}

internal fun schedulePendingSosDelivery(context: Context) {
    val request = OneTimeWorkRequestBuilder<PendingSosWorker>()
        .setConstraints(
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
        )
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .build()

    WorkManager.getInstance(context).enqueueUniqueWork(
        "family-pending-sos-delivery",
        ExistingWorkPolicy.APPEND_OR_REPLACE,
        request
    )
}
