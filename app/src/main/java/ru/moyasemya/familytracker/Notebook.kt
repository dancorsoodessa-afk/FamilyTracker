package ru.moyasemya.familytracker

import android.app.NotificationChannel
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
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.room.*
import androidx.work.*
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

@Entity(tableName = "notebook_entries", indices = [Index("updatedAt"), Index("dueAt")])
data class NotebookEntry(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    val isTask: Boolean = false,
    val completed: Boolean = false,
    val pinned: Boolean = false,
    val dueAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Dao
interface NotebookDao {
    @Query("SELECT * FROM notebook_entries ORDER BY pinned DESC, updatedAt DESC")
    suspend fun all(): List<NotebookEntry>
    @Query("SELECT * FROM notebook_entries WHERE id = :id LIMIT 1")
    suspend fun get(id: String): NotebookEntry?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(entry: NotebookEntry)
    @Query("DELETE FROM notebook_entries WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(entities = [NotebookEntry::class], version = 1, exportSchema = false)
abstract class NotebookDatabase : RoomDatabase() {
    abstract fun notebookDao(): NotebookDao
    companion object {
        @Volatile private var instance: NotebookDatabase? = null
        fun get(context: Context): NotebookDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, NotebookDatabase::class.java, "family-notebook.db")
                .build().also { instance = it }
        }
    }
}

class NotebookReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val title = inputData.getString("title") ?: AppLocalization.text("Напоминание")
        val body = inputData.getString("body") ?: AppLocalization.text("Пора выполнить задачу.")
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("notebook_reminders", inputData.getString("channel_name") ?: "Напоминания блокнота", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val notification = NotificationCompat.Builder(applicationContext, "notebook_reminders")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true).build()
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            runCatching { NotificationManagerCompat.from(applicationContext).notify(inputData.getString("id").hashCode(), notification) }
        }
        return Result.success()
    }
}

private fun scheduleNotebookReminder(context: Context, entry: NotebookEntry) {
    val due = entry.dueAt ?: return
    if (!entry.isTask || entry.completed) return
    val delayMs = due - System.currentTimeMillis()
    if (delayMs <= 0) return
    val request = OneTimeWorkRequestBuilder<NotebookReminderWorker>()
        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        .setInputData(workDataOf("id" to entry.id, "title" to entry.title.ifBlank { AppLocalization.text("Напоминание") }, "body" to entry.body, "channel_name" to AppLocalization.text("Напоминания блокнота")))
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork("notebook-${entry.id}", ExistingWorkPolicy.REPLACE, request)
}

