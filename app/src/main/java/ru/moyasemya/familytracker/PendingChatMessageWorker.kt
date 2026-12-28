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
 * Sends locally queued messages when connectivity returns.
 * The server-side client_message_id makes retries idempotent.
 */
class PendingChatMessageWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = LocalFamilyDatabase.get(applicationContext).familyDao()
        val backend = FamilyBackend(applicationContext)
        while (true) {
            val pending = dao.allPendingChatMessages()
            if (pending.isEmpty()) break
            for (message in pending) {
                try {
                    backend.sendMessage(
                        conversationId = message.conversationId,
                        body = LocalDataCipher.decrypt(message.body),
                        clientMessageId = message.clientMessageId
                    )
                    dao.deletePendingChatMessage(message.clientMessageId)
                } catch (error: Exception) {
                    dao.recordChatMessageFailure(
                        message.clientMessageId,
                        error.message?.take(500) ?: "Не удалось отправить сообщение"
                    )
                    return@withContext Result.retry()
                }
            }
        }
        Result.success()
    }
}

internal fun schedulePendingChatMessageDelivery(context: Context) {
    val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()
    val request = OneTimeWorkRequestBuilder<PendingChatMessageWorker>()
        .setConstraints(constraints)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(
        "family-pending-chat-delivery",
        ExistingWorkPolicy.APPEND_OR_REPLACE,
        request
    )
}
