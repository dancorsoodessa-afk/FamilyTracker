package ru.moyasemya.familytracker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.expressions.Expression

private val Cream = Color(0xFFF7F5EF)
private val Forest = Color(0xFF315E50)
private val Mint = Color(0xFFE2EEE7)
private val Ink = Color(0xFF26352F)
private val Muted = Color(0xFF7D8982)
private val Coral = Color(0xFFD98270)

private data class LocationPin(val displayName: String, val latitude: Double, val longitude: Double, val battery: Int?)
private data class ChatLine(val senderName: String, val body: String)

class MainActivity : ComponentActivity() {
    private var trackingGranted by mutableStateOf(false)
    private val foregroundPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        trackingGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (trackingGranted && Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            trackingGranted = trackingGranted && (Build.VERSION.SDK_INT < 29 ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)
        }
    }
    private val backgroundPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        trackingGranted = granted && (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val foregroundGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val backgroundGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        trackingGranted = foregroundGranted && backgroundGranted
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Forest, background = Cream, surface = Color.White, onBackground = Ink, onSurface = Ink, secondary = Coral)) {
                FamilyApp(
                    trackingGranted = trackingGranted,
                    requestLocation = {
                        foregroundPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    },
                    startTracking = {
                        if (trackingGranted) ContextCompat.startForegroundService(this, Intent(this, LocationForegroundService::class.java))
                    },
                    stopTracking = { stopService(Intent(this, LocationForegroundService::class.java)) }
                )
            }
        }
    }
}

@Composable
private fun FamilyApp(
    trackingGranted: Boolean,
    requestLocation: () -> Unit,
    startTracking: () -> Unit,
    stopTracking: () -> Unit
) {
    val context = LocalContext.current
    val backend = remember { FamilyBackend(context) }
    val scope = rememberCoroutineScope()
    var signedIn by remember { mutableStateOf(backend.hasSession()) }
    var hasProfile by remember { mutableStateOf(backend.hasDeviceProfile()) }
    if (!signedIn) {
        AuthScreen(backend, onSuccess = { signedIn = true; hasProfile = backend.hasDeviceProfile() })
    } else if (!hasProfile) {
        DeviceProfileScreen(backend) { hasProfile = true }
    } else {
        FamilyHome(backend, trackingGranted, requestLocation, startTracking, stopTracking) {
            scope.launch {
                runCatching { backend.setSharing(false) }
                stopTracking()
                backend.signOut()
                signedIn = false
            }
        }
    }
}

