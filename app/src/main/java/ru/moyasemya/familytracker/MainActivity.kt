package ru.moyasemya.familytracker

import android.Manifest
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationCallback
import android.os.Looper
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.PowerManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.annotations.IconFactory
import org.maplibre.android.annotations.PolygonOptions
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.expressions.Expression

private data class LocationPin(val displayName: String, val latitude: Double, val longitude: Double, val battery: Int?, val profileId: String? = null)
private data class ChatLine(
    val id: String,
    val senderId: String,
    val senderName: String,
    val body: String,
    val translatedBody: String? = null,
    val deliveryStatus: String? = null,
    val recipientCount: Int = 0,
    val deliveredCount: Int = 0,
    val readCount: Int = 0
)

class MainActivity : ComponentActivity() {
    var pendingPushConversationId by mutableStateOf<String?>(null)
        private set
    var pendingPushType by mutableStateOf<String?>(null)
        private set

    fun consumePendingPush() {
        pendingPushConversationId = null
        pendingPushType = null
        intent?.removeExtra("family_push_conversation_id")
        intent?.removeExtra("family_push_type")
    }

    private var trackingGranted by mutableStateOf(false)
    private var backgroundLocationGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(Build.VERSION.SDK_INT < 33)
    private var darkTheme by mutableStateOf(true)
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
        pendingPushConversationId = intent.getStringExtra("family_push_conversation_id")
        pendingPushType = intent.getStringExtra("family_push_type")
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingPushConversationId = intent.getStringExtra("family_push_conversation_id")
        pendingPushType = intent.getStringExtra("family_push_type")
        openUpdateDownloadIfRequested(intent)
        FamilyAppUpdateWorker.schedule(this)
        notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        captureInviteIntent(intent)
        darkTheme = getSharedPreferences("family_preferences", MODE_PRIVATE).getBoolean("dark_theme", true)
        val foregroundGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // Foreground location service is started while the app is visible.
        trackingGranted = foregroundGranted
        backgroundLocationGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        setContent {
            FamilyTrackerTheme(darkTheme) {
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
    val greetingPreferences = remember { context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE) }
    val today = remember { java.time.LocalDate.now().toString() }
    var signedIn by remember { mutableStateOf(backend.hasSession()) }
    var hasProfile by remember { mutableStateOf(backend.hasDeviceProfile()) }
    var showDailyGreeting by remember {
        mutableStateOf(greetingPreferences.getString("daily_greeting_date", null) != today)
    }
    var showGeminiScreen by remember { mutableStateOf(false) }

    LaunchedEffect(showDailyGreeting, signedIn, hasProfile) {
        if (signedIn && hasProfile && showDailyGreeting) {
            // Mark the date as soon as the welcome screen is presented, so
            // reopening the app cannot repeat the greeting that same day.
            greetingPreferences.edit().putString("daily_greeting_date", today).apply()
        }
    }

    if (!signedIn) {
        AuthScreen(backend, onSuccess = { signedIn = true; hasProfile = backend.hasDeviceProfile() })
    } else if (!hasProfile) {
        DeviceProfileScreen(backend) { hasProfile = true }
    } else if (showGeminiScreen) {
        FamilyGeminiScreen(backend = backend, onBack = { showGeminiScreen = false })
    } else if (showDailyGreeting) {
        FamilyGreetingScreen(
            backend = backend,
            onContinue = { showDailyGreeting = false },
            onAskGemini = { showDailyGreeting = false; showGeminiScreen = true }
        )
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
        Text(tr("Как вас называть в семье?"), style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it.take(80) },
            label = { Text(tr("Ваше имя")) },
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
        ) { Text(tr(if (busy) "Сохраняем…" else "Продолжить")) }
    }
}

