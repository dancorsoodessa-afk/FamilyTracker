package ru.moyasemya.familytracker

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.app.NotificationManager
import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.room.*
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit

@Entity(tableName = "personal_calendar_events", indices = [Index("eventAt")])
data class PersonalCalendarEvent(
    @PrimaryKey val id: String,
    val title: String,
    val details: String = "",
    val eventAt: Long,
    val reminderMinutes: Int = 0,
    val isAnnual: Boolean = false,
    val category: String = "event",
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface PersonalCalendarDao {
    @Query("SELECT * FROM personal_calendar_events ORDER BY eventAt ASC")
    suspend fun all(): List<PersonalCalendarEvent>
    @Query("SELECT * FROM personal_calendar_events WHERE id = :id LIMIT 1")
    suspend fun get(id: String): PersonalCalendarEvent?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(event: PersonalCalendarEvent)
    @Query("DELETE FROM personal_calendar_events WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(entities = [PersonalCalendarEvent::class], version = 1, exportSchema = false)
abstract class PersonalCalendarDatabase : RoomDatabase() {
    abstract fun calendarDao(): PersonalCalendarDao
    companion object {
        @Volatile private var instance: PersonalCalendarDatabase? = null
        fun get(context: Context): PersonalCalendarDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                PersonalCalendarDatabase::class.java,
                "personal-calendar.db"
            ).build().also { instance = it }
        }
    }
}

internal data class PersonalAgentSuggestion(
    val id: String,
    val title: String,
    val details: String,
    val eventAt: Long
)

/** Local-only assistant. Notebook and calendar data never leave this device. */
internal object LocalPersonalAgent {
    private const val PREFS = "personal_ai_agent"
    private const val SUMMARY_KEY = "latest_local_summary"
    private const val SUGGESTIONS_KEY = "local_suggestions"
    private const val DISMISSED_KEY = "dismissed_suggestions"

    fun saveSummary(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SUMMARY_KEY, LocalDataCipher.encrypt(value)).apply()
    }

    fun readSummary(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(SUMMARY_KEY, "")
            ?.let { runCatching { LocalDataCipher.decrypt(it) }.getOrNull() }.orEmpty()

    private fun dismissedIds(context: Context): Set<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DISMISSED_KEY, null)
            ?: return emptySet()
        val json = runCatching { JSONArray(LocalDataCipher.decrypt(raw)) }.getOrNull() ?: return emptySet()
        return (0 until json.length()).mapNotNull { json.optString(it).takeIf(String::isNotBlank) }.toSet()
    }

    private fun saveSuggestions(context: Context, suggestions: List<PersonalAgentSuggestion>) {
        val json = JSONArray()
        suggestions.forEach { suggestion ->
            json.put(JSONObject()
                .put("id", suggestion.id)
                .put("title", suggestion.title)
                .put("details", suggestion.details)
                .put("eventAt", suggestion.eventAt))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SUGGESTIONS_KEY, LocalDataCipher.encrypt(json.toString())).apply()
    }

    fun readSuggestions(context: Context): List<PersonalAgentSuggestion> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SUGGESTIONS_KEY, null)
            ?: return emptyList()
        val json = runCatching { JSONArray(LocalDataCipher.decrypt(raw)) }.getOrNull() ?: return emptyList()
        return (0 until json.length()).mapNotNull { index ->
            val item = json.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id")
            val title = item.optString("title")
            val eventAt = item.optLong("eventAt")
            if (id.isBlank() || title.isBlank() || eventAt <= 0L) null
            else PersonalAgentSuggestion(id, title, item.optString("details"), eventAt)
        }
    }

    fun dismissSuggestion(context: Context, id: String) {
        if (id.isBlank()) return
        val dismissed = dismissedIds(context) + id
        val json = JSONArray().apply { dismissed.forEach { put(it) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(DISMISSED_KEY, LocalDataCipher.encrypt(json.toString())).apply()
        saveSuggestions(context, readSuggestions(context).filterNot { it.id == id })
    }

    suspend fun acceptSuggestion(context: Context, suggestion: PersonalAgentSuggestion, reminderMinutes: Int) {
        require(reminderMinutes in 1..43200)
        val event = PersonalCalendarEvent(
            UUID.randomUUID().toString(),
            suggestion.title,
            suggestion.details,
            suggestion.eventAt,
            reminderMinutes,
            false,
            "agent_suggestion"
        )
        PersonalCalendarDatabase.get(context).calendarDao().save(event)
        schedulePersonalCalendarReminder(context, event)
        dismissSuggestion(context, suggestion.id)
        PersonalAgentScheduler.onDataChanged(context)
    }

    internal fun looksLikeTask(entry: NotebookEntry): Boolean {
        if (entry.isTask) return true
        val text = (entry.title + " " + entry.body).lowercase(java.util.Locale.getDefault())
        return Regex("""\b(позвонить|позвони|набрать|звонок|созвон|написать|отправить|купить|оплатить|заплатить|забрать|заехать|встретиться|встреча|записаться|посетить|проверить|подготовить|сделать|принести|передать|забронировать|заказать|поговорить|обсудить|подзвонити|купити|оплатити|забрати|зустрітися|зустріч|перевірити|підготувати|зробити|принести|передати|замовити)\b""").containsMatchIn(text)
    }

    internal fun parseDateTime(text: String, now: LocalDateTime): Long? {
        val normalized = text.lowercase(java.util.Locale.getDefault())
        Regex("""через\s+(\d+)\s+мин""").find(normalized)?.groupValues?.getOrNull(1)
            ?.toLongOrNull()?.takeIf { it in 1..10080 }?.let { minutes ->
                return now.plusMinutes(minutes).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        Regex("""через\s+(\d+)\s+час""").find(normalized)?.groupValues?.getOrNull(1)
            ?.toLongOrNull()?.takeIf { it in 1..720 }?.let { hours ->
                return now.plusHours(hours).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        val timeMatch = Regex("""\b(?:в|к)\s*(\d{1,2})(?::([0-5]\d))?\s*(?:час(?:а|ов)?|ч)?\b""")
            .find(normalized)
            ?: Regex("""\b(\d{1,2}):([0-5]\d)\b""").find(normalized)
            ?: return null
        val hour = timeMatch.groupValues[1].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val minute = timeMatch.groupValues.getOrNull(2)?.toIntOrNull() ?: 0
        val time = runCatching { java.time.LocalTime.of(hour, minute) }.getOrNull() ?: return null

        val today = now.toLocalDate()
        val explicitDate = Regex("""\b(\d{1,2})[./](\d{1,2})(?:[./](\d{4}))?\b""").find(normalized)
        val weekdayNames = listOf(
            "понедельник" to java.time.DayOfWeek.MONDAY,
            "вторник" to java.time.DayOfWeek.TUESDAY,
            "среда" to java.time.DayOfWeek.WEDNESDAY,
            "среду" to java.time.DayOfWeek.WEDNESDAY,
            "четверг" to java.time.DayOfWeek.THURSDAY,
            "пятница" to java.time.DayOfWeek.FRIDAY,
            "пятницу" to java.time.DayOfWeek.FRIDAY,
            "суббота" to java.time.DayOfWeek.SATURDAY,
            "субботу" to java.time.DayOfWeek.SATURDAY,
            "воскресенье" to java.time.DayOfWeek.SUNDAY,
            "понеділок" to java.time.DayOfWeek.MONDAY,
            "вівторок" to java.time.DayOfWeek.TUESDAY,
            "середу" to java.time.DayOfWeek.WEDNESDAY,
            "четвер" to java.time.DayOfWeek.THURSDAY,
            "п'ятницю" to java.time.DayOfWeek.FRIDAY,
            "суботу" to java.time.DayOfWeek.SATURDAY,
            "неділю" to java.time.DayOfWeek.SUNDAY
        )
        val targetDate: LocalDate = when {
            normalized.contains("послезавтра") -> today.plusDays(2)
            normalized.contains("завтра") -> today.plusDays(1)
            normalized.contains("сегодня") -> today
            explicitDate != null -> {
                val day = explicitDate.groupValues[1].toIntOrNull() ?: return null
                val month = explicitDate.groupValues[2].toIntOrNull() ?: return null
                val year = explicitDate.groupValues[3].toIntOrNull() ?: today.year
                runCatching { LocalDate.of(year, month, day) }.getOrNull()?.let {
                    if (explicitDate.groupValues[3].isBlank() && it.isBefore(today)) it.plusYears(1) else it
                }
            }
            else -> {
                val weekday = weekdayNames.firstOrNull { normalized.contains(it.first) }?.second
                if (weekday != null) {
                    val days = (weekday.value - today.dayOfWeek.value + 7) % 7
                    val explicitlyNextWeek = normalized.contains("следующ") || normalized.contains("через неделю")
                    val sameDayAlreadyPassed = days == 0 && !today.atTime(time).isAfter(now)
                    val daysToAdd = if (explicitlyNextWeek) days + 7 else if (sameDayAlreadyPassed) 7 else days
                    today.plusDays(daysToAdd.toLong())
                } else {
                    Regex("""через\s+(\d+)\s+дн""").find(normalized)?.groupValues?.getOrNull(1)
                        ?.toLongOrNull()?.let { today.plusDays(it) } ?: today
                }
            }
        } ?: return null

        var candidate = targetDate.atTime(time)
        val hasExplicitDay = explicitDate != null || normalized.contains("сегодня") ||
            normalized.contains("завтра") || normalized.contains("послезавтра") ||
            weekdayNames.any { normalized.contains(it.first) }
        if (!candidate.isAfter(now)) {
            if (hasExplicitDay) return null
            candidate = candidate.plusDays(1)
        }
        return candidate.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    suspend fun analyze(context: Context): String = withContext(Dispatchers.IO) {
        val notes = NotebookDatabase.get(context).notebookDao().all()
        val calendarDao = PersonalCalendarDatabase.get(context).calendarDao()
        val initialEvents = calendarDao.all()
        seedUkrainianHistoricalDates(context, calendarDao, initialEvents)
        val events = calendarDao.all()
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val nowMillis = now.atZone(zone).toInstant().toEpochMilli()
        val horizonMillis = now.plusDays(7).atZone(zone).toInstant().toEpochMilli()
        val dateFormat = DateTimeFormatter.ofPattern("dd.MM HH:mm")
        val dismissed = dismissedIds(context)
        val suggestions = mutableListOf<PersonalAgentSuggestion>()

        fun addSuggestion(sourceId: String, title: String, details: String, eventAt: Long) {
            if (eventAt - nowMillis <= TimeUnit.MINUTES.toMillis(15) || eventAt > horizonMillis) return
            val suggestionId = UUID.nameUUIDFromBytes("$sourceId:$eventAt".toByteArray()).toString()
            if (suggestionId in dismissed) return
            val alreadyAdded = events.any {
                it.category == "agent_suggestion" && it.title.equals(title, ignoreCase = true) &&
                    kotlin.math.abs(it.eventAt - eventAt) < 60_000L && it.reminderMinutes > 0
            }
            if (!alreadyAdded && suggestions.none { it.id == suggestionId }) {
                suggestions += PersonalAgentSuggestion(suggestionId, title, details, eventAt)
            }
        }

        val activeTasks = notes.filter { !it.completed && looksLikeTask(it) }
        val taskTimes = activeTasks.mapNotNull { task ->
            val eventAt = task.dueAt ?: parseDateTime(task.title + " " + task.body, now)
            eventAt?.let { task to it }
        }
        val overdueTasks = activeTasks.filter { it.dueAt?.let { due -> due < nowMillis } == true }
        val upcomingTasks = taskTimes.filter { it.second in nowMillis..horizonMillis }
        val tasksWithoutDate = activeTasks.filter { task ->
            task.dueAt == null && parseDateTime(task.title + " " + task.body, now) == null
        }.take(3)

        upcomingTasks.forEach { (task, eventAt) ->
            addSuggestion(task.id, task.title.ifBlank { AppLocalization.text("Без названия") }, task.body, eventAt)
        }

        val upcomingEvents = events.mapNotNull { event ->
            val original = java.time.Instant.ofEpochMilli(event.eventAt).atZone(zone)
            var date = if (event.isAnnual) nextAnnualOccurrence(event.eventAt, now.toLocalDate())
                else original.toLocalDate()
            var at = date.atTime(original.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
            if (event.isAnnual && at < nowMillis) {
                date = date.plusYears(1)
                at = date.atTime(original.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
            }
            if (at in nowMillis..horizonMillis) Triple(event, date, at) else null
        }.sortedBy { it.third }

        upcomingEvents.filter { (event, _, _) ->
            event.reminderMinutes == 0 &&
                (event.category == "event" || event.category == "birthday" || event.category == "appointment")
        }.forEach { (event, _, at) ->
            addSuggestion(event.id, event.title, event.details, at)
        }

        val lines = mutableListOf<String>()
        if (overdueTasks.isNotEmpty()) {
            lines += AppLocalization.text("Пора выполнить задачу.")
            overdueTasks.take(5).forEach { task ->
                val due = task.dueAt?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).format(dateFormat) }.orEmpty()
                lines += "• ${task.title.ifBlank { AppLocalization.text("Без названия") }} — $due"
            }
        }

        if (upcomingTasks.isNotEmpty()) {
            lines += AppLocalization.text("Напоминание")
            upcomingTasks.take(5).forEach { (task, eventAt) ->
                val at = java.time.Instant.ofEpochMilli(eventAt).atZone(zone).format(dateFormat)
                lines += "• ${task.title.ifBlank { AppLocalization.text("Без названия") }} — $at"
            }
        }

        val personalEvents = upcomingEvents.filter { (event, _, _) ->
            event.category == "event" || event.category == "birthday" || event.category == "appointment"
        }
        if (personalEvents.isNotEmpty()) {
            lines += AppLocalization.text("Личный календарь")
            personalEvents.take(5).forEach { (event, _, at) ->
                val whenText = java.time.Instant.ofEpochMilli(at).atZone(zone).format(dateFormat)
                lines += "• ${event.title} — $whenText" +
                    if (event.reminderMinutes > 0) ". " + AppLocalization.text("Напоминание") + ": " + event.reminderMinutes else ""
            }
        }

        if (tasksWithoutDate.isNotEmpty()) {
            lines += AppLocalization.text("Это задача")
            tasksWithoutDate.forEach { task ->
                lines += "• ${task.title.ifBlank { AppLocalization.text("Без названия") }} — " +
                    AppLocalization.text("Срок: ДД.ММ.ГГГГ ЧЧ:ММ")
            }
        }

        if (notes.isEmpty() && personalEvents.isEmpty()) {
            lines += AppLocalization.text("Пока нет заметок. Нажмите +, чтобы создать первую.")
        } else if (overdueTasks.isEmpty() && upcomingTasks.isEmpty() && personalEvents.isEmpty() && tasksWithoutDate.isEmpty()) {
            lines += AppLocalization.text("На этот период событий нет.")
        }

        saveSuggestions(context, suggestions)
        val answer = lines.joinToString("\n")
        saveSummary(context, answer)
        answer
    }
}

class PersonalAgentWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val previous = LocalPersonalAgent.readSummary(applicationContext)
        return runCatching {
            val answer = LocalPersonalAgent.analyze(applicationContext)
            if (answer != previous) {
                if (Build.VERSION.SDK_INT >= 26) {
                    val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.createNotificationChannel(NotificationChannel(
                        "personal_agent", AppLocalization.text("Подсказки личного помощника"), NotificationManager.IMPORTANCE_DEFAULT
                    ))
                }
                if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                    runCatching {
                        NotificationManagerCompat.from(applicationContext).notify(
                            7301,
                            NotificationCompat.Builder(applicationContext, "personal_agent")
                                .setSmallIcon(android.R.drawable.ic_dialog_info)
                                .setContentTitle(AppLocalization.text("Подсказки личного помощника"))
                                .setContentText(AppLocalization.text("Личные заметки и задачи хранятся только на этом телефоне."))
                                .setAutoCancel(true).build()
                        )
                    }
                }
            }
            Result.success()
        }.getOrElse { Result.retry() }
    }
}

internal object PersonalAgentScheduler {
    fun onAppOpened(context: Context) {
        val request = OneTimeWorkRequestBuilder<PersonalAgentWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "personal-agent-open", ExistingWorkPolicy.KEEP, request
        )
        scheduleDaily(context)
    }

    fun onDataChanged(context: Context) {
        val request = OneTimeWorkRequestBuilder<PersonalAgentWorker>()
            .setInitialDelay(15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "personal-agent-data-change", ExistingWorkPolicy.REPLACE, request
        )
        scheduleDaily(context)
    }

    fun scheduleDaily(context: Context) {
        val now = LocalDateTime.now()
        val nextRun = now.toLocalDate().plusDays(if (now.hour < 8) 0 else 1).atTime(8, 0)
        val delay = java.time.Duration.between(now, nextRun).toMillis().coerceAtLeast(0)
        val request = PeriodicWorkRequestBuilder<PersonalAgentWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "personal-agent-daily", ExistingPeriodicWorkPolicy.KEEP, request
        )
    }
}

