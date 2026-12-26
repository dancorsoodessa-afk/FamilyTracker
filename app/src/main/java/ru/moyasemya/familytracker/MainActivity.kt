package ru.moyasemya.familytracker

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.toArgb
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
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.PolygonOptions
import org.maplibre.android.annotations.IconFactory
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

private data class LocationPin(val displayName: String, val latitude: Double, val longitude: Double, val battery: Int?, val profileId: String? = null, val userId: String? = null)
private data class ChatLine(val id: String, val senderId: String, val senderName: String, val body: String)

class MainActivity : ComponentActivity() {
    private var trackingGranted by mutableStateOf(false)
    private var backgroundLocationGranted by mutableStateOf(false)
    private var darkTheme by mutableStateOf(false)
    private val foregroundPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        trackingGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private val backgroundPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        backgroundLocationGranted = granted
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onResume() {
        super.onResume()
        trackingGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        backgroundLocationGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        darkTheme = getSharedPreferences("family_preferences", MODE_PRIVATE).getBoolean("dark_theme", false)
        FamilyAlerts.ensureChannels(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            val notificationPrefs = getSharedPreferences("family_preferences", MODE_PRIVATE)
            if (!notificationPrefs.getBoolean("notifications_prompted", false)) {
                notificationPrefs.edit().putBoolean("notifications_prompted", true).apply()
                window.decorView.post { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
        val foregroundGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // Foreground location service is started while the app is visible.
        trackingGranted = foregroundGranted
        backgroundLocationGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        setContent {
            MaterialTheme(
                colorScheme = if (darkTheme) darkColorScheme(
                    primary = Color(0xFF9CCDB8),
                    onPrimary = Color(0xFF17372D),
                    background = Color(0xFF101714),
                    surface = Color(0xFF19231E),
                    onBackground = Color(0xFFE2EEE7),
                    onSurface = Color(0xFFE2EEE7),
                    secondary = Color(0xFFFFB59F),
                    surfaceVariant = Color(0xFF293A32),
                    onSurfaceVariant = Color(0xFFB4C7BC)
                ) else lightColorScheme(
                    primary = Forest,
                    onPrimary = Color.White,
                    background = Cream,
                    surface = Color.White,
                    onBackground = Ink,
                    onSurface = Ink,
                    secondary = Coral,
                    surfaceVariant = Mint,
                    onSurfaceVariant = Muted
                ),
                shapes = Shapes(
                    small = RoundedCornerShape(12.dp),
                    medium = RoundedCornerShape(18.dp),
                    large = RoundedCornerShape(26.dp)
                )
            ) {
                SideEffect {
                    val barColor = if (darkTheme) Color(0xFF101714) else Cream
                    window.statusBarColor = barColor.toArgb()
                    window.navigationBarColor = barColor.toArgb()
                    @Suppress("DEPRECATION")
                    window.decorView.systemUiVisibility = if (darkTheme) 0 else
                        (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
                }
                Surface(color = MaterialTheme.colorScheme.background) {
                FamilyApp(
                    trackingGranted = trackingGranted,
                    backgroundLocationGranted = backgroundLocationGranted,
                    requestBackgroundLocation = {
                        if (Build.VERSION.SDK_INT == 29) {
                            backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        } else if (Build.VERSION.SDK_INT >= 30) {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                        }
                    },
                    darkTheme = darkTheme,
                    onDarkThemeChange = { enabled -> darkTheme = enabled; getSharedPreferences("family_preferences", MODE_PRIVATE).edit().putBoolean("dark_theme", enabled).apply() },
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
}

@Composable
@Suppress("LongParameterList")
private fun FamilyApp(
    trackingGranted: Boolean,
    backgroundLocationGranted: Boolean,
    requestBackgroundLocation: () -> Unit,
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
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
        FamilyHome(backend, trackingGranted, backgroundLocationGranted, requestLocation, requestBackgroundLocation, startTracking, stopTracking, darkTheme, onDarkThemeChange) {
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
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Как вас зовут?", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text("Это имя будет видно семье на карте, в чатах и сигналах SOS.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            enabled = !busy && InputValidation.isDisplayNameValid(name),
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
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Моя семья", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text("Безопасная связь с близкими", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
@Suppress("LongParameterList")
private fun FamilyHome(
    backend: FamilyBackend,
    trackingGranted: Boolean,
    backgroundLocationGranted: Boolean,
    requestLocation: () -> Unit,
    requestBackgroundLocation: () -> Unit,
    startTracking: () -> Unit,
    stopTracking: () -> Unit,
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onSignOut: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    var familyId by remember { mutableStateOf(backend.familyId()) }
    var familyName by remember { mutableStateOf("Моя семья") }
    var inviteCode by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var sharing by remember { mutableStateOf(false) }
    var pendingEnableSharing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        runCatching {
            val membership = backend.loadFamily()
            familyId = backend.familyId()
            sharing = membership.optJSONObject(0)?.optBoolean("sharing_enabled", false) ?: false
        }.onFailure { error = it.message }
    }
    LaunchedEffect(sharing, trackingGranted, backgroundLocationGranted, pendingEnableSharing) {
        if (pendingEnableSharing && trackingGranted && backgroundLocationGranted) {
            runCatching { backend.setSharing(true) }
                .onSuccess {
                    sharing = true
                    pendingEnableSharing = false
                    startTracking()
                }
                .onFailure {
                    pendingEnableSharing = false
                    error = it.message ?: "Не удалось включить передачу геопозиции"
                }
        } else if (pendingEnableSharing && trackingGranted && !backgroundLocationGranted) {
            requestBackgroundLocation()
        } else if (sharing && trackingGranted && backgroundLocationGranted) {
            startTracking()
        } else if (!sharing) {
            stopTracking()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Map, null) }, label = { Text("Карта") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.ChatBubbleOutline, null) }, label = { Text("Чаты") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.PeopleAlt, null) }, label = { Text("Семья") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Ещё") })
            }
        }
    ) { padding ->
        when (tab) {
            0 -> MapScreen(Modifier.padding(padding), backend, familyId, trackingGranted, backgroundLocationGranted, requestLocation, requestBackgroundLocation, onSos = {
                scope.launch { runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }.onFailure { error = it.message } }
            }, error = error)
            1 -> ChatScreen(Modifier.padding(padding), backend, familyId, error) { error = it }
            2 -> FamilyScreen(Modifier.padding(padding), backend, familyId, familyName, { familyName = it }, inviteCode, { inviteCode = it }, joinCode, { joinCode = it },
                sharing, { enabled ->
                    if (enabled && !trackingGranted) {
                        pendingEnableSharing = true
                        requestLocation()
                    } else if (enabled && !backgroundLocationGranted) {
                        pendingEnableSharing = true
                        requestBackgroundLocation()
                        error = if (Build.VERSION.SDK_INT >= 30) "Откройте разрешения приложения и выберите «Разрешить всегда» для геопозиции, затем вернитесь в приложение." else "Разрешите доступ к геопозиции в фоновом режиме."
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
            else -> MoreScreen(Modifier.padding(padding), darkTheme, onDarkThemeChange, onSignOut)
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun MapScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, granted: Boolean, backgroundGranted: Boolean, requestLocation: () -> Unit, requestBackgroundLocation: () -> Unit, onSos: () -> Unit, error: String?) {
    var confirmSos by remember { mutableStateOf(false) }
    var latestSos by remember { mutableStateOf("") }
    var mapStatus by remember { mutableStateOf<String?>(null) }
    var familyLocations by remember { mutableStateOf(emptyList<LocationPin>()) }
    var ownLocation by remember { mutableStateOf<LocationPin?>(null) }
    var safeZones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    var zoneName by remember { mutableStateOf("") }
    var zoneRadius by remember { mutableFloatStateOf(150f) }
    var selectedZonePoint by remember { mutableStateOf<LatLng?>(null) }
    var showZoneDialog by remember { mutableStateOf(false) }
    var selectingZonePoint by remember { mutableStateOf(false) }
    var offlineMapBusy by remember { mutableStateOf(false) }
    var offlineMapStatus by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val localDao = remember { LocalFamilyDatabase.get(context).familyDao() }
    LaunchedEffect(familyId, backgroundGranted) {
        val id = familyId ?: return@LaunchedEffect
        safeZones = localDao.zones(id)
        if (backgroundGranted) runCatching { GeofenceRegistration(context).restore(id) }
    }
    LaunchedEffect(granted) {
        if (granted) {
            val fused = LocationServices.getFusedLocationProviderClient(context)
            while (true) {
                val hasLocationPermission =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (hasLocationPermission) {
                    try {
                        fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
                            .addOnSuccessListener { location ->
                                if (location != null) {
                                    ownLocation = LocationPin(backend.deviceProfileName()?.takeIf { it.isNotBlank() } ?: "Моё местоположение", location.latitude, location.longitude, null, backend.deviceProfileId(), backend.userId())
                                }
                            }
                    } catch (_: SecurityException) {
                        ownLocation = null
                    }
                } else {
                    ownLocation = null
                }
                delay(10000)
            }
        } else {
            ownLocation = null
        }
    }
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
                                if (row.isNull("battery_percent")) null else row.optInt("battery_percent"),
                                row.optString("profile_id").ifBlank { null },
                                row.optString("user_id").ifBlank { null }
                            )
                        }
                    }
                }
                delay(15000)
            }
        }
    }
    if (showZoneDialog) {
        AlertDialog(
            onDismissRequest = { showZoneDialog = false },
            title = { Text("Новая безопасная зона") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = zoneName,
                        onValueChange = { zoneName = it },
                        label = { Text("Название: дом, школа, работа…") },
                        singleLine = true
                    )
                    Text("Радиус: ${zoneRadius.toInt()} м")
                    Slider(
                        value = zoneRadius,
                        onValueChange = { zoneRadius = it },
                        valueRange = 100f..1000f,
                        steps = 35
                    )
                    selectedZonePoint?.let {
                        Text(
                            "Точка: %.5f, %.5f".format(it.latitude, it.longitude),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        "Уведомлять при входе и выходе из зоны.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = zoneName.trim().isNotEmpty() && selectedZonePoint != null && familyId != null,
                    onClick = {
                        val point = selectedZonePoint ?: return@TextButton
                        val family = familyId ?: return@TextButton
                        scope.launch {
                            runCatching {
                                val zone = SafeZoneEditor.create(
                                    family, zoneName, point.latitude, point.longitude, zoneRadius
                                )
                                localDao.putZone(zone)
                                GeofenceRegistration(context).register(localDao.zones(family))
                                safeZones = localDao.zones(family)
                                showZoneDialog = false
                                selectingZonePoint = false
                                zoneName = ""
                            }.onFailure {
                                mapStatus = "Не удалось сохранить зону: ${it.message ?: "ошибка"}"
                            }
                        }
                    }
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showZoneDialog = false
                    selectingZonePoint = false
                }) {
                    Text("Отмена")
                }
            }
        )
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
        Text("Карта близких", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (mapStatus != null) Text(mapStatus!!, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(14.dp))
        Card(Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
            MapLibreMap(
                Modifier.fillMaxSize(),
                familyLocations.filterNot { pin ->
                    (backend.deviceProfileId()?.let { pin.profileId == it } == true) ||
                        (backend.userId()?.let { pin.userId == it } == true)
                } + listOfNotNull(ownLocation),
                safeZones,
                onMapTap = { point ->
                    if (selectingZonePoint) {
                        selectedZonePoint = point
                        showZoneDialog = true
                        mapStatus = null
                    }
                }
            )
        }
        Button(
            enabled = !offlineMapBusy,
            onClick = {
                scope.launch {
                    offlineMapBusy = true
                    offlineMapStatus = "Подготовка карты Одессы…"
                    runCatching {
                        OfflineMapManager.downloadOdesa(context) { progress -> offlineMapStatus = progress }
                    }.onSuccess {
                        offlineMapStatus = "Карта Одессы сохранена на этом телефоне."
                    }.onFailure {
                        offlineMapStatus = "Не удалось загрузить карту: ${it.message ?: "ошибка"}"
                    }
                    offlineMapBusy = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (offlineMapBusy) "Загрузка карты…" else "Скачать карту Одессы для офлайн-режима")
        }
        if (offlineMapStatus != null) {
            Text(offlineMapStatus!!, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(
            onClick = {
                if (!granted) {
                    requestLocation()
                    mapStatus = "Сначала разрешите доступ к геопозиции при использовании приложения"
                } else if (!backgroundGranted) {
                    requestBackgroundLocation()
                    mapStatus = if (Build.VERSION.SDK_INT >= 30) "В настройках приложения выберите Геопозиция → Разрешить всегда" else "Разрешите доступ к геопозиции в фоновом режиме"
                } else {
                    selectingZonePoint = true
                selectedZonePoint = null
                    mapStatus = "Нажмите на карту, чтобы выбрать место зоны"
                }
            },
            enabled = familyId != null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Добавить безопасную зону") }
        if (granted && ownLocation == null) {
            Text("Ищем координаты этого телефона…", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (latestSos.isNotBlank()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE7E0))) {
                Text("Сигнал SOS: $latestSos", Modifier.padding(12.dp), color = Color(0xFF8A2D20), fontWeight = FontWeight.SemiBold)
            }
        }
        if (!granted) Button(onClick = requestLocation, modifier = Modifier.fillMaxWidth()) { Text("Разрешить геолокацию") }
        else if (!backgroundGranted) {
            Text("Для безопасных зон и фонового контроля нужно разрешение «Разрешить всегда».", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = requestBackgroundLocation, modifier = Modifier.fillMaxWidth()) { Text("Настроить фоновую геолокацию") }
        }
        Button(onClick = { confirmSos = true }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Coral)) {
            Icon(Icons.Default.Sos, null); Spacer(Modifier.width(8.dp)); Text("SOS — нужна помощь")
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
@Suppress("LongParameterList")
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
            Button(enabled = !busy && InputValidation.isFamilyNameValid(familyName), onClick = {
                scope.launch { busy = true; runCatching { backend.createFamily(familyName); onFamilyChanged() }.onFailure { onError(it.message ?: "Ошибка") }; busy = false }
            }, modifier = Modifier.fillMaxWidth()) { Text("Создать семью") }
            OutlinedTextField(joinCode, onJoinCode, label = { Text("Код приглашения") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(enabled = !busy && joinCode.isNotBlank(), onClick = {
                scope.launch { busy = true; runCatching { backend.joinFamily(joinCode); onFamilyChanged() }.onFailure { onError(it.message ?: "Код не принят") }; busy = false }
            }, modifier = Modifier.fillMaxWidth()) { Text("Вступить по коду") }
        } else {
            Text("Семья подключена", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                scope.launch { runCatching { onInviteCode(backend.createInviteCode()) }.onFailure { onError(it.message ?: "Ошибка") } }
            }, modifier = Modifier.fillMaxWidth()) { Text("Создать код приглашения") }
            if (inviteCode.isNotBlank()) Text("Код: $inviteCode", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Передавать мою геопозицию", fontWeight = FontWeight.SemiBold)
                    Text("Вы можете выключить её в любой момент", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = sharing, onCheckedChange = onSharing)
            }
            Text("Участники семьи", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            for (index in 0 until familyMembers.length()) {
                val member = familyMembers.optJSONObject(index) ?: continue
                Column(Modifier.padding(vertical = 5.dp)) {
                    Text(
                        member.optString("display_name", "Участник") + " · " + member.optString("role") +
                            if (member.optBoolean("sharing_enabled")) " · геопозиция включена" else " · геопозиция выключена",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ChatScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, error: String?, onError: (String) -> Unit) {
    var conversationId by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf(listOf<ChatLine>()) }
    var members by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var draft by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val myProfileId = backend.deviceProfileId().orEmpty()
    val context = LocalContext.current
    var knownMessageIds by remember(conversationId) { mutableStateOf(emptySet<String>()) }
    var firstMessagesLoaded by remember(conversationId) { mutableStateOf(false) }
    LaunchedEffect(familyId) {
        if (familyId != null) runCatching {
            conversationId = backend.familyConversationId()
            val rows = backend.loadFamilyMembers()
            members = (0 until rows.length()).mapNotNull { i ->
                rows.optJSONObject(i)?.let { it.optString("profile_id").ifBlank { it.optString("user_id") } to it.optString("display_name", "Участник") }
            }.filter { it.first.isNotBlank() && it.first != myProfileId }
        }.onFailure { onError(it.message ?: "Не удалось загрузить чаты семьи") }
    }
    LaunchedEffect(conversationId) {
        val id = conversationId ?: return@LaunchedEffect
        while (true) {
            runCatching {
                val rows = backend.getMessages(id)
                val updated = (0 until rows.length()).mapNotNull { i ->
                    rows.optJSONObject(i)?.let {
                        ChatLine(it.optString("id"), it.optString("sender_id"), it.optString("sender_name", "Участник"), it.optString("body"))
                    }
                }
                if (firstMessagesLoaded) {
                    updated.filter { it.id.isNotBlank() && it.id !in knownMessageIds && it.senderId != myProfileId }
                        .forEach { FamilyAlerts.chatMessage(context, it.id, it.senderName, it.body) }
                }
                knownMessageIds = updated.map { it.id }.filter { it.isNotBlank() }.toSet()
                firstMessagesLoaded = true
                messages = updated
            }.onFailure { onError(it.message ?: "Не удалось загрузить чат") }
            delay(5000)
        }
    }
    Column(modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text("Чаты", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (familyId != null) {
            Text("Семейный чат", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            if (members.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Личные чаты", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    members.forEach { (profileId, displayName) ->
                        AssistChip(onClick = {
                            scope.launch {
                                runCatching { conversationId = backend.createDirectConversation(profileId) }
                                    .onFailure { onError(it.message ?: "Не удалось открыть личный чат") }
                            }
                        }, label = { Text(displayName) }, leadingIcon = { Icon(Icons.Default.Person, null) })
                    }
                }
            }
            TextButton(onClick = { scope.launch { runCatching { conversationId = backend.familyConversationId() }.onFailure { onError(it.message ?: "Чат недоступен") } } }) {
                Text("Открыть семейный чат")
            }
        } else Text("Сначала создайте семью или вступите по коду.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(messages) { message ->
                val mine = message.senderId == myProfileId
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Card(Modifier.widthIn(max = 300.dp).padding(vertical = 3.dp), shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                            Text(message.senderName, color = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text(message.body, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
        if (conversationId != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf("😀","😂","❤️","👍","🙏","🎉","😢","😍","🤗","🔥").forEach { sticker ->
                    TextButton(onClick = {
                        scope.launch { runCatching { backend.sendMessage(conversationId!!, sticker) }.onFailure { onError(it.message ?: "Не удалось отправить стикер") } }
                    }, contentPadding = PaddingValues(horizontal = 3.dp, vertical = 2.dp)) { Text(sticker, style = MaterialTheme.typography.titleLarge) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(draft, { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text("Сообщение") })
                IconButton(enabled = InputValidation.isMessageValid(draft), onClick = {
                    val text = draft.trim(); draft = ""
                    scope.launch { runCatching { backend.sendMessage(conversationId!!, text) }.onFailure { onError(it.message ?: "Не отправлено") } }
                }) { Icon(Icons.Default.Send, "Отправить") }
            }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun MoreScreen(modifier: Modifier, darkTheme: Boolean, onDarkThemeChange: (Boolean) -> Unit, onSignOut: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val scope = rememberCoroutineScope()
    val mapStyles = listOf(
        "Светлая улица" to "https://tiles.openfreemap.org/styles/liberty",
        "Яркая карта" to "https://tiles.openfreemap.org/styles/bright",
        "Светлая минималистичная" to "https://tiles.openfreemap.org/styles/positron",
        "Тёмная карта" to "https://tiles.openfreemap.org/styles/dark"
    )
    var selectedMapStyle by remember {
        mutableStateOf(context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
            .getString("map_style", OfflineMapManager.STYLE_URL) ?: OfflineMapManager.STYLE_URL)
    }
    var mapDownloadBusy by remember { mutableStateOf(false) }
    var mapDownloadStatus by remember { mutableStateOf<String?>(null) }
    var batteryExempt by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryExempt = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                    powerManager.isIgnoringBatteryOptimizations(context.packageName)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Column(modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState())) {
        Text("Настройки", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Геопозиция передаётся только после явного согласия.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Тёмная тема", fontWeight = FontWeight.SemiBold)
                Text("Сохранится на этом телефоне", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = darkTheme, onCheckedChange = onDarkThemeChange)
        }
        Spacer(Modifier.height(20.dp))
        Text("Карты Украины", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Выберите бесплатную карту OpenFreeMap. Спутниковые снимки с гарантированно свободной офлайн-загрузкой этим источником не предоставляются.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        mapStyles.forEach { (label, url) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selectedMapStyle == url, onClick = {
                    selectedMapStyle = url
                    context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE).edit().putString("map_style", url).apply()
                })
                Text(label, modifier = Modifier.weight(1f))
            }
        }
        Button(enabled = !mapDownloadBusy, onClick = {
            scope.launch {
                mapDownloadBusy = true
                mapDownloadStatus = "Подготовка выбранной карты…"
                runCatching {
                    OfflineMapManager.downloadOdesa(context, selectedMapStyle) { progress -> mapDownloadStatus = progress }
                }.onSuccess {
                    mapDownloadStatus = "Фрагмент карты Одессы сохранён для работы без интернета."
                }.onFailure {
                    mapDownloadStatus = "Не удалось скачать карту: ${it.message ?: "ошибка"}"
                }
                mapDownloadBusy = false
            }
        }, modifier = Modifier.fillMaxWidth()) {
            Text(if (mapDownloadBusy) "Загрузка карты…" else "Скачать карту для офлайн-режима")
        }
        if (mapDownloadStatus != null) Text(mapDownloadStatus!!, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(20.dp))
        Text("Работа в фоне", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            if (batteryExempt) "Ограничение батареи для приложения отключено."
            else "Чтобы телефон не останавливал передачу геопозиции, разрешите работу без ограничений батареи.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !batteryExempt) {
            OutlinedButton(
                onClick = {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Разрешить работу без ограничений батареи") }
        }
        Text(
            "На телефонах Huawei дополнительно проверьте разрешение автозапуска и работу приложения в фоне в настройках системы.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
    }
}

@Composable
private fun MapLibreMap(
    modifier: Modifier = Modifier,
    locations: List<LocationPin> = emptyList(),
    zones: List<SafeZoneEntity> = emptyList(),
    onMapTap: (LatLng) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapView = remember { mutableStateOf<MapView?>(null) }
    val nativeMap = remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    var is3D by remember { mutableStateOf(false) }

    LaunchedEffect(locations, zones, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        map.clear()
        locations.forEach { pin ->
            val markerContext = mapView.value?.context ?: return@forEach
            val label = TextView(markerContext).apply {
                text = "● ${pin.displayName}"
                textSize = 12f
                setTextColor(android.graphics.Color.WHITE)
                setPadding(16, 9, 16, 9)
                setBackgroundColor(android.graphics.Color.rgb(35, 65, 53))
                gravity = android.view.Gravity.CENTER
            }
            label.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            label.layout(0, 0, label.measuredWidth, label.measuredHeight)
            val markerBitmap = Bitmap.createBitmap(label.measuredWidth, label.measuredHeight, Bitmap.Config.ARGB_8888)
            label.draw(Canvas(markerBitmap))
            map.addMarker(MarkerOptions().position(LatLng(pin.latitude, pin.longitude))
                .icon(IconFactory.getInstance(markerContext).fromBitmap(markerBitmap))
                .title(pin.displayName)
                .snippet(if (pin.battery != null) "Заряд: ${pin.battery}%" else "Геопозиция"))
        }
        zones.forEach { zone ->
            val points = (0..64).map { step ->
                val angle = Math.toRadians(step * 360.0 / 64.0)
                val latOffset = zone.radiusMeters / 111_320.0 * kotlin.math.cos(angle)
                val lonScale = 111_320.0 * kotlin.math.cos(Math.toRadians(zone.latitude)).coerceAtLeast(0.01)
                val lonOffset = zone.radiusMeters / lonScale * kotlin.math.sin(angle)
                LatLng(zone.latitude + latOffset, zone.longitude + lonOffset)
            }
            map.addPolygon(PolygonOptions().addAll(points).fillColor(0x5531A879).strokeColor(0xFF23865E.toInt()))
        }
    }

    LaunchedEffect(is3D, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        val current = map.cameraPosition
        map.cameraPosition = CameraPosition.Builder()
            .target(current.target ?: LatLng(46.4825, 30.7233))
            .zoom(if (is3D) maxOf(current.zoom, 16.5) else 12.0)
            .bearing(if (is3D) -15.0 else 0.0)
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
                    map.setStyle(ctx.getSharedPreferences("family_preferences", Context.MODE_PRIVATE).getString("map_style", OfflineMapManager.STYLE_URL) ?: OfflineMapManager.STYLE_URL) { style ->
                        // Use the style's native 3D buildings when present; add a fallback extrusion layer otherwise.
                        if (style.getLayer("building-3d") == null && style.getSource("openmaptiles") != null) {
                            val buildings = FillExtrusionLayer("building-3d", "openmaptiles").apply {
                                sourceLayer = "building"
                                minZoom = 14f
                                setFilter(Expression.has("render_height"))
                                setProperties(
                                    PropertyFactory.fillExtrusionColor(android.graphics.Color.rgb(218, 214, 205)),
                                    PropertyFactory.fillExtrusionBase(Expression.literal(0)),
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
                        map.addOnMapClickListener { point ->
                            onMapTap(point)
                            true
                        }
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
