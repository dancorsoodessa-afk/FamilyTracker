package ru.moyasemya.familytracker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Durable network-constrained retry for push notifications after the record itself is saved. */
class FamilyPushRetryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val type = inputData.getString(KEY_TYPE) ?: return Result.failure()
        val referenceId = inputData.getString(KEY_REFERENCE_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val conversationId = inputData.getString(KEY_CONVERSATION_ID)?.takeIf { it.isNotBlank() }

        return try {
            val result = FamilyBackend(applicationContext).retryPush(type, referenceId, conversationId)
            when {
                result.optBoolean("no_recipients", false) -> Result.success()
                result.optInt("sent", 0) > 0 &&
                    result.optInt("failed", 0) == 0 &&
                    !result.optBoolean("truncated", false) -> Result.success()
                runAttemptCount < MAX_ATTEMPTS -> Result.retry()
                else -> Result.failure()
            }
        } catch (_: Exception) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_TYPE = "push_type"
        const val KEY_REFERENCE_ID = "push_reference_id"
        const val KEY_CONVERSATION_ID = "push_conversation_id"
        private const val MAX_ATTEMPTS = 8
    }
}
