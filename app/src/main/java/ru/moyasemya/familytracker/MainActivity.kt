package ru.moyasemya.familytracker

import android.Manifest
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Bundle
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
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
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.PolygonOptions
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

private data class LocationPin(val displayName: String, val latitude: Double, val longitude: Double, val battery: Int?, val lastSeenAt: String?)
private data class ChatLine(val senderName: String, val body: String)

class MainActivity : ComponentActivity() {
    private var trackingGranted by mutableStateOf(false)
    private var backgroundLocationGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(Build.VERSION.SDK_INT < 33)
    private var darkTheme by mutableStateOf(false)
    private var pendingLocationServiceEnable = false
    private var locationEnabled by mutableStateOf(false)
    private val locationSettingsResolution = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != RESULT_OK) pendingLocationServiceEnable = false
    }
    private val foregroundPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        trackingGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }

    private val backgroundPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        backgroundLocationGranted = granted
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsGranted = granted
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openUpdateDownloadIfRequested(intent)
        if (captureInviteIntent(intent)) recreate()
    }

    private fun openUpdateDownloadIfRequested(intent: Intent?) {
        if (intent?.action != FamilyAppUpdateWorker.ACTION_OPEN_UPDATE_DOWNLOAD) return
        intent.action = null
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FamilyAppUpdateWorker.DOWNLOAD_URL)))
    }

    private fun captureInviteIntent(intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        if (uri.scheme != "familytracker" || uri.host != "join") return false
        val code = uri.getQueryParameter("code")?.takeIf { it.matches(Regex("[A-Fa-f0-9]{12}")) }
            ?: return false
        getSharedPreferences("family_session", MODE_PRIVATE).edit()
            .putString("pending_invite_code", code.uppercase()).apply()
        return true
    }

    override fun onResume() {
        super.onResume()
        trackingGranted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        backgroundLocationGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        locationEnabled = getSystemService(LocationManager::class.java).isLocationEnabled
        if (pendingLocationServiceEnable && locationEnabled) {
            pendingLocationServiceEnable = false
            if (!trackingGranted) launchLocationPermissionRequest()
        }
    }

    private fun launchLocationPermissionRequest() {
        // Request foreground access only. Background access is a separate,
        // optional step used exclusively by automatic safe-zone geofencing.
        foregroundPermission.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openUpdateDownloadIfRequested(intent)
        FamilyAppUpdateWorker.schedule(this)
        notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        captureInviteIntent(intent)
        darkTheme = getSharedPreferences("family_preferences", MODE_PRIVATE).getBoolean("dark_theme", false)
        val foregroundGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // Foreground location service is started while the app is visible.
        trackingGranted = foregroundGranted
        locationEnabled = getSystemService(LocationManager::class.java).isLocationEnabled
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
                CompositionLocalProvider(
                    LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
                ) {
                    FamilyApp(
                    trackingGranted = trackingGranted,
                    locationEnabled = locationEnabled,
                    backgroundLocationGranted = backgroundLocationGranted,
                    notificationsGranted = notificationsGranted,
                    requestNotifications = {
                        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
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
                        val locationManager = getSystemService(LocationManager::class.java)
                        if (!locationManager.isLocationEnabled) {
                            pendingLocationServiceEnable = true
                            val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L)
                                .setMinUpdateIntervalMillis(5_000L)
                                .build()
                            val settingsRequest = LocationSettingsRequest.Builder()
                                .addLocationRequest(locationRequest)
                                .setAlwaysShow(true)
                                .build()
                            LocationServices.getSettingsClient(this)
                                .checkLocationSettings(settingsRequest)
                                .addOnSuccessListener {
                                    locationEnabled = true
                                    pendingLocationServiceEnable = false
                                    if (!trackingGranted) launchLocationPermissionRequest()
                                }
                                .addOnFailureListener { failure ->
                                    if (failure is ResolvableApiException) {
                                        try {
                                            locationSettingsResolution.launch(
                                                IntentSenderRequest.Builder(failure.resolution).build()
                                            )
                                        } catch (_: Exception) {
                                            pendingLocationServiceEnable = false
                                            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                                        }
                                    } else {
                                        pendingLocationServiceEnable = false
                                        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                                    }
                                }
                        } else {
                            locationEnabled = true
                            if (!trackingGranted) launchLocationPermissionRequest()
                        }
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
    locationEnabled: Boolean,
    backgroundLocationGranted: Boolean,
    notificationsGranted: Boolean,
    requestNotifications: () -> Unit,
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
        FamilyHome(backend, trackingGranted, locationEnabled, backgroundLocationGranted, notificationsGranted, requestNotifications, requestLocation, requestBackgroundLocation, startTracking, stopTracking, darkTheme, onDarkThemeChange) {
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
    var displayName by remember { mutableStateOf(backend.pendingDeviceProfileName()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Как вас называть в семье?", style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it.take(80) },
            label = { Text("Ваше имя") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Button(
            enabled = !busy && InputValidation.isDisplayNameValid(displayName),
            onClick = {
                scope.launch {
                    busy = true
                    error = null
                    runCatching { backend.registerDeviceProfile(displayName) }
                        .onSuccess { onSuccess() }
                        .onFailure { error = it.message ?: "Не удалось сохранить имя участника" }
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) "Сохраняем…" else "Продолжить") }
    }
}

@Composable
private fun AuthScreen(backend: FamilyBackend, onSuccess: () -> Unit) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var isRegistration by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Моя семья", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(if (isRegistration) "Создайте общий логин и пароль для всей семьи" else "Введите общий логин и пароль семьи", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        if (isRegistration) {
            OutlinedTextField(displayName, { displayName = it }, label = { Text("Ваше имя") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        OutlinedTextField(username, { username = it.trim().lowercase() }, label = { Text("Логин") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(password, { password = it }, label = { Text("Пароль") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(14.dp))
        Button(enabled = !busy && username.length >= 3 && password.length >= 8 &&
            (!isRegistration || displayName.trim().isNotEmpty()),
            onClick = {
                scope.launch {
                    busy = true
                    error = null
                    try {
                        backend.authenticate(username, password, isRegistration, displayName.trim())
                        if (backend.hasSession()) onSuccess() else error = "Сервер не выдал сеанс входа."
                    } catch (e: Exception) {
                        error = e.message ?: "Не удалось выполнить вход"
                    } finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) "Подождите…" else if (isRegistration) "Создать учётную запись" else "Войти") }
        TextButton(onClick = { isRegistration = !isRegistration; error = null }, modifier = Modifier.fillMaxWidth()) {
            Text(if (isRegistration) "У меня уже есть логин" else "Создать новую учётную запись")
        }
        Text("Все участники одной семьи входят с одинаковыми логином и паролем. На каждом телефоне указывается своё имя.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
@Suppress("LongParameterList")
private fun FamilyHome(
    backend: FamilyBackend,
    trackingGranted: Boolean,
    locationEnabled: Boolean,
    backgroundLocationGranted: Boolean,
    notificationsGranted: Boolean,
    requestNotifications: () -> Unit,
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
    var joinCode by remember { mutableStateOf(backend.consumePendingInviteCode()) }
    var sharing by remember { mutableStateOf(false) }
    var pendingEnableSharing by remember { mutableStateOf(false) }
    var familyLoaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        try {
            val membership = backend.loadFamily()
            familyId = backend.familyId()
            sharing = membership.optJSONObject(0)?.optBoolean("sharing_enabled", false) ?: false
        } catch (e: Exception) {
            error = e.message
        } finally {
            familyLoaded = true
        }
    }

    LaunchedEffect(joinCode, familyId, familyLoaded) {
        if (familyLoaded && joinCode.isNotBlank() && familyId == null) {
            runCatching { backend.joinFamily(joinCode) }
                .onSuccess {
                    familyId = it
                    joinCode = ""
                    error = null
                }
                .onFailure {
                    error = it.message ?: "Не удалось принять приглашение"
                    joinCode = ""
                }
        }
    }
    LaunchedEffect(sharing, trackingGranted, locationEnabled, pendingEnableSharing) {
        // A user-started location foreground service can continue after the app
        // is backgrounded. "Allow all the time" is reserved for geofencing.
        if (pendingEnableSharing && trackingGranted && locationEnabled) {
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
        } else if (sharing && trackingGranted && locationEnabled) {
            startTracking()
        } else if (!locationEnabled || !sharing) {
            // Never keep a foreground tracker running while the phone-level GPS is off.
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
            0 -> MapScreen(
                Modifier.padding(padding), backend, familyId, trackingGranted, backgroundLocationGranted,
                enableLocation = {
                    pendingEnableSharing = true
                    if (!trackingGranted || !locationEnabled) requestLocation()
                },
                requestBackgroundLocation = requestBackgroundLocation,
                onSos = {
                scope.launch { runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }.onFailure { error = it.message } }
            }, error = error)
            1 -> ChatScreen(Modifier.padding(padding), backend, familyId, error) { error = it }
            2 -> FamilyScreen(Modifier.padding(padding), backend, familyId, familyName, { familyName = it }, inviteCode, { inviteCode = it }, joinCode, { joinCode = it },
                sharing, { enabled ->
                    if (enabled && (!trackingGranted || !locationEnabled)) {
                        pendingEnableSharing = true
                        requestLocation()
                    } else if (enabled) {
                        pendingEnableSharing = true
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
            else -> MoreScreen(Modifier.padding(padding), darkTheme, onDarkThemeChange, notificationsGranted, requestNotifications, onSignOut)
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun MapScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, granted: Boolean, backgroundGranted: Boolean, enableLocation: () -> Unit, requestBackgroundLocation: () -> Unit, onSos: () -> Unit, error: String?) {
    var confirmSos by remember { mutableStateOf(false) }
    var latestSos by remember { mutableStateOf("") }
    var mapStatus by remember { mutableStateOf<String?>(null) }
    var offlineMapBusy by remember { mutableStateOf(false) }
    var offlineMapStatus by remember { mutableStateOf<String?>(null) }
    var familyLocations by remember { mutableStateOf(emptyList<LocationPin>()) }
    var familyMembers by remember { mutableStateOf(emptyList<JSONObject>()) }
    var ownLocation by remember { mutableStateOf<LocationPin?>(null) }
    var safeZones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    var zoneName by remember { mutableStateOf("") }
    var zoneRadius by remember { mutableFloatStateOf(150f) }
    var selectedZonePoint by remember { mutableStateOf<LatLng?>(null) }
    var editingZone by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var zoneToDelete by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var showZoneDialog by remember { mutableStateOf(false) }
    var selectingZonePoint by remember { mutableStateOf(false) }
    var activeDoveFlight by remember { mutableStateOf<DoveFlight?>(null) }
    var lastPlayedFlightId by remember { mutableStateOf<String?>(null) }
    var showDoveDialog by remember { mutableStateOf(false) }
    var sendingDove by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val localDao = remember { LocalFamilyDatabase.get(context).familyDao() }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(familyId, lifecycleOwner) {
        val currentFamilyId = familyId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Recover a recent flight if this participant opened the map after it was sent.
            runCatching { backend.listDoveFlights() }.getOrNull()?.let { flights ->
                val now = System.currentTimeMillis()
                for (index in flights.length() - 1 downTo 0) {
                    val record = flights.optJSONObject(index) ?: continue
                    val senderId = record.optString("sender_profile_id")
                    val recipientId = record.optString("recipient_profile_id")
                    val flight = parseDoveFlightRecord(record, senderId, recipientId) ?: continue
                    val age = now - flight.sentAt
                    if (age in 0L..86_400_000L && lastPlayedFlightId != flight.id) {
                        lastPlayedFlightId = flight.id
                        activeDoveFlight = flight.copy(sentAt = now)
                        break
                    }
                }
            }

            val realtime = FamilyMessageRealtime(backend, currentFamilyId) { record ->
                val flight = parseDoveFlightRecord(
                    record,
                    record.optString("sender_profile_id"),
                    record.optString("recipient_profile_id")
                ) ?: return@FamilyMessageRealtime
                if (lastPlayedFlightId != flight.id) {
                    lastPlayedFlightId = flight.id
                    activeDoveFlight = flight.copy(sentAt = System.currentTimeMillis())
                }
            }
            realtime.connect()
            try {
                awaitCancellation()
            } finally {
                realtime.close()
            }
        }
    }
    LaunchedEffect(activeDoveFlight?.id) {
        val current = activeDoveFlight ?: return@LaunchedEffect
        delay((current.sentAt + 6500L - System.currentTimeMillis()).coerceAtLeast(0L))
        if (activeDoveFlight?.id == current.id) activeDoveFlight = null
    }
    LaunchedEffect(familyId, backgroundGranted) {
        val id = familyId ?: return@LaunchedEffect
        safeZones = localDao.zones(id)
        if (backgroundGranted) runCatching { GeofenceRegistration(context).restore(id) }
    }
    LaunchedEffect(granted, lifecycleOwner) {
        if (!granted) {
            ownLocation = null
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val hasLocationPermission =
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasLocationPermission) {
                val fused = LocationServices.getFusedLocationProviderClient(context)
                try {
                    fused.lastLocation.addOnSuccessListener { cached ->
                        if (cached != null) {
                            ownLocation = LocationPin("Я (этот телефон)", cached.latitude, cached.longitude, null, null)
                        }
                    }
                    fused.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token)
                        .addOnSuccessListener { location ->
                            if (location != null) {
                                ownLocation = LocationPin("Я (этот телефон)", location.latitude, location.longitude, null, null)
                            }
                        }
                } catch (_: SecurityException) {
                    ownLocation = null
                }
            } else {
                ownLocation = null
            }
        }
    }
    LaunchedEffect(familyId, lifecycleOwner) {
        val id = familyId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // Load each section independently: an SOS or location error must not
                // prevent the family member list from appearing in the recipient picker.
                runCatching {
                    val alerts = backend.loadSosAlerts()
                    latestSos = alerts.optJSONObject(0)?.let { it.optString("display_name", "Участник") + ": " + it.optString("message") }.orEmpty()
                }
                runCatching {
                    val members = backend.loadFamilyMembers()
                    familyMembers = (0 until members.length()).mapNotNull { members.optJSONObject(it) }
                    if (familyMembers.isEmpty()) mapStatus = "В этой семейной группе пока нет других устройств."
                }.onFailure {
                    mapStatus = "Не удалось загрузить участников семьи: ${it.message ?: "ошибка"}"
                }
                runCatching {
                    val rows = backend.loadFamilyLocations()
                    val ownProfileId = backend.deviceProfileId()
                    familyLocations = (0 until rows.length()).mapNotNull { index ->
                        rows.optJSONObject(index)
                            ?.takeUnless { row -> !ownProfileId.isNullOrBlank() && row.optString("profile_id") == ownProfileId }
                            ?.let { row ->
                                LocationPin(
                                    row.optString("display_name").ifBlank { "Участник" },
                                    row.optDouble("latitude"),
                                    row.optDouble("longitude"),
                                    if (row.isNull("battery_percent")) null else row.optInt("battery_percent"),
                                    familyMembers.firstOrNull { it.optString("profile_id") == row.optString("profile_id") }
                                        ?.optString("last_seen_at")?.takeIf { it.isNotBlank() && it != "null" }
                                )
                            }
                    }
                }.onFailure {
                    mapStatus = "Не удалось загрузить геопозиции: ${it.message ?: "ошибка"}"
                }
                delay(60000)
            }
        }
    }
    if (zoneToDelete != null) {
        val target = zoneToDelete
        AlertDialog(
            onDismissRequest = { zoneToDelete = null },
            title = { Text("Удалить безопасную зону?") },
            text = { Text("Зона «${target?.name.orEmpty()}» будет удалена с этого телефона.") },
            confirmButton = {
                TextButton(onClick = {
                    val zone = target ?: return@TextButton
                    scope.launch {
                        runCatching {
                            localDao.deleteZone(zone.id)
                            val remaining = localDao.zones(zone.familyId)
                            GeofenceRegistration(context).register(remaining)
                            safeZones = remaining
                            zoneToDelete = null
                        }.onFailure {
                            mapStatus = "Не удалось удалить зону: ${it.message ?: "ошибка"}"
                            zoneToDelete = null
                        }
                    }
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { zoneToDelete = null }) { Text("Отмена") } }
        )
    }
    if (showZoneDialog) {
        AlertDialog(
            onDismissRequest = { showZoneDialog = false; selectingZonePoint = false; editingZone = null },
            title = { Text(if (editingZone == null) "Новая безопасная зона" else "Изменить безопасную зону") },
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
                                val previous = editingZone
                                val zone = if (previous == null) {
                                    SafeZoneEditor.create(family, zoneName, point.latitude, point.longitude, zoneRadius)
                                } else {
                                    previous.copy(
                                        name = zoneName.trim(),
                                        latitude = point.latitude,
                                        longitude = point.longitude,
                                        radiusMeters = zoneRadius
                                    )
                                }
                                localDao.putZone(zone)
                                GeofenceRegistration(context).register(localDao.zones(family))
                                safeZones = localDao.zones(family)
                                showZoneDialog = false
                                selectingZonePoint = false
                                editingZone = null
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
                    editingZone = null
                }) {
                    Text("Отмена")
                }
            }
        )
    }
    if (showDoveDialog) {
        AlertDialog(
            onDismissRequest = { if (!sendingDove) showDoveDialog = false },
            title = { Text("Кому отправить голубя?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val ownProfileId = backend.deviceProfileId()
                    val recipients = familyMembers.filter { it.optString("profile_id") != ownProfileId }
                    if (recipients.isEmpty()) {
                        Text("В семье пока нет других участников или список ещё загружается.")
                    }
                    recipients.forEach { recipient ->
                        val name = recipient.optString("display_name").ifBlank { "Участник" }
                        val location = familyLocations.firstOrNull { it.displayName == name }
                        OutlinedButton(
                            enabled = !sendingDove && location != null,
                            onClick = {
                                val origin = ownLocation
                                if (origin == null || location == null) {
                                    mapStatus = if (origin == null) "Сначала дождитесь определения вашего местоположения."
                                        else "У участника «$name» выключена передача геопозиции. Попросите его включить её."
                                    showDoveDialog = false
                                } else {
                                    sendingDove = true
                                    scope.launch {
                                        runCatching {
                                            val flight = DoveFlight(
                                                id = System.currentTimeMillis().toString(),
                                                sender = backend.deviceProfileName().orEmpty().ifBlank { "Участник" },
                                                recipient = name,
                                                fromLatitude = origin.latitude,
                                                fromLongitude = origin.longitude,
                                                toLatitude = location.latitude,
                                                toLongitude = location.longitude,
                                                sentAt = System.currentTimeMillis()
                                            )
                                            val conversationId = backend.familyConversationId()
                                            flight.copy(id = backend.addDoveFlight(
                                                conversationId = conversationId,
                                                recipientProfileId = recipient.optString("profile_id").ifBlank { recipient.optString("user_id") },
                                                fromLatitude = origin.latitude,
                                                fromLongitude = origin.longitude,
                                                toLatitude = location.latitude,
                                                toLongitude = location.longitude
                                            )).also { savedFlight ->
                                                // Keep a readable chat entry; the map animation itself is delivered
                                                // through the dedicated, family-scoped realtime flight table.
                                                runCatching {
                                                    backend.sendMessage(
                                                        conversationId,
                                                        "🐦 Голубь отправлен: ${savedFlight.sender} → ${savedFlight.recipient}"
                                                    )
                                                }
                                                activeDoveFlight = savedFlight
                                            }
                                            showDoveDialog = false
                                        }.onFailure {
                                            mapStatus = "Не удалось отправить голубя: ${it.message ?: "ошибка"}"
                                        }
                                        sendingDove = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (location != null) "🐦  $name" else "📍  $name — геопозиция выключена")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDoveDialog = false }, enabled = !sendingDove) {
                    Text("Закрыть")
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
    var showZones by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Моя семья", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Карта близких", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (familyLocations.isNotEmpty()) {
                Text("На карте: ${familyLocations.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (mapStatus != null) {
            Text(mapStatus!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, maxLines = 2)
        }
        Card(
            Modifier.weight(1f).fillMaxWidth(),
            shape = RoundedCornerShape(20.dp)
        ) {
            MapLibreMap(
                Modifier.fillMaxSize(),
                familyLocations.filterNot { it.displayName == "Я (этот телефон)" } + listOfNotNull(ownLocation),
                safeZones,
                flight = activeDoveFlight,
                onMapTap = { point ->
                    if (selectingZonePoint) {
                        selectedZonePoint = point
                        showZoneDialog = true
                        mapStatus = null
                    }
                }
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                enabled = familyId != null && !sendingDove,
                onClick = { showDoveDialog = true },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
            ) { Text(if (sendingDove) "Отправка…" else "🐦 Голубь", maxLines = 1) }
            OutlinedButton(
                enabled = !offlineMapBusy,
                onClick = {
                    scope.launch {
                        offlineMapBusy = true
                        offlineMapStatus = "Загрузка карты Одессы…"
                        runCatching {
                            OfflineMapManager.downloadOdesa(context) { progress ->
                                scope.launch { offlineMapStatus = progress }
                            }
                        }.onSuccess {
                            offlineMapStatus = "Офлайн-карта сохранена"
                        }.onFailure {
                            offlineMapStatus = "Ошибка загрузки: ${it.message ?: "неизвестно"}"
                        }
                        offlineMapBusy = false
                    }
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
            ) { Text(if (offlineMapBusy) "Загрузка…" else "⬇ Офлайн-карта", maxLines = 1) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = {
                    if (familyId == null) {
                        mapStatus = "Сначала создайте семейную группу на вкладке «Семья»."
                    } else if (!granted) {
                        enableLocation()
                        mapStatus = "Разрешите доступ к геопозиции."
                    } else if (!backgroundGranted) {
                        requestBackgroundLocation()
                        mapStatus = "Для безопасных зон разрешите геолокацию «Всегда»."
                    } else {
                        editingZone = null
                        zoneName = ""
                        selectingZonePoint = true
                        selectedZonePoint = null
                        mapStatus = "Нажмите на карте, чтобы выбрать место зоны."
                    }
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
            ) { Text("＋ Безопасная зона", maxLines = 1) }
            Button(
                onClick = { confirmSos = true },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Coral),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.Sos, null)
                Spacer(Modifier.width(4.dp))
                Text("SOS", maxLines = 1)
            }
        }
        if (offlineMapStatus != null) {
            Text(offlineMapStatus!!, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        if (safeZones.isNotEmpty()) {
            TextButton(
                onClick = { showZones = !showZones },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
            ) { Text(if (showZones) "Скрыть безопасные зоны (${safeZones.size})" else "Безопасные зоны: ${safeZones.size} · Показать") }
            if (showZones) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.heightIn(max = 112.dp).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
                        safeZones.forEach { zone ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                                    Text(zone.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Text("Радиус ${zone.radiusMeters.toInt()} м", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = {
                                    editingZone = zone
                                    zoneName = zone.name
                                    zoneRadius = zone.radiusMeters
                                    selectedZonePoint = LatLng(zone.latitude, zone.longitude)
                                    showZoneDialog = true
                                }) { Icon(Icons.Default.Edit, contentDescription = "Изменить зону") }
                                IconButton(onClick = { zoneToDelete = zone }) { Icon(Icons.Default.Delete, contentDescription = "Удалить зону", tint = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
        if (granted && ownLocation == null) {
            Text("Определяем ваше местоположение…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (latestSos.isNotBlank()) {
            Text("SOS: $latestSos", style = MaterialTheme.typography.bodySmall, color = Coral, maxLines = 2)
        }
        if (!granted) {
            Text("Геопозиция не разрешена.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = enableLocation) { Text("Разрешить геопозицию") }
        } else if (!backgroundGranted) {
            Text("Для автоматических безопасных зон нужно разрешение «Всегда».", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, maxLines = 2)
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
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var familyMembers by remember { mutableStateOf(JSONArray()) }
    var myDisplayName by remember { mutableStateOf(backend.deviceProfileName().orEmpty()) }
    var manualInviteCode by remember { mutableStateOf("") }
    var nameBusy by remember { mutableStateOf(false) }
    val qrScanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val scanned = result.contents
        if (!scanned.isNullOrBlank()) {
            val fromLink = runCatching { Uri.parse(scanned).getQueryParameter("code") }.getOrNull()
            val code = (fromLink ?: scanned.trim()).uppercase()
            if (code.matches(Regex("[A-F0-9]{12}"))) onJoinCode(code)
            else onError("QR-код не содержит действительного приглашения в семью")
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var is3D by remember { mutableStateOf(false) }
    LaunchedEffect(familyId, lifecycleOwner) {
        if (familyId != null) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    runCatching { familyMembers = backend.loadFamilyMembers() }
                        .onFailure { onError(it.message ?: "Не удалось обновить список участников") }
                    delay(60000)
                }
            }
        }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("Семья", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (familyId == null) {
            OutlinedTextField(familyName, onName, label = { Text("Название семьи") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && InputValidation.isFamilyNameValid(familyName), onClick = {
                scope.launch { busy = true; runCatching { backend.createFamily(familyName); onFamilyChanged() }.onFailure { onError(it.message ?: "Ошибка") }; busy = false }
            }, modifier = Modifier.fillMaxWidth()) { Text("Создать семью") }
            OutlinedButton(enabled = !busy, onClick = {
                qrScanner.launch(
                    ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Наведите камеру на QR-код приглашения")
                        .setBeepEnabled(false).setOrientationLocked(false)
                )
            }, modifier = Modifier.fillMaxWidth()) { Text("Сканировать QR-код") }
            OutlinedTextField(
                value = manualInviteCode,
                onValueChange = { manualInviteCode = it.uppercase().filter { ch -> ch in "0123456789ABCDEF" }.take(12) },
                label = { Text("Код приглашения") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                enabled = !busy && manualInviteCode.length == 12,
                onClick = { onJoinCode(manualInviteCode); manualInviteCode = "" },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Вступить в семью") }
            Text("Чтобы вступить в семью, откройте полученную ссылку или отсканируйте QR-код.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        } else {
            Text("Семья подключена", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                scope.launch { runCatching { onInviteCode(backend.createInviteCode()) }.onFailure { onError(it.message ?: "Ошибка") } }
            }, modifier = Modifier.fillMaxWidth()) { Text("Создать код приглашения") }
            if (inviteCode.isNotBlank()) {
                val inviteLink = "${SupabaseConfig.URL}/functions/v1/family-invite?code=" + Uri.encode(inviteCode)
                Text("Код: $inviteCode", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Text("Ссылка для приглашения", fontWeight = FontWeight.SemiBold)
                Text(inviteLink, style = MaterialTheme.typography.bodySmall)
                InviteQr(inviteLink)
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Вступить в семью «Моя семья»: $inviteLink")
                    }
                    context.startActivity(Intent.createChooser(send, "Отправить приглашение"))
                }, modifier = Modifier.fillMaxWidth()) { Text("Поделиться ссылкой") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Передавать мою геопозицию", fontWeight = FontWeight.SemiBold)
                    Text("Вы можете выключить её в любой момент", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = sharing, onCheckedChange = onSharing)
            }
            Text("Моё имя в семье", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = myDisplayName,
                onValueChange = { myDisplayName = it.take(80) },
                label = { Text("Отображаемое имя") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                enabled = !nameBusy && InputValidation.isDisplayNameValid(myDisplayName),
                onClick = {
                    scope.launch {
                        nameBusy = true
                        runCatching { backend.updateDeviceProfileName(myDisplayName) }
                            .onFailure { onError(it.message ?: "Не удалось изменить имя") }
                        nameBusy = false
                        runCatching { familyMembers = backend.loadFamilyMembers() }
                            .onFailure { onError(it.message ?: "Не удалось обновить список участников") }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (nameBusy) "Сохраняем…" else "Сохранить имя") }
            Text("Участники семьи", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Код профиля нужен для открытия личного чата.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            for (index in 0 until familyMembers.length()) {
                val member = familyMembers.optJSONObject(index) ?: continue
                Column(Modifier.padding(vertical = 5.dp)) {
                    Text(
                        member.optString("display_name", "Участник") + " · " + member.optString("role") +
                            if (member.optBoolean("sharing_enabled")) " · геопозиция включена" else " · геопозиция выключена",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text("Код профиля: " + member.optString("profile_id"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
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
    val lifecycleOwner = LocalLifecycleOwner.current
    var is3D by remember { mutableStateOf(false) }
    LaunchedEffect(conversationId, lifecycleOwner) {
        val id = conversationId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    val rows = backend.getMessages(id)
                    messages = (0 until rows.length()).mapNotNull { i ->
                        rows.optJSONObject(i)?.let { ChatLine(it.optString("sender_name", "Участник"), it.optString("body")) }
                    }
                }.onFailure { onError(it.message ?: "Не удалось загрузить чат") }
                delay(45000)
            }
        }
    }
    Column(modifier.fillMaxSize().imePadding().padding(16.dp)) {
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
        } else Text("Сначала создайте семью или вступите по коду.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (messages.isEmpty()) {
                item {
                    Box(
                        Modifier.fillParentMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.ChatBubbleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("Семейный чат", fontWeight = FontWeight.SemiBold)
                            Text(
                                if (conversationId == null) "Подключаем переписку…" else "Сообщений пока нет. Напишите близким первыми.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            } else {
                items(messages) { message ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(10.dp)) {
                            Text(message.senderName, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            Text(formatDoveChatMessage(message.body))
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(5000) },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (conversationId == null) "Подключаем чат…" else "Сообщение") },
                enabled = true,
                maxLines = 4
            )
            IconButton(enabled = InputValidation.isMessageValid(draft) && conversationId != null, onClick = {
                val text = draft.trim(); draft = ""
                scope.launch { runCatching { backend.sendMessage(conversationId!!, text) }.onFailure { onError(it.message ?: "Не отправлено") } }
            }) { Icon(Icons.Default.Send, "Отправить") }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun MoreScreen(modifier: Modifier, darkTheme: Boolean, onDarkThemeChange: (Boolean) -> Unit, notificationsGranted: Boolean, requestNotifications: () -> Unit, onSignOut: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    var batteryExempt by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryExempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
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
        Spacer(Modifier.height(12.dp))
        Text("Уведомления", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(if (notificationsGranted) "Уведомления разрешены." else "Разрешите уведомления, чтобы получать важные сигналы и видеть состояние приложения.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            OutlinedButton(onClick = requestNotifications, modifier = Modifier.fillMaxWidth()) { Text("Разрешить уведомления") }
        }
        Spacer(Modifier.height(18.dp))
        Text("Работа в фоне", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            if (batteryExempt) "Ограничение батареи для приложения отключено."
            else "Чтобы телефон не останавливал передачу геопозиции, разрешите работу без ограничений батареи.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        if (!batteryExempt) {
            OutlinedButton(
                onClick = {
                    val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                    runCatching { context.startActivity(request) }
                        .onFailure { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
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

private fun safeZoneCircle(center: LatLng, radiusMeters: Float, segments: Int = 48): List<LatLng> {
    val earthRadius = 6_371_000.0
    val angularDistance = radiusMeters.toDouble() / earthRadius
    val latitude = Math.toRadians(center.latitude)
    val longitude = Math.toRadians(center.longitude)
    return (0..segments).map { index ->
        val bearing = 2.0 * Math.PI * index / segments
        val pointLatitude = kotlin.math.asin(
            kotlin.math.sin(latitude) * kotlin.math.cos(angularDistance) +
                kotlin.math.cos(latitude) * kotlin.math.sin(angularDistance) * kotlin.math.cos(bearing)
        )
        val pointLongitude = longitude + kotlin.math.atan2(
            kotlin.math.sin(bearing) * kotlin.math.sin(angularDistance) * kotlin.math.cos(latitude),
            kotlin.math.cos(angularDistance) - kotlin.math.sin(latitude) * kotlin.math.sin(pointLatitude)
        )
        LatLng(Math.toDegrees(pointLatitude), Math.toDegrees(pointLongitude))
    }
}

@Composable
private fun MapLibreMap(
    modifier: Modifier = Modifier,
    locations: List<LocationPin> = emptyList(),
    zones: List<SafeZoneEntity> = emptyList(),
    flight: DoveFlight? = null,
    onMapTap: (LatLng) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var is3D by remember { mutableStateOf(false) }
    val currentOnMapTap by rememberUpdatedState(onMapTap)
    val mapView = remember { mutableStateOf<MapView?>(null) }
    val nativeMap = remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    LaunchedEffect(locations, zones, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        map.clear()
        locations.forEach { pin ->
            map.addMarker(
                MarkerOptions()
                    .position(LatLng(pin.latitude, pin.longitude))
                    .title(pin.displayName)
                    .snippet(buildString {
                        append(if (pin.battery != null) "Заряд батареи: ${pin.battery}%" else "Заряд батареи: нет данных")
                        append("\n")
                        append("Последний вход: ")
                        append(pin.lastSeenAt?.let(::formatLastSeen) ?: "нет данных")
                    })
            )
        }
        zones.forEach { zone ->
            val center = LatLng(zone.latitude, zone.longitude)
            map.addPolygon(
                PolygonOptions()
                    .addAll(safeZoneCircle(center, zone.radiusMeters))
                    // A visible filled radius area with a clear boundary; no pin at its center.
                    .fillColor(android.graphics.Color.argb(82, 28, 145, 105))
                    .strokeColor(android.graphics.Color.rgb(18, 112, 82))
            )
        }
    }
    LaunchedEffect(flight?.id, nativeMap.value) {
        val active = flight ?: return@LaunchedEffect
        val map = nativeMap.value ?: return@LaunchedEffect
        val durationMs = 5000L
        while (true) {
            val elapsed = (System.currentTimeMillis() - active.sentAt).coerceAtLeast(0L)
            val progress = (elapsed.toDouble() / durationMs).coerceIn(0.0, 1.0)
            val eased = (1.0 - kotlin.math.cos(progress * Math.PI)) / 2.0
            val target = LatLng(
                active.fromLatitude + (active.toLatitude - active.fromLatitude) * eased,
                active.fromLongitude + (active.toLongitude - active.fromLongitude) * eased
            )
            map.cameraPosition = CameraPosition.Builder()
                .target(target)
                .zoom(15.5)
                .tilt(if (is3D) 55.0 else 0.0)
                .build()
            if (progress >= 1.0) break
            delay(60)
        }
        map.cameraPosition = CameraPosition.Builder()
            .target(LatLng(active.toLatitude, active.toLongitude))
            .zoom(16.0)
            .build()
        delay(900)
        map.cameraPosition = CameraPosition.Builder()
            .target(LatLng(active.toLatitude, active.toLongitude))
            .zoom(12.0)
            .build()
    }
    LaunchedEffect(is3D, nativeMap.value, flight?.id) {
        if (flight != null) return@LaunchedEffect
        val map = nativeMap.value ?: return@LaunchedEffect
        val current = map.cameraPosition
        map.cameraPosition = CameraPosition.Builder()
            .target(current.target ?: LatLng(46.4825, 30.7233))
            .zoom(if (is3D) maxOf(current.zoom, 16.5) else 12.0)
            .bearing(if (is3D) -15.0 else 0.0)
            .tilt(if (is3D) 60.0 else 0.0)
            .build()
    }
    Box(modifier = Modifier.fillMaxSize()) {
    AndroidView(modifier = modifier, factory = { ctx ->
        MapLibre.getInstance(ctx)
        MapView(ctx).apply {
            mapView.value = this
            onCreate(null)
            getMapAsync { map ->
                map.setStyle("https://tiles.openfreemap.org/styles/liberty") { style ->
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
                    map.cameraPosition = CameraPosition.Builder().target(LatLng(46.4825, 30.7233)).zoom(if (is3D) 16.5 else 12.0).tilt(if (is3D) 60.0 else 0.0).build()
                    map.addOnMapClickListener { point ->
                        currentOnMapTap(point)
                        true
                    }
                }
            }
        } })
        if (flight != null) {
            AndroidView(
                modifier = Modifier.align(Alignment.Center).size(132.dp),
                factory = { viewContext ->
                    val drawable = ImageDecoder.decodeDrawable(
                        ImageDecoder.createSource(viewContext.resources, R.drawable.dove_flight)
                    )
                    (drawable as? AnimatedImageDrawable)?.start()
                    ImageView(viewContext).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(drawable)
                    }
                },
                update = { imageView -> (imageView.drawable as? AnimatedImageDrawable)?.start() }
            )
        }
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


private fun formatLastSeen(value: String): String = runCatching {
    val instant = java.time.Instant.parse(value)
    java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        .withZone(java.time.ZoneId.systemDefault()).format(instant)
}.getOrDefault("нет данных")