private fun nextAnnualOccurrence(timestamp: Long, today: LocalDate): LocalDate {
    val original = java.time.Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate()
    val thisYear = runCatching { LocalDate.of(today.year, original.month, original.dayOfMonth) }
        .getOrElse { LocalDate.of(today.year, 2, 28) }
    return if (thisYear.isBefore(today)) thisYear.plusYears(1) else thisYear
}

private suspend fun seedUkrainianHistoricalDates(
    context: Context,
    dao: PersonalCalendarDao,
    events: List<PersonalCalendarEvent>
) {
    val prefs = context.getSharedPreferences("personal_calendar", Context.MODE_PRIVATE)
    if (prefs.getBoolean("ukraine_dates_seeded_v1", false)) return
    val fixed = listOf(
        Triple(1, 1, "Новый год" to "holiday_soviet"),
        Triple(1, 7, "Рождество Христово (старый календарный стиль)" to "holiday_religious"),
        Triple(1, 14, "Старый Новый год" to "holiday_folk"),
        Triple(1, 19, "Крещение Господне" to "holiday_religious"),
        Triple(2, 23, "День защитника Отечества (историческая дата)" to "holiday_soviet"),
        Triple(3, 8, "Международный женский день" to "holiday_soviet"),
        Triple(5, 1, "Праздник труда" to "holiday_soviet"),
        Triple(5, 2, "Второй день праздника труда (историческая дата)" to "holiday_soviet"),
        Triple(5, 9, "День Победы" to "holiday_soviet"),
        Triple(6, 22, "День памяти и скорби" to "holiday_remembrance"),
        Triple(6, 28, "День Конституции Украины" to "holiday_ukraine"),
        Triple(7, 7, "Ивана Купала" to "holiday_folk"),
        Triple(8, 2, "Ильин день" to "holiday_folk"),
        Triple(8, 24, "День независимости Украины" to "holiday_ukraine"),
        Triple(9, 1, "День знаний" to "holiday_soviet"),
        Triple(11, 7, "Годовщина Октябрьской революции (историческая дата)" to "holiday_soviet"),
        Triple(12, 19, "День святого Николая (старый календарный стиль)" to "holiday_religious"),
        Triple(12, 25, "Рождество Христово (новый календарный стиль)" to "holiday_religious")
    )
    val existing = events.map { it.title }.toSet()
    fixed.filterNot { it.third.first in existing }.forEach { item ->
        val (month, day, namedCategory) = item
        val (title, category) = namedCategory
        val timestamp = LocalDate.of(2026, month, day).atTime(9, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        dao.save(PersonalCalendarEvent(
            UUID.randomUUID().toString(), title,
            "Историческая, народная или религиозная дата Украины. Повторяется ежегодно; официальный статус и выходной день могут меняться.",
            timestamp, 0, true, category
        ))
    }
    prefs.edit().putBoolean("ukraine_dates_seeded_v1", true).apply()
}

internal fun cancelPersonalCalendarReminder(context: Context, eventId: String) {
    if (eventId.isBlank()) return
    val intent = Intent(context, PersonalCalendarAlarmReceiver::class.java).apply {
        action = PersonalCalendarAlarmReceiver.ACTION_REMIND
        data = Uri.parse("familytracker://calendar-reminder/" + eventId)
    }
    val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
    if (pendingIntent != null) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }
    WorkManager.getInstance(context).cancelAllWorkByTag("personal-event-" + eventId)
}

