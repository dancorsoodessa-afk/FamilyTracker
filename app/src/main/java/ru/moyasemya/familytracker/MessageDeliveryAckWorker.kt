package ru.moyasemya.familytracker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class MessageDeliveryAckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val messageId = inputData.getString(KEY_MESSAGE_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        return try {
            FamilyBackend(applicationContext).markMessageDelivered(messageId)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 8) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_MESSAGE_ID = "message_id"
    }
}
