package ru.moyasemya.familytracker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await

class FamilyPushRegistrationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (!FamilyPushManager.initialize(applicationContext)) {
            return Result.failure()
        }
        return try {
            val token = FirebaseMessaging.getInstance().token.await()
            if (token.isBlank()) return Result.retry()
            FamilyBackend(applicationContext).registerPushToken(token)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 8) Result.retry() else Result.failure()
        }
    }
}
