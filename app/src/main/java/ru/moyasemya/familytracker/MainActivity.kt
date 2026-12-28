package ru.moyasemya.familytracker

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.BatteryManager
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.IconFactory
import org.maplibre.android.annotations.PolygonOptions
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView

private val Cream = FamilyDesign.LightBackground
private val Forest = FamilyDesign.LightPrimary
private val Mint = FamilyDesign.LightSurfaceVariant
private val Ink = FamilyDesign.LightOnBackground
private val Muted = FamilyDesign.LightOnSurfaceVariant
private val Coral = FamilyDesign.LightTertiary

private data class LocationPin(val displayName: String, val latitude: Double, val longitude: Double, val battery: Int?, val recordedAt: String? = null, val profileId: String? = null)
private data class MapMessageFlight(val id: String, val messageId: String, val conversationId: String, val from: LatLng, val to: LatLng, val recipient: String, val status: String = "sent")
private data class ChatLine(val id: String, val senderName: String, val body: String, val attachmentPath: String?, val attachmentName: String?, val attachmentMime: String?, val createdAt: String)

class MainActivity : ComponentActivity() {
    private var trackingGranted by mutableStateOf(false)
    private var backgroundLocationGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(Build.VERSION.SDK_INT < 33)
    private var darkTheme by mutableStateOf(false)
    private var pendingLocationServiceEnable = false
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
        if (pendingLocationServiceEnable) {
            pendingLocationServiceEnable = false
            if (getSystemService(LocationManager::class.java).isLocationEnabled && !trackingGranted) {
                launchLocationPermissionRequest()
            }
        }
    }

    private fun launchLocationPermissionRequest() {
        // Request foreground access only. Background access is a separate,
        // optional step used exclusively by automatic safe-zone geofencing.
        foregroundPermission.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        )
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val obscuredFlags = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED
        if ((event.flags and obscuredFlags) != 0) return false
        return super.dispatchTouchEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.filterTouchesWhenObscured = true
        openUpdateDownloadIfRequested(intent)
        FamilyAppUpdateWorker.schedule(this)
        darkTheme = getSharedPreferences("family_preferences", MODE_PRIVATE).getBoolean("dark_theme", false)
        notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        captureInviteIntent(intent)
        val foregroundGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // Foreground location service is started while the app is visible.
        trackingGranted = foregroundGranted
        backgroundLocationGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        setContent {
            SideEffect {
                val systemBarColor = (if (darkTheme) FamilyDesign.DarkBackground else FamilyDesign.LightBackground).toArgb()
                window.statusBarColor = systemBarColor
                window.navigationBarColor = systemBarColor
                WindowInsetsControllerCompat(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            MaterialTheme(
                colorScheme = if (darkTheme) darkColorScheme(
                    primary = FamilyDesign.DarkPrimary,
                    onPrimary = FamilyDesign.DarkOnPrimary,
                    primaryContainer = FamilyDesign.DarkPrimaryContainer,
                    onPrimaryContainer = FamilyDesign.DarkOnPrimaryContainer,
                    secondary = FamilyDesign.DarkSecondary,
                    onSecondary = FamilyDesign.DarkOnSecondary,
                    secondaryContainer = FamilyDesign.DarkSecondaryContainer,
                    onSecondaryContainer = FamilyDesign.DarkOnSecondaryContainer,
                    tertiary = FamilyDesign.DarkTertiary,
                    onTertiary = FamilyDesign.DarkOnTertiary,
                    tertiaryContainer = FamilyDesign.DarkTertiaryContainer,
                    onTertiaryContainer = FamilyDesign.DarkOnTertiaryContainer,
                    error = FamilyDesign.DarkError,
                    onError = FamilyDesign.DarkOnError,
                    errorContainer = FamilyDesign.DarkErrorContainer,
                    onErrorContainer = FamilyDesign.DarkOnErrorContainer,
                    background = FamilyDesign.DarkBackground,
                    onBackground = FamilyDesign.DarkOnBackground,
                    surface = FamilyDesign.DarkSurface,
                    onSurface = FamilyDesign.DarkOnSurface,
                    surfaceVariant = FamilyDesign.DarkSurfaceVariant,
                    onSurfaceVariant = FamilyDesign.DarkOnSurfaceVariant,
                    outline = FamilyDesign.DarkOutline,
                    outlineVariant = FamilyDesign.DarkOutlineVariant
                ) else lightColorScheme(
                    primary = FamilyDesign.LightPrimary,
                    onPrimary = FamilyDesign.LightOnPrimary,
                    primaryContainer = FamilyDesign.LightPrimaryContainer,
                    onPrimaryContainer = FamilyDesign.LightOnPrimaryContainer,
                    secondary = FamilyDesign.LightSecondary,
                    onSecondary = FamilyDesign.LightOnSecondary,
                    secondaryContainer = FamilyDesign.LightSecondaryContainer,
                    onSecondaryContainer = FamilyDesign.LightOnSecondaryContainer,
                    tertiary = FamilyDesign.LightTertiary,
                    onTertiary = FamilyDesign.LightOnTertiary,
                    tertiaryContainer = FamilyDesign.LightTertiaryContainer,
                    onTertiaryContainer = FamilyDesign.LightOnTertiaryContainer,
                    error = FamilyDesign.LightError,
                    onError = FamilyDesign.LightOnError,
                    errorContainer = FamilyDesign.LightErrorContainer,
                    onErrorContainer = FamilyDesign.LightOnErrorContainer,
                    background = FamilyDesign.LightBackground,
                    onBackground = FamilyDesign.LightOnBackground,
                    surface = FamilyDesign.LightSurface,
                    onSurface = FamilyDesign.LightOnSurface,
                    surfaceVariant = FamilyDesign.LightSurfaceVariant,
                    onSurfaceVariant = FamilyDesign.LightOnSurfaceVariant,
                    outline = FamilyDesign.LightOutline,
                    outlineVariant = FamilyDesign.LightOutlineVariant
                ),
                shapes = Shapes(
                    small = RoundedCornerShape(FamilyDesign.ControlRadiusDp.dp),
                    medium = RoundedCornerShape(FamilyDesign.CardRadiusDp.dp),
                    large = RoundedCornerShape(FamilyDesign.SheetRadiusDp.dp)
                )
            ) {
                CompositionLocalProvider(
                    LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
                ) {
                    FamilyApp(
                    trackingGranted = trackingGranted,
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
                        if (!getSystemService(LocationManager::class.java).isLocationEnabled) {
                            pendingLocationServiceEnable = true
                            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        } else {
                            launchLocationPermissionRequest()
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
    // Адаптивная оболочка: на телефонах занимает всю ширину, на планшетах
    // ограничивает чрезмерно широкие формы и панели, сохраняя центрирование.
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val adaptiveWidth = maxWidth.coerceAtMost(840.dp)
        Box(Modifier.width(adaptiveWidth).fillMaxHeight()) {
            if (!signedIn) {
                AuthScreen(backend, onSuccess = { signedIn = true; hasProfile = backend.hasDeviceProfile() })
            } else if (!hasProfile) {
                DeviceProfileScreen(backend) { hasProfile = true }
            } else {
                FamilyHome(backend, trackingGranted, backgroundLocationGranted, notificationsGranted, requestNotifications, requestLocation, requestBackgroundLocation, startTracking, stopTracking, darkTheme, onDarkThemeChange) {
                    scope.launch {
                        runCatching { backend.setSharing(false) }
                        stopTracking()
                        backend.signOut()
                        signedIn = false
                    }
                }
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
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp).verticalScroll(rememberScrollState()),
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
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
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
    val compactNavigation = LocalConfiguration.current.screenWidthDp < 360
    var tab by remember { mutableIntStateOf(0) }
    var activeConversationId by remember { mutableStateOf<String?>(null) }
    var zoneSelectionRequested by remember { mutableStateOf(false) }
    var familyId by remember { mutableStateOf(backend.familyId()) }
    var familyName by remember { mutableStateOf("Моя семья") }
    var inviteCode by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf(backend.consumePendingInviteCode()) }
    var sharing by remember { mutableStateOf(false) }
    var pendingEnableSharing by remember { mutableStateOf(false) }
    var familyLoaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        try {
            val membership = backend.loadFamily()
            familyId = backend.familyId()
            val serverSharing = membership.optJSONObject(0)?.optBoolean("sharing_enabled", false) ?: false
            sharing = backend.reconcileSharingConsent(serverSharing)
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
    LaunchedEffect(sharing, trackingGranted, pendingEnableSharing) {
        // A user-started location foreground service can continue after the app
        // is backgrounded. "Allow all the time" is reserved for geofencing.
        if (pendingEnableSharing && trackingGranted) {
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
        } else if (sharing && trackingGranted) {
            startTracking()
        } else if (!sharing) {
            stopTracking()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Map, null) }, label = if (compactNavigation) null else { { Text("Карта") } })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.PeopleAlt, null) }, label = if (compactNavigation) null else { { Text("Семья") } })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.ChatBubbleOutline, null) }, label = if (compactNavigation) null else { { Text("Чат") } })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Route, null) }, label = if (compactNavigation) null else { { Text("Маршрут") } })
                NavigationBarItem(selected = tab == 4, onClick = { tab = 4 }, icon = { Icon(Icons.Default.Person, null) }, label = if (compactNavigation) null else { { Text("Профиль") } })
            }
        }
    ) { padding ->
        when (tab) {
            0 -> MapScreen(
                Modifier.padding(padding), backend, familyId, trackingGranted, sharing, backgroundLocationGranted,
                enableLocation = {
                    pendingEnableSharing = true
                    if (!trackingGranted) requestLocation()
                },
                requestBackgroundLocation = requestBackgroundLocation,
                startZoneSelection = zoneSelectionRequested,
                onZoneSelectionHandled = { zoneSelectionRequested = false },
                onSos = {
                    SosVoiceAlert.speakAttention(context)
                    scope.launch {
                        runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }
                            .onFailure { error = it.message }
                    }
                },
                error = error
            )
            1 -> FamilyScreen(
                Modifier.padding(padding), backend, familyId, familyName, { familyName = it },
                inviteCode, { inviteCode = it }, joinCode, { joinCode = it }, sharing,
                { enabled ->
                    if (enabled && !trackingGranted) {
                        pendingEnableSharing = true
                        requestLocation()
                    } else if (enabled) {
                        pendingEnableSharing = true
                    } else {
                        // Stop local tracking immediately on opt-out; do not wait for the server.
                        pendingEnableSharing = false
                        sharing = false
                        stopTracking()
                        scope.launch {
                            runCatching { backend.setSharing(false) }
                                .onSuccess { error = null }
                                .onFailure {
                                    error = it.message ?: "Передача координат выключена на этом телефоне; сервер пока не подтвердил изменение."
                                }
                        }
                    }
                },
                onFamilyChanged = { familyId = backend.familyId() },
                error = error,
                onError = { error = it }
            )
            2 -> ChatScreen(
                Modifier.padding(padding), backend, familyId, activeConversationId,
                { activeConversationId = it }, error
            ) { error = it }
            3 -> RoutePlannerScreen(Modifier.padding(padding), trackingGranted, backend) { conversationId ->
                activeConversationId = conversationId
                tab = 2
            }
            else -> MoreScreen(
                Modifier.padding(padding), backend, familyId, sharing, trackingGranted, backgroundLocationGranted,
                requestLocation, requestBackgroundLocation, darkTheme, onDarkThemeChange, notificationsGranted,
                requestNotifications, { activeConversationId = it }, { tab = 2 },
                { enabled ->
                    if (enabled && !trackingGranted) {
                        pendingEnableSharing = true
                        requestLocation()
                    } else if (enabled) {
                        pendingEnableSharing = true
                    } else {
                        pendingEnableSharing = false
                        sharing = false
                        stopTracking()
                        scope.launch {
                            runCatching { backend.setSharing(false) }
                                .onFailure { error = it.message ?: "Не удалось выключить передачу геопозиции" }
                        }
                    }
                },
                { zoneSelectionRequested = true; tab = 0 },
                onSos = {
                    SosVoiceAlert.speakAttention(context)
                    scope.launch {
                        runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }
                            .onFailure {
                                android.widget.Toast.makeText(context, it.message ?: "Не удалось отправить SOS", android.widget.Toast.LENGTH_LONG).show()
                            }
                    }
                },
                onSignOut = onSignOut
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun MapScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, granted: Boolean, sharing: Boolean, backgroundGranted: Boolean, enableLocation: () -> Unit, requestBackgroundLocation: () -> Unit, startZoneSelection: Boolean, onZoneSelectionHandled: () -> Unit, onSos: () -> Unit, error: String?) {
    var confirmSos by remember { mutableStateOf(false) }
    var mapStatus by remember { mutableStateOf<String?>(null) }
    var familyLocations by remember { mutableStateOf(emptyList<LocationPin>()) }
    var ownLocation by remember { mutableStateOf<LocationPin?>(null) }
    var chatMembers by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var selectedRecipientId by remember { mutableStateOf("") }
    var recipientMenuExpanded by remember { mutableStateOf(false) }
    var mapChatDraft by remember { mutableStateOf("") }
    var sendingMapMessage by remember { mutableStateOf(false) }
    var visualFlight by remember { mutableStateOf<MapMessageFlight?>(null) }
    var safeZones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    var zoneName by remember { mutableStateOf("") }
    var zoneRadius by remember { mutableFloatStateOf(FamilyDesign.DefaultSafeZoneRadiusMeters) }
    var zoneNotifyOnEnter by remember { mutableStateOf(true) }
    var zoneNotifyOnExit by remember { mutableStateOf(true) }
    var selectedZonePoint by remember { mutableStateOf<LatLng?>(null) }
    var editingZone by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var zoneToDelete by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var showZoneDialog by remember { mutableStateOf(false) }
    var selectingZonePoint by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val localDao = remember { LocalFamilyDatabase.get(context).familyDao() }
    LaunchedEffect(mapStatus) {
        mapStatus?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(startZoneSelection) {
        if (startZoneSelection) {
            when {
                familyId == null -> mapStatus = "Сначала создайте семейную группу на вкладке «Семья»."
                !granted -> { enableLocation(); mapStatus = "Разрешите доступ к геопозиции." }
                !sharing -> mapStatus = "Включите передачу геопозиции на вкладке «Семья», чтобы активировать безопасные зоны."
                !backgroundGranted -> { requestBackgroundLocation(); mapStatus = "Для безопасных зон нужно разрешить геолокацию «Всегда»." }
                else -> {
                    editingZone = null
                    zoneName = ""
                    zoneNotifyOnEnter = true
                    zoneNotifyOnExit = true
                    selectingZonePoint = true
                    selectedZonePoint = null
                    mapStatus = "Нажмите на карту, чтобы выбрать место зоны"
                }
            }
            onZoneSelectionHandled()
        }
    }
    LaunchedEffect(familyId, backgroundGranted, sharing, lifecycleOwner) {
        val id = familyId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { syncSafeZones(backend, localDao, id) }
                    .onSuccess { safeZones = it }
                    .onFailure {
                        safeZones = localDao.zones(id)
                        mapStatus = "Безопасные зоны пока не синхронизированы: ${it.message ?: "нет связи"}"
                    }
                if (backgroundGranted && sharing) {
                    runCatching { GeofenceRegistration(context).register(localDao.zones(id)) }
                        .onFailure { mapStatus = "Не удалось обновить контроль безопасных зон: ${it.message}" }
                } else {
                    runCatching { GeofenceRegistration(context).register(emptyList()) }
                }
                delay(60000)
            }
        }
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
            if (!hasLocationPermission) {
                ownLocation = null
                return@repeatOnLifecycle
            }
            val fused = LocationServices.getFusedLocationProviderClient(context)
            while (true) {
                try {
                    fused.lastLocation.addOnSuccessListener { cached ->
                        if (cached != null) {
                            ownLocation = LocationPin(backend.deviceProfileName()?.takeIf { it.isNotBlank() } ?: "Мой телефон", cached.latitude, cached.longitude, (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it >= 0 }, java.time.Instant.ofEpochMilli(cached.time).toString(), backend.deviceProfileId())
                        }
                    }
                    fused.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token)
                        .addOnSuccessListener { location ->
                            if (location != null) {
                                ownLocation = LocationPin(backend.deviceProfileName()?.takeIf { it.isNotBlank() } ?: "Мой телефон", location.latitude, location.longitude, (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it >= 0 }, java.time.Instant.ofEpochMilli(location.time).toString(), backend.deviceProfileId())
                            }
                        }
                } catch (_: SecurityException) {
                    ownLocation = null
                }
                delay(60000)
            }
        }
    }
    LaunchedEffect(visualFlight?.id, lifecycleOwner) {
        val flightId = visualFlight?.id ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            for (attempt in 0 until 24) {
                val flight = visualFlight ?: break
                if (flight.id != flightId || flight.status == "read") break
                runCatching {
                    val rows = backend.getMessages(flight.conversationId)
                    val row = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                        .firstOrNull { it.optString("id") == flight.messageId }
                    val nextStatus = when {
                        row == null -> flight.status
                        row.optString("delivered_at").isNotBlank() && flight.status == "sent" -> "delivered"
                        row.optString("read_at").isNotBlank() -> "read"
                        row.optString("delivered_at").isNotBlank() -> "delivered"
                        else -> "sent"
                    }
                    if (nextStatus != flight.status) visualFlight = flight.copy(status = nextStatus)
                }
                if (visualFlight?.status == "read") break
                delay(11_000)
            }
        }
    }
    LaunchedEffect(familyId, lifecycleOwner) {
        val id = familyId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    val ownProfileId = backend.deviceProfileId()
                    val members = backend.loadFamilyMembers()
                    chatMembers = (0 until members.length()).mapNotNull { index ->
                        val row = members.optJSONObject(index) ?: return@mapNotNull null
                        val profileId = row.optString("profile_id")
                        val name = row.optString("display_name").ifBlank { "Участник" }
                        if (profileId.isBlank() || profileId == ownProfileId) null else profileId to name
                    }
                    if (selectedRecipientId.isBlank() || chatMembers.none { it.first == selectedRecipientId }) {
                        selectedRecipientId = chatMembers.firstOrNull()?.first.orEmpty()
                    }
                    val rows = backend.loadFamilyLocations()
                    familyLocations = (0 until rows.length()).mapNotNull { index ->
                        rows.optJSONObject(index)
                            ?.takeUnless { row -> !ownProfileId.isNullOrBlank() && row.optString("profile_id") == ownProfileId }
                            ?.let { row ->
                                LocationPin(row.optString("display_name").ifBlank { "Участник" },
                                    row.optDouble("latitude"), row.optDouble("longitude"),
                                    if (row.isNull("battery_percent")) null else row.optInt("battery_percent"),
                                    row.optString("recorded_at").takeIf { it.isNotBlank() }
                                        ?: row.optString("updated_at").takeIf { it.isNotBlank() },
                                    row.optString("profile_id").takeIf { it.isNotBlank() })
                            }
                    }
                }.onFailure { mapStatus = it.message ?: "Не удалось обновить карту" }
                delay(30000)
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
                            localDao.markZoneDeleted(zone.id, System.currentTimeMillis())
                            safeZones = localDao.zones(zone.familyId)
                            backend.deleteSafeZone(zone.id)
                            localDao.hardDeleteZone(zone.id)
                            safeZones = localDao.zones(zone.familyId)
                            runCatching { GeofenceRegistration(context).register(safeZones) }
                            zoneToDelete = null
                        }.onFailure {
                            mapStatus = "Удаление сохранено на телефоне и будет синхронизировано при восстановлении связи."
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
                        valueRange = 25f..1000f,
                        steps = 35
                    )
                    selectedZonePoint?.let {
                        Text(
                            "Точка: %.5f, %.5f".format(it.latitude, it.longitude),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = zoneNotifyOnEnter, onCheckedChange = { zoneNotifyOnEnter = it })
                        Text("Оповещать при входе")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = zoneNotifyOnExit, onCheckedChange = { zoneNotifyOnExit = it })
                        Text("Оповещать при выходе")
                    }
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
                                val zone = (if (previous == null) {
                                    SafeZoneEditor.create(family, zoneName, point.latitude, point.longitude, zoneRadius)
                                } else {
                                    previous.copy(
                                        name = zoneName.trim(),
                                        latitude = point.latitude,
                                        longitude = point.longitude,
                                        radiusMeters = zoneRadius,
                                        createdAt = System.currentTimeMillis(),
                                        deletedAt = null
                                    )
                                }).copy(
                                    notifyOnEnter = zoneNotifyOnEnter,
                                    notifyOnExit = zoneNotifyOnExit
                                )
                                // Сохраняем зону независимо от доступности Android Geofencing.
                                localDao.putZone(zone)
                                safeZones = localDao.zones(family)
                                showZoneDialog = false
                                selectingZonePoint = false
                                editingZone = null
                                zoneName = ""
                                mapStatus = "Безопасная зона «${zone.name}» сохранена."
                                runCatching { backend.upsertSafeZone(zone) }
                                    .onFailure {
                                        mapStatus = "Зона сохранена на телефоне. Синхронизация с семьёй повторится при подключении к интернету."
                                    }
                                runCatching { GeofenceRegistration(context).register(localDao.zones(family)) }
                                    .onFailure {
                                        mapStatus = "Зона сохранена, но контроль геозоны не включён: ${it.message ?: "ошибка службы геолокации"}"
                                    }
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
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val mapHeight = maxHeight * if (maxHeight < 500.dp) 0.5f else 0.68f
        Column(Modifier.fillMaxSize()) {
            Card(Modifier.fillMaxWidth().height(mapHeight), shape = RoundedCornerShape(22.dp)) {
                MapLibreMap(
                    Modifier.fillMaxSize(),
                    familyLocations.filterNot { it.displayName == "Я (этот телефон)" } + listOfNotNull(ownLocation),
                    safeZones,
                    visualFlight = visualFlight,
                    onMapTap = { point ->
                        if (selectingZonePoint) {
                            selectedZonePoint = point
                            showZoneDialog = true
                            mapStatus = null
                        }
                    }
                )
            }
            Column(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        OutlinedButton(enabled = chatMembers.isNotEmpty() && !sendingMapMessage,
                            onClick = { recipientMenuExpanded = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                            Text(chatMembers.firstOrNull { it.first == selectedRecipientId }?.second ?: "Кому",
                                maxLines = 1, style = MaterialTheme.typography.labelLarge)
                            Icon(Icons.Default.ArrowDropDown, contentDescription = "Выбрать получателя")
                        }
                        DropdownMenu(expanded = recipientMenuExpanded, onDismissRequest = { recipientMenuExpanded = false }) {
                            chatMembers.forEach { member ->
                                DropdownMenuItem(text = { Text(member.second) },
                                    onClick = { selectedRecipientId = member.first; recipientMenuExpanded = false })
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(value = mapChatDraft, onValueChange = { mapChatDraft = it.take(5000) },
                        modifier = Modifier.weight(1f), placeholder = { Text("Сообщение") },
                        singleLine = true, enabled = chatMembers.isNotEmpty() && !sendingMapMessage)
                    Spacer(Modifier.width(4.dp))
                    Button(enabled = InputValidation.isMessageValid(mapChatDraft) &&
                        selectedRecipientId.isNotBlank() && !sendingMapMessage,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
                        onClick = {
                            val text = mapChatDraft.trim()
                            val recipient = chatMembers.firstOrNull { it.first == selectedRecipientId } ?: return@Button
                            val origin = ownLocation
                            val target = familyLocations.firstOrNull { it.profileId == recipient.first }
                            mapChatDraft = ""
                            sendingMapMessage = true
                            scope.launch {
                                runCatching {
                                    val conversation = backend.createDirectConversation(recipient.first)
                                    val sent = backend.sendMessage(conversation, text)
                                    val messageId = sent.optString("value")
                                    check(messageId.isNotBlank()) { "Сервер не подтвердил отправку сообщения" }
                                    if (origin != null && target != null) {
                                        visualFlight = MapMessageFlight(java.util.UUID.randomUUID().toString(), messageId,
                                            conversation, LatLng(origin.latitude, origin.longitude),
                                            LatLng(target.latitude, target.longitude), recipient.second)
                                        mapStatus = null
                                    } else {
                                        mapStatus = "Сообщение отправлено. Полёт голубя появится, когда будут доступны координаты обоих телефонов."
                                    }
                                }.onFailure { mapStatus = it.message ?: "Не удалось отправить сообщение" }
                                sendingMapMessage = false
                            }
                        }) {
                        if (sendingMapMessage) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else {
                            Icon(Icons.Default.Send, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Отправить", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                SmallFloatingActionButton(
                    onClick = { confirmSos = true },
                    containerColor = Coral,
                    contentColor = Color.White
                ) { Icon(Icons.Default.Sos, contentDescription = "Отправить сигнал SOS") }

            }
        }
    }
}

private suspend fun syncSafeZones(
    backend: FamilyBackend,
    dao: LocalFamilyDao,
    familyId: String
): List<SafeZoneEntity> {
    val local = dao.allZones(familyId)
    val remote = backend.loadSafeZones()
    val remoteById = (0 until remote.length()).mapNotNull { remote.optJSONObject(it) }
        .associateBy { it.optString("id") }

    local.filter { it.deletedAt != null }.forEach { zone ->
        backend.deleteSafeZone(zone.id)
        dao.hardDeleteZone(zone.id)
    }

    local.filter { it.deletedAt == null }.forEach { zone ->
        val server = remoteById[zone.id]
        when {
            server == null -> backend.upsertSafeZone(zone)
            !server.isNull("deleted_at") -> dao.hardDeleteZone(zone.id)
            zone.createdAt > (parseServerTime(server.optString("updated_at")) ?: 0L) ->
                backend.upsertSafeZone(zone)
        }
    }

    val latest = backend.loadSafeZones()
    dao.deleteZones(familyId)
    for (index in 0 until latest.length()) {
        val row = latest.optJSONObject(index) ?: continue
        if (!row.isNull("deleted_at")) continue
        val id = row.optString("id").takeIf { it.isNotBlank() } ?: continue
        val updatedAt = parseServerTime(row.optString("updated_at"))
            ?: parseServerTime(row.optString("created_at"))
            ?: System.currentTimeMillis()
        dao.putZone(
            SafeZoneEntity(
                id = id,
                familyId = familyId,
                name = row.optString("name"),
                latitude = row.optDouble("latitude"),
                longitude = row.optDouble("longitude"),
                radiusMeters = row.optDouble("radius_meters").toFloat(),
                enabled = row.optBoolean("enabled", true),
                notifyOnEnter = row.optBoolean("notify_on_enter", true),
                notifyOnExit = row.optBoolean("notify_on_exit", true),
                createdAt = updatedAt
            )
        )
    }
    return dao.zones(familyId)
}

private fun parseServerTime(value: String?): Long? =
    value?.takeIf { it.isNotBlank() && it != "null" }?.let {
        runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
    }

private fun isLocationStale(recordedAt: String?, maxAgeMinutes: Long = 5): Boolean {
    val recorded = parseServerTime(recordedAt) ?: return true
    return System.currentTimeMillis() - recorded > maxAgeMinutes * 60_000L
}

private fun formatChatTimestamp(value: String): String =
    runCatching {
        java.time.Instant.parse(value).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss"))
    }.getOrDefault(value)

private fun formatMemberLastSeen(value: String?): String {
    val timestamp = parseServerTime(value) ?: return "Недавно"
    val age = System.currentTimeMillis() - timestamp
    if (age > 24L * 60L * 60L * 1000L || age < -5L * 60L * 1000L) return "Недавно"
    return java.time.Instant.ofEpochMilli(timestamp).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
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
    var familyLocations by remember { mutableStateOf(JSONArray()) }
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
    LaunchedEffect(familyId, lifecycleOwner) {
        if (familyId != null) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    runCatching {
                        familyMembers = backend.loadFamilyMembers()
                        familyLocations = backend.loadFamilyLocations()
                    }.onFailure { onError(it.message ?: "Не удалось обновить данные семьи") }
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
            var membersExpanded by remember { mutableStateOf(false) }
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = { membersExpanded = !membersExpanded }
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Участники семьи (${familyMembers.length()})", modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Icon(if (membersExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (membersExpanded) "Свернуть список" else "Развернуть список")
                    }
                    if (membersExpanded) {
                        Spacer(Modifier.height(8.dp))
                        for (index in 0 until familyMembers.length()) {
                            val member = familyMembers.optJSONObject(index) ?: continue
                            val profileId = member.optString("profile_id").ifBlank { member.optString("user_id") }
                            val location = (0 until familyLocations.length()).mapNotNull { familyLocations.optJSONObject(it) }
                                .firstOrNull { it.optString("profile_id") == profileId }
                            val locationStatus = if (!member.optBoolean("sharing_enabled", false)) {
                                "Передача координат выключена"
                            } else {
                                "Последний раз: ${formatMemberLastSeen(location?.optString("recorded_at"))}"
                            }
                            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                        Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.padding(12.dp),
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(member.optString("display_name", "Участник"), style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.SemiBold)
                                        Text(locationStatus, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall)
                                        location?.let {
                                            if (!it.isNull("battery_percent")) {
                                                Text("Заряд: ${it.optInt("battery_percent")}%",
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                    Icon(
                                        if (member.optBoolean("sharing_enabled", false)) Icons.Default.LocationOn else Icons.Default.LocationOff,
                                        contentDescription = null,
                                        tint = if (member.optBoolean("sharing_enabled", false)) FamilyDesign.Success
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}


@Composable
private fun ChatScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, initialConversationId: String?, onConversationIdChange: (String) -> Unit, error: String?, onError: (String) -> Unit) {
    var conversationId by remember { mutableStateOf(initialConversationId) }
    var messages by remember { mutableStateOf(listOf<ChatLine>()) }
    var draft by remember { mutableStateOf("") }
    var showClearDialog by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ownDisplayName = remember { backend.deviceProfileName().orEmpty() }
    val chatListState = rememberLazyListState()
    LaunchedEffect(familyId) {
        if (familyId != null && conversationId == null) {
            runCatching { backend.familyConversationId() }
                .onSuccess { conversationId = it; onConversationIdChange(it) }
                .onFailure { onError(it.message ?: "Чат недоступен") }
        }
    }
    LaunchedEffect(initialConversationId) {
        if (initialConversationId != null && initialConversationId != conversationId) conversationId = initialConversationId
    }
    LaunchedEffect(messages.lastOrNull()?.id) {
        if (messages.isNotEmpty()) chatListState.animateScrollToItem(messages.lastIndex)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(conversationId, lifecycleOwner) {
        val id = conversationId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    val rows = backend.getMessages(id)
                    messages = (0 until rows.length()).mapNotNull { i ->
                        rows.optJSONObject(i)?.let { row ->
                            ChatLine(
                                row.optString("id"),
                                row.optString("sender_name", "Участник"),
                                row.optString("body"),
                                row.optString("attachment_path").takeIf { it.isNotBlank() },
                                row.optString("attachment_name").takeIf { it.isNotBlank() },
                                row.optString("attachment_mime").takeIf { it.isNotBlank() },
                                    row.optString("created_at")
                            )
                        }
                    }
                    backend.markMessagesDelivered(id)
                    delay(2500)
                    backend.markMessagesRead(id)
                }.onFailure { onError(it.message ?: "Не удалось загрузить чат") }
                delay(45000)
            }
        }
    }
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Очистить диалог?") },
            text = { Text("Вся переписка этого чата будет удалена у всех участников. Восстановить её нельзя.") },
            confirmButton = {
                TextButton(enabled = !clearing, onClick = {
                    showClearDialog = false
                    scope.launch {
                        val id = conversationId ?: return@launch
                        clearing = true
                        try {
                            backend.clearConversation(id)
                            messages = emptyList()
                        } catch (e: Exception) {
                            onError(e.message ?: "Не удалось очистить диалог")
                        } finally {
                            clearing = false
                        }
                    }
                }) { Text(if (clearing) "Очищаем…" else "Очистить у всех") }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("Отмена") } }
        )
    }
    Column(modifier.fillMaxSize().padding(16.dp).imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Чаты", modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            IconButton(enabled = conversationId != null && !clearing, onClick = { showClearDialog = true }) {
                Icon(Icons.Default.DeleteSweep, contentDescription = "Очистить диалог")
            }
        }
        if (familyId == null) Text("Сначала создайте семью или вступите по коду.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(state = chatListState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(messages, key = { it.id }) { message ->
                val isMine = message.senderName == ownDisplayName
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
                ) {
                    Card(
                        Modifier.widthIn(max = 320.dp).padding(vertical = 4.dp),
                        shape = RoundedCornerShape(FamilyDesign.CardRadiusDp.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isMine) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(
                                message.senderName,
                                color = if (isMine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(formatChatTimestamp(message.createdAt), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                            Text(message.body, color = if (isMine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f),
                placeholder = { Text(if (clearing) "Очистка чата…" else "Сообщение") },
                enabled = conversationId != null && !clearing)
            Button(
                enabled = InputValidation.isMessageValid(draft) && conversationId != null && !clearing,
                onClick = {
                    val text = draft.trim()
                    draft = ""
                    scope.launch {
                        runCatching {
                            val id = conversationId ?: error("Чат не выбран")
                            backend.sendMessage(id, text)
                            val rows = backend.getMessages(id)
                            messages = (0 until rows.length()).mapNotNull { index ->
                                rows.optJSONObject(index)?.let { row ->
                                    ChatLine(row.optString("id"), row.optString("sender_name", "Участник"),
                                        row.optString("body"), row.optString("attachment_path").takeIf { it.isNotBlank() },
                                        row.optString("attachment_name").takeIf { it.isNotBlank() },
                                        row.optString("attachment_mime").takeIf { it.isNotBlank() },
                                        row.optString("created_at"))
                                }
                            }
                        }.onFailure { onError(it.message ?: "Не отправлено") }
                    }
                }
            ) {
                Icon(Icons.Default.Send, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Отправить")
            }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}


@Composable
private fun MoreScreen(
    modifier: Modifier, backend: FamilyBackend, familyId: String?, sharing: Boolean,
    trackingGranted: Boolean, backgroundLocationGranted: Boolean,
    requestLocation: () -> Unit, requestBackgroundLocation: () -> Unit,
    darkTheme: Boolean, onDarkThemeChange: (Boolean) -> Unit, notificationsGranted: Boolean,
    requestNotifications: () -> Unit, onSelectConversation: (String) -> Unit,
    onOpenChats: () -> Unit, onSharingChange: (Boolean) -> Unit,
    onAddSafeZone: () -> Unit, onSos: () -> Unit, onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    var familyChatMembers by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var selectedDirectProfileId by remember { mutableStateOf("") }
    var directMemberMenuExpanded by remember { mutableStateOf(false) }
    var chatBusy by remember { mutableStateOf(false) }
    var confirmSos by remember { mutableStateOf(false) }
    var batteryExempt by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    val zoneDao = remember { LocalFamilyDatabase.get(context).familyDao() }
    val familyPreferences = remember { context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE) }
    var sosVoiceEnabled by remember { mutableStateOf(familyPreferences.getBoolean("sos_voice_enabled", true)) }
    var profileSafeZones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    LaunchedEffect(familyId) {
        if (familyId != null) runCatching {
            val rows = backend.loadFamilyMembers()
            val ownId = backend.deviceProfileId()
            familyChatMembers = (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val id = row.optString("profile_id")
                val name = row.optString("display_name").ifBlank { "Участник" }
                if (id.isBlank() || id == ownId) null else id to name
            }
            if (familyChatMembers.none { it.first == selectedDirectProfileId }) {
                selectedDirectProfileId = familyChatMembers.firstOrNull()?.first.orEmpty()
            }
        }
    }
    LaunchedEffect(familyId, lifecycleOwner) {
        val id = familyId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { syncSafeZones(backend, zoneDao, id) }
                profileSafeZones = zoneDao.allZones(id).filter { it.deletedAt == null }
                delay(30_000)
            }
        }
    }
    fun saveProfileZone(zone: SafeZoneEntity) {
        val id = familyId ?: return
        val updatedZone = zone.copy(createdAt = System.currentTimeMillis())
        scope.launch {
            zoneDao.putZone(updatedZone)
            profileSafeZones = zoneDao.allZones(id).filter { it.deletedAt == null }
            runCatching { backend.upsertSafeZone(updatedZone) }
                .onFailure { android.widget.Toast.makeText(context, "Изменение сохранено на телефоне; синхронизация повторится позже.", android.widget.Toast.LENGTH_LONG).show() }
            runCatching { GeofenceRegistration(context).register(zoneDao.zones(id)) }
                .onFailure { android.widget.Toast.makeText(context, "Зона сохранена, но контроль геозоны не включён: ${it.message}", android.widget.Toast.LENGTH_LONG).show() }
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryExempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (confirmSos) {
        AlertDialog(
            onDismissRequest = { confirmSos = false },
            title = { Text("Отправить сигнал SOS?") },
            text = { Text("Участники семьи получат экстренное уведомление с последней доступной геопозицией.") },
            confirmButton = {
                TextButton(onClick = { confirmSos = false; onSos() }) { Text("Отправить SOS") }
            },
            dismissButton = { TextButton(onClick = { confirmSos = false }) { Text("Отмена") } }
        )
    }
    Column(modifier.fillMaxSize().padding(FamilyDesign.PageMarginDp.dp).verticalScroll(rememberScrollState())) {
        Text("Профиль", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), shape = RoundedCornerShape(FamilyDesign.CardRadiusDp.dp)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.padding(14.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(backend.deviceProfileName().orEmpty().ifBlank { "Участник семьи" },
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Профиль этого телефона", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text("Безопасность", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LocationOn, contentDescription = null,
                        tint = if (trackingGranted) FamilyDesign.Success else MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Доступ к геолокации", fontWeight = FontWeight.SemiBold)
                        Text(if (trackingGranted) "Разрешён при использовании приложения" else "Не разрешён",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Передача координат семье", fontWeight = FontWeight.SemiBold)
                        Text(if (sharing) "Включена" else "Выключена",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = sharing, onCheckedChange = onSharingChange)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Place, contentDescription = null,
                        tint = if (backgroundLocationGranted && sharing) FamilyDesign.Success else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Автоматические безопасные зоны", fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                !sharing -> "Приостановлены: включите передачу координат"
                                backgroundLocationGranted -> "Разрешение «Всегда» получено"
                                else -> "Нужно разрешение «Всегда»"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (!trackingGranted) {
                    OutlinedButton(onClick = requestLocation, modifier = Modifier.fillMaxWidth()) {
                        Text("Разрешить доступ к геолокации")
                    }
                }
                if (!backgroundLocationGranted) {
                    OutlinedButton(onClick = requestBackgroundLocation, modifier = Modifier.fillMaxWidth()) {
                        Text("Разрешить геолокацию «Всегда» для безопасных зон")
                    }
                }
                if (!notificationsGranted) {
                    OutlinedButton(onClick = requestNotifications, modifier = Modifier.fillMaxWidth()) {
                        Text("Разрешить уведомления")
                    }
                }
                OutlinedButton(onClick = onAddSafeZone, enabled = familyId != null, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.AddLocationAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Управлять безопасными зонами")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Голосовая тревога SOS", fontWeight = FontWeight.SemiBold)
                        Text("При тревоге произносится: «Внимание! Внимание!»",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = sosVoiceEnabled,
                        onCheckedChange = {
                            sosVoiceEnabled = it
                            familyPreferences.edit().putBoolean("sos_voice_enabled", it).apply()
                        }
                    )
                }
                OutlinedButton(onClick = { SosVoiceAlert.speakAttention(context, ignorePreference = true) },
                    modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Проверить голосовое оповещение")
                }
                Button(
                    onClick = { confirmSos = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Default.Sos, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Отправить сигнал SOS")
                }
            }
        }
        Text("Настройки", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Геопозиция передаётся только после явного согласия.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Тёмная тема", fontWeight = FontWeight.SemiBold)
                Text("Сохранится на этом телефоне", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = darkTheme, onCheckedChange = onDarkThemeChange)
        }
        Spacer(Modifier.height(18.dp))
        Spacer(Modifier.height(18.dp))
        Text("Безопасные зоны", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Здесь можно включать зоны и отдельно настраивать оповещения при входе и выходе.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        if (profileSafeZones.isEmpty()) {
            Text("Пока нет сохранённых зон.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        profileSafeZones.forEach { zone ->
            Card(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(zone.name, fontWeight = FontWeight.SemiBold)
                            Text("Радиус: ${zone.radiusMeters.toInt()} м",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = zone.enabled,
                            onCheckedChange = { saveProfileZone(zone.copy(enabled = it)) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Вход", modifier = Modifier.weight(1f))
                        Switch(checked = zone.notifyOnEnter,
                            onCheckedChange = { saveProfileZone(zone.copy(notifyOnEnter = it)) })
                        Spacer(Modifier.width(12.dp))
                        Text("Выход")
                        Switch(checked = zone.notifyOnExit,
                            onCheckedChange = { saveProfileZone(zone.copy(notifyOnExit = it)) })
                    }
                }
            }
        }
        OutlinedButton(onClick = onAddSafeZone, enabled = familyId != null, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.AddLocationAlt, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Добавить безопасную зону")
        }
        Spacer(Modifier.height(18.dp))
        Text("Личный чат", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth()) {
            OutlinedButton(
                enabled = familyChatMembers.isNotEmpty() && !chatBusy,
                onClick = { directMemberMenuExpanded = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(familyChatMembers.firstOrNull { it.first == selectedDirectProfileId }?.second
                    ?: "Выберите участника семьи")
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.ArrowDropDown, contentDescription = "Выбрать участника")
            }
            DropdownMenu(expanded = directMemberMenuExpanded, onDismissRequest = { directMemberMenuExpanded = false }) {
                familyChatMembers.forEach { member ->
                    DropdownMenuItem(text = { Text(member.second) }, onClick = {
                        selectedDirectProfileId = member.first
                        directMemberMenuExpanded = false
                    })
                }
            }
        }
        OutlinedButton(
            enabled = familyId != null && selectedDirectProfileId.isNotBlank() && !chatBusy,
            onClick = {
                scope.launch {
                    chatBusy = true
                    runCatching { backend.createDirectConversation(selectedDirectProfileId) }
                        .onSuccess { onSelectConversation(it); onOpenChats() }
                        .onFailure { android.widget.Toast.makeText(context, it.message ?: "Не удалось открыть личный чат", android.widget.Toast.LENGTH_LONG).show() }
                    chatBusy = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (chatBusy) "Открываем…" else "Открыть личный чат") }
        OutlinedButton(
            enabled = familyId != null && !chatBusy,
            onClick = {
                scope.launch {
                    chatBusy = true
                    runCatching { backend.familyConversationId() }
                        .onSuccess { onSelectConversation(it); onOpenChats() }
                        .onFailure { android.widget.Toast.makeText(context, it.message ?: "Семейный чат недоступен", android.widget.Toast.LENGTH_LONG).show() }
                    chatBusy = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Вернуться в семейный чат") }
        Spacer(Modifier.height(18.dp))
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

private fun createPigeonMarkerBitmap(context: Context, color: Int): Bitmap {
    val density = context.resources.displayMetrics.density
    val bitmap = Bitmap.createBitmap((44 * density).toInt(), (44 * density).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
    val pigeon = Path().apply {
        moveTo(6f * density, 25f * density)
        cubicTo(13f * density, 8f * density, 25f * density, 7f * density, 34f * density, 17f * density)
        lineTo(42f * density, 15f * density)
        lineTo(35f * density, 24f * density)
        cubicTo(29f * density, 35f * density, 15f * density, 35f * density, 6f * density, 25f * density)
        close()
    }
    canvas.drawPath(pigeon, paint)
    paint.color = android.graphics.Color.WHITE
    canvas.drawCircle(28f * density, 17f * density, 2f * density, paint)
    return bitmap
}

private fun createLocationMarkerBitmap(context: Context, displayName: String): Bitmap {
    val density = context.resources.displayMetrics.density
    val scaledDensity = context.resources.displayMetrics.scaledDensity
    val horizontalPadding = 10f * density
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 13f * scaledDensity
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val maxLabelWidth = 176f * density
    val rawLabel = displayName.trim().ifBlank { "Участник" }
    var label = rawLabel
    while (label.isNotEmpty() && labelPaint.measureText(label) > maxLabelWidth - horizontalPadding * 2f) {
        label = label.dropLast(1)
    }
    if (label != rawLabel) label = label.trimEnd() + "…"
    val textWidth = labelPaint.measureText(label)
    val width = (textWidth + horizontalPadding * 2f).coerceAtLeast(58f * density)
        .coerceAtMost(maxLabelWidth).toInt()
    val labelHeight = 27f * density
    val pointerHeight = 6f * density
    val dotRadius = 6f * density
    val dotCenterY = labelHeight + pointerHeight + dotRadius
    // Marker annotations are centered on their bitmap. Keep the dot at the bitmap center
    // by adding transparent space below it, so the geographic coordinate stays on the dot.
    val height = (dotCenterY * 2f).toInt()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(49, 94, 80)
        style = Paint.Style.FILL
    }
    val left = 0f
    val top = 0f
    val right = width.toFloat()
    val bottom = labelHeight
    canvas.drawRoundRect(left, top, right, bottom, 8f * density, 8f * density, backgroundPaint)
    val pointer = Path().apply {
        moveTo(width / 2f - 5f * density, bottom - 1f * density)
        lineTo(width / 2f + 5f * density, bottom - 1f * density)
        lineTo(width / 2f, bottom + pointerHeight)
        close()
    }
    canvas.drawPath(pointer, backgroundPaint)
    val baseline = (labelHeight - (labelPaint.ascent() + labelPaint.descent())) / 2f
    canvas.drawText(label, (width - textWidth) / 2f, baseline, labelPaint)
    val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(217, 130, 112)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(width / 2f, dotCenterY, dotRadius, dotPaint)
    val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    canvas.drawCircle(width / 2f, dotCenterY, dotRadius, outlinePaint)
    return bitmap
}

@Composable
private fun MapLibreMap(
    modifier: Modifier = Modifier,
    locations: List<LocationPin> = emptyList(),
    zones: List<SafeZoneEntity> = emptyList(),
    visualFlight: MapMessageFlight? = null,
    onMapTap: (LatLng) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val currentOnMapTap by rememberUpdatedState(onMapTap)
    val mapView = remember { mutableStateOf<MapView?>(null) }
    val nativeMap = remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    var flightProgress by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(visualFlight?.id) {
        if (visualFlight != null) {
            flightProgress = 0f
            while (flightProgress < 1f) {
                delay(70)
                flightProgress = (flightProgress + 0.035f).coerceAtMost(1f)
            }
        }
    }
    LaunchedEffect(visualFlight?.id, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        val flight = visualFlight ?: return@LaunchedEffect
        val bounds = LatLngBounds.Builder().include(flight.from).include(flight.to).build()
        val padding = (64 * context.resources.displayMetrics.density).toInt()
        runCatching { map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, padding)) }
    }
    LaunchedEffect(locations, zones, nativeMap.value, visualFlight, flightProgress) {
        val map = nativeMap.value ?: return@LaunchedEffect
        map.clear()
        locations.forEach { pin ->
            map.addMarker(
                MarkerOptions()
                    .position(LatLng(pin.latitude, pin.longitude))
                    // MapLibre's default title is only shown after tapping the marker.
                    // A bitmap icon keeps the member name permanently visible above the location dot.
                    .icon(IconFactory.getInstance(context).fromBitmap(createLocationMarkerBitmap(context, pin.displayName)))
                    .title(pin.displayName)
                    .snippet(
                        listOfNotNull(
                            pin.battery?.let { "Заряд: $it%" },
                            pin.recordedAt?.let { "Последнее обновление: ${formatChatTimestamp(it)}" },
                            if (isLocationStale(pin.recordedAt)) "Это последнее известное местоположение" else null
                        ).joinToString("\n").ifBlank { "Геопозиция" }
                    )
            )
        }
        zones.forEach { zone ->
            val center = LatLng(zone.latitude, zone.longitude)
            map.addPolygon(PolygonOptions().addAll(safeZoneCircle(center, zone.radiusMeters))
                .fillColor(android.graphics.Color.argb(82, 28, 145, 105))
                .strokeColor(android.graphics.Color.rgb(18, 112, 82)))
        }
        visualFlight?.let { flight ->
            val color = when (flight.status) {
                "delivered" -> android.graphics.Color.rgb(239, 139, 36)
                "read" -> android.graphics.Color.rgb(37, 155, 92)
                else -> android.graphics.Color.rgb(39, 151, 235)
            }
            map.addPolyline(PolylineOptions().add(flight.from, flight.to).color(color).width(3.5f))
            val lat = flight.from.latitude + (flight.to.latitude - flight.from.latitude) * flightProgress
            val lon = flight.from.longitude + (flight.to.longitude - flight.from.longitude) * flightProgress
            map.addMarker(MarkerOptions().position(LatLng(lat, lon))
                .icon(IconFactory.getInstance(context).fromBitmap(createPigeonMarkerBitmap(context, color)))
                .title("Сообщение для __RECIPIENT__".replace("__RECIPIENT__", flight.recipient)))
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
    AndroidView(modifier = modifier, factory = { ctx ->
        MapLibre.getInstance(ctx)
        MapView(ctx).apply {
            mapView.value = this
            onCreate(null)
            getMapAsync { map ->
                map.setStyle(OnlineMapConfig.STYLE_URL) { style ->
                    nativeMap.value = map
                    map.cameraPosition = CameraPosition.Builder().target(LatLng(46.4825, 30.7233)).zoom(12.0).bearing(0.0).tilt(0.0).build()
                    map.addOnMapClickListener { point ->
                        currentOnMapTap(point)
                        true
                    }
                }
            }
        } })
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