@Composable
fun NotebookSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dao = remember { NotebookDatabase.get(context).notebookDao() }
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<NotebookEntry>()) }
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<NotebookEntry?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<NotebookEntry?>(null) }

    suspend fun refresh() { entries = dao.all() }
    LaunchedEffect(Unit) { refresh() }

    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Book, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(9.dp))
                Text(AppLocalization.text("Блокнот"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { editing = null; showEditor = true }) {
                    Icon(Icons.Default.Add, contentDescription = AppLocalization.text("Добавить заметку"))
                }
            }
            Text(AppLocalization.text("Личные заметки и задачи хранятся только на этом телефоне."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(search, { search = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(AppLocalization.text("Поиск по заметкам")) })
            val visible = entries.filter { search.isBlank() || it.title.contains(search, true) || it.body.contains(search, true) }
            if (visible.isEmpty()) {
                Text(if (search.isBlank()) AppLocalization.text("Пока нет заметок. Нажмите +, чтобы создать первую.") else AppLocalization.text("Ничего не найдено."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            } else {
                visible.forEach { entry ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (entry.isTask) {
                                    Checkbox(checked = entry.completed, onCheckedChange = { checked ->
                                        scope.launch {
                                            val updated = entry.copy(completed = checked, updatedAt = System.currentTimeMillis())
                                            dao.save(updated)
                                            PersonalAgentScheduler.onDataChanged(context)
                                            if (checked) WorkManager.getInstance(context).cancelUniqueWork("notebook-${entry.id}")
                                            else scheduleNotebookReminder(context, updated)
                                            refresh()
                                        }
                                    })
                                } else if (entry.pinned) Icon(Icons.Default.PushPin, null, tint = MaterialTheme.colorScheme.primary)
                                Text(entry.title.ifBlank { AppLocalization.text("Без названия") }, modifier = Modifier.weight(1f).clickable { editing = entry; showEditor = true },
                                    fontWeight = FontWeight.SemiBold, color = if (entry.completed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                                IconButton(onClick = { confirmDelete = entry }) { Icon(Icons.Default.Delete, contentDescription = AppLocalization.text("Удалить"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            if (entry.body.isNotBlank()) Text(entry.body, modifier = Modifier.fillMaxWidth().clickable { editing = entry; showEditor = true },
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            entry.dueAt?.let {
                                Text(AppLocalization.text("Напомнить: ") + java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault())
                                    .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(AppLocalization.text("Изменено: ") + java.time.Instant.ofEpochMilli(entry.updatedAt).atZone(java.time.ZoneId.systemDefault())
                                .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        val initial = editing
        var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
        var body by remember(initial?.id) { mutableStateOf(initial?.body.orEmpty()) }
        var isTask by remember(initial?.id) { mutableStateOf(initial?.isTask ?: false) }
        var pinned by remember(initial?.id) { mutableStateOf(initial?.pinned ?: false) }
        val formatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        var dueText by remember(initial?.id) {
            mutableStateOf(initial?.dueAt?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(formatter) }.orEmpty())
        }
        var dueError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (initial == null) AppLocalization.text("Новая запись") else AppLocalization.text("Редактирование")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it.take(120) }, label = { Text(AppLocalization.text("Название")) }, singleLine = true)
                    OutlinedTextField(body, { body = it.take(12000) }, label = { Text(AppLocalization.text("Заметка")) }, minLines = 4, maxLines = 8)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(isTask, { isTask = it })
                        Text(AppLocalization.text("Это задача"))
                        Spacer(Modifier.weight(1f))
                        Checkbox(pinned, { pinned = it })
                        Text(AppLocalization.text("Закрепить"))
                    }
                    if (isTask) {
                        OutlinedTextField(dueText, { dueText = it; dueError = null }, label = { Text(AppLocalization.text("Срок: ДД.ММ.ГГГГ ЧЧ:ММ")) }, singleLine = true)
                        Text(AppLocalization.text("Оставь поле пустым, если напоминание не нужно."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        dueError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val due = if (isTask && dueText.isNotBlank()) runCatching { LocalDateTime.parse(dueText, formatter).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull() else null
                    if (isTask && dueText.isNotBlank() && due == null) { dueError = AppLocalization.text("Проверь дату и время."); return@TextButton }
                    if (isTask && due != null && due <= System.currentTimeMillis()) { dueError = AppLocalization.text("Укажи время в будущем."); return@TextButton }
                    scope.launch {
                        val entry = NotebookEntry(initial?.id ?: java.util.UUID.randomUUID().toString(), title.trim(), body.trim(), isTask,
                            if (isTask) initial?.completed ?: false else false, pinned, due, System.currentTimeMillis())
                        dao.save(entry)
                        WorkManager.getInstance(context).cancelUniqueWork("notebook-${entry.id}")
                        scheduleNotebookReminder(context, entry)
                        PersonalAgentScheduler.onDataChanged(context)
                        refresh()
                        showEditor = false
                    }
                }) { Text(AppLocalization.text("Сохранить")) }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text(AppLocalization.text("Отмена")) } }
        )
    }
    confirmDelete?.let { entry ->
        AlertDialog(onDismissRequest = { confirmDelete = null }, title = { Text(AppLocalization.text("Удалить запись?")) },
            text = { Text(AppLocalization.text("Эту запись нельзя будет восстановить.")) },
            confirmButton = { TextButton(onClick = {
                scope.launch {
                    dao.delete(entry.id)
                    WorkManager.getInstance(context).cancelUniqueWork("notebook-${entry.id}")
                    PersonalAgentScheduler.onDataChanged(context)
                    refresh()
                }
                confirmDelete = null
            }) { Text(AppLocalization.text("Удалить")) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(AppLocalization.text("Отмена")) } })
    }
}
