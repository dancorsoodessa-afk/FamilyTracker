package ru.moyasemya.familytracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Receives exact calendar alarms and delegates notification delivery to WorkManager. */
class PersonalCalendarAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_REMIND) return
        val eventId = intent.getStringExtra(EXTRA_EVENT_ID)
            ?.takeIf { it.isNotBlank() }
            ?: intent.data?.lastPathSegment?.takeIf { it.isNotBlank() }
            ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val event = PersonalCalendarDatabase.get(context).calendarDao().get(eventId)
                    ?: return@launch
                val request = OneTimeWorkRequestBuilder<PersonalEventReminderWorker>()
                    .setInputData(workDataOf("event_id" to event.id))
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "personal-event-alarm-delivery-" + event.id,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_REMIND = "ru.moyasemya.familytracker.action.PERSONAL_CALENDAR_REMINDER"
        const val EXTRA_EVENT_ID = "event_id"
    }
}
