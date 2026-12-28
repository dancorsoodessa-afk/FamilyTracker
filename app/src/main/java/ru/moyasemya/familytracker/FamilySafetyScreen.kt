package ru.moyasemya.familytracker

import android.content.Context
import android.location.LocationManager
import androidx.compose.foundation.layout.Arrangement
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun FamilySafetyScreen(
    modifier: Modifier = Modifier,
    backend: FamilyBackend,
    familyId: String?,
    locationSharingEnabled: Boolean,
    notificationsGranted: Boolean,
    onOpenMap: () -> Unit,
    onOpenGemini: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestNotifications: () -> Unit,
    onSendSos: () -> Unit
) {
    val context = LocalContext.current
    var zones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    var geminiConfigured by remember { mutableStateOf<Boolean?>(null) }
    var pushServerConfigured by remember { mutableStateOf<Boolean?>(null) }
    var pushDeviceRegistered by remember { mutableStateOf<Boolean?>(null) }
    var loading by remember { mutableStateOf(true) }
    var showSosConfirmation by remember { mutableStateOf(false) }
    var memberNames by remember { mutableStateOf(emptyList<String>()) }
    var latestSosMessage by remember { mutableStateOf("") }
    var holdingSos by remember { mutableStateOf(false) }
    var sosSent by remember { mutableStateOf(false) }
    val sosHoldProgress by animateFloatAsState(if (holdingSos) 1f else 0f, animationSpec = tween(3000), label = "sosHoldProgress")
    var locationEnabled by remember {
        mutableStateOf(isDeviceLocationEnabled(context))
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, context) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                locationEnabled = isDeviceLocationEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(familyId) {
        while (true) {
            latestSosMessage = runCatching {
                val alerts = backend.loadSosAlerts()
                alerts.optJSONObject(0)?.let {
                    it.optString("display_name").ifBlank { "Участник" } + ": " + it.optString("message")
                }.orEmpty()
            }.getOrDefault(latestSosMessage)
            kotlinx.coroutines.delay(60000)
        }
    }

    LaunchedEffect(familyId) {
        loading = true
        zones = if (familyId.isNullOrBlank()) emptyList()
            else runCatching { LocalFamilyDatabase.get(context).familyDao().zones(familyId) }.getOrDefault(emptyList())
        memberNames = runCatching {
            val members = backend.loadFamily()
            val ownProfileId = backend.deviceProfileId()
            (0 until members.length()).mapNotNull { index ->
                members.optJSONObject(index)
                    ?.takeIf { ownProfileId.isNullOrBlank() || it.optString("profile_id") != ownProfileId }
                    ?.optString("display_name")
                    ?.takeIf { it.isNotBlank() }
            }.distinct()
        }.getOrDefault(emptyList())
        latestSosMessage = runCatching {
            val alerts = backend.loadSosAlerts()
            alerts.optJSONObject(0)?.let {
                it.optString("display_name").ifBlank { "Участник" } + ": " + it.optString("message")
            }.orEmpty()
        }.getOrDefault("")
        geminiConfigured = runCatching { backend.familyGeminiKeyStatus().optBoolean("configured") }.getOrNull()
        runCatching { backend.familyPushStatus() }.onSuccess {
            pushServerConfigured = it.optBoolean("serverConfigured")
            pushDeviceRegistered = it.optBoolean("deviceRegistered")
        }
        loading = false
    }

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(tr("Профиль безопасности"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(tr(if (locationSharingEnabled && locationEnabled && notificationsGranted) "Все системы защиты активны" else "Требуется внимание"), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(
                        tr(
                            when {
                                !locationEnabled -> "Геолокация телефона выключена."
                                !locationSharingEnabled -> "Передача геопозиции семье выключена."
                                !notificationsGranted -> "Разрешите уведомления, чтобы получать тревоги."
                                else -> "Геолокация и уведомления включены."
                            }
                        ),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        if (latestSosMessage.isNotBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Последний сигнал SOS"), fontWeight = FontWeight.Bold, color = FamilyTrackerTokens.SosAlert)
                    Text(latestSosMessage)
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = FamilyTrackerTokens.SosAlert)
                    Text(tr("Экран SOS и тревога"), modifier = Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold)
                }
                Text(tr("Мгновенная отправка сигнала семье с вашим последним местоположением."))
                Button(
                    onClick = { sosSent = false; showSosConfirmation = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = FamilyTrackerTokens.SosAlert)
                ) { Text(tr("Отправить SOS")) }
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = FamilyTrackerTokens.SafeZone)
                    Text(tr("Безопасные зоны"), modifier = Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold)
                }
                if (loading) {
                    CircularProgressIndicator()
                } else if (zones.isEmpty()) {
                    Text(tr("Пока нет созданных безопасных зон."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    zones.take(5).forEach { zone ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(zone.name, fontWeight = FontWeight.SemiBold)
                                Text(tr("Радиус ") + zone.radiusMeters.toInt() + tr(" м"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(tr(if (zone.enabled) "Активна" else "Выключена"), color = if (zone.enabled) FamilyTrackerTokens.SafeZone else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                OutlinedButton(onClick = onOpenMap, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Управлять безопасными зонами"))
                }
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.NotificationsActive, contentDescription = null)
                    Text(tr("Уведомления безопасности"), modifier = Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold)
                }
                StatusRow(tr("Уведомления Android"), notificationsGranted)
                Text(tr("Сообщения семьи"), style = MaterialTheme.typography.bodySmall)
                Text(tr("Сигналы SOS"), style = MaterialTheme.typography.bodySmall)
                Text(tr("Новое сообщение"), style = MaterialTheme.typography.bodySmall)
                Text(tr("Сигнал SOS"), style = MaterialTheme.typography.bodySmall)
                StatusRow(tr("Геолокация телефона"), locationEnabled)
                StatusRow(tr("Передача местоположения"), locationSharingEnabled)
                StatusRow(tr("Сервер фоновых уведомлений"), pushServerConfigured)
                StatusRow(tr("Это устройство зарегистрировано"), pushDeviceRegistered)
                if (!notificationsGranted) {
                    OutlinedButton(onClick = onRequestNotifications, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("Разрешить уведомления"))
                    }
                }
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Открыть настройки"))
                }
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null)
                    Text(tr("Доступ ИИ Gemini"), modifier = Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold)
                }
                Text(
                    when (geminiConfigured) {
                        true -> tr("Ключ семьи сохранён в защищённом хранилище.")
                        false -> tr("Для семьи ещё не настроен отдельный ключ Gemini.")
                        null -> tr("Проверяем настройки Gemini…")
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Button(onClick = onOpenGemini, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Открыть Gemini"))
                }
            }
        }
    }

    if (showSosConfirmation) {
        AlertDialog(
            onDismissRequest = {
                if (!holdingSos) showSosConfirmation = false
            },
            title = { Text(tr("Сигнал SOS семье")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Кто получит сигнал"))
                    if (memberNames.isEmpty()) {
                        Text(tr("Все участники вашей семейной группы"), style = MaterialTheme.typography.bodySmall)
                    } else {
                        memberNames.take(6).forEach { name ->
                            Text("• $name", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text(tr("Удерживайте кнопку 3 секунды. Сигнал будет отправлен только после полного удержания."))
                    LinearProgressIndicator(progress = sosHoldProgress, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    onClick = {},
                    enabled = !sosSent,
                    modifier = Modifier.fillMaxWidth().pointerInput(sosSent) {
                        detectTapGestures(onPress = {
                            if (sosSent) return@detectTapGestures
                            holdingSos = true
                            val completed = withTimeoutOrNull(3000L) {
                                tryAwaitRelease()
                                false
                            } ?: true
                            holdingSos = false
                            if (completed) {
                                sosSent = true
                                showSosConfirmation = false
                                onSendSos()
                            }
                        })
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = FamilyTrackerTokens.SosAlert)
                ) {
                    Text(if (holdingSos) tr("Удерживайте…") else tr("Удерживать для SOS"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSosConfirmation = false }) { Text(tr("Отмена")) }
            }
        )
    }
}

@Composable
private fun StatusRow(label: String, enabled: Boolean?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        val status = when (enabled) {
            true -> tr("Включено")
            false -> tr("Выключено")
            null -> tr("Не проверено")
        }
        Text(status, color = if (enabled == true) FamilyTrackerTokens.SafeZone else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}


private fun isDeviceLocationEnabled(context: Context): Boolean {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return runCatching {
        manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }.getOrDefault(false)
}