internal fun schedulePersonalCalendarReminder(context: Context, event: PersonalCalendarEvent, targetYear: Int? = null) {
    cancelPersonalCalendarReminder(context, event.id)
    if (event.reminderMinutes <= 0) return
    val zone = ZoneId.systemDefault()
    val original = java.time.Instant.ofEpochMilli(event.eventAt).atZone(zone)
    val eventDate = if (event.isAnnual) {
        if (targetYear != null) runCatching { LocalDate.of(targetYear, original.month, original.dayOfMonth) }
            .getOrElse { LocalDate.of(targetYear, 2, 28) }
        else nextAnnualOccurrence(event.eventAt, LocalDate.now(zone))
    } else original.toLocalDate()
    val eventTime = eventDate.atTime(original.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
    val triggerAt = eventTime - TimeUnit.MINUTES.toMillis(event.reminderMinutes.toLong())
    val now = System.currentTimeMillis()
    if (triggerAt <= now) return
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
    if (exactAllowed) {
        val intent = Intent(context, PersonalCalendarAlarmReceiver::class.java).apply {
            action = PersonalCalendarAlarmReceiver.ACTION_REMIND
            data = Uri.parse("familytracker://calendar-reminder/" + event.id)
            putExtra(PersonalCalendarAlarmReceiver.EXTRA_EVENT_ID, event.id)
        }
        val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            return
        } catch (_: SecurityException) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }
    val request = OneTimeWorkRequestBuilder<PersonalEventReminderWorker>()
        .setInitialDelay(triggerAt - now, TimeUnit.MILLISECONDS)
        .setInputData(workDataOf("event_id" to event.id))
        .addTag("personal-event-" + event.id)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(
        "personal-event-" + event.id + "-" + eventDate.year, ExistingWorkPolicy.REPLACE, request
    )
}