@Composable
private fun AuthScreen(backend: FamilyBackend, onSuccess: () -> Unit) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf(backend.pendingDeviceProfileName()) }
    var isRegistration by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showRecoveryNotice by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Icon(
                Icons.Default.FamilyRestroom,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(16.dp).size(34.dp)
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Моя семья",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Добро пожаловать",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            if (isRegistration) "Создайте общий логин и пароль для всей семьи."
            else "Войдите по общему логину и паролю, чтобы видеть близких на карте и общаться.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(22.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it.trim().lowercase() },
                    label = { Text(tr("Логин семьи")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it.take(80) },
                    label = { Text(tr("Ваше отображаемое имя на устройстве")) },
                    placeholder = { Text(tr("Например: Алексей")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(tr("Пароль")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (passwordVisible)
                        androidx.compose.ui.text.input.VisualTransformation.None
                    else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (passwordVisible) "Скрыть пароль" else "Показать пароль"
                            )
                        }
                    }
                )
                if (error != null) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    enabled = !busy && username.length >= 3 && password.length >= 8 &&
                        InputValidation.isDisplayNameValid(displayName),
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            try {
                                backend.authenticate(username, password, isRegistration, displayName.trim())
                                if (!backend.hasDeviceProfile()) {
                                    backend.registerDeviceProfile(displayName.trim())
                                } else if (backend.deviceProfileName() != displayName.trim()) {
                                    backend.updateDeviceProfileName(displayName.trim())
                                }
                                onSuccess()
                            } catch (e: Exception) {
                                error = e.message ?: "Не удалось выполнить вход"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape
                ) {
                    Text(
                        if (busy) "Подождите…"
                        else if (isRegistration) "Создать семейный профиль"
                        else "Войти в приложение"
                    )
                }
                TextButton(
                    onClick = { showRecoveryNotice = true },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(tr("Восстановить доступ"))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        TextButton(
            onClick = { isRegistration = !isRegistration; error = null },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (isRegistration) "Уже есть семейный профиль? Войти"
                else "Нет аккаунта? Создать семейный профиль"
            )
        }
        Text(
            "Все участники семьи используют один логин и пароль. На каждом телефоне указывается своё имя.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }

    if (showRecoveryNotice) {
        AlertDialog(
            onDismissRequest = { showRecoveryNotice = false },
            title = { Text(tr("Восстановление доступа")) },
            text = { Text(tr("Автоматическое восстановление пароля пока не подключено. Для смены пароля потребуется отдельная защищённая процедура на сервере.")) },
            confirmButton = {
                TextButton(onClick = { showRecoveryNotice = false }) { Text(tr("Понятно")) }
            }
        )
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
    var tab by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var showGemini by remember { mutableStateOf(false) }
    var selectedChatProfileId by remember { mutableStateOf<String?>(null) }
    var selectedChatConversationId by remember { mutableStateOf<String?>(null) }
    var familyId by remember { mutableStateOf(backend.familyId()) }
    var familyName by remember { mutableStateOf("Моя семья") }
    var inviteCode by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf(backend.consumePendingInviteCode()) }
    var sharing by remember { mutableStateOf(false) }
    var pendingEnableSharing by remember { mutableStateOf(false) }
    var familyLoaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val signOutSafely: () -> Unit = {
        FamilyPushManager.cancelRegistration(context)
        scope.launch {
            runCatching { backend.unregisterPushToken() }
            onSignOut()
        }
    }
    val hostActivity = context as? MainActivity
    val interfaceLanguage = FamilyLanguage.codeFor(
        context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
            .getString("interface_language", "Русский (основной)") ?: "Русский (основной)"
    )
    LaunchedEffect(interfaceLanguage) {
        listOf("Новое сообщение", "Сигнал SOS", "Сообщения семьи", "Сигналы SOS").forEach { label ->
            runCatching { FamilyLocalizer.translate(context, label, interfaceLanguage) }
        }
    }

    LaunchedEffect(hostActivity?.pendingPushConversationId, hostActivity?.pendingPushType) {
        val conversationId = hostActivity?.pendingPushConversationId
        when {
            !conversationId.isNullOrBlank() -> {
                selectedChatConversationId = conversationId
                selectedChatProfileId = null
                tab = 2
            }
            hostActivity?.pendingPushType == "sos" -> tab = 3
        }
        if (!conversationId.isNullOrBlank() || hostActivity?.pendingPushType == "sos") {
            hostActivity?.consumePendingPush()
        }
    }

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

    LaunchedEffect(familyId, familyLoaded) {
        if (familyLoaded && familyId != null && backend.hasDeviceProfile()) {
            FamilyPushManager.scheduleRegistration(context)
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
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Map, null) }, label = { Text(tr("Карта")) })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.PeopleAlt, null) }, label = { Text(tr("Семья")) })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.ChatBubbleOutline, null) }, label = { Text(tr("Чаты")) })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Security, null) }, label = { Text(tr("Защита")) })
                NavigationBarItem(selected = tab == 4, onClick = { tab = 4; showSettings = false }, icon = { Icon(Icons.Default.Person, null) }, label = { Text(tr("Профиль")) })
            }
        },
        floatingActionButton = {
            if (!showGemini) {
                ExtendedFloatingActionButton(
                    onClick = { showGemini = true },
                    icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                    text = { Text(tr("Gemini")) }
                )
            }
        }
    ) { padding ->
        if (showGemini) {
            FamilyGeminiScreen(backend = backend, onBack = { showGemini = false })
        } else when (tab) {
            0 -> MapScreen(
                Modifier.padding(padding), backend, familyId, trackingGranted, backgroundLocationGranted,
                onSelectRecipient = { profileId -> selectedChatProfileId = profileId; selectedChatConversationId = null; tab = 2 },
                onOpenSettings = { tab = 4; showSettings = true },
                enableLocation = {
                    pendingEnableSharing = true
                    if (!trackingGranted) requestLocation()
                },
                requestBackgroundLocation = requestBackgroundLocation,
                onSos = {
                scope.launch { runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }.onFailure { error = it.message } }
            }, error = error)
            1 -> FamilyScreen(Modifier.padding(padding), backend, familyId, familyName, { familyName = it }, inviteCode, { inviteCode = it }, joinCode, { joinCode = it },
                sharing, { enabled ->
                    if (enabled && !trackingGranted) {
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
            2 -> ChatScreen(Modifier.padding(padding), backend, familyId, error, selectedChatProfileId, selectedChatConversationId) { error = it }
            3 -> FamilySafetyScreen(
                modifier = Modifier.padding(padding),
                backend = backend,
                familyId = familyId,
                locationSharingEnabled = sharing,
                notificationsGranted = notificationsGranted,
                onOpenMap = { tab = 0 },
                onOpenGemini = { showGemini = true },
                onOpenSettings = { tab = 4; showSettings = true },
                onRequestNotifications = requestNotifications,
                onSendSos = {
                    speakFamilySosAlert(context)
                    scope.launch {
                        runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }
                            .onFailure { error = it.message }
                    }
                }
            )
            4 -> if (showSettings) {
                MoreScreen(
                    Modifier.padding(padding),
                    darkTheme,
                    onDarkThemeChange,
                    notificationsGranted,
                    requestNotifications,
                    signOutSafely,
                    onBack = { showSettings = false }
                )
            } else {
                FamilyProfileScreen(
                    modifier = Modifier.padding(padding),
                    displayName = backend.deviceProfileName().orEmpty(),
                    sharing = sharing,
                    onSharingChange = { enabled ->
                        if (enabled && !trackingGranted) {
                            pendingEnableSharing = true
                            requestLocation()
                        } else if (enabled) {
                            pendingEnableSharing = true
                        } else {
                            scope.launch {
                                runCatching { backend.setSharing(false) }
                                    .onSuccess {
                                        sharing = false
                                        stopTracking()
                                    }
                                    .onFailure { error = it.message }
                            }
                        }
                    },
                    onOpenSettings = { showSettings = true },
                    onSignOut = signOutSafely
                )
            }
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun MapScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, granted: Boolean, backgroundGranted: Boolean, onSelectRecipient: (String) -> Unit, onOpenSettings: () -> Unit, enableLocation: () -> Unit, requestBackgroundLocation: () -> Unit, onSos: () -> Unit, error: String?) {
    var confirmSos by remember { mutableStateOf(false) }
    var latestSos by remember { mutableStateOf("") }
    var mapStatus by remember { mutableStateOf<String?>(null) }
    var offlineMapBusy by remember { mutableStateOf(false) }
    var offlineMapStatus by remember { mutableStateOf<String?>(null) }
    var familyLocations by remember { mutableStateOf(emptyList<LocationPin>()) }
    var selectedMember by remember { mutableStateOf<LocationPin?>(null) }
    var routeResult by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var routeBusy by remember { mutableStateOf(false) }
    var routeMode by remember { mutableStateOf("auto") }
    var routeTarget by remember { mutableStateOf<LocationPin?>(null) }
    var showRoutePreview by remember { mutableStateOf(false) }
    var showNavigation by remember { mutableStateOf(false) }
    var routeCoordinates by remember { mutableStateOf(emptyList<LatLng>()) }
    var messageDraft by remember { mutableStateOf("") }
    var flightFrom by remember { mutableStateOf<LatLng?>(null) }
    var flightTo by remember { mutableStateOf<LatLng?>(null) }
    val doveProgress = remember { Animatable(0f) }
    var ownLocation by remember { mutableStateOf<LocationPin?>(null) }
    var safeZones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    var zoneName by remember { mutableStateOf("") }
    var zoneRadius by remember { mutableFloatStateOf(150f) }
    var selectedZonePoint by remember { mutableStateOf<LatLng?>(null) }
    var editingZone by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var zoneToDelete by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var showZoneDialog by remember { mutableStateOf(false) }
    var selectingZonePoint by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val localDao = remember { LocalFamilyDatabase.get(context).familyDao() }
    val connectivityManager = remember {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    }
    var networkAvailable by remember { mutableStateOf(false) }
    DisposableEffect(connectivityManager) {
        fun refreshNetworkState() {
            val network = connectivityManager.activeNetwork
            val capabilities = network?.let(connectivityManager::getNetworkCapabilities)
            networkAvailable = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshNetworkState()
            override fun onLost(network: Network) = refreshNetworkState()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refreshNetworkState()
        }
        refreshNetworkState()
        connectivityManager.registerDefaultNetworkCallback(callback)
        onDispose { connectivityManager.unregisterNetworkCallback(callback) }
    }
    val greetingPreferences = remember { context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE) }
    val greetingLanguage = FamilyLanguage.codeFor(
        greetingPreferences.getString("interface_language", "Русский (основной)") ?: "Русский (основной)"
    )
    val greetingDay = java.time.LocalDate.now().toString()
    val greetingPanelPreferenceKey = "daily_greeting_panel_visible_${greetingDay}_${greetingLanguage}"
    var greetingPanelVisible by remember(greetingDay, greetingLanguage) {
        mutableStateOf(greetingPreferences.getBoolean(greetingPanelPreferenceKey, true))
    }
    var greetingTitle by remember {
        mutableStateOf(greetingPreferences.getString("daily_greeting_title_$greetingLanguage", "").orEmpty())
    }
    var greetingMessage by remember {
        mutableStateOf(greetingPreferences.getString("daily_greeting_message_$greetingLanguage", "").orEmpty())
    }
    var greetingPoem by remember {
        mutableStateOf(greetingPreferences.getString("daily_poem_text_$greetingLanguage", "").orEmpty())
    }
    var showNotifications by remember { mutableStateOf(false) }
    LaunchedEffect(greetingLanguage) {
        var title = greetingPreferences.getString("daily_greeting_title_$greetingLanguage", "").orEmpty()
        var message = greetingPreferences.getString("daily_greeting_message_$greetingLanguage", "").orEmpty()
        var poem = greetingPreferences.getString("daily_poem_text_$greetingLanguage", "").orEmpty()
        if (greetingLanguage != "ru") {
            val sourceTitle = greetingPreferences.getString("daily_greeting_title_ru", "").orEmpty()
            val sourceMessage = greetingPreferences.getString("daily_greeting_message_ru", "").orEmpty()
            if (title.isBlank() && sourceTitle.isNotBlank()) {
                title = runCatching { FamilyLocalizer.translate(context, sourceTitle, greetingLanguage) }.getOrDefault(sourceTitle)
            }
            if (message.isBlank() && sourceMessage.isNotBlank()) {
                message = runCatching { FamilyLocalizer.translate(context, sourceMessage, greetingLanguage) }.getOrDefault(sourceMessage)
            }
        }
        if (poem.isBlank()) {
            val poemNumber = greetingPreferences.getInt("daily_poem_number", -1)
            if (poemNumber in 1..DailyPoemHistory.CORPUS_SIZE) {
                poem = runCatching { backend.dailyKhayyamPoem(poemNumber, greetingLanguage).optString("translation") }
                    .getOrDefault("")
            }
        }
        if (title.isNotBlank()) {
            greetingTitle = title
            greetingPreferences.edit().putString("daily_greeting_title_$greetingLanguage", title).apply()
        }
        if (message.isNotBlank()) {
            greetingMessage = message
            greetingPreferences.edit().putString("daily_greeting_message_$greetingLanguage", message).apply()
        }
        if (poem.isNotBlank()) {
            greetingPoem = poem
            greetingPreferences.edit().putString("daily_poem_text_$greetingLanguage", poem).apply()
        }
        repeat(8) {
            val refreshedTitle = greetingPreferences.getString("daily_greeting_title_$greetingLanguage", "").orEmpty()
            val refreshedMessage = greetingPreferences.getString("daily_greeting_message_$greetingLanguage", "").orEmpty()
            val refreshedPoem = greetingPreferences.getString("daily_poem_text_$greetingLanguage", "").orEmpty()
            if (refreshedTitle.isNotBlank()) greetingTitle = refreshedTitle
            if (refreshedMessage.isNotBlank()) greetingMessage = refreshedMessage
            if (refreshedPoem.isNotBlank()) greetingPoem = refreshedPoem
            if (refreshedMessage.isNotBlank() && refreshedPoem.isNotBlank()) return@LaunchedEffect
            delay(1000)
        }
    }
    LaunchedEffect(familyId, backgroundGranted) {
        val id = familyId ?: return@LaunchedEffect
        safeZones = localDao.zones(id)
        if (backgroundGranted) runCatching { GeofenceRegistration(context).restore(id) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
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
                            ownLocation = LocationPin("Я (этот телефон)", cached.latitude, cached.longitude, null)
                        }
                    }
                    fused.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token)
                        .addOnSuccessListener { location ->
                            if (location != null) {
                                ownLocation = LocationPin("Я (этот телефон)", location.latitude, location.longitude, null)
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
                runCatching {
                    val alerts = backend.loadSosAlerts()
                    latestSos = alerts.optJSONObject(0)?.let { it.optString("display_name", "Участник") + ": " + it.optString("message") }.orEmpty()
                    val rows = backend.loadFamilyLocations()
                    val ownProfileId = backend.deviceProfileId()
                    familyLocations = (0 until rows.length()).mapNotNull { index ->
                        rows.optJSONObject(index)
                            // The backend returns the current device's real display name, not a fixed placeholder.
                            // Filter by stable device profile ID to avoid drawing the same phone twice.
                            ?.takeUnless { row -> !ownProfileId.isNullOrBlank() && row.optString("profile_id") == ownProfileId }
                            ?.let { row ->
                                LocationPin(
                                    row.optString("display_name").ifBlank { "Участник" },
                                    row.optDouble("latitude"),
                                    row.optDouble("longitude"),
                                    if (row.isNull("battery_percent")) null else row.optInt("battery_percent"),
                                    row.optString("profile_id").takeIf { it.isNotBlank() }
                                )
                            }
                    }
                }
                delay(60000)
            }
        }
    }
    if (selectedMember != null) {
        val member = selectedMember!!
        val summary = routeResult?.optJSONObject("summary")
        val maneuvers = routeResult?.optJSONArray("maneuvers") ?: JSONArray()
        AlertDialog(
            onDismissRequest = { selectedMember = null; routeResult = null; routeCoordinates = emptyList() },
            title = { Text(member.displayName) },
            text = {
                val memberSafeZone = safeZones.firstOrNull { zone ->
                    val distance = FloatArray(1)
                    android.location.Location.distanceBetween(
                        member.latitude, member.longitude, zone.latitude, zone.longitude, distance
                    )
                    distance[0] <= zone.radiusMeters
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Участник выбран на карте. Можно открыть личный чат или построить маршрут."))
                    Text(
                        tr("Заряд: ") + (member.battery?.let { "$it%" } ?: tr("нет данных")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        memberSafeZone?.let { tr("В безопасной зоне: ") + it.name } ?: tr("Сейчас вне сохранённых безопасных зон."),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (memberSafeZone != null) FamilyTrackerTokens.SafeZone else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = routeMode == "auto", onClick = { routeMode = "auto" }, label = { Text(tr("Авто")) })
                        FilterChip(selected = routeMode == "pedestrian", onClick = { routeMode = "pedestrian" }, label = { Text(tr("Пешком")) })
                        FilterChip(selected = routeMode == "bicycle", onClick = { routeMode = "bicycle" }, label = { Text(tr("Велосипед")) })
                    }
                    OutlinedTextField(
                        value = messageDraft,
                        onValueChange = { messageDraft = it.take(5000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Сообщение этому участнику")) },
                        enabled = !routeBusy,
                        minLines = 1,
                        maxLines = 3
                    )
                    if (routeBusy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(tr("Строим маршрут…"), style = MaterialTheme.typography.bodySmall)
                    }
                    if (routeResult != null) {
                        val distanceKm = summary?.optDouble("length", Double.NaN)
                        val durationSeconds = summary?.optDouble("time", Double.NaN)
                        if (distanceKm != null && distanceKm.isFinite()) {
                            Text(tr("Расстояние: %.1f км").format(distanceKm))
                        }
                        if (durationSeconds != null && durationSeconds.isFinite()) {
                            Text(tr("В пути: %d мин").format((durationSeconds / 60.0).toInt().coerceAtLeast(1)))
                        }
                        LazyColumn(Modifier.heightIn(max = 220.dp)) {
                            items(maneuvers.length()) { index ->
                                val maneuver = maneuvers.optJSONObject(index)
                                val instruction = maneuver?.optString("instruction").orEmpty()
                                if (instruction.isNotBlank()) {
                                    Text("${index + 1}. ${tr(instruction)}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    enabled = !member.profileId.isNullOrBlank(),
                    onClick = {
                        val profileId = member.profileId ?: return@TextButton
                        selectedMember = null
                        routeResult = null
                        routeCoordinates = emptyList()
                        onSelectRecipient(profileId)
                    }
                ) { Text(tr("Открыть чат")) }
                Button(
                    enabled = !routeBusy && !messageDraft.isBlank() && !member.profileId.isNullOrBlank() && ownLocation != null,
                    onClick = {
                        val profileId = member.profileId ?: return@Button
                        val origin = ownLocation ?: return@Button
                        val outgoing = messageDraft.trim()
                        routeBusy = true
                        scope.launch {
                            runCatching {
                                val conversation = backend.createDirectConversation(profileId)
                                backend.sendMessage(conversation, outgoing)
                            }.onSuccess {
                                messageDraft = ""
                                selectedMember = null
                                routeResult = null
                                flightFrom = LatLng(origin.latitude, origin.longitude)
                                flightTo = LatLng(member.latitude, member.longitude)
                                doveProgress.snapTo(0f)
                                doveProgress.animateTo(1f, animationSpec = tween(2200))
                                delay(250)
                                flightFrom = null
                                flightTo = null
                                doveProgress.snapTo(0f)
                            }.onFailure { mapStatus = it.message ?: "Не удалось отправить сообщение" }
                            routeBusy = false
                        }
                    }
                ) { Text(tr("Отправить голубем")) }
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        enabled = !routeBusy,
                        onClick = {
                            val origin = ownLocation
                            if (origin == null) {
                                mapStatus = "Не удалось определить ваше местоположение. Разрешите доступ к геолокации."
                            } else {
                                routeBusy = true
                                scope.launch {
                                    runCatching {
                                        backend.buildFamilyRoute(
                                            origin.latitude, origin.longitude,
                                            member.latitude, member.longitude, routeMode
                                        )
                                    }.onSuccess {
                                        routeResult = it
                                        routeCoordinates = FamilyRouteGeometry.decodeGeometry(it.optJSONArray("geometry")?.let { shapes -> (0 until shapes.length()).map(shapes::optString) }.orEmpty()).map { LatLng(it.first, it.second) }
                                    }
                                        .onFailure { mapStatus = it.message ?: "Не удалось построить маршрут" }
                                    routeBusy = false
                                }
                            }
                        }
                    ) { Text(tr(if (routeResult == null) "Маршрут" else "Обновить")) }
                    if (routeResult != null) {
                        TextButton(onClick = {
                            routeTarget = member
                            showRoutePreview = true
                            selectedMember = null
                        }) { Text(tr("Маршрут")) }
                    }
                }
            }
        )
    }
    if (zoneToDelete != null) {
        val target = zoneToDelete
        AlertDialog(
            onDismissRequest = { zoneToDelete = null },
            title = { Text(tr("Удалить безопасную зону?")) },
            text = { Text(tr("Зона «") + target?.name.orEmpty() + tr("» будет удалена с этого телефона.")) },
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
                }) { Text(tr("Удалить")) }
            },
            dismissButton = { TextButton(onClick = { zoneToDelete = null }) { Text(tr("Отмена")) } }
        )
    }
    if (showZoneDialog) {
        AlertDialog(
            onDismissRequest = { showZoneDialog = false; selectingZonePoint = false; editingZone = null },
            title = { Text(tr(if (editingZone == null) "Новая безопасная зона" else "Изменить безопасную зону")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = zoneName,
                        onValueChange = { zoneName = it },
                        label = { Text(tr("Название: дом, школа, работа…")) },
                        singleLine = true
                    )
                    Text(tr("Радиус: ") + zoneRadius.toInt() + tr(" м"))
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
                    Text(tr("Сохранить"))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showZoneDialog = false
                    selectingZonePoint = false
                    editingZone = null
                }) {
                    Text(tr("Отмена"))
                }
            }
        )
    }
    if (confirmSos) {
        var sosHoldProgress by remember { mutableFloatStateOf(0f) }
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { confirmSos = false; sosHoldProgress = 0f },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "Экстренная помощь",
                            color = FamilyTrackerTokens.SosAlert,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(28.dp))
                        Text(
                            "Сигнал SOS семье",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Удерживайте кнопку 3 секунды, чтобы отправить координаты и громкое уведомление.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(190.dp)) {
                            CircularProgressIndicator(
                                progress = { sosHoldProgress },
                                modifier = Modifier.fillMaxSize(),
                                color = FamilyTrackerTokens.SosAlert,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                strokeWidth = 8.dp
                            )
                            Surface(
                                shape = CircleShape,
                                color = FamilyTrackerTokens.SosAlert,
                                modifier = Modifier.size(148.dp).pointerInput(Unit) {
                                    kotlinx.coroutines.coroutineScope {
                                        detectTapGestures(
                                            onPress = {
                                                sosHoldProgress = 0f
                                                val startedAt = System.currentTimeMillis()
                                                val progressJob = launch {
                                                    while (System.currentTimeMillis() - startedAt < 3000L) {
                                                        sosHoldProgress = ((System.currentTimeMillis() - startedAt) / 3000f)
                                                            .coerceIn(0f, 1f)
                                                        delay(16)
                                                    }
                                                }
                                                val releasedEarly = withTimeoutOrNull(3000L) { tryAwaitRelease() } != null
                                                progressJob.cancelAndJoin()
                                                if (!releasedEarly) {
                                                    sosHoldProgress = 1f
                                                    confirmSos = false
                                                    if (context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
                                                            .getBoolean("sos_voice_alert", true)
                                                    ) {
                                                        speakFamilySosAlert(context)
                                                    }
                                                    onSos()
                                                } else {
                                                    sosHoldProgress = 0f
                                                }
                                            }
                                        )
                                    }
                                }
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(tr("SOS"), color = Color.White, fontWeight = FontWeight.ExtraBold,
                                        style = MaterialTheme.typography.headlineLarge)
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        Text(
                            "Кто получит сигнал",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Все участники вашей семьи",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = { confirmSos = false; sosHoldProgress = 0f },
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape
                    ) { Text(tr("Отмена")) }
                }
            }
        }
    }
    if (showNotifications) {
        AlertDialog(
            onDismissRequest = { showNotifications = false },
            title = { Text(tr("Уведомления")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (latestSos.isNotBlank()) {
                        Text(tr("Последний сигнал SOS"))
                        Text(latestSos)
                    } else {
                        Text(tr("Новых семейных тревог пока нет."))
                    }
                    Text(tr("Фоновые уведомления о сообщениях и SOS поступают на зарегистрированные устройства."))
                }
            },
            confirmButton = { TextButton(onClick = { showNotifications = false }) { Text(tr("Закрыть")) } }
        )
    }
    if (showNavigation && routeResult != null && routeTarget != null) {
        FamilyNavigationScreen(
            modifier = modifier,
            route = routeResult!!,
            destination = routeTarget!!,
            initialLocation = ownLocation?.let { LatLng(it.latitude, it.longitude) },
            routeCoordinates = routeCoordinates,
            onExit = {
                showNavigation = false
                routeResult = null
                routeCoordinates = emptyList()
                routeTarget = null
            }
        )
    } else if (showRoutePreview && routeResult != null && routeTarget != null) {
        FamilyRoutePreviewScreen(
            modifier = modifier,
            route = routeResult!!,
            origin = ownLocation?.let { LatLng(it.latitude, it.longitude) },
            destination = routeTarget!!,
            routeCoordinates = routeCoordinates,
            routeMode = routeMode,
            onBack = {
                showRoutePreview = false
                selectedMember = routeTarget
            },
            onModeSelected = { mode ->
                routeMode = mode
                val origin = ownLocation
                val target = routeTarget
                if (origin != null && target != null) {
                    routeBusy = true
                    scope.launch {
                        runCatching {
                            backend.buildFamilyRoute(
                                origin.latitude, origin.longitude,
                                target.latitude, target.longitude, mode
                            )
                        }.onSuccess {
                            routeResult = it
                            routeCoordinates = FamilyRouteGeometry.decodeGeometry(
                                it.optJSONArray("geometry")?.let { shapes -> (0 until shapes.length()).map(shapes::optString) }.orEmpty()
                            ).map { LatLng(it.first, it.second) }
                        }.onFailure { mapStatus = it.message ?: "Не удалось перестроить маршрут" }
                        routeBusy = false
                    }
                }
            },
            onStart = {
                showRoutePreview = false
                showNavigation = true
            },
            loading = routeBusy
        )
    } else {
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).background(if (networkAvailable) FamilyTrackerTokens.SafeZone else MaterialTheme.colorScheme.error, CircleShape))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(tr("Моя семья"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(tr(if (networkAvailable) "В сети" else "Нет соединения"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { showNotifications = true }) {
                    Icon(Icons.Default.Notifications, contentDescription = tr("Уведомления"))
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = tr("Настройки"))
                }
                Button(
                    onClick = { confirmSos = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FamilyTrackerTokens.SosAlert),
                    shape = CircleShape
                ) { Text("SOS", color = Color.White) }
            }
        }
        Text(tr("Карта близких"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (mapStatus != null) Text(mapStatus!!, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(14.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Card(Modifier.fillMaxSize(), shape = RoundedCornerShape(24.dp)) {
                MapLibreMap(
                    Modifier.fillMaxSize(),
                    familyLocations.filterNot { it.displayName == "Я (этот телефон)" } + listOfNotNull(ownLocation),
                    safeZones,
                    routeCoordinates = routeCoordinates,
                    flightFrom = flightFrom,
                    flightTo = flightTo,
                    flightProgress = doveProgress.value,
                    onMemberSelected = { pin -> routeTarget = pin; selectedMember = pin; routeResult = null; routeCoordinates = emptyList(); messageDraft = "" },
                    onMapTap = { point ->
                        if (selectingZonePoint) {
                            selectedZonePoint = point
                            showZoneDialog = true
                            mapStatus = null
                        }
                    }
                )
            }
            if (greetingPanelVisible && greetingMessage.isNotBlank()) {
                Card(
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(0.96f).padding(top = 10.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(greetingTitle.ifBlank { tr("Приветствие семьи") }, modifier = Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                            IconButton(onClick = {
                                speakFamilyText(context, listOf(greetingMessage, greetingPoem).filter { it.isNotBlank() }.joinToString(". "), greetingLanguage)
                            }) { Icon(Icons.Default.VolumeUp, contentDescription = tr("Прослушать приветствие")) }
                            IconButton(onClick = { greetingPanelVisible = false; greetingPreferences.edit().putBoolean(greetingPanelPreferenceKey, false).apply() }) {
                                Icon(Icons.Default.Close, contentDescription = tr("Закрыть приветствие"))
                            }
                        }
                        Text(greetingMessage, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                        if (greetingPoem.isNotBlank()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(tr("Ежедневное рубаи Омара Хайяма"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text("«$greetingPoem»", style = MaterialTheme.typography.bodySmall, maxLines = 3)
                        }
                    }
                }
            }
        }
        Button(
            enabled = !offlineMapBusy,
            onClick = {
                scope.launch {
                    offlineMapBusy = true
                    offlineMapStatus = "Подготовка карты Одессы…"
                    runCatching {
                        OfflineMapManager.downloadOdesa(context) { progress ->
                            scope.launch { offlineMapStatus = progress }
                        }
                    }.onSuccess {
                        offlineMapStatus = "Карта Одессы сохранена на этом телефоне."
                    }.onFailure {
                        offlineMapStatus = "Не удалось загрузить карту: ${it.message ?: "ошибка"}"
                    }
                    offlineMapBusy = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr(if (offlineMapBusy) "Загрузка карты…" else "Скачать карту Одессы для офлайн-режима")) }
        if (offlineMapStatus != null) {
            Text(offlineMapStatus!!, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(
            onClick = {
                if (familyId == null) {
                    mapStatus = "Сначала создайте семейную группу на вкладке «Семья»."
                } else if (!granted) {
                    enableLocation()
                    mapStatus = "Сначала разрешите доступ к геопозиции при использовании приложения"
                } else if (!backgroundGranted) {
                    requestBackgroundLocation()
                    mapStatus = "Для безопасных зон нужно отдельно разрешить геолокацию «Всегда». Передача местоположения семьи работает без этого разрешения."
                } else {
                    editingZone = null
                    zoneName = ""
                    selectingZonePoint = true
                    selectedZonePoint = null
                    mapStatus = "Нажмите на карту, чтобы выбрать место зоны"
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("Добавить безопасную зону")) }
        if (familyId == null) {
            Text(tr("Сначала создайте семейную группу на вкладке «Семья»."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (safeZones.isNotEmpty()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(10.dp)) {
                    Text(tr("Безопасные зоны") + " (${safeZones.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Column(Modifier.heightIn(max = 132.dp).verticalScroll(rememberScrollState())) {
                        safeZones.forEach { zone ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
                                    Text(zone.name, fontWeight = FontWeight.SemiBold)
                                    Text(tr("Радиус ") + zone.radiusMeters.toInt() + tr(" м"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                }
                                IconButton(onClick = {
                                    editingZone = zone
                                    zoneName = zone.name
                                    zoneRadius = zone.radiusMeters
                                    selectedZonePoint = LatLng(zone.latitude, zone.longitude)
                                    showZoneDialog = true
                                }) { Icon(Icons.Default.Edit, contentDescription = tr("Изменить зону")) }
                                IconButton(onClick = { zoneToDelete = zone }) { Icon(Icons.Default.Delete, contentDescription = tr("Удалить зону"), tint = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
        if (granted && ownLocation == null) {
            Text(tr("Ищем координаты этого телефона…"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (latestSos.isNotBlank()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(tr("Сигнал SOS: ") + latestSos, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.SemiBold)
            }
        }
        if (!granted) {
            Text(tr("Разрешите доступ к геопозиции при использовании приложения, чтобы включить передачу координат."),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Button(onClick = enableLocation, modifier = Modifier.fillMaxWidth()) { Text(tr("Разрешить геолокацию")) }
        } else if (!backgroundGranted) {
            Text(tr("Передача координат через активную службу работает без постоянного доступа. Разрешение «Всегда» нужно только для автоматических безопасных зон."),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (error != null) Text(tr(error), color = MaterialTheme.colorScheme.error)
    }
    }
}

@Composable
private fun FamilyRoutePreviewScreen(
    modifier: Modifier,
    route: org.json.JSONObject,
    origin: LatLng?,
    destination: LocationPin,
    routeCoordinates: List<LatLng>,
    routeMode: String,
    onBack: () -> Unit,
    onModeSelected: (String) -> Unit,
    onStart: () -> Unit,
    loading: Boolean
) {
    val summary = route.optJSONObject("summary")
    val distanceKm = summary?.optDouble("length", 0.0) ?: 0.0
    val durationSeconds = summary?.optDouble("time", 0.0) ?: 0.0
    val durationMinutes = (durationSeconds / 60.0).toInt().coerceAtLeast(1)
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = tr("Назад")) }
            Column(Modifier.weight(1f)) {
                Text(tr("Маршрут А → Б"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(destination.displayName, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).background(FamilyTrackerTokens.SafeZone, CircleShape))
                    Text(tr("Моё местоположение"), modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    Text(destination.displayName, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = routeMode == "auto", onClick = { onModeSelected("auto") }, label = { Text(tr("Авто")) })
            FilterChip(selected = routeMode == "pedestrian", onClick = { onModeSelected("pedestrian") }, label = { Text(tr("Пешком")) })
            FilterChip(selected = routeMode == "bicycle", onClick = { onModeSelected("bicycle") }, label = { Text(tr("Велосипед")) })
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Card(Modifier.fillMaxSize(), shape = RoundedCornerShape(22.dp)) {
                MapLibreMap(
                    modifier = Modifier.fillMaxSize(),
                    locations = listOfNotNull(
                        origin?.let { LocationPin("Вы", it.latitude, it.longitude, null) },
                        LocationPin(destination.displayName, destination.latitude, destination.longitude, destination.battery, destination.profileId)
                    ),
                    routeCoordinates = routeCoordinates,
                    cameraTarget = origin
                )
            }
            if (loading) LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("%d мин · %.1f км".format(durationMinutes, distanceKm)),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(tr("Маршрут построен по дорожной сети."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Button(onClick = onStart, enabled = !loading && routeCoordinates.size >= 2, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Navigation, contentDescription = null)
                    Text(tr("Начать маршрут"), modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun FamilyNavigationScreen(
    modifier: Modifier,
    route: org.json.JSONObject,
    destination: LocationPin,
    initialLocation: LatLng?,
    routeCoordinates: List<LatLng>,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    var currentLocation by remember { mutableStateOf(initialLocation) }
    val fusedClient = remember(context) { LocationServices.getFusedLocationProviderClient(context) }
    val locationRequest = remember {
        LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
            .setMinUpdateIntervalMillis(1500L)
            .build()
    }
    val locationCallback = remember {
        object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { currentLocation = LatLng(it.latitude, it.longitude) }
            }
        }
    }
    DisposableEffect(fusedClient, locationCallback) {
        val hasPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            fusedClient.requestLocationUpdates(locationRequest, locationCallback, Looper.getMainLooper())
        }
        onDispose { fusedClient.removeLocationUpdates(locationCallback) }
    }

    val path = remember(routeCoordinates) { routeCoordinates.map { it.latitude to it.longitude } }
    val currentPair = currentLocation?.let { it.latitude to it.longitude }
    val nearestIndex = currentPair?.let { FamilyRouteGeometry.nearestPointIndex(path, it) } ?: 0
    val remainingKm = currentPair?.let { FamilyRouteGeometry.remainingDistanceKm(path, it) }
        ?: (route.optJSONObject("summary")?.optDouble("length", 0.0) ?: 0.0)
    val summary = route.optJSONObject("summary")
    val totalKm = summary?.optDouble("length", 0.0) ?: 0.0
    val totalSeconds = summary?.optDouble("time", 0.0) ?: 0.0
    val remainingSeconds = if (totalKm > 0.0) totalSeconds * (remainingKm / totalKm).coerceIn(0.0, 1.0) else totalSeconds
    val maneuvers = route.optJSONArray("maneuvers") ?: JSONArray()
    val nextManeuver = (0 until maneuvers.length())
        .mapNotNull { maneuvers.optJSONObject(it) }
        .firstOrNull { it.optInt("end_shape_index", Int.MAX_VALUE) >= nearestIndex }
        ?: maneuvers.optJSONObject(0)
    val instruction = nextManeuver?.optString("instruction").orEmpty()
    val maneuverMeters = (nextManeuver?.optDouble("length", 0.0) ?: 0.0) * 1000.0
    val distanceLabel = if (maneuverMeters >= 1000) "%.1f км".format(maneuverMeters / 1000.0)
        else "${maneuverMeters.toInt().coerceAtLeast(0)} м"
    val progress = if (path.size > 1) nearestIndex.toFloat() / path.lastIndex else 0f
    val languageCode = FamilyLanguage.codeFor(
        context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
            .getString("interface_language", "Русский (основной)") ?: "Русский (основной)"
    )

    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.TurnRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(tr("Через $distanceLabel"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text(tr(instruction.ifBlank { "Продолжайте движение по маршруту" }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                IconButton(onClick = { speakFamilyText(context, instruction, languageCode) }) {
                    Icon(Icons.Default.VolumeUp, contentDescription = tr("Озвучить манёвр"))
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Card(Modifier.fillMaxSize(), shape = RoundedCornerShape(22.dp)) {
                MapLibreMap(
                    modifier = Modifier.fillMaxSize(),
                    locations = listOfNotNull(
                        currentLocation?.let { LocationPin("Вы", it.latitude, it.longitude, null) },
                        LocationPin(destination.displayName, destination.latitude, destination.longitude, destination.battery, destination.profileId)
                    ),
                    routeCoordinates = routeCoordinates,
                    cameraTarget = currentLocation
                )
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("%d мин · %.1f км осталось".format((remainingSeconds / 60.0).toInt().coerceAtLeast(0), remainingKm)),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(tr("Пункт назначения: ") + destination.displayName, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = progress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = onExit,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = FamilyTrackerTokens.SosAlert)
                ) { Text(tr("Завершить маршрут")) }
            }
        }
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
        Text(tr("Семья"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (familyId == null) {
            OutlinedTextField(familyName, onName, label = { Text(tr("Название семьи")) }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && InputValidation.isFamilyNameValid(familyName), onClick = {
                scope.launch { busy = true; runCatching { backend.createFamily(familyName); onFamilyChanged() }.onFailure { onError(it.message ?: "Ошибка") }; busy = false }
            }, modifier = Modifier.fillMaxWidth()) { Text(tr("Создать семью")) }
            OutlinedButton(enabled = !busy, onClick = {
                qrScanner.launch(
                    ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Наведите камеру на QR-код приглашения")
                        .setBeepEnabled(false).setOrientationLocked(false)
                )
            }, modifier = Modifier.fillMaxWidth()) { Text(tr("Сканировать QR-код")) }
            OutlinedTextField(
                value = manualInviteCode,
                onValueChange = { manualInviteCode = it.uppercase().filter { ch -> ch in "0123456789ABCDEF" }.take(12) },
                label = { Text(tr("Код приглашения")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                enabled = !busy && manualInviteCode.length == 12,
                onClick = { onJoinCode(manualInviteCode); manualInviteCode = "" },
                modifier = Modifier.fillMaxWidth()
            ) { Text(tr("Вступить в семью")) }
            Text(tr("Чтобы вступить в семью, откройте полученную ссылку или отсканируйте QR-код."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        } else {
            Text(tr("Семья подключена"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                scope.launch { runCatching { onInviteCode(backend.createInviteCode()) }.onFailure { onError(it.message ?: "Ошибка") } }
            }, modifier = Modifier.fillMaxWidth()) { Text(tr("Создать код приглашения")) }
            if (inviteCode.isNotBlank()) {
                val inviteLink = "${SupabaseConfig.URL}/functions/v1/family-invite?code=" + Uri.encode(inviteCode)
                Text(tr("Код: ") + inviteCode, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Text(tr("Ссылка для приглашения"), fontWeight = FontWeight.SemiBold)
                Text(inviteLink, style = MaterialTheme.typography.bodySmall)
                InviteQr(inviteLink)
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Вступить в семью «Моя семья»: $inviteLink")
                    }
                    context.startActivity(Intent.createChooser(send, "Отправить приглашение"))
                }, modifier = Modifier.fillMaxWidth()) { Text(tr("Поделиться ссылкой")) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("Передавать мою геопозицию"), fontWeight = FontWeight.SemiBold)
                    Text(tr("Вы можете выключить её в любой момент"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = sharing, onCheckedChange = onSharing)
            }
            Text(tr("Моё имя в семье"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = myDisplayName,
                onValueChange = { myDisplayName = it.take(80) },
                label = { Text(tr("Отображаемое имя")) },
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
            ) { Text(tr(if (nameBusy) "Сохраняем…" else "Сохранить имя")) }
            Text(tr("Участники семьи"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(tr("Код профиля нужен для открытия личного чата."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            for (index in 0 until familyMembers.length()) {
                val member = familyMembers.optJSONObject(index) ?: continue
                Column(Modifier.padding(vertical = 5.dp)) {
                    Text(
                        member.optString("display_name", "Участник") + " · " + member.optString("role") +
                            if (member.optBoolean("sharing_enabled")) " · геопозиция включена" else " · геопозиция выключена",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(tr("Код профиля: ") + member.optString("profile_id"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ChatScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, error: String?, initialTargetProfileId: String? = null, initialConversationId: String? = null, onError: (String) -> Unit) {
    var conversationId by remember { mutableStateOf<String?>(null) }
    var targetUserId by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf(listOf<ChatLine>()) }
    var draft by remember { mutableStateOf("") }
    var flyingDoveMessageId by remember { mutableStateOf<String?>(null) }
    var refreshMessages by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val targetLanguage = FamilyLanguage.codeFor(
        context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
            .getString("interface_language", "Русский (основной)") ?: "Русский (основной)"
    )
    val translationPreferences = remember { context.getSharedPreferences("family_message_translations", Context.MODE_PRIVATE) }
    var translations by remember(targetLanguage) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var translationFailures by remember(targetLanguage) { mutableStateOf(setOf<String>()) }
    val pendingTranslations = remember(targetLanguage) { mutableStateListOf<String>() }
    val ownProfileId = backend.deviceProfileId().orEmpty()
    LaunchedEffect(familyId, initialTargetProfileId, initialConversationId) {
        if (!initialConversationId.isNullOrBlank()) {
            conversationId = initialConversationId
            targetUserId = ""
            refreshMessages++
            return@LaunchedEffect
        }
        val target = initialTargetProfileId
        if (!target.isNullOrBlank()) {
            if (familyId == null) return@LaunchedEffect
            runCatching { backend.createDirectConversation(target) }
                .onSuccess { conversationId = it; targetUserId = target; refreshMessages++ }
                .onFailure { onError(it.message ?: "Не удалось открыть личный чат") }
        } else if (familyId != null) {
            runCatching { conversationId = backend.familyConversationId() }
                .onFailure { onError(it.message ?: "Чат недоступен") }
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var is3D by remember { mutableStateOf(false) }
    LaunchedEffect(conversationId, lifecycleOwner, refreshMessages, targetLanguage) {
        val id = conversationId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    val rows = backend.getMessages(id)
                    val loaded = (0 until rows.length()).mapNotNull { i ->
                        rows.optJSONObject(i)?.let {
                            ChatLine(
                                id = it.optString("id"),
                                senderId = it.optString("sender_id"),
                                senderName = it.optString("sender_name", "Участник"),
                                body = it.optString("body"),
                                deliveryStatus = it.optString("delivery_status").takeIf { value ->
                                    value.isNotBlank() && value != "null"
                                },
                                recipientCount = it.optInt("recipient_count"),
                                deliveredCount = it.optInt("delivered_count"),
                                readCount = it.optInt("read_count")
                            )
                        }
                    }
                    val cachedTranslations = loaded.mapNotNull { message ->
                        translationPreferences.getString("message_${targetLanguage}_${message.id}", null)
                            ?.takeIf { it.isNotBlank() }
                            ?.let { message.id to it }
                    }.toMap()
                    if (cachedTranslations.isNotEmpty()) {
                        translations = translations + cachedTranslations
                    }
                    val availableTranslations = translations + cachedTranslations
                    messages = loaded.map { it.copy(translatedBody = availableTranslations[it.id]) }
                    // The screen is STARTED here, so incoming messages are now visible to the user.
                    backend.markMessagesRead(id)
                    if (targetLanguage != "ru") {
                        val untranslated = loaded.filter { it.senderId != ownProfileId && it.id.isNotBlank() &&
                            it.body.isNotBlank() && it.id !in availableTranslations &&
                            it.id !in pendingTranslations && it.id !in translationFailures
                        }
                        untranslated.filter { it.body.length > 2000 }.forEach { message ->
                            pendingTranslations.add(message.id)
                            scope.launch {
                                runCatching { backend.translateMessage(message.body, targetLanguage) }
                                    .onSuccess { translated ->
                                        translations = translations + (message.id to translated)
                                        translationPreferences.edit()
                                            .putString("message_${targetLanguage}_${message.id}", translated)
                                            .apply()
                                        messages = messages.map { if (it.id == message.id) it.copy(translatedBody = translated) else it }
                                    }
                                    .onFailure { translationFailures = translationFailures + message.id }
                                pendingTranslations.remove(message.id)
                            }
                        }
                        untranslated.filter { it.body.length <= 2000 }.chunked(10).forEach { batch ->
                            batch.forEach { pendingTranslations.add(it.id) }
                            scope.launch {
                                runCatching { backend.translateMessagesBatch(batch.map { it.body }, targetLanguage) }
                                    .onSuccess { batchTranslations ->
                                        val updates = batch.mapIndexedNotNull { index, message ->
                                            batchTranslations.getOrNull(index)?.let { message.id to it }
                                        }.toMap()
                                        translations = translations + updates
                                        updates.forEach { (messageId, translated) ->
                                            translationPreferences.edit()
                                                .putString("message_${targetLanguage}_${messageId}", translated)
                                                .apply()
                                        }
                                        messages = messages.map { line ->
                                            updates[line.id]?.let { line.copy(translatedBody = it) } ?: line
                                        }
                                    }
                                    .onFailure {
                                        translationFailures = translationFailures + batch.map { it.id }
                                    }
                                batch.forEach { pendingTranslations.remove(it.id) }
                            }
                        }
                    }
                }.onFailure { onError(it.message ?: "Не удалось загрузить чат") }
                delay(5000)
            }
        }
    }
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Text(tr("Чаты"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (familyId != null) {
            OutlinedTextField(targetUserId, { targetUserId = it }, label = { Text(tr("Код профиля участника для личного чата")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(enabled = targetUserId.isNotBlank(), onClick = {
                scope.launch {
                    runCatching { conversationId = backend.createDirectConversation(targetUserId.trim()) }
                        .onFailure { onError(it.message ?: "Не удалось открыть личный чат") }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(tr("Открыть личный чат")) }
            TextButton(onClick = { scope.launch { runCatching { conversationId = backend.familyConversationId() }.onFailure { onError(it.message ?: "Чат недоступен") } } }) {
                Text(tr("Вернуться в семейный чат"))
            }
        } else Text(tr("Сначала создайте семью или вступите по коду."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(messages) { message ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(message.senderName, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        Text(message.body)
                        if (message.senderId == ownProfileId) {
                            DoveDeliveryIndicator(
                                status = message.deliveryStatus,
                                isFlying = message.id == flyingDoveMessageId,
                                recipientCount = message.recipientCount,
                                deliveredCount = message.deliveredCount,
                                readCount = message.readCount
                            )
                        }
                        if (message.translatedBody != null && message.translatedBody != message.body) {
                            Text(message.translatedBody, color = MaterialTheme.colorScheme.primary)
                        } else if (message.id in pendingTranslations) {
                            Text(tr("Перевод…"), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall)
                        } else if (message.id in translationFailures) {
                            Text(tr("Перевод сейчас недоступен"), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text(tr("Сообщение")) }, enabled = conversationId != null)
            IconButton(enabled = InputValidation.isMessageValid(draft) && conversationId != null, onClick = {
                val text = draft.trim(); draft = ""
                scope.launch {
                    runCatching { backend.sendMessage(conversationId!!, text) }
                        .onSuccess { result ->
                            flyingDoveMessageId = result.optString("value").takeIf { it.isNotBlank() }
                            refreshMessages++
                        }
                        .onFailure { onError(it.message ?: "Не отправлено") }
                }
            }) { Icon(Icons.Default.Send, "Отправить") }
        }
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun DoveDeliveryIndicator(
    status: String?,
    isFlying: Boolean,
    recipientCount: Int,
    deliveredCount: Int,
    readCount: Int
) {
    val tint = when (status) {
        "read" -> Color(0xFF36B56C)
        "delivered" -> Color(0xFF2586E8)
        else -> Color.White
    }
    val label = tr(when (status) {
        "read" -> "Прочитано"
        "delivered" -> "Доставлено"
        else -> "Отправлено"
    })
    val progressLabel = when {
        recipientCount > 1 && status == "read" -> "$label · $readCount/$recipientCount"
        recipientCount > 1 && status == "delivered" -> "$label · $deliveredCount/$recipientCount"
        else -> label
    }
    DoveFlightIndicator(
        label = progressLabel,
        statusColor = tint,
        isFlying = isFlying
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr(title), fontWeight = FontWeight.SemiBold)
            Text(
                tr(subtitle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun MoreScreen(
    modifier: Modifier,
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    notificationsGranted: Boolean,
    requestNotifications: () -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember { context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE) }
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    var batteryExempt by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    var map3dDefault by remember { mutableStateOf(prefs.getBoolean("map_3d_default", false)) }
    var doveAnimation by remember { mutableStateOf(prefs.getBoolean("dove_animation", true)) }
    var greetingVoice by remember { mutableStateOf(prefs.getBoolean("family_greeting_voice", true)) }
    var sosVoice by remember { mutableStateOf(prefs.getBoolean("sos_voice_alert", true)) }
    var geminiVoice by remember { mutableStateOf(prefs.getBoolean("gemini_voice", true)) }
    var geminiApiKey by remember { mutableStateOf("") }
    var geminiKeyStatus by remember { mutableStateOf("Проверяем настройки ключа…") }
    var geminiKeyBusy by remember { mutableStateOf(false) }
    var canManageGeminiKey by remember { mutableStateOf(false) }
    val backend = remember(context) { FamilyBackend(context) }
    var selectedLanguage by remember { mutableStateOf(prefs.getString("interface_language", "Русский (основной)") ?: "Русский (основной)") }
    var languageMenu by remember { mutableStateOf(false) }

    val languages = FamilyLanguage.labelsToCodes.keys.toList()

    LaunchedEffect(Unit) {
        runCatching { backend.familyGeminiKeyStatus() }
            .onSuccess {
                canManageGeminiKey = it.optBoolean("canManage")
                geminiKeyStatus = if (it.optBoolean("configured")) "Ключ этой семьи сохранён в защищённом хранилище."
                    else "Для этой семьи ещё не сохранён отдельный ключ Gemini."
            }
            .onFailure { geminiKeyStatus = it.message ?: "Не удалось проверить ключ Gemini." }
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

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = tr("Назад"))
            }
            Text(tr("Настройки"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }

        Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("Оформление (тема)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                SettingsSwitchRow(
                    "Тёмная тема",
                    if (darkTheme) "Сейчас включена тёмная тема" else "Сейчас включена светлая тема",
                    darkTheme,
                    onCheckedChange = onDarkThemeChange
                )
            }
        }

        Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("Язык интерфейса"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(tr("20 языков"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Box {
                    OutlinedButton(onClick = { languageMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(selectedLanguage)
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                        languages.forEach { language ->
                            DropdownMenuItem(
                                text = { Text(language) },
                                onClick = {
                                    selectedLanguage = language
                                    prefs.edit().putString("interface_language", language).apply()
                                    languageMenu = false
                                }
                            )
                        }
                    }
                }
                if (selectedLanguage != "Русский (основной)") {
                    Text(
                        "Выбор языка сохранён. Переводы всех экранов подключаются отдельным этапом.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("Карта и сообщения"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                SettingsSwitchRow(
                    "3D-режим карты по умолчанию",
                    "Открывать карту с объёмным отображением",
                    map3dDefault
                ) {
                    map3dDefault = it
                    prefs.edit().putBoolean("map_3d_default", it).apply()
                }
                SettingsSwitchRow(
                    "Анимация полёта голубя",
                    "Показывать движение символа при отправке сообщения",
                    doveAnimation
                ) {
                    doveAnimation = it
                    prefs.edit().putBoolean("dove_animation", it).apply()
                }
            }
        }

        Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("Звук и голос"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                SettingsSwitchRow(
                    "Приветствие семьи",
                    "Русское голосовое приветствие один раз в день",
                    greetingVoice
                ) {
                    greetingVoice = it
                    prefs.edit().putBoolean("family_greeting_voice", it).apply()
                }
                SettingsSwitchRow(
                    "Голосовое оповещение SOS",
                    "Фраза «Внимание! Внимание!»",
                    sosVoice
                ) {
                    sosVoice = it
                    prefs.edit().putBoolean("sos_voice_alert", it).apply()
                }
            }
        }

        Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("ИИ-помощник Gemini"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                SettingsSwitchRow(
                    "Голосовые ответы Gemini",
                    "Озвучивать ответы помощника на выбранном языке",
                    geminiVoice,
                    enabled = true
                ) {
                    geminiVoice = it
                    prefs.edit().putBoolean("gemini_voice", it).apply()
                }
                Text(
                    geminiKeyStatus,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                if (canManageGeminiKey) {
                    OutlinedTextField(
                        value = geminiApiKey,
                        onValueChange = { geminiApiKey = it.take(512) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Личный ключ Gemini этой семьи")) },
                        placeholder = { Text(tr("Вставьте ключ Google AI Studio")) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        enabled = !geminiKeyBusy
                    )
                } else {
                    Text(tr("Ключом Gemini управляет администратор семьи."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    tr("Ключ хранится зашифрованным в Supabase Vault отдельно для этой семьи. Он не сохраняется в телефоне и не передаётся другим семьям."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    tr("Перевод интерфейса: Google ML Kit на устройстве; казахский и узбекский переводятся через защищённый Gemini."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                if (canManageGeminiKey) Button(
                    enabled = !geminiKeyBusy && geminiApiKey.trim().length >= 20,
                    onClick = {
                        geminiKeyBusy = true
                        scope.launch {
                            runCatching { backend.saveFamilyGeminiKey(geminiApiKey) }
                                .onSuccess {
                                    geminiApiKey = ""
                                    geminiKeyStatus = "Ключ проверен Google и сохранён для этой семьи."
                                }
                                .onFailure { geminiKeyStatus = it.message ?: "Не удалось сохранить ключ." }
                            geminiKeyBusy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr(if (geminiKeyBusy) "Проверка и сохранение…" else "Сохранить и проверить ключ")) }
                if (canManageGeminiKey) OutlinedButton(
                    enabled = !geminiKeyBusy,
                    onClick = {
                        geminiKeyBusy = true
                        scope.launch {
                            runCatching { backend.testFamilyGeminiKey() }
                                .onSuccess { geminiKeyStatus = "Подключение к Google Gemini работает." }
                                .onFailure { geminiKeyStatus = it.message ?: "Проверка ключа не прошла." }
                            geminiKeyBusy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr("Проверить сохранённый ключ")) }
            }
        }

        Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("Конфиденциальность и разрешения"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Геопозиция передаётся только после явного согласия. Разрешения Android можно изменить в настройках устройства.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr("Открыть разрешения приложения")) }
            }
        }

        Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("Уведомления"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    if (notificationsGranted) "Уведомления разрешены."
                    else "Разрешите уведомления, чтобы получать важные сигналы.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
                    OutlinedButton(onClick = requestNotifications, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("Разрешить уведомления"))
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("Работа в фоне"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    if (batteryExempt) "Ограничение батареи для приложения отключено."
                    else "Чтобы телефон не останавливал передачу геопозиции, разрешите работу без ограничений батареи.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                if (!batteryExempt) {
                    OutlinedButton(
                        onClick = {
                            val request = Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${context.packageName}")
                            )
                            runCatching { context.startActivity(request) }
                                .onFailure { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(tr("Разрешить работу без ограничений батареи")) }
                }
                Text(
                    "На телефонах Huawei дополнительно проверьте автозапуск и работу приложения в фоне.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Text(
            "Моя семья (FamilyTracker) · Android",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall
        )
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
            Text(tr("Выйти из аккаунта"))
        }
    }
}


private fun createMemberMarkerBitmap(context: Context, pin: LocationPin): Bitmap {
    val density = context.resources.displayMetrics.density
    val width = (156 * density).toInt()
    val height = (82 * density).toInt()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val centerX = width / 2f
    val pillHeight = 25f * density
    val avatarRadius = 22f * density
    val avatarY = 54f * density
    val label = pin.displayName.take(17)
    paint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    paint.textSize = 11f * density
    val labelWidth = (paint.measureText(label) + 20f * density).coerceAtMost(width - 4f * density)
    val pill = RectF(centerX - labelWidth / 2f, 2f * density, centerX + labelWidth / 2f, pillHeight)
    paint.color = android.graphics.Color.rgb(8, 15, 17)
    canvas.drawRoundRect(pill, 12f * density, 12f * density, paint)
    paint.color = android.graphics.Color.WHITE
    paint.textAlign = Paint.Align.CENTER
    canvas.drawText(label, centerX, 18f * density, paint)

    paint.color = android.graphics.Color.rgb(15, 118, 110)
    canvas.drawCircle(centerX, avatarY, avatarRadius, paint)
    paint.color = android.graphics.Color.WHITE
    paint.textSize = 16f * density
    val initial = pin.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    canvas.drawText(initial, centerX, avatarY + 6f * density, paint)

    paint.color = if (pin.battery != null && pin.battery < 15) {
        android.graphics.Color.rgb(220, 38, 38)
    } else {
        android.graphics.Color.rgb(22, 163, 74)
    }
    canvas.drawCircle(centerX + 17f * density, avatarY + 16f * density, 5f * density, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 1.5f * density
    paint.color = android.graphics.Color.WHITE
    canvas.drawCircle(centerX + 17f * density, avatarY + 16f * density, 5f * density, paint)
    paint.style = Paint.Style.FILL
    return bitmap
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
    routeCoordinates: List<LatLng> = emptyList(),
    flightFrom: LatLng? = null,
    flightTo: LatLng? = null,
    flightProgress: Float = 0f,
    cameraTarget: LatLng? = null,
    onMemberSelected: (LocationPin) -> Unit = {},
    onMapTap: (LatLng) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    var is3D by remember {
        mutableStateOf(
            context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
                .getBoolean("map_3d_default", false)
        )
    }
    val currentOnMapTap by rememberUpdatedState(onMapTap)
    val currentOnMemberSelected by rememberUpdatedState(onMemberSelected)
    var doveScreenPoint by remember { mutableStateOf<android.graphics.Point?>(null) }
    val mapView = remember { mutableStateOf<MapView?>(null) }
    val nativeMap = remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    LaunchedEffect(locations, zones, routeCoordinates, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        map.clear()
        locations.forEach { pin ->
            map.addMarker(
                MarkerOptions()
                    .position(LatLng(pin.latitude, pin.longitude))
                    .title(pin.displayName)
                    .snippet(pin.profileId ?: "")
                    .icon(IconFactory.getInstance(context).fromBitmap(createMemberMarkerBitmap(context, pin)))
            )
        }
        if (routeCoordinates.size >= 2) {
            map.addPolyline(
                PolylineOptions()
                    .addAll(routeCoordinates)
                    .color(android.graphics.Color.rgb(35, 125, 220))
                    .width(5f)
            )
        }
        map.setOnMarkerClickListener { marker ->
            val selected = locations.firstOrNull { it.profileId == marker.snippet && !it.profileId.isNullOrBlank() }
            if (selected != null) currentOnMemberSelected(selected)
            selected != null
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
    LaunchedEffect(flightFrom, flightTo, flightProgress, routeCoordinates, nativeMap.value) {
        val map = nativeMap.value
        if (map == null || flightFrom == null || flightTo == null || flightProgress !in 0f..1f) {
            doveScreenPoint = null
        } else {
            val path = if (routeCoordinates.size >= 2) routeCoordinates else listOf(flightFrom, flightTo)
            val point = FamilyRouteGeometry.interpolate(
                path.map { it.latitude to it.longitude },
                flightProgress
            )
            doveScreenPoint = point?.let {
                val screen = map.projection.toScreenLocation(LatLng(it.first, it.second))
                android.graphics.Point(screen.x.toInt(), screen.y.toInt())
            }
        }
    }
    LaunchedEffect(cameraTarget, nativeMap.value) {
        val map = nativeMap.value
        if (map != null && cameraTarget != null) {
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(cameraTarget, 15.5))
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
        doveScreenPoint?.let { point ->
            DoveFlightIndicator(
                label = "",
                statusColor = Color.White,
                isFlying = false,
                modifier = Modifier.offset { IntOffset(point.x - 20, point.y - 20) }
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