@Composable
private fun DeviceProfileScreen(backend: FamilyBackend, onSuccess: () -> Unit) {
    var name by remember { mutableStateOf(backend.deviceProfileName().orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().background(Cream).padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Как вас зовут?", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Forest)
        Spacer(Modifier.height(8.dp))
        Text("Это имя будет видно семье на карте, в чатах и сигналах SOS.", color = Muted)
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Ваше имя") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(14.dp))
        Button(
            enabled = !busy && name.trim().isNotEmpty() && name.trim().length <= 80,
            onClick = {
                scope.launch {
                    busy = true
                    error = null
                    try {
                        backend.registerDeviceProfile(name.trim())
                        onSuccess()
                    } catch (e: Exception) {
                        error = e.message ?: "Не удалось сохранить имя"
                    } finally {
                        busy = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) "Сохраняем…" else "Продолжить") }
    }
}

@Composable
private fun AuthScreen(backend: FamilyBackend, onSuccess: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var isSignUp by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().background(Cream).padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Моя семья", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Forest)
        Text("Безопасная связь с близкими", color = Muted)
        Spacer(Modifier.height(24.dp))
        if (isSignUp) OutlinedTextField(displayName, { displayName = it }, label = { Text("Ваше имя") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(email, { email = it }, label = { Text("Электронная почта") }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(password, { password = it }, label = { Text("Пароль") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(14.dp))
        Button(enabled = !busy && email.isNotBlank() && password.length >= 6, onClick = {
            scope.launch {
                busy = true; error = null
                try {
                    if (isSignUp) backend.signUp(email.trim(), password, displayName.trim()) else backend.signIn(email.trim(), password)
                    if (backend.hasSession()) onSuccess() else error = "Подтвердите почту, затем войдите."
                } catch (e: Exception) { error = e.message ?: "Не удалось выполнить вход" }
                finally { busy = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Подождите…" else if (isSignUp) "Создать аккаунт" else "Войти") }
        TextButton(onClick = { isSignUp = !isSignUp; error = null }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (isSignUp) "Уже есть аккаунт? Войти" else "Создать аккаунт")
        }
    }
}

@Composable
private fun FamilyHome(
    backend: FamilyBackend,
    trackingGranted: Boolean,
    requestLocation: () -> Unit,
    startTracking: () -> Unit,
    stopTracking: () -> Unit,
    onSignOut: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    var familyId by remember { mutableStateOf(backend.familyId()) }
    var familyName by remember { mutableStateOf("Моя семья") }
    var inviteCode by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var sharing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        runCatching {
            val membership = backend.loadFamily()
            familyId = backend.familyId()
            sharing = membership.optJSONObject(0)?.optBoolean("sharing_enabled", false) ?: false
        }.onFailure { error = it.message }
    }
    LaunchedEffect(sharing, trackingGranted) {
        if (sharing && trackingGranted) startTracking()
    }

    Scaffold(
        containerColor = Cream,
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Map, null) }, label = { Text("Карта") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.ChatBubbleOutline, null) }, label = { Text("Чаты") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.PeopleAlt, null) }, label = { Text("Семья") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Ещё") })
            }
        }
    ) { padding ->
        when (tab) {
            0 -> MapScreen(Modifier.padding(padding), backend, familyId, trackingGranted, requestLocation, onSos = {
                scope.launch { runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }.onFailure { error = it.message } }
            }, error = error)
            1 -> ChatScreen(Modifier.padding(padding), backend, familyId, error) { error = it }
            2 -> FamilyScreen(Modifier.padding(padding), backend, familyId, familyName, { familyName = it }, inviteCode, { inviteCode = it }, joinCode, { joinCode = it },
                sharing, { enabled ->
                    if (enabled && !trackingGranted) {
                        requestLocation()
                    } else {
                        scope.launch {
                            runCatching { backend.setSharing(enabled) }
                                .onSuccess {
                                    sharing = enabled
                                    if (!enabled) stopTracking()
                                }
                                .onFailure { error = it.message }
                        }
                    }
                }, onFamilyChanged = { familyId = backend.familyId() }, error = error, onError = { error = it })
            else -> MoreScreen(Modifier.padding(padding), onSignOut)
        }
    }
}

@Composable
private fun MapScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, granted: Boolean, requestLocation: () -> Unit, onSos: () -> Unit, error: String?) {
    var confirmSos by remember { mutableStateOf(false) }
    var latestSos by remember { mutableStateOf("") }
    var familyLocations by remember { mutableStateOf(emptyList<LocationPin>()) }
    LaunchedEffect(familyId) {
        if (familyId != null) {
            while (true) {
                runCatching {
                    val alerts = backend.loadSosAlerts()
                    latestSos = alerts.optJSONObject(0)?.let { it.optString("display_name", "Участник") + ": " + it.optString("message") }.orEmpty()
                    val rows = backend.loadFamilyLocations()
                    familyLocations = (0 until rows.length()).mapNotNull { index ->
                        rows.optJSONObject(index)?.let { row ->
                            LocationPin(
                                row.optString("display_name").ifBlank { "Участник" },
                                row.optDouble("latitude"),
                                row.optDouble("longitude"),
                                if (row.isNull("battery_percent")) null else row.optInt("battery_percent")
                            )
                        }
                    }
                }
                delay(15000)
            }
        }
    }
    if (confirmSos) {
        AlertDialog(
            onDismissRequest = { confirmSos = false },
            title = { Text("Отправить сигнал SOS?") },
            text = { Text("Участники семьи увидят сигнал о том, что вам нужна помощь.") },
            confirmButton = {
                TextButton(onClick = { confirmSos = false; onSos() }) { Text("Отправить SOS") }
            },
            dismissButton = { TextButton(onClick = { confirmSos = false }) { Text("Отмена") }
            }
        )
    }
    Column(modifier.fillMaxSize().padding(18.dp)) {
        Text("Моя семья", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Карта близких", color = Muted)
        Spacer(Modifier.height(14.dp))
        Card(Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(26.dp)) { MapLibreMap(Modifier.fillMaxSize(), familyLocations) }
        if (latestSos.isNotBlank()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE7E0))) {
                Text("Сигнал SOS: $latestSos", Modifier.padding(12.dp), color = Color(0xFF8A2D20), fontWeight = FontWeight.SemiBold)
            }
        }
        if (!granted) Button(onClick = requestLocation, modifier = Modifier.fillMaxWidth()) { Text("Разрешить геолокацию") }
        Button(onClick = { confirmSos = true }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Coral)) {
            Icon(Icons.Default.Sos, null); Spacer(Modifier.width(8.dp)); Text("SOS — нужна помощь")
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun FamilyScreen(
    modifier: Modifier, backend: FamilyBackend, familyId: String?, familyName: String, onName: (String) -> Unit,
    inviteCode: String, onInviteCode: (String) -> Unit, joinCode: String, onJoinCode: (String) -> Unit,
    sharing: Boolean, onSharing: (Boolean) -> Unit, onFamilyChanged: () -> Unit, error: String?, onError: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var familyMembers by remember { mutableStateOf(JSONArray()) }
    LaunchedEffect(familyId) {
        if (familyId != null) runCatching { familyMembers = backend.loadFamilyMembers() }
            .onFailure { onError(it.message ?: "Не удалось загрузить участников") }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("Семья", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (familyId == null) {
            OutlinedTextField(familyName, onName, label = { Text("Название семьи") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && familyName.isNotBlank(), onClick = {
                scope.launch { busy = true; runCatching { backend.createFamily(familyName); onFamilyChanged() }.onFailure { onError(it.message ?: "Ошибка") }; busy = false }
            }, modifier = Modifier.fillMaxWidth()) { Text("Создать семью") }
            OutlinedTextField(joinCode, onJoinCode, label = { Text("Код приглашения") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(enabled = !busy && joinCode.isNotBlank(), onClick = {
                scope.launch { busy = true; runCatching { backend.joinFamily(joinCode); onFamilyChanged() }.onFailure { onError(it.message ?: "Код не принят") }; busy = false }
            }, modifier = Modifier.fillMaxWidth()) { Text("Вступить по коду") }
        } else {
            Text("Семья подключена", color = Forest, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                scope.launch { runCatching { onInviteCode(backend.createInviteCode()) }.onFailure { onError(it.message ?: "Ошибка") } }
            }, modifier = Modifier.fillMaxWidth()) { Text("Создать код приглашения") }
            if (inviteCode.isNotBlank()) Text("Код: $inviteCode", style = MaterialTheme.typography.titleLarge, color = Forest)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Передавать мою геопозицию", fontWeight = FontWeight.SemiBold)
                    Text("Вы можете выключить её в любой момент", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = sharing, onCheckedChange = onSharing)
            }
            Text("Участники семьи", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Код профиля нужен для открытия личного чата.", color = Muted, style = MaterialTheme.typography.bodySmall)
            for (index in 0 until familyMembers.length()) {
                val member = familyMembers.optJSONObject(index) ?: continue
                Column(Modifier.padding(vertical = 5.dp)) {
                    Text(
                        member.optString("display_name", "Участник") + " · " + member.optString("role") +
                            if (member.optBoolean("sharing_enabled")) " · геопозиция включена" else " · геопозиция выключена",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text("Код профиля: " + member.optString("profile_id"), color = Muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ChatScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, error: String?, onError: (String) -> Unit) {
    var conversationId by remember { mutableStateOf<String?>(null) }
    var targetUserId by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf(listOf<ChatLine>()) }
    var draft by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(familyId) {
        if (familyId != null) runCatching { conversationId = backend.familyConversationId() }.onFailure { onError(it.message ?: "Чат недоступен") }
    }
    LaunchedEffect(conversationId) {
        val id = conversationId ?: return@LaunchedEffect
        while (true) {
            runCatching {
                val rows = backend.getMessages(id)
                messages = (0 until rows.length()).mapNotNull { i ->
                    rows.optJSONObject(i)?.let { ChatLine(it.optString("sender_name", "Участник"), it.optString("body")) }
                }
            }.onFailure { onError(it.message ?: "Не удалось загрузить чат") }
            delay(5000)
        }
    }
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Text("Чаты", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (familyId != null) {
            OutlinedTextField(targetUserId, { targetUserId = it }, label = { Text("Код профиля участника для личного чата") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(enabled = targetUserId.isNotBlank(), onClick = {
                scope.launch {
                    runCatching { conversationId = backend.createDirectConversation(targetUserId.trim()) }
                        .onFailure { onError(it.message ?: "Не удалось открыть личный чат") }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Открыть личный чат") }
            TextButton(onClick = { scope.launch { runCatching { conversationId = backend.familyConversationId() }.onFailure { onError(it.message ?: "Чат недоступен") } } }) {
                Text("Вернуться в семейный чат")
            }
        } else Text("Сначала создайте семью или вступите по коду.", color = Muted)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(messages) { message ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(message.senderName, color = Forest, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        Text(message.body)
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text("Сообщение") }, enabled = conversationId != null)
            IconButton(enabled = draft.isNotBlank() && conversationId != null, onClick = {
                val text = draft.trim(); draft = ""
                scope.launch { runCatching { backend.sendMessage(conversationId!!, text) }.onFailure { onError(it.message ?: "Не отправлено") } }
            }) { Icon(Icons.Default.Send, "Отправить") }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun MoreScreen(modifier: Modifier, onSignOut: () -> Unit) {
    Column(modifier.fillMaxSize().padding(20.dp)) {
        Text("Настройки", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Геопозиция передаётся только после явного согласия.", color = Muted)
        Spacer(Modifier.height(18.dp))
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
    }
}

@Composable
private fun MapLibreMap(modifier: Modifier = Modifier, locations: List<LocationPin> = emptyList()) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapView = remember { mutableStateOf<MapView?>(null) }
    val nativeMap = remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    var is3D by remember { mutableStateOf(false) }

    LaunchedEffect(locations, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        map.clear()
        locations.forEach { pin ->
            map.addMarker(
                MarkerOptions()
                    .position(LatLng(pin.latitude, pin.longitude))
                    .title(pin.displayName)
                    .snippet(if (pin.battery != null) "Заряд: ${pin.battery}%" else "Геопозиция")
            )
        }
    }

    LaunchedEffect(is3D, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        val current = map.cameraPosition
        map.cameraPosition = CameraPosition.Builder()
            .target(current.target ?: LatLng(46.4825, 30.7233))
            .zoom(if (is3D) maxOf(current.zoom, 16.5) else 12.0)
            .bearing(if (is3D) -15.0 else current.bearing)
            .tilt(if (is3D) 60.0 else 0.0)
            .build()
    }

    Box(modifier = modifier) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
            MapLibre.getInstance(ctx)
            MapView(ctx).apply {
                mapView.value = this
                onCreate(null)
                getMapAsync { map ->
                    map.setStyle("https://tiles.openfreemap.org/styles/liberty") { style ->
                        // Liberty уже содержит 3D-слой зданий. Добавляем резервный слой,
                        // только если стиль его не предоставил.
                        if (style.getLayer("building-3d") == null && style.getSource("openmaptiles") != null) {
                            val buildings = FillExtrusionLayer("building-3d", "openmaptiles").apply {
                                sourceLayer = "building"
                                minZoom = 14f
                                setFilter(Expression.all(
                                    Expression.has("render_height"),
                                    Expression.has("render_min_height")
                                ))
                                setProperties(
                                    PropertyFactory.fillExtrusionColor(android.graphics.Color.rgb(218, 214, 205)),
                                    PropertyFactory.fillExtrusionBase(Expression.get("render_min_height")),
                                    PropertyFactory.fillExtrusionHeight(Expression.get("render_height")),
                                    PropertyFactory.fillExtrusionOpacity(0.88f)
                                )
                            }
                            style.addLayer(buildings)
                        }
                        nativeMap.value = map
                        map.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(46.4825, 30.7233))
                            .zoom(12.0)
                            .tilt(0.0)
                            .build()
                    }
                }
            }
        })
        FilledTonalButton(
            onClick = { is3D = !is3D },
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
        ) {
            Icon(if (is3D) Icons.Default.Map else Icons.Default.ViewInAr, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(if (is3D) "2D" else "3D")
        }
    }
    DisposableEffect(lifecycleOwner) {
        val view = mapView.value
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view?.onStart()
                Lifecycle.Event.ON_RESUME -> view?.onResume()
                Lifecycle.Event.ON_PAUSE -> view?.onPause()
                Lifecycle.Event.ON_STOP -> view?.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        when (lifecycleOwner.lifecycle.currentState) {
            Lifecycle.State.RESUMED -> { view?.onStart(); view?.onResume() }
            Lifecycle.State.STARTED -> view?.onStart()
            else -> Unit
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view?.onPause(); view?.onStop(); view?.onDestroy()
            nativeMap.value = null
            mapView.value = null
        }
    }
}