internal suspend fun restorePersonalCalendarReminders(context: Context) {
    PersonalCalendarDatabase.get(context).calendarDao().all()
        .filter { it.reminderMinutes > 0 }
        .forEach { schedulePersonalCalendarReminder(context, it) }
}

@Composable
fun PersonalCalendarSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dao = remember { PersonalCalendarDatabase.get(context).calendarDao() }
    val scope = rememberCoroutineScope()
    var events by remember { mutableStateOf(emptyList<PersonalCalendarEvent>()) }
    var mode by remember { mutableStateOf("Месяц") }
    var editing by remember { mutableStateOf<PersonalCalendarEvent?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<PersonalCalendarEvent?>(null) }
    var refreshToken by remember { mutableIntStateOf(0) }
    val formatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
    suspend fun refresh() {
        events = dao.all()
        seedUkrainianHistoricalDates(context, dao, events)
        events = dao.all()
    }
    LaunchedEffect(refreshToken) { refresh() }
    val now = LocalDate.now()
    val visible = events.filter { event ->
        val date = if (event.isAnnual) nextAnnualOccurrence(event.eventAt, now)
            else java.time.Instant.ofEpochMilli(event.eventAt).atZone(ZoneId.systemDefault()).toLocalDate()
        when (mode) {
            "Неделя" -> !date.isBefore(now) && !date.isAfter(now.plusDays(7))
            "Год" -> date.year == now.year
            else -> date.year == now.year && date.month == now.month
        }
    }.sortedBy { event ->
        if (event.isAnnual) nextAnnualOccurrence(event.eventAt, now).toEpochDay()
        else java.time.Instant.ofEpochMilli(event.eventAt).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
    }

    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CalendarMonth, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(AppLocalization.text("Личный календарь"), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { editing = null; showEditor = true }) {
                    Icon(Icons.Default.Add, contentDescription = AppLocalization.text("Добавить событие"))
                }
            }
            Text(AppLocalization.text("События и праздники хранятся только на этом телефоне."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Неделя", "Месяц", "Год").forEach { value ->
                    FilterChip(selected = mode == value, onClick = { mode = value }, label = { Text(AppLocalization.text(value)) })
                }
            }
            if (visible.isEmpty()) {
                Text(AppLocalization.text("На этот период событий нет."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                visible.forEach { event ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { editing = event; showEditor = true }) {
                            Text(event.title, fontWeight = FontWeight.SemiBold)
                            Text(
                                (if (event.isAnnual) nextAnnualOccurrence(event.eventAt, now).atTime(
                                    java.time.Instant.ofEpochMilli(event.eventAt).atZone(ZoneId.systemDefault()).toLocalTime()
                                ).format(formatter) else java.time.Instant.ofEpochMilli(event.eventAt).atZone(ZoneId.systemDefault()).format(formatter)) +
                                    if (event.isAnnual) " · " + AppLocalization.text("ежегодно") else "",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (event.details.isNotBlank()) Text(event.details, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { confirmDelete = event }) {
                            Icon(Icons.Default.Delete, contentDescription = AppLocalization.text("Удалить"))
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (showEditor) {
        val initial = editing
        var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
        var details by remember(initial?.id) { mutableStateOf(initial?.details.orEmpty()) }
        var dateText by remember(initial?.id) {
            mutableStateOf(initial?.eventAt?.let { java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(formatter) }.orEmpty())
        }
        var reminder by remember(initial?.id) { mutableStateOf(initial?.reminderMinutes?.toString() ?: "60") }
        var annual by remember(initial?.id) { mutableStateOf(initial?.isAnnual ?: false) }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(AppLocalization.text(if (initial == null) "Новое событие" else "Изменить событие")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it.take(120) }, label = { Text(AppLocalization.text("Название")) }, singleLine = true)
                    OutlinedTextField(details, { details = it.take(2000) }, label = { Text(AppLocalization.text("Описание")) }, minLines = 2)
                    OutlinedTextField(dateText, { dateText = it; error = null }, label = { Text(AppLocalization.text("Дата и время: ДД.ММ.ГГГГ ЧЧ:ММ")) }, singleLine = true)
                    OutlinedTextField(reminder, { reminder = it.filter(Char::isDigit).take(5) }, label = { Text(AppLocalization.text("Напомнить за минут (0 — без напоминания)")) }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(annual, { annual = it })
                        Text(AppLocalization.text("Повторять каждый год"))
                    }
                    error?.let { Text(AppLocalization.text(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val date = runCatching { LocalDateTime.parse(dateText, formatter).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
                    val minutes = reminder.toIntOrNull()
                    if (title.isBlank() || date == null || minutes == null || minutes !in 0..43200) {
                        error = "Проверь название, дату и напоминание."
                        return@TextButton
                    }
                    scope.launch {
                        val event = PersonalCalendarEvent(
                            initial?.id ?: UUID.randomUUID().toString(), title.trim(), details.trim(), date,
                            minutes, annual, "event", initial?.createdAt ?: System.currentTimeMillis()
                        )
                        dao.save(event)
                        cancelPersonalCalendarReminder(context, event.id)
                        schedulePersonalCalendarReminder(context, event)
                        PersonalAgentScheduler.onDataChanged(context)
                        refreshToken++
                        showEditor = false
                    }
                }) { Text(AppLocalization.text("Сохранить")) }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text(AppLocalization.text("Отмена")) } }
        )
    }
    confirmDelete?.let { event ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(AppLocalization.text("Удалить событие?")) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        dao.delete(event.id)
                        WorkManager.getInstance(context).cancelAllWorkByTag("personal-event-${event.id}")
                        PersonalAgentScheduler.onDataChanged(context)
                        refreshToken++
                    }
                    confirmDelete = null
                }) { Text(AppLocalization.text("Удалить")) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(AppLocalization.text("Отмена")) } }
        )
    }
}

