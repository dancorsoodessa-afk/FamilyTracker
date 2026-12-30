package ru.moyasemya.familytracker

import android.app.NotificationChannel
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

/** The API key is encrypted by the per-installation Android Keystore key. */
internal object GeminiPrivateAgent {
    private const val PREFS = "personal_ai_agent"
    private const val KEY = "gemini_api_key"
    private val client = OkHttpClient.Builder()
        .callTimeout(java.time.Duration.ofSeconds(40))
        .build()

    fun saveApiKey(context: Context, value: String) {
        require(value.trim().length in 20..512)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, LocalDataCipher.encrypt(value.trim())).apply()
    }

    fun hasApiKey(context: Context): Boolean = !apiKey(context).isNullOrBlank()

    private fun apiKey(context: Context): String? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY, null)?.let { runCatching { LocalDataCipher.decrypt(it) }.getOrNull() }


    fun saveSummary(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("latest_summary", LocalDataCipher.encrypt(value)).apply()
    }

    fun readSummary(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("latest_summary", "")
            ?.let { runCatching { LocalDataCipher.decrypt(it) }.getOrNull() }.orEmpty()

    suspend fun analyze(context: Context): String = withContext(Dispatchers.IO) {
        val key = apiKey(context) ?: error("Добавьте ключ Gemini в настройках помощника, чтобы включить личного агента.")
        val notes = NotebookDatabase.get(context).notebookDao().all()
        val calendarDao = PersonalCalendarDatabase.get(context).calendarDao()
        val initialEvents = calendarDao.all()
        seedUkrainianHistoricalDates(context, calendarDao, initialEvents)
        val events = calendarDao.all()
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        val noteText = notes.joinToString("\n") { entry ->
            val due = entry.dueAt?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).format(dateFormat) } ?: "без срока"
            "- ${entry.title}: ${entry.body}; задача=${entry.isTask}; выполнено=${entry.completed}; срок=$due"
        }.ifBlank { "Заметок и задач нет." }
        val eventText = events.joinToString("\n") { event ->
            val eventDate = if (event.isAnnual) nextAnnualOccurrence(event.eventAt, now.toLocalDate()) else
                java.time.Instant.ofEpochMilli(event.eventAt).atZone(zone).toLocalDate()
            val at = eventDate.atTime(java.time.Instant.ofEpochMilli(event.eventAt).atZone(zone).toLocalTime()).format(dateFormat)
            "- ${event.title}; дата=$at; ежегодно=${event.isAnnual}; категория=${event.category}; напоминание за ${event.reminderMinutes} минут"
        }.ifBlank { "Событий календаря нет." }
        val prompt = """
            Текущая дата и время: ${now.format(dateFormat)}.
            Язык ответа: ${AppLocalization.languageName(
                context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
                    .getString("app_language", "ru") ?: "ru"
            )}.
            Ниже личные данные владельца этого телефона. Они переданы напрямую Google Gemini для анализа по его согласию.
            БЛОКНОТ:
            $noteText
            ЛИЧНЫЙ КАЛЕНДАРЬ:
            $eventText
            Составь короткую сводку на сегодня и ближайшие 7 дней. Найди задачи, встречи, дни рождения и просрочки.
            Предложи конкретные варианты напоминаний с подходящим временем (например, за день и за час).
            Если есть задача вроде звонка человеку в указанное время, предложи напомнить заранее.
            Не создавай события, не меняй записи и не утверждай, что напоминания уже поставлены.
            Если записей нет, скажи об этом и предложи добавить важные события.
            Ответ — краткий, понятный, списком. Не повторяй личные данные без необходимости.
        """.trimIndent()
        val body = JSONObject()
            .put("contents", org.json.JSONArray().put(JSONObject().put("role", "user").put("parts",
                org.json.JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0.35).put("maxOutputTokens", 900))
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("Gemini вернул ошибку ${response.code}. Проверьте ключ и лимит запросов.")
            val json = JSONObject(payload)
            val parts = json.optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
            val answer = (0 until (parts?.length() ?: 0)).mapNotNull { parts?.optJSONObject(it)?.optString("text") }
                .joinToString("\n").trim()
            require(answer.isNotBlank()) { "Gemini не вернул анализ." }
            saveSummary(context, answer)
            answer
        }
    }
}

class PersonalAgentWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runCatching {
        val answer = GeminiPrivateAgent.analyze(applicationContext)
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(
                "personal_agent", "Личный помощник", NotificationManager.IMPORTANCE_DEFAULT
            ))
        }
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            runCatching {
                NotificationManagerCompat.from(applicationContext).notify(
                7301,
                NotificationCompat.Builder(applicationContext, "personal_agent")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("Личный помощник")
                    .setContentText("Откройте приложение: есть новые рекомендации по вашим записям.")
                    .setStyle(NotificationCompat.BigTextStyle().bigText("Личный помощник подготовил обзор задач и событий. Подробности доступны только в приложении."))
                    .setAutoCancel(true).build()
                )
            }
        }
        Result.success()
    }.getOrElse { failure ->
        if (failure.message?.contains("лимит", true) == true) Result.retry()
        else Result.failure(workDataOf("error" to (failure.message ?: "Не удалось выполнить анализ.")))
    }
}

internal object PersonalAgentScheduler {
    fun onAppOpened(context: Context) {
        if (!GeminiPrivateAgent.hasApiKey(context)) return
        val request = OneTimeWorkRequestBuilder<PersonalAgentWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "personal-agent-open", ExistingWorkPolicy.KEEP, request
        )
        scheduleDaily(context)
    }

    fun onDataChanged(context: Context) {
        if (!GeminiPrivateAgent.hasApiKey(context)) return
        val request = OneTimeWorkRequestBuilder<PersonalAgentWorker>()
            .setInitialDelay(15, TimeUnit.SECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "personal-agent-data-change", ExistingWorkPolicy.REPLACE, request
        )
    }

    fun scheduleDaily(context: Context) {
        if (!GeminiPrivateAgent.hasApiKey(context)) return
        val now = LocalDateTime.now()
        val nextRun = now.toLocalDate().plusDays(if (now.hour < 8) 0 else 1).atTime(8, 0)
        val delay = java.time.Duration.between(now, nextRun).toMillis().coerceAtLeast(0)
        val request = PeriodicWorkRequestBuilder<PersonalAgentWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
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

private fun schedulePersonalCalendarReminder(context: Context, event: PersonalCalendarEvent, targetYear: Int? = null) {
    if (event.reminderMinutes <= 0) return
    val original = java.time.Instant.ofEpochMilli(event.eventAt).atZone(ZoneId.systemDefault())
    val eventDate = if (event.isAnnual) {
        if (targetYear != null) runCatching { LocalDate.of(targetYear, original.month, original.dayOfMonth) }
            .getOrElse { LocalDate.of(targetYear, 2, 28) }
        else nextAnnualOccurrence(event.eventAt, LocalDate.now())
    } else original.toLocalDate()
    val eventTime = eventDate.atTime(original.toLocalTime()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val delay = eventTime - System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(event.reminderMinutes.toLong())
    if (delay <= 0) return
    val request = OneTimeWorkRequestBuilder<PersonalEventReminderWorker>()
        .setInitialDelay(delay, TimeUnit.MILLISECONDS)
        .setInputData(workDataOf("event_id" to event.id))
        .addTag("personal-event-${event.id}")
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(
        "personal-event-${event.id}-${eventDate.year}", ExistingWorkPolicy.KEEP, request
    )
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
                        WorkManager.getInstance(context).cancelAllWorkByTag("personal-event-${event.id}")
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
    var summary by remember { mutableStateOf(GeminiPrivateAgent.readSummary(context)) }
    var dismissedSummary by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            summary = GeminiPrivateAgent.readSummary(context)
            kotlinx.coroutines.delay(4000)
        }
    }
    if (summary.isNotBlank() && summary != dismissedSummary) {
        Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AppLocalization.text("Gemini: важное на сегодня"), fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f))
                    IconButton(onClick = { dismissedSummary = summary }) {
                        Icon(Icons.Default.Close, contentDescription = AppLocalization.text("Закрыть"))
                    }
                }
                Text(summary, maxLines = 4, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
fun PersonalAgentSummarySection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var summary by remember { mutableStateOf(GeminiPrivateAgent.readSummary(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            summary = GeminiPrivateAgent.readSummary(context)
            kotlinx.coroutines.delay(5000)
        }
    }
    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(AppLocalization.text("Подсказки личного помощника"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (summary.isBlank() && !GeminiPrivateAgent.hasApiKey(context)) {
                Text(AppLocalization.text("Чтобы агент анализировал записи автоматически, добавьте ключ Gemini во вкладке помощника."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (summary.isBlank()) {
                Text(AppLocalization.text("Личный помощник готовит первый обзор. Для анализа нужна сеть."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(summary, style = MaterialTheme.typography.bodyMedium)
                Text(AppLocalization.text("Анализ создан Gemini из личных записей. Содержимое передаётся напрямую Google, не в Supabase."),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
