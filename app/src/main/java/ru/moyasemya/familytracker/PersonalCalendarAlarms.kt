package ru.moyasemya.familytracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

internal object PersonalCalendarAlarms {
    private fun pendingIntent(context: Context, eventId: String): PendingIntent {
        val intent = Intent(context, PersonalCalendarAlarmReceiver::class.java).apply {
            action = PersonalCalendarAlarmReceiver.ACTION_FIRE
            data = Uri.parse("familytracker://calendar-reminder/$eventId")
        }
        return PendingIntent.getBroadcast(
            context,
            eventId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    }

    fun schedule(context: Context, event: PersonalCalendarEvent): Boolean {
        if (event.reminderMinutes <= 0) {
            cancel(context, event.id)
            return true
        }
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            return false
        }
        val zone = ZoneId.systemDefault()
        val original = java.time.Instant.ofEpochMilli(event.eventAt).atZone(zone)
        var eventDate = if (event.isAnnual) {
            val today = LocalDate.now(zone)
            val candidate = annualDate(original.monthValue, original.dayOfMonth, today.year)
            if (candidate.isBefore(today)) annualDate(original.monthValue, original.dayOfMonth, today.year + 1) else candidate
        } else original.toLocalDate()
        var triggerAt = eventDate.atTime(original.toLocalTime()).atZone(zone).toInstant().toEpochMilli() -
            TimeUnit.MINUTES.toMillis(event.reminderMinutes.toLong())
        if (event.isAnnual && triggerAt <= System.currentTimeMillis()) {
            eventDate = annualDate(original.monthValue, original.dayOfMonth, eventDate.year + 1)
            triggerAt = eventDate.atTime(original.toLocalTime()).atZone(zone).toInstant().toEpochMilli() -
                TimeUnit.MINUTES.toMillis(event.reminderMinutes.toLong())
        }
        if (triggerAt <= System.currentTimeMillis()) {
            cancel(context, event.id)
            return true
        }
        return runCatching {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent(context, event.id))
            true
        }.getOrDefault(false)
    }

    fun cancel(context: Context, eventId: String) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        alarmManager.cancel(pendingIntent(context, eventId))
    }

    suspend fun restoreAll(context: Context) {
        val events = PersonalCalendarDatabase.get(context).calendarDao().all()
        events.forEach { event ->
            if (event.reminderMinutes > 0) schedulePersonalCalendarReminder(context, event)
        }
    }

    private fun annualDate(month: Int, day: Int, year: Int): LocalDate =
        runCatching { LocalDate.of(year, month, day) }.getOrElse { LocalDate.of(year, 2, 28) }
}
