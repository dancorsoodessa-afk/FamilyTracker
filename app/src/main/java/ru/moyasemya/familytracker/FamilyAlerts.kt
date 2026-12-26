package ru.moyasemya.familytracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat

/**
 * Audible, user-visible alerts for local geofence transitions and incoming chat messages.
 * Channels are intentionally separate so Android users can control each alert independently.
 */
object FamilyAlerts {
    private const val ZONE_CHANNEL = "family_safe_zone_alerts"
    private const val CHAT_CHANNEL = "family_chat_alerts"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audio = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val zone = NotificationChannel(
            ZONE_CHANNEL, "Выход и вход из безопасной зоны", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Звуковые предупреждения при пересечении границы безопасной зоны"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 350, 180, 350)
            setSound(sound, audio)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val chat = NotificationChannel(
            CHAT_CHANNEL, "Новые сообщения семьи", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Звуковые уведомления о новых сообщениях в семейном чате"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 100, 180)
            setSound(sound, audio)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(zone)
        manager.createNotificationChannel(chat)
    }

    fun zoneTransition(context: Context, memberName: String, zoneName: String, exited: Boolean) {
        ensureChannels(context)
        val action = if (exited) "покинул(а)" else "вошёл(ла) в"
        val title = if (exited) "Выход из безопасной зоны" else "Вход в безопасную зону"
        val text = "$memberName $action «$zoneName»"
        show(context, ZONE_CHANNEL, 810000 + (zoneName.hashCode() and 0x7fff), title, text)
    }

    fun chatMessage(context: Context, messageId: String, sender: String, body: String) {
        ensureChannels(context)
        show(
            context, CHAT_CHANNEL, 820000 + (messageId.hashCode() and 0x7fff),
            "Новое сообщение · $sender", body.take(240)
        )
    }

    private fun show(context: Context, channel: String, id: Int, title: String, text: String) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, channel)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setShowWhen(true)
            .build()
        try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // The app must never crash if notification permission is denied.
        }
    }
}