@Composable
fun PersonalAgentHomeBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf(LocalPersonalAgent.readSummary(context)) }
    var suggestions by remember { mutableStateOf(LocalPersonalAgent.readSuggestions(context)) }
    var dismissedSummary by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            summary = LocalPersonalAgent.readSummary(context)
            suggestions = LocalPersonalAgent.readSuggestions(context)
            kotlinx.coroutines.delay(4000)
        }
    }
    if ((summary.isNotBlank() && summary != dismissedSummary) || suggestions.isNotEmpty()) {
        Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AppLocalization.text("Подсказки личного помощника"), fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f))
                    IconButton(onClick = { dismissedSummary = summary }) {
                        Icon(Icons.Default.Close, contentDescription = AppLocalization.text("Закрыть"))
                    }
                }
                if (summary.isNotBlank()) {
                    Text(summary, maxLines = 4, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                suggestions.take(3).forEach { suggestion ->
                    val dateText = java.time.Instant.ofEpochMilli(suggestion.eventAt).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
                    val millisLeft = suggestion.eventAt - System.currentTimeMillis()
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${suggestion.title} — $dateText", fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (millisLeft > TimeUnit.MINUTES.toMillis(60)) {
                                TextButton(onClick = {
                                    scope.launch {
                                        LocalPersonalAgent.acceptSuggestion(context, suggestion, 60)
                                        suggestions = LocalPersonalAgent.readSuggestions(context)
                                        summary = LocalPersonalAgent.readSummary(context)
                                    }
                                }) { Text(AppLocalization.text("Напомнить за минут (0 — без напоминания)") + " 60") }
                            }
                            if (millisLeft > TimeUnit.MINUTES.toMillis(15)) {
                                TextButton(onClick = {
                                    scope.launch {
                                        LocalPersonalAgent.acceptSuggestion(context, suggestion, 15)
                                        suggestions = LocalPersonalAgent.readSuggestions(context)
                                        summary = LocalPersonalAgent.readSummary(context)
                                    }
                                }) { Text(AppLocalization.text("Напомнить за минут (0 — без напоминания)") + " 15") }
                            }
                            IconButton(onClick = {
                                LocalPersonalAgent.dismissSuggestion(context, suggestion.id)
                                PersonalAgentScheduler.onDataChanged(context)
                                suggestions = LocalPersonalAgent.readSuggestions(context)
                            }) {
                                Icon(Icons.Default.Close, contentDescription = AppLocalization.text("Закрыть"))
                            }
                        }
                    }
                }
                Text(AppLocalization.text("Личные заметки и задачи хранятся только на этом телефоне."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
fun PersonalAgentSummarySection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var summary by remember { mutableStateOf(LocalPersonalAgent.readSummary(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            summary = LocalPersonalAgent.readSummary(context)
            kotlinx.coroutines.delay(5000)
        }
    }
    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(AppLocalization.text("Подсказки личного помощника"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (summary.isBlank()) {
                Text(AppLocalization.text("Пока нет заметок. Нажмите +, чтобы создать первую."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(summary, style = MaterialTheme.typography.bodyMedium)
            }
            Text(AppLocalization.text("Личные заметки и задачи хранятся только на этом телефоне."),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

class PersonalEventReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val eventId = inputData.getString("event_id") ?: return Result.failure()
        val event = PersonalCalendarDatabase.get(applicationContext).calendarDao().get(eventId)
            ?: return Result.success()
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("personal_calendar_sound_v2", "Личный календарь", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                enableVibration(true)
            })
        }
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            runCatching {
                NotificationManagerCompat.from(applicationContext).notify(
                event.id.hashCode(),
                NotificationCompat.Builder(applicationContext, "personal_calendar_sound_v2")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(event.title)
                    .setContentText(event.details.ifBlank { "Скоро событие" })
                    .setAutoCancel(true).build()
                )
            }
        }
        if (event.isAnnual) {
            val thisOccurrence = nextAnnualOccurrence(event.eventAt, LocalDate.now())
            schedulePersonalCalendarReminder(applicationContext, event, thisOccurrence.year + 1)
        }
        return Result.success()
    }
}
