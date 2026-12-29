package ru.moyasemya.familytracker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

class FamilyPushMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        FamilyPushManager.scheduleRegistration(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val type = data["type"] ?: return
        if (type != "message" && type != "sos") return

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val preferences = getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
        val languageCode = FamilyLanguage.codeFor(
            preferences.getString("interface_language", "Русский (основной)") ?: "Русский (основной)"
        )
        ensureChannels(manager, languageCode)
        val isSos = type == "sos"
        if (isSos) {
            val alertId = data["alert_id"]
            if (!alertId.isNullOrBlank()) {
                val seenPrefs = getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
                val seenIds = LinkedHashSet(seenPrefs.getStringSet("seen_sos_alert_ids", emptySet()).orEmpty())
                if (!seenIds.add(alertId)) return
                while (seenIds.size > 100) seenIds.remove(seenIds.first())
                seenPrefs.edit().putStringSet("seen_sos_alert_ids", seenIds).apply()
            }
            speakFamilySosAlert(applicationContext)
        }
        val messageId = data["message_id"]
        if (!isSos && !messageId.isNullOrBlank()) {
            val receiptWork = OneTimeWorkRequestBuilder<MessageDeliveryAckWorker>()
                .setInputData(workDataOf(MessageDeliveryAckWorker.KEY_MESSAGE_ID to messageId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                "message-delivery-ack-$messageId",
                ExistingWorkPolicy.KEEP,
                receiptWork
            )
        }
        val defaultTitle = if (isSos) "Сигнал SOS" else "Новое сообщение"
        val cachedTitle = FamilyLocalizer.cached(this, defaultTitle, languageCode)
        val title = data["title"]?.take(100)?.takeIf { it != defaultTitle } ?: cachedTitle ?: defaultTitle
        val body = data["body"]?.take(350) ?: "Откройте приложение «Моя семья»"

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("family_push_type", type)
            putExtra("family_push_conversation_id", data["conversation_id"])
            putExtra("family_push_message_id", data["message_id"])
            putExtra("family_push_alert_id", data["alert_id"])
            putExtra("family_push_latitude", data["latitude"])
            putExtra("family_push_longitude", data["longitude"])
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            (data["message_id"] ?: data["alert_id"] ?: System.currentTimeMillis().toString()).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(
            this,
            if (isSos) SOS_CHANNEL else MESSAGE_CHANNEL
        )
            .setSmallIcon(if (isSos) android.R.drawable.ic_dialog_alert else android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(if (isSos) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (isSos) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE)
            .build()
        manager.notify(
            (data["message_id"] ?: data["alert_id"] ?: System.currentTimeMillis().toString()).hashCode(),
            notification
        )
    }

    private fun ensureChannels(manager: NotificationManager, languageCode: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        manager.createNotificationChannel(
            NotificationChannel(MESSAGE_CHANNEL, FamilyLocalizer.cached(this, "Сообщения семьи", languageCode) ?: "Сообщения семьи", NotificationManager.IMPORTANCE_HIGH)
        )
        manager.createNotificationChannel(
            NotificationChannel(SOS_CHANNEL, FamilyLocalizer.cached(this, "Сигналы SOS", languageCode) ?: "Сигналы SOS", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                setBypassDnd(false)
            }
        )
    }

    companion object {
        private const val MESSAGE_CHANNEL = "family_messages"
        private const val SOS_CHANNEL = "family_sos"
    }
}
