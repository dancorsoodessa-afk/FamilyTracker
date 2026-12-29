package ru.moyasemya.familytracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class FamilyFirebaseMessagingService : FirebaseMessagingService() {
 override fun onNewToken(token: String) {
  super.onNewToken(token)
  getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString(PENDING,LocalDataCipher.encrypt(token)).apply()
  CoroutineScope(SupervisorJob()+Dispatchers.IO).launch {
   runCatching {
    val backend=FamilyBackend(this@FamilyFirebaseMessagingService)
    if(backend.hasDeviceProfile()) { backend.registerPushToken(token); getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().remove(PENDING).apply() }
   }
  }
 }
 override fun onMessageReceived(message: RemoteMessage) {
  super.onMessageReceived(message)
  val language = getSharedPreferences("family_preferences", Context.MODE_PRIVATE).getString("app_language", "ru") ?: "ru"
  AppLocalization.initialize(this, language)
  val data=message.data
  val kind=data["type"] ?: "general"
  val sos=kind=="sos"
  // Chat messages are shown only inside the in-app chat block.
  if (kind == "message") return
  val channel=if(sos) SOS_CHANNEL else CHAT_CHANNEL
  val manager=getSystemService(NotificationManager::class.java)
  if(Build.VERSION.SDK_INT>=26 && manager.getNotificationChannel(channel)==null) {
   val ch=NotificationChannel(channel,AppLocalization.text(if(sos) "Сигналы SOS" else "Сообщения семьи"),if(sos) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT)
   ch.enableVibration(true)
   if(sos) ch.vibrationPattern=longArrayOf(0,500,250,500,250,800)
   ch.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),null)
   manager.createNotificationChannel(ch)
  }
  val conversation=data["conversation_id"]
  val intent=Intent(this,MainActivity::class.java).apply {
   flags=Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
   if(!conversation.isNullOrBlank()) putExtra("push_conversation_id",conversation)
  }
  val pending=PendingIntent.getActivity(this,(conversation ?: kind).hashCode(),intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  val title=if (sos) AppLocalization.text(data["title"] ?: "Сигнал SOS") else data["title"] ?: message.notification?.title ?: AppLocalization.text("Моя семья")
  val body=data["body"] ?: message.notification?.body ?: AppLocalization.text("У вас новое уведомление")
  val notification=Notification.Builder(this,channel)
   .setSmallIcon(android.R.drawable.ic_dialog_info)
   .setContentTitle(title.take(100)).setContentText(body.take(500))
   .setStyle(Notification.BigTextStyle().bigText(body.take(1500)))
   .setContentIntent(pending).setAutoCancel(true)
   .setCategory(if(sos) Notification.CATEGORY_ALARM else Notification.CATEGORY_MESSAGE)
   .setPriority(if(sos) Notification.PRIORITY_HIGH else Notification.PRIORITY_DEFAULT).build()
  manager.notify((conversation ?: kind).hashCode(),notification)
  if (sos && !getSharedPreferences("family_runtime", Context.MODE_PRIVATE)
      .getBoolean("app_foreground", false)) {
   SosVoiceAlert.speak(applicationContext, AppLocalization.text("Внимание! Внимание!"), language)
  }
 }
 companion object {
  private const val PREFS="firebase_push"
  private const val PENDING="pending_token"
  private const val CHAT_CHANNEL="family_messages"
  private const val SOS_CHANNEL="family_sos"
  suspend fun syncToken(context:Context,backend:FamilyBackend) {
   val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
   val stored=prefs.getString(PENDING,null)
   val token=stored?.let {
    val decoded=LocalDataCipher.decrypt(it)
    if(!it.startsWith("v1:")) prefs.edit().putString(PENDING,LocalDataCipher.encrypt(decoded)).apply()
    decoded
   } ?: FirebaseMessaging.getInstance().token.await()
   if(!token.isNullOrBlank()) { backend.registerPushToken(token); prefs.edit().remove(PENDING).apply() }
  }
 }
}
object FirebasePushRegistrar {
 suspend fun sync(context:Context,backend:FamilyBackend) {
  runCatching { FamilyFirebaseMessagingService.syncToken(context,backend) }
 }
}
