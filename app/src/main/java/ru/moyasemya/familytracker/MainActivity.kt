package ru.moyasemya.familytracker

import android.Manifest
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.Path
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.BatteryManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import org.json.JSONObject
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
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.expressions.Expression

private val Cream = FamilyDesign.LightBackground
private val Forest = FamilyDesign.LightPrimary
private val Mint = FamilyDesign.LightSurfaceVariant
private val Ink = FamilyDesign.LightOnBackground
private val Muted = FamilyDesign.LightOnSurfaceVariant
private val Coral = FamilyDesign.LightTertiary

private data class LocationPin(val displayName: String, val latitude: Double, val longitude: Double, val battery: Int?, val recordedAt: String? = null, val profileId: String? = null)
private data class DoveFlight(val id: String, val fromLatitude: Double, val fromLongitude: Double, val toLatitude: Double, val toLongitude: Double)
private data class ChatLine(val id: String, val senderName: String, val body: String, val attachmentPath: String?, val attachmentName: String?, val attachmentMime: String?, val createdAt: String, val deliveredAt: String? = null, val readAt: String? = null, val senderProfileId: String? = null, val isSending: Boolean = false, val clientMessageId: String? = null)
private data class GeminiLine(val text: String, val fromAssistant: Boolean)
private data class GeminiAttachment(val name: String, val mimeType: String, val base64: String)
private data class SosAlert(val id: String, val displayName: String, val message: String, val createdAt: String, val profileId: String? = null)
private data class FamilyRoutePin(val displayName: String, val originLabel: String, val destinationLabel: String, val points: List<LatLng>)

class MainActivity : ComponentActivity() {
    private var launchGreetingText by mutableStateOf<String?>(null)
    private var pendingPushConversationId by mutableStateOf<String?>(null)
    private var greetingPlayer: FamilyGreeting? = null
    private var trackingGranted by mutableStateOf(false)
    private var backgroundLocationGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(Build.VERSION.SDK_INT < 33)
    private var darkTheme by mutableStateOf(true)
    private var appLanguage by mutableStateOf("ru")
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

    private fun applyAppLocale(languageCode: String) {
        val locale = Locale.forLanguageTag(languageCode)
        Locale.setDefault(locale)
        val configuration = resources.configuration
        configuration.setLocale(locale)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(configuration, resources.displayMetrics)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openUpdateDownloadIfRequested(intent)
        pendingPushConversationId = intent.getStringExtra("push_conversation_id")
            ?.takeIf { it.isNotBlank() }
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

    override fun onStart() {
        super.onStart()
        getSharedPreferences("family_runtime", MODE_PRIVATE).edit()
            .putBoolean("app_foreground", true).apply()
    }

    override fun onStop() {
        getSharedPreferences("family_runtime", MODE_PRIVATE).edit()
            .putBoolean("app_foreground", false).apply()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { runCatching { PersonalCalendarAlarmScheduler.restore(this@MainActivity) } }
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

    override fun onDestroy() {
        greetingPlayer?.shutdown()
        greetingPlayer = null
        super.onDestroy()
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
        pendingPushConversationId = intent.getStringExtra("push_conversation_id")
            ?.takeIf { it.isNotBlank() }
        FamilyAppUpdateWorker.schedule(this)
        notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        captureInviteIntent(intent)
        val familyPreferences = getSharedPreferences("family_preferences", MODE_PRIVATE)
        darkTheme = familyPreferences.getBoolean("dark_theme", true)
        appLanguage = familyPreferences.getString("app_language", "ru") ?: "ru"
        AppLocalization.initialize(this, appLanguage)
        applyAppLocale(appLanguage)
        if (familyPreferences.getBoolean("greeting_enabled", true)) {
            launchGreetingText = AppLocalization.text(FamilyGreeting.textForCurrentTime())
            greetingPlayer = FamilyGreeting(this).also {
                it.speak(launchGreetingText.orEmpty(), familyPreferences.getFloat("greeting_volume", 0.8f))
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
                typography = FamilyDesign.Typography,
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
                    launchGreetingText = launchGreetingText,
                    pushConversationId = pendingPushConversationId,
                    onPushConversationHandled = { pendingPushConversationId = null },
                    languageCode = appLanguage,
                    onLanguageChange = { code ->
                        familyPreferences.edit().putString("app_language", code).apply()
                        appLanguage = code
                        AppLocalization.setLanguage(code)
                        applyAppLocale(code)
                        recreate()
                    },
                    playSosWarning = {
                        SosVoiceAlert.speak(
                            this@MainActivity,
                            AppLocalization.text("Внимание! Внимание!"),
                            appLanguage
                        )
                    },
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
    launchGreetingText: String?,
    pushConversationId: String?,
    onPushConversationHandled: () -> Unit,
    languageCode: String,
    onLanguageChange: (String) -> Unit,
    playSosWarning: () -> Unit,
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val backend = remember { FamilyBackend(context) }
    val scope = rememberCoroutineScope()
    var signedIn by remember { mutableStateOf(backend.hasSession()) }
    var hasProfile by remember { mutableStateOf(backend.hasDeviceProfile()) }
    LaunchedEffect(signedIn, hasProfile) {
        if (signedIn && hasProfile) {
            runCatching { FirebasePushRegistrar.sync(context, backend) }
            PersonalAgentScheduler.onAppOpened(context)
        }
    }
    DisposableEffect(lifecycleOwner, signedIn, hasProfile) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && signedIn && hasProfile) {
                PersonalAgentScheduler.onAppOpened(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Box(Modifier.fillMaxSize()) {
        if (!signedIn) {
            AuthScreen(backend, onSuccess = { signedIn = true; hasProfile = backend.hasDeviceProfile() })
        } else if (!hasProfile) {
            DeviceProfileScreen(backend) { hasProfile = true }
        } else {
            FamilyHome(backend, trackingGranted, backgroundLocationGranted, notificationsGranted, requestNotifications, requestLocation, requestBackgroundLocation, startTracking, stopTracking, darkTheme, onDarkThemeChange, playSosWarning, pushConversationId, onPushConversationHandled, languageCode, onLanguageChange) {
                scope.launch {
                    runCatching { backend.setSharing(false) }
                    stopTracking()
                    backend.signOut()
                    signedIn = false
                }
            }
        }
        if (signedIn && hasProfile) {
            PersonalAgentHomeBanner(
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp).padding(bottom = 88.dp)
            )
        }
        GreetingBanner(launchGreetingText)
    }
}
 
@Composable
private fun DoveFlightReceipt(
    isDelivered: Boolean,
    isRead: Boolean,
    isSending: Boolean,
    shouldFly: Boolean,
    onFlightFinished: () -> Unit
) {
    // The sending bird flies once. Blue means server-confirmed delivery;
    // green is shown only after the recipient's read receipt is stored.
    val progress = remember { Animatable(if (shouldFly) 0f else 1f) }
    LaunchedEffect(shouldFly) {
        if (shouldFly) {
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 600, easing = LinearEasing)
            )
            onFlightFinished()
        } else {
            progress.snapTo(1f)
        }
    }
    val state = when {
        shouldFly || isSending -> DoveMessageState.Sending
        isRead -> DoveMessageState.Read
        isDelivered -> DoveMessageState.Delivered
        else -> DoveMessageState.WaitingForDelivery
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().height(30.dp)
    ) {
        val travelDistance = (maxWidth - 28.dp).coerceAtLeast(0.dp)
        DoveStatusIcon(
            state = state,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = travelDistance * progress.value)
        )
    }
}


@Composable
private fun GreetingBanner(text: String?) {
    var visible by remember(text) { mutableStateOf(!text.isNullOrBlank()) }
    LaunchedEffect(text) {
        if (!text.isNullOrBlank()) {
            visible = true
            delay(9000)
            visible = false
        }
    }
    if (visible && !text.isNullOrBlank()) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(AppLocalization.text(text), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { visible = false }) {
                    Icon(Icons.Default.Close, contentDescription = AppLocalization.text("Закрыть приветствие"))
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
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(AppLocalization.text("Как вас называть в семье?"), style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it.take(80) },
            label = { Text(AppLocalization.text("Ваше имя")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (error != null) Text(AppLocalization.text(error!!), color = MaterialTheme.colorScheme.error)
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
        ) { Text(AppLocalization.text(if (busy) "Сохраняем…" else "Продолжить")) }
    }
}

@Composable
private fun AuthScreen(backend: FamilyBackend, onSuccess: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var legacyUsername by remember { mutableStateOf("") }
    var isRegistration by remember { mutableStateOf(false) }
    var isMigration by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val validEmail = email.trim().matches(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$"))
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
        Text(AppLocalization.text("Моя семья"), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(
            when { isMigration -> "Перенесите прежнюю семейную учётную запись на почту семьи"; isRegistration -> "Создайте общую почту и пароль для всех участников семьи"; else -> "Войдите в семейное пространство по общей почте и паролю" },
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        if (isMigration) {
            OutlinedTextField(legacyUsername, { legacyUsername = it.trim().lowercase() }, label = { Text(AppLocalization.text("Прежний логин семьи")) },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(displayName, { displayName = it.take(80) }, label = { Text(AppLocalization.text("Ваше имя на этом телефоне")) },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        OutlinedTextField(email, { email = it.trimStart() }, label = { Text(AppLocalization.text("Почта семьи")) },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(password, { password = it }, label = { Text(AppLocalization.text("Пароль семьи")) },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        if (error != null) Text(AppLocalization.text(error!!), color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(14.dp))
        Button(enabled = !busy && validEmail && password.length >= 8 &&
            (!isMigration || InputValidation.isDisplayNameValid(displayName)) &&
            (!isMigration || legacyUsername.matches(Regex("[a-z0-9._-]{3,32}"))),
            onClick = {
                scope.launch {
                    busy = true
                    error = null
                    try {
                        if (isMigration) backend.migrateExistingFamily(legacyUsername, password, email, displayName.trim())
                        else backend.authenticate(email, password, isRegistration)
                        if (backend.hasSession()) onSuccess() else error = "Сервер не выдал сеанс входа."
                    } catch (e: Exception) {
                        error = e.message ?: "Не удалось выполнить вход"
                    } finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()
        ) { Text(AppLocalization.text(if (busy) "Подождите…" else if (isMigration) "Перенести семью" else if (isRegistration) "Создать семью" else "Войти")) }
        TextButton(onClick = { isRegistration = !isRegistration; isMigration = false; error = null }, modifier = Modifier.fillMaxWidth()) {
            Text(AppLocalization.text(if (isRegistration) "У меня уже есть семейная учётная запись" else "Создать новую семью"))
        }
        TextButton(onClick = { isMigration = !isMigration; isRegistration = false; error = null }, modifier = Modifier.fillMaxWidth()) {
            Text(AppLocalization.text(if (isMigration) "Вернуться ко входу" else "Перенести прежнюю семью на почту"))
        }
        Text(AppLocalization.text("У каждой семьи своя почта и пароль. Все участники одной семьи используют эти данные, а на каждом телефоне указывают собственное имя. Подтверждение почты не требуется."),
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
    playSosWarning: () -> Unit,
    pushConversationId: String?,
    onPushConversationHandled: () -> Unit,
    languageCode: String,
    onLanguageChange: (String) -> Unit,
    onSignOut: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    var showSafeZones by remember { mutableStateOf(false) }
    var activeConversationId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pushConversationId) {
        if (!pushConversationId.isNullOrBlank()) {
            activeConversationId = pushConversationId
            tab = 0
            onPushConversationHandled()
        }
    }
    var pendingDoveFlights by remember { mutableStateOf(emptyList<DoveFlight>()) }
    val seenDoveFlightIds = remember { mutableSetOf<String>() }
    var zoneSelectionRequested by remember { mutableStateOf(false) }
    var familyId by remember { mutableStateOf(backend.familyId()) }
    var familyName by remember { mutableStateOf("Моя семья") }
    var inviteCode by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf(backend.consumePendingInviteCode()) }
    var sharing by remember { mutableStateOf(false) }
    var pendingEnableSharing by remember { mutableStateOf(false) }
    var familyLoaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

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

    LaunchedEffect(familyId, familyLoaded, lifecycleOwner) {
        if (familyId == null || !familyLoaded) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    val alerts = backend.loadSosAlerts()
                    val ownProfileId = backend.deviceProfileId()
                    val newIncomingAlerts = (0 until alerts.length()).mapNotNull { index ->
                        val row = alerts.optJSONObject(index) ?: return@mapNotNull null
                        val alertId = row.optString("id")
                        val senderProfileId = row.optString("profile_id").takeIf { it.isNotBlank() && it != "null" }
                        if (alertId.isBlank() || senderProfileId == ownProfileId) null
                        else alertId
                    }
                    if (newIncomingAlerts.isNotEmpty()) playSosWarning()
                }
                delay(15000)
            }
        }
    }

    LaunchedEffect(familyId, familyLoaded, lifecycleOwner) {
        if (familyId == null || !familyLoaded) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    val rows = backend.loadDoveFlights()
                    val incoming = (0 until rows.length()).mapNotNull { index ->
                        val row = rows.optJSONObject(index) ?: return@mapNotNull null
                        val id = row.optString("id")
                        if (id.isBlank() || id in seenDoveFlightIds) return@mapNotNull null
                        val fromLat = row.optDouble("from_latitude", Double.NaN)
                        val fromLon = row.optDouble("from_longitude", Double.NaN)
                        val toLat = row.optDouble("to_latitude", Double.NaN)
                        val toLon = row.optDouble("to_longitude", Double.NaN)
                        if (!fromLat.isFinite() || !fromLon.isFinite() || !toLat.isFinite() || !toLon.isFinite() ||
                            fromLat !in -90.0..90.0 || fromLon !in -180.0..180.0 ||
                            toLat !in -90.0..90.0 || toLon !in -180.0..180.0
                        ) return@mapNotNull null
                        DoveFlight(id, fromLat, fromLon, toLat, toLon)
                    }
                    if (incoming.isNotEmpty()) {
                        seenDoveFlightIds.addAll(incoming.map { it.id })
                        pendingDoveFlights = pendingDoveFlights + incoming
                    }
                }
                delay(2000)
            }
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
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Map, null) }, label = { Text(AppLocalization.text("Карта")) })
                NavigationBarItem(selected = tab == 5, onClick = { tab = 5 }, icon = { Icon(Icons.Default.Route, null) }, label = { Text(AppLocalization.text("Путь")) })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.PeopleAlt, null) }, label = { Text(AppLocalization.text("Семья")) })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Shield, null) }, label = { Text(AppLocalization.text("Безопасность")) })
                NavigationBarItem(selected = tab == 4, onClick = { tab = 4 }, icon = { Icon(Icons.Default.Person, null) }, label = { Text(AppLocalization.text("Профиль")) })
                NavigationBarItem(selected = tab == 6, onClick = { tab = 6 }, icon = { Icon(Icons.Default.AutoAwesome, null) }, label = { Text("Gemini") })
            }
        }
    ) { padding ->
        when (tab) {
            0 -> MapScreen(
                Modifier.padding(padding), backend, familyId, familyName, darkTheme, onDarkThemeChange, trackingGranted, sharing, backgroundLocationGranted,
                enableLocation = {
                    pendingEnableSharing = true
                    if (!trackingGranted) requestLocation()
                },
                requestBackgroundLocation = requestBackgroundLocation,
                startZoneSelection = zoneSelectionRequested,
                onZoneSelectionHandled = { zoneSelectionRequested = false },
                onSos = {
                    playSosWarning()
                    scope.launch {
                        runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }
                            .onSuccess { result ->
                                error = when (result.optString("push_status")) {
                                    "accepted" -> null
                                    "partial" -> AppLocalization.text("Сигнал SOS отправлен не всем устройствам; доставка не подтверждена.")
                                    else -> AppLocalization.text("Сигнал SOS сохранён, но push-уведомление не отправлено. Проверьте состояние Firebase и регистрацию устройств.")
                                }
                            }
                            .onFailure { error = it.message ?: "Не удалось сохранить сигнал SOS" }
                    }
                },
                error = error,
                initialConversationId = activeConversationId,
                onConversationIdChange = { activeConversationId = it },
                onError = { error = it },
                securityOnly = false,
                doveFlights = pendingDoveFlights,
                onDoveFlightsFinished = { finishedIds -> pendingDoveFlights = pendingDoveFlights.filterNot { it.id in finishedIds } },
                onOpenRoute = { tab = 5 },
                onCreateZone = { zoneSelectionRequested = true; tab = 0 },
                onMessageSent = { conversationId ->
                    scope.launch {
                        runCatching {
                            val ownProfileId = backend.deviceProfileId()
                            val members = backend.loadConversationMembers(conversationId)
                            val recipientIds = (0 until members.length()).mapNotNull { index ->
                                val member = members.optJSONObject(index) ?: return@mapNotNull null
                                val profileId = member.optString("profile_id").ifBlank { member.optString("user_id") }
                                profileId.takeIf { it.isNotBlank() && it != ownProfileId }
                            }.toSet()
                            val rows = backend.loadFamilyLocations()
                            val locationRows = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                            val ownRow = locationRows.firstOrNull { it.optString("profile_id") == ownProfileId }
                                ?: error("Не удалось определить ваше местоположение для полёта голубя")
                            val fromLat = ownRow.optDouble("latitude", Double.NaN)
                            val fromLon = ownRow.optDouble("longitude", Double.NaN)
                            require(fromLat.isFinite() && fromLon.isFinite() && fromLat in -90.0..90.0 && fromLon in -180.0..180.0) {
                                "Включите передачу геопозиции на этом телефоне"
                            }
                            val recipientLocations = locationRows.mapNotNull { row ->
                                val recipientId = row.optString("profile_id")
                                if (recipientId !in recipientIds) return@mapNotNull null
                                val toLat = row.optDouble("latitude", Double.NaN)
                                val toLon = row.optDouble("longitude", Double.NaN)
                                if (!toLat.isFinite() || !toLon.isFinite() ||
                                    toLat !in -90.0..90.0 || toLon !in -180.0..180.0
                                ) return@mapNotNull null
                                Triple(recipientId, toLat, toLon)
                            }
                            require(recipientLocations.isNotEmpty()) {
                                "Сообщение отправлено, но у получателя нет доступной геопозиции"
                            }
                            recipientLocations.forEach { (recipientId, toLat, toLon) ->
                                backend.publishDoveFlight(
                                    conversationId, recipientId, fromLat, fromLon, toLat, toLon
                                )
                            }
                            error = null
                        }.onFailure { error = it.message ?: "Не удалось подготовить полёт голубя" }
                    }
                }
            )
            1 -> FamilyScreen(Modifier.padding(padding), backend, familyId, familyName, { familyName = it }, inviteCode, { inviteCode = it }, joinCode, { joinCode = it },
                sharing, { enabled ->
                    if (enabled && !trackingGranted) {
                        pendingEnableSharing = true
                        requestLocation()
                    } else if (enabled) {
                        pendingEnableSharing = true
                    } else {
                        sharing = false
                        stopTracking()
                        scope.launch {
                            runCatching { backend.setSharing(false) }
                                .onSuccess { error = null }
                                .onFailure { error = it.message ?: "Передача координат выключена на этом телефоне; сервер пока не подтвердил изменение." }
                        }
                    }
                }, onFamilyChanged = { familyId = backend.familyId() },
                onSelectConversation = { activeConversationId = it; tab = 0 },
                onOpenRoute = { tab = 5 }, error = error, onError = { error = it })

            3 -> if (showSafeZones) {
                SafeZonesListScreen(
                    Modifier.padding(padding),
                    backend,
                    onBack = { showSafeZones = false },
                    onCreateZone = { showSafeZones = false; zoneSelectionRequested = true; tab = 0 }
                )
            } else {
                SecurityOverviewScreen(
                    Modifier.padding(padding),
                    backend,
                    trackingGranted,
                    notificationsGranted,
                    onSos = {
                        playSosWarning()
                        scope.launch {
                            runCatching { backend.sendSos("Сигнал SOS! Нужна помощь.") }
                                .onFailure { error = it.message ?: "Не удалось отправить сигнал SOS" }
                        }
                    },
                    onOpenZones = { showSafeZones = true },
                    onCreateZone = { zoneSelectionRequested = true; tab = 0 }
                )
            }
            4 -> MoreScreen(
                Modifier.padding(padding), backend, familyId, darkTheme, onDarkThemeChange, notificationsGranted,
                requestNotifications, { activeConversationId = it }, { tab = 0 },
                { zoneSelectionRequested = true; tab = 0 }, languageCode, onLanguageChange, onSignOut
            )
            5 -> RoutePlannerScreen(Modifier.padding(padding), trackingGranted, backend, familyId, onBack = { tab = 0 })
            else -> GeminiScreen(Modifier.padding(padding), backend, languageCode, onError = { error = it })
        }
    }
}


@Composable
private fun SecurityOverviewScreen(
    modifier: Modifier,
    backend: FamilyBackend,
    trackingGranted: Boolean,
    notificationsGranted: Boolean,
    onSos: () -> Unit,
    onOpenZones: () -> Unit,
    onCreateZone: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val familyId = backend.familyId()
    val dao = remember { LocalFamilyDatabase.get(context).familyDao() }
    var zones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    var confirmSos by remember { mutableStateOf(false) }
    var pushHealth by remember { mutableStateOf<JSONObject?>(null) }
    var pushHealthLoading by remember { mutableStateOf(true) }
    var pushHealthError by remember { mutableStateOf<String?>(null) }

    suspend fun refreshPushHealth() {
        pushHealthLoading = true
        pushHealthError = null
        runCatching { backend.checkPushHealth() }
            .onSuccess { pushHealth = it }
            .onFailure {
                pushHealth = null
                pushHealthError = it.message ?: "Не удалось проверить состояние уведомлений."
            }
        pushHealthLoading = false
    }

    LaunchedEffect(familyId) {
        if (familyId.isNullOrBlank()) {
            zones = emptyList()
        } else {
            zones = runCatching { syncSafeZones(backend, dao, familyId) }
                .getOrElse { dao.zones(familyId).filter { zone -> zone.deletedAt == null } }
        }
        refreshPushHealth()
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(AppLocalization.text("Безопасность"), style = MaterialTheme.typography.headlineLarge)

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(36.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(AppLocalization.text("Безопасность"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(
                        zones.count { it.enabled }.toString() + " · " + AppLocalization.text("Безопасные зоны"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("SOS", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onErrorContainer)
                    Text("SOS", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                }
                Button(
                    onClick = { confirmSos = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("SOS") }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(AppLocalization.text("Безопасные зоны"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(zones.count { it.enabled }.toString(), style = FamilyDesign.TechnicalData)
                    IconButton(onClick = onOpenZones) { Icon(Icons.Default.ChevronRight, contentDescription = AppLocalization.text("Безопасные зоны")) }
                }
                OutlinedButton(onClick = onCreateZone, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(AppLocalization.text("Добавить безопасную зону"))
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(AppLocalization.text("Уведомления"), style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AppLocalization.text("Геопозиция"), modifier = Modifier.weight(1f))
                    Icon(
                        if (trackingGranted) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (trackingGranted) FamilyDesign.Success else MaterialTheme.colorScheme.error
                    )
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AppLocalization.text("Уведомления"), modifier = Modifier.weight(1f))
                    Icon(
                        if (notificationsGranted) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (notificationsGranted) FamilyDesign.Success else MaterialTheme.colorScheme.error
                    )
                }
                HorizontalDivider()
                Text(AppLocalization.text("Состояние push-уведомлений"), style = MaterialTheme.typography.titleSmall)
                if (pushHealthLoading) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else if (pushHealthError != null) {
                    Text(AppLocalization.text("Не удалось проверить состояние уведомлений."),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(AppLocalization.text("Сервер Firebase"), modifier = Modifier.weight(1f))
                        Text(AppLocalization.text(if (pushHealth?.optBoolean("serverConfigured") == true) "Настроен" else "Не настроен"),
                            color = if (pushHealth?.optBoolean("serverConfigured") == true) FamilyDesign.Success else MaterialTheme.colorScheme.error)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(AppLocalization.text("Это устройство"), modifier = Modifier.weight(1f))
                        Text(AppLocalization.text(if (pushHealth?.optBoolean("deviceRegistered") == true) "Зарегистрировано" else "Не зарегистрировано"),
                            color = if (pushHealth?.optBoolean("deviceRegistered") == true) FamilyDesign.Success else MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(enabled = !pushHealthLoading, onClick = { scope.launch { refreshPushHealth() } }) {
                    Text(AppLocalization.text("Проверить снова"))
                }
                OutlinedButton(
                    onClick = { SosVoiceAlert.speak(context, "Внимание! Внимание! Нужна помощь.", "ru") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(AppLocalization.text("Проверить голосовой сигнал SOS"))
                }
                Text(AppLocalization.text("Проверка голоса не отправляет сигнал SOS."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            }
        }
    }

    if (confirmSos) {
        AlertDialog(
            onDismissRequest = { confirmSos = false },
            title = { Text("SOS") },
            text = { Text(AppLocalization.text("Сигнал SOS сохранится на сервере. Уведомления зависят от настройки Firebase и регистрации устройств семьи.")) },
            confirmButton = {
                TextButton(onClick = { confirmSos = false; onSos() }) { Text(AppLocalization.text("Отправить")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSos = false }) { Text(AppLocalization.text("Отмена")) }
            }
        )
    }
}

@Composable
private fun SafeZonesListScreen(
    modifier: Modifier,
    backend: FamilyBackend,
    onBack: () -> Unit,
    onCreateZone: () -> Unit
) {
    val context = LocalContext.current
    val familyId = backend.familyId()
    val dao = remember { LocalFamilyDatabase.get(context).familyDao() }
    val scope = rememberCoroutineScope()
    var zones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    var editingZone by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var deletingZone by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var zoneName by remember { mutableStateOf("") }
    var zoneRadius by remember { mutableFloatStateOf(FamilyDesign.DefaultSafeZoneRadiusMeters) }
    var notifyOnEnter by remember { mutableStateOf(true) }
    var notifyOnExit by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(familyId) {
        if (familyId.isNullOrBlank()) {
            zones = emptyList()
        } else {
            zones = runCatching { syncSafeZones(backend, dao, familyId) }
                .getOrElse { dao.zones(familyId).filter { zone -> zone.deletedAt == null } }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = AppLocalization.text("Безопасные зоны")) }
            Text(AppLocalization.text("Безопасные зоны"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onCreateZone) { Icon(Icons.Default.Add, contentDescription = AppLocalization.text("Добавить безопасную зону")) }
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (zones.none { it.deletedAt == null }) {
                Text(AppLocalization.text("Безопасные зоны"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            zones.filter { it.deletedAt == null }.forEach { zone ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(zone.name, style = MaterialTheme.typography.titleMedium)
                                Text(AppLocalization.text("Радиус " + zone.radiusMeters.toInt() + " м"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(
                                if (zone.enabled) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (zone.enabled) FamilyDesign.Success else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HorizontalDivider()
                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = {
                                editingZone = zone
                                zoneName = zone.name
                                zoneRadius = zone.radiusMeters
                                notifyOnEnter = zone.notifyOnEnter
                                notifyOnExit = zone.notifyOnExit
                            }) { Text(AppLocalization.text("Изменить зону")) }
                            TextButton(onClick = { deletingZone = zone }) {
                                Text(AppLocalization.text("Удалить зону"), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        Button(onClick = onCreateZone, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(AppLocalization.text("Добавить безопасную зону"))
        }
    }

    editingZone?.let { zone ->
        AlertDialog(
            onDismissRequest = { editingZone = null },
            title = { Text(AppLocalization.text("Изменить зону")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = zoneName,
                        onValueChange = { zoneName = it },
                        label = { Text(AppLocalization.text("Название зоны")) },
                        singleLine = true
                    )
                    Text(AppLocalization.text("Радиус " + zoneRadius.toInt() + " м"))
                    Slider(value = zoneRadius, onValueChange = { zoneRadius = it }, valueRange = 25f..1000f)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = notifyOnEnter, onCheckedChange = { notifyOnEnter = it })
                        Text(AppLocalization.text("Уведомлять при входе"))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = notifyOnExit, onCheckedChange = { notifyOnExit = it })
                        Text(AppLocalization.text("Уведомлять при выходе"))
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = zoneName.isNotBlank(), onClick = {
                    val updated = zone.copy(
                        name = zoneName.trim(),
                        radiusMeters = zoneRadius,
                        notifyOnEnter = notifyOnEnter,
                        notifyOnExit = notifyOnExit,
                        createdAt = System.currentTimeMillis(),
                        deletedAt = null
                    )
                    scope.launch {
                        runCatching {
                            // Persist locally first; syncSafeZones reconciles this timestamp with the remote row on the next refresh.
                            dao.putZone(updated)
                            runCatching { backend.upsertSafeZone(updated) }
                        }.onSuccess {
                            zones = dao.zones(zone.familyId).filter { it.deletedAt == null }
                            editingZone = null
                            error = null
                        }.onFailure { error = it.message }
                    }
                }) { Text(AppLocalization.text("Сохранить")) }
            },
            dismissButton = {
                TextButton(onClick = { editingZone = null }) { Text(AppLocalization.text("Отмена")) }
            }
        )
    }

    deletingZone?.let { zone ->
        AlertDialog(
            onDismissRequest = { deletingZone = null },
            title = { Text(AppLocalization.text("Удалить зону")) },
            text = { Text(zone.name) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching {
                            dao.putZone(zone.copy(deletedAt = System.currentTimeMillis()))
                            runCatching { backend.deleteSafeZone(zone.id) }
                        }.onSuccess {
                            zones = dao.zones(zone.familyId).filter { it.deletedAt == null }
                            deletingZone = null
                            error = null
                        }.onFailure { error = it.message }
                    }
                }) { Text(AppLocalization.text("Удалить")) }
            },
            dismissButton = {
                TextButton(onClick = { deletingZone = null }) { Text(AppLocalization.text("Отмена")) }
            }
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun MapScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, familyName: String, darkTheme: Boolean, onDarkThemeChange: (Boolean) -> Unit, granted: Boolean, sharing: Boolean, backgroundGranted: Boolean, enableLocation: () -> Unit, requestBackgroundLocation: () -> Unit, startZoneSelection: Boolean, onZoneSelectionHandled: () -> Unit, onSos: () -> Unit, error: String?, initialConversationId: String?, onConversationIdChange: (String) -> Unit, onError: (String) -> Unit, securityOnly: Boolean, doveFlights: List<DoveFlight>, onDoveFlightsFinished: (Set<String>) -> Unit, onOpenRoute: () -> Unit, onCreateZone: () -> Unit, onMessageSent: (String) -> Unit) {
    var confirmSos by remember { mutableStateOf(false) }
    var sosAlerts by remember { mutableStateOf(emptyList<SosAlert>()) }
    var mapStatus by remember { mutableStateOf<String?>(null) }
    var familyLocations by remember { mutableStateOf(emptyList<LocationPin>()) }
    var familyRoutes by remember { mutableStateOf(emptyList<FamilyRoutePin>()) }
    var ownLocation by remember { mutableStateOf<LocationPin?>(null) }
    var safeZones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    var zoneFamilyMembers by remember { mutableStateOf(JSONArray()) }
    var zoneTargetProfileIds by remember { mutableStateOf(emptySet<String>()) }
    var zoneName by remember { mutableStateOf("") }
    var zoneRadius by remember { mutableFloatStateOf(FamilyDesign.DefaultSafeZoneRadiusMeters) }
    var selectedZonePoint by remember { mutableStateOf<LatLng?>(null) }
    var editingZone by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var zoneToDelete by remember { mutableStateOf<SafeZoneEntity?>(null) }
    var showZoneDialog by remember { mutableStateOf(false) }
    var selectingZonePoint by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val localDao = remember { LocalFamilyDatabase.get(context).familyDao() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var is3D by remember {
        mutableStateOf(context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE).getBoolean("map_3d", false))
    }
    var deviceLocationEnabled by remember {
        mutableStateOf(context.getSystemService(LocationManager::class.java).isLocationEnabled)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                deviceLocationEnabled = context.getSystemService(LocationManager::class.java).isLocationEnabled
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(startZoneSelection) {
        if (startZoneSelection) {
            when {
                familyId == null -> mapStatus = "Сначала создайте семейную группу на вкладке «Семья»."
                !granted -> { enableLocation(); mapStatus = "Разрешите доступ к геопозиции." }
                !backgroundGranted -> { requestBackgroundLocation(); mapStatus = "Для безопасных зон нужно разрешить геолокацию «Всегда»." }
                else -> {
                    editingZone = null
                    zoneTargetProfileIds = emptySet()
                    zoneName = ""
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
                runCatching { zoneFamilyMembers = backend.loadFamilyMembers() }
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
                            ownLocation = LocationPin(backend.deviceProfileName()?.takeIf { it.isNotBlank() } ?: "Мой телефон", cached.latitude, cached.longitude, (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it >= 0 }, java.time.Instant.ofEpochMilli(cached.time).toString())
                        }
                    }
                    fused.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token)
                        .addOnSuccessListener { location ->
                            if (location != null) {
                                ownLocation = LocationPin(backend.deviceProfileName()?.takeIf { it.isNotBlank() } ?: "Мой телефон", location.latitude, location.longitude, (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it >= 0 }, java.time.Instant.ofEpochMilli(location.time).toString())
                            }
                        }
                } catch (_: SecurityException) {
                    ownLocation = null
                }
                delay(60000)
            }
        }
    }
    LaunchedEffect(familyId, lifecycleOwner) {
        val id = familyId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    val alerts = backend.loadSosAlerts()
                    sosAlerts = (0 until alerts.length()).mapNotNull { index ->
                        alerts.optJSONObject(index)?.let { row ->
                            SosAlert(
                                row.optString("id"),
                                row.optString("display_name", "Участник"),
                                row.optString("message"),
                                row.optString("created_at"),
                                row.optString("profile_id").takeIf { it.isNotBlank() && it != "null" }
                            )
                        }
                    }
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
                                    row.optString("recorded_at").takeIf { it.isNotBlank() }
                                        ?: row.optString("updated_at").takeIf { it.isNotBlank() }
                                )
                            }
                    }
                    val routeRows = backend.loadFamilyRoutes()
                    familyRoutes = (0 until routeRows.length()).mapNotNull { index ->
                        val row = routeRows.optJSONObject(index) ?: return@mapNotNull null
                        val coordinates = row.optJSONArray("route_points") ?: return@mapNotNull null
                        val points = (0 until coordinates.length()).mapNotNull { pointIndex ->
                            val point = coordinates.optJSONObject(pointIndex) ?: return@mapNotNull null
                            val latitude = point.optDouble("latitude", Double.NaN)
                            val longitude = point.optDouble("longitude", Double.NaN)
                            if (latitude in -90.0..90.0 && longitude in -180.0..180.0) LatLng(latitude, longitude) else null
                        }
                        if (points.size < 2) null else FamilyRoutePin(
                            row.optString("display_name").ifBlank { "Участник" },
                            row.optString("origin_label"),
                            row.optString("destination_label"),
                            points
                        )
                    }
                }
                delay(60000)
            }
        }
    }
    if (zoneToDelete != null) {
        val target = zoneToDelete
        AlertDialog(
            onDismissRequest = { zoneToDelete = null },
            title = { Text(AppLocalization.text("Удалить безопасную зону?")) },
            text = { Text(AppLocalization.text("Зона «${target?.name.orEmpty()}» будет удалена с этого телефона.")) },
            confirmButton = {
                TextButton(onClick = {
                    val zone = target ?: return@TextButton
                    scope.launch {
                        runCatching {
                            localDao.markZoneDeleted(zone.id, System.currentTimeMillis())
                            safeZones = localDao.zones(zone.familyId)
                            GeofenceRegistration(context).register(safeZones)
                            backend.deleteSafeZone(zone.id)
                            localDao.hardDeleteZone(zone.id)
                            safeZones = localDao.zones(zone.familyId)
                            zoneToDelete = null
                        }.onFailure {
                            mapStatus = "Удаление сохранено на телефоне и будет синхронизировано при восстановлении связи."
                            zoneToDelete = null
                        }
                    }
                }) { Text(AppLocalization.text("Удалить")) }
            },
            dismissButton = { TextButton(onClick = { zoneToDelete = null }) { Text(AppLocalization.text("Отмена")) } }
        )
    }
    if (showZoneDialog) {
        AlertDialog(
            onDismissRequest = { showZoneDialog = false; selectingZonePoint = false; editingZone = null },
            title = { Text(AppLocalization.text(if (editingZone == null) "Новая безопасная зона" else "Изменить безопасную зону")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = zoneName,
                        onValueChange = { zoneName = it },
                        label = { Text(AppLocalization.text("Название: дом, школа, работа…")) },
                        singleLine = true
                    )
                    Text(AppLocalization.text("Радиус: ${zoneRadius.toInt()} м"))
                    Slider(
                        value = zoneRadius,
                        onValueChange = { zoneRadius = it },
                        valueRange = 25f..1000f,
                        steps = 35
                    )
                    selectedZonePoint?.let {
                        Text(AppLocalization.text("Точка: %.5f, %.5f".format(it.latitude, it.longitude)),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(AppLocalization.text("Участники, для которых действует зона"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    val allTargetMembers = (0 until zoneFamilyMembers.length()).mapNotNull { index ->
                        zoneFamilyMembers.optJSONObject(index)?.let { member ->
                            val id = member.optString("profile_id").ifBlank { member.optString("user_id") }
                            if (id.isBlank()) null else id to member.optString("display_name", "Участник")
                        }
                    }
                    val activeTargetIds = if (zoneTargetProfileIds.isEmpty()) {
                        allTargetMembers.map { it.first }.toSet()
                    } else zoneTargetProfileIds
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())
                    ) {
                        allTargetMembers.forEach { (profileId, displayName) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = profileId in activeTargetIds,
                                    onCheckedChange = { checked ->
                                        val next = if (checked) activeTargetIds + profileId
                                            else activeTargetIds - profileId
                                        if (next.isNotEmpty()) {
                                            zoneTargetProfileIds = if (next.size == allTargetMembers.size) emptySet() else next
                                        }
                                    }
                                )
                                Text(displayName, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (allTargetMembers.isEmpty()) {
                            Text(AppLocalization.text("Список участников пока не загружен. По умолчанию зона действует для всей семьи."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(AppLocalization.text("Уведомлять при входе и выходе из зоны."),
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
                                val zoneDraft = if (previous == null) {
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
                                }
                                val zone = zoneDraft.copy(targetProfileIds = zoneTargetProfileIds.joinToString(","))
                                localDao.putZone(zone)
                                safeZones = localDao.zones(family)
                                GeofenceRegistration(context).register(safeZones)
                                runCatching { backend.upsertSafeZone(zone) }
                                    .onFailure {
                                        mapStatus = "Зона сохранена на телефоне. Синхронизация с семьёй ожидает подключения к интернету."
                                    }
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
                    Text(AppLocalization.text("Сохранить"))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showZoneDialog = false
                    selectingZonePoint = false
                    editingZone = null
                }) {
                    Text(AppLocalization.text("Отмена"))
                }
            }
        )
    }
    if (confirmSos) {
        AlertDialog(
            onDismissRequest = { confirmSos = false },
            title = { Text(AppLocalization.text("Отправить сигнал SOS?")) },
            text = { Text(AppLocalization.text("Участники семьи увидят сигнал о том, что вам нужна помощь.")) },
            confirmButton = {
                TextButton(onClick = { confirmSos = false; onSos() }) { Text(AppLocalization.text("Отправить SOS")) }
            },
            dismissButton = { TextButton(onClick = { confirmSos = false }) { Text(AppLocalization.text("Отмена")) }
            }
        )
    }
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val mapHeight = maxHeight * 0.68f
        Column(Modifier.fillMaxSize()) {
            if (!securityOnly) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(familyName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        val onlineCount = familyLocations.size + if (ownLocation != null) 1 else 0
                        Text(AppLocalization.text("На связи: $onlineCount"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { onDarkThemeChange(!darkTheme) }) {
                        Icon(
                            if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = if (darkTheme) "Светлая тема" else "Тёмная тема"
                        )
                    }
                    Button(
                        onClick = { confirmSos = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C)),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) { Text(AppLocalization.text("SOS"), color = Color.White) }
                }
            }
            if (securityOnly) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(AppLocalization.text("Безопасность"), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onCreateZone) {
                        Icon(Icons.Default.AddLocationAlt, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(AppLocalization.text("Создать зону"))
                    }
                    Button(
                        onClick = { confirmSos = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) { Text(AppLocalization.text("SOS"), color = Color.White) }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onOpenRoute) {
                        Icon(Icons.Default.Route, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(AppLocalization.text("Маршрут А–Б"))
                    }
                }
                Card(Modifier.fillMaxWidth().height(mapHeight), shape = RoundedCornerShape(22.dp)) {
                    MapLibreMap(
                        Modifier.fillMaxSize(),
                        familyLocations.filterNot { it.displayName == "Я (этот телефон)" } + listOfNotNull(ownLocation),
                        safeZones,
                        routes = familyRoutes,
                        doveFlights = doveFlights,
                        is3D = is3D,
                        onToggle3D = {
                            is3D = !is3D
                            context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
                                .edit().putBoolean("map_3d", is3D).apply()
                        },
                        onDoveFlightsFinished = onDoveFlightsFinished,
                        onMapTap = { point ->
                            if (selectingZonePoint) {
                                selectedZonePoint = point
                                showZoneDialog = true
                                mapStatus = null
                            }
                        }
                    )
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!deviceLocationEnabled) {
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(AppLocalization.text("Геолокация отключена"), fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(AppLocalization.text("Включите геолокацию телефона, чтобы участники семьи видели актуальное местоположение."),
                                color = MaterialTheme.colorScheme.onErrorContainer)
                            TextButton(onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }) { Text(AppLocalization.text("Открыть настройки геолокации")) }
                        }
                    }
                }
                (familyLocations + listOfNotNull(ownLocation)).filter { (it.battery ?: 100) <= 15 }.forEach { lowBattery ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(AppLocalization.text("Низкий заряд: ${lowBattery.displayName}"), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(AppLocalization.text("Осталось ${lowBattery.battery}% заряда"), color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(AppLocalization.text(lowBattery.recordedAt?.let { "Геопозиция обновлена: ${formatChatTimestamp(it)}" } ?: "Время последнего обновления не получено"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
                familyLocations.filter { isLocationStale(it.recordedAt) }.forEach { stale ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp)) {
                            Text(AppLocalization.text("Устаревшая геопозиция: ${stale.displayName}"), fontWeight = FontWeight.SemiBold)
                            Text(
                                stale.recordedAt?.let { "Последнее обновление: ${formatChatTimestamp(it)}" }
                                    ?: "Время обновления неизвестно",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(AppLocalization.text("Это последнее известное местоположение, а не текущие координаты."), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (familyRoutes.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(AppLocalization.text("Маршруты семьи"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            familyRoutes.forEach { route ->
                                Text(AppLocalization.text("${route.displayName}: ${route.originLabel} → ${route.destinationLabel}"),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (mapStatus != null) Text(AppLocalization.text(mapStatus!!), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                sosAlerts.forEach { alert ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE7E0))) {
                        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                                Text(AppLocalization.text("SOS: ${alert.displayName} — ${alert.message}"), color = Color(0xFF8A2D20),
                                    fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                Text(formatChatTimestamp(alert.createdAt), color = Color(0xFF8A2D20),
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching { backend.dismissSosForMe(alert.id) }
                                        .onSuccess { sosAlerts = sosAlerts.filterNot { it.id == alert.id } }
                                        .onFailure { mapStatus = "Не удалось скрыть SOS на этом телефоне: ${it.message}" }
                                }
                            }) { Icon(Icons.Default.Close, contentDescription = AppLocalization.text("Скрыть SOS только у меня"), tint = Color(0xFF8A2D20)) }
                        }
                    }
                }
                if (safeZones.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp)) {
                            Text(AppLocalization.text("Безопасные зоны (${safeZones.size})"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            safeZones.forEach { zone ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).padding(vertical = 3.dp)) {
                                        Text(zone.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                        Text(AppLocalization.text("Радиус ${zone.radiusMeters.toInt()} м"), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.labelSmall)
                                        Text(
                                            if (zone.targetProfileIds.isBlank()) "Для всей семьи"
                                            else "Участников: ${zone.targetProfileIds.split(",").filter { it.isNotBlank() }.size}",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    IconButton(onClick = {
                                        editingZone = zone
                                        zoneName = zone.name
                                        zoneRadius = zone.radiusMeters
                                        zoneTargetProfileIds = zone.targetProfileIds.split(",").filter { it.isNotBlank() }.toSet()
                                        selectedZonePoint = LatLng(zone.latitude, zone.longitude)
                                        showZoneDialog = true
                                    }) { Icon(Icons.Default.Edit, contentDescription = AppLocalization.text("Изменить зону")) }
                                    IconButton(onClick = { zoneToDelete = zone }) {
                                        Icon(Icons.Default.Delete, contentDescription = AppLocalization.text("Удалить зону"), tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
                if (familyId == null) Text(AppLocalization.text("Сначала создайте семейную группу на вкладке «Семья»."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (granted && ownLocation == null) Text(AppLocalization.text("Ищем координаты этого телефона…"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (!granted) Text(AppLocalization.text("Разрешите доступ к геопозиции при использовании приложения, чтобы включить передачу координат."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (granted && !backgroundGranted) Text(AppLocalization.text("Разрешение «Всегда» нужно только для автоматических безопасных зон."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (!securityOnly) {
                    Spacer(Modifier.height(18.dp))
                    Text(AppLocalization.text("Личные сообщения"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(AppLocalization.text("Выберите участника семьи и отправьте ему сообщение. Голубь покажет путь по карте."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    ChatScreen(
                        Modifier.fillMaxWidth().height(620.dp),
                        backend, familyId, initialConversationId,
                        onConversationIdChange, error, onError, onMessageSent
                    )
                }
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
                createdAt = updatedAt,
                targetProfileIds = (row.optJSONArray("target_profile_ids") ?: JSONArray())
                    .let { ids -> (0 until ids.length()).mapNotNull { ids.optString(it).takeIf(String::isNotBlank) }.joinToString(",") }
            )
        )
    }
    return dao.zones(familyId)
}

private fun avatarEmoji(key: String): String = when (key) {
    "woman" -> "👩"
    "man" -> "👨"
    "child" -> "🧒"
    "family" -> "👨‍👩‍👧‍👦"
    "star" -> "⭐"
    "heart" -> "💚"
    "sun" -> "🌞"
    "cat" -> "🐱"
    "dog" -> "🐶"
    "fox" -> "🦊"
    "bear" -> "🐻"
    "rabbit" -> "🐰"
    "panda" -> "🐼"
    "lion" -> "🦁"
    "dolphin" -> "🐬"
    "whale" -> "🐳"
    "fish" -> "🐠"
    "turtle" -> "🐢"
    "octopus" -> "🐙"
    "crab" -> "🦀"
    "flower" -> "🌸"
    "rose" -> "🌹"
    "tree" -> "🌳"
    "leaf" -> "🍀"
    "moon" -> "🌙"
    "cloud" -> "☁️"
    "rainbow" -> "🌈"
    "fire" -> "🔥"
    "lightning" -> "⚡"
    "snow" -> "❄️"
    "planet" -> "🪐"
    "rocket" -> "🚀"
    "alien" -> "👽"
    "football" -> "⚽"
    "basketball" -> "🏀"
    "bike" -> "🚲"
    "car" -> "🚗"
    "airplane" -> "✈️"
    "ship" -> "🚢"
    "music" -> "🎵"
    "guitar" -> "🎸"
    "headphones" -> "🎧"
    "camera" -> "📷"
    "book" -> "📚"
    "art" -> "🎨"
    "game" -> "🎮"
    "crown" -> "👑"
    "diamond" -> "💎"
    "gift" -> "🎁"
    "coffee" -> "☕"
    "pizza" -> "🍕"
    "apple" -> "🍎"
    "strawberry" -> "🍓"
    "watermelon" -> "🍉"
    "cake" -> "🎂"
    "chef" -> "👨‍🍳"
    "doctor" -> "🧑‍⚕️"
    "builder" -> "👷"
    "astronaut" -> "🧑‍🚀"
    "sunglasses" -> "😎"
    "smile" -> "😊"
    "cool" -> "🤩"
    "robot" -> "🤖"
    "ghost" -> "👻"
    "penguin" -> "🐧"
    "koala" -> "🐨"
    "butterfly" -> "🦋"
    "bee" -> "🐝"
    "paw" -> "🐾"
    else -> "👤"
}

private fun hasValidatedInternetConnection(context: Context): Boolean {
    val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    val network = connectivity.activeNetwork ?: return false
    val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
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

@Composable
@Suppress("LongParameterList")
private fun FamilyScreen(
    modifier: Modifier, backend: FamilyBackend, familyId: String?, familyName: String, onName: (String) -> Unit,
    inviteCode: String, onInviteCode: (String) -> Unit, joinCode: String, onJoinCode: (String) -> Unit,
    sharing: Boolean, onSharing: (Boolean) -> Unit, onFamilyChanged: () -> Unit,
    onSelectConversation: (String) -> Unit, onOpenRoute: () -> Unit,
    error: String?, onError: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var familyMembers by remember { mutableStateOf(JSONArray()) }
    var familyLocations by remember { mutableStateOf(JSONArray()) }
    var myDisplayName by remember { mutableStateOf(backend.deviceProfileName().orEmpty()) }
    var manualInviteCode by remember { mutableStateOf("") }
    var directProfileCode by remember { mutableStateOf("") }
    var directChatBusy by remember { mutableStateOf(false) }
    var nameBusy by remember { mutableStateOf(false) }
    var selectedMemberId by remember { mutableStateOf<String?>(null) }
    var openingMemberChat by remember { mutableStateOf(false) }
    var confirmRemoveMember by remember { mutableStateOf(false) }
    var removingMember by remember { mutableStateOf(false) }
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
        Text(AppLocalization.text("Семья"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (familyId == null) {
            OutlinedTextField(familyName, onName, label = { Text(AppLocalization.text("Название семьи")) }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && InputValidation.isFamilyNameValid(familyName), onClick = {
                scope.launch { busy = true; runCatching { backend.createFamily(familyName); onFamilyChanged() }.onFailure { onError(it.message ?: "Ошибка") }; busy = false }
            }, modifier = Modifier.fillMaxWidth()) { Text(AppLocalization.text("Создать семью")) }
            OutlinedButton(enabled = !busy, onClick = {
                qrScanner.launch(
                    ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Наведите камеру на QR-код приглашения")
                        .setBeepEnabled(false).setOrientationLocked(false)
                )
            }, modifier = Modifier.fillMaxWidth()) { Text(AppLocalization.text("Сканировать QR-код")) }
            OutlinedTextField(
                value = manualInviteCode,
                onValueChange = { manualInviteCode = it.uppercase().filter { ch -> ch in "0123456789ABCDEF" }.take(12) },
                label = { Text(AppLocalization.text("Код приглашения")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                enabled = !busy && manualInviteCode.length == 12,
                onClick = { onJoinCode(manualInviteCode); manualInviteCode = "" },
                modifier = Modifier.fillMaxWidth()
            ) { Text(AppLocalization.text("Вступить в семью")) }
            Text(AppLocalization.text("Чтобы вступить в семью, откройте полученную ссылку или отсканируйте QR-код."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        } else {
            Text(AppLocalization.text("Семья подключена"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Button(enabled = !busy, onClick = {
                scope.launch {
                    busy = true
                    runCatching { onInviteCode(backend.createInviteCode()) }
                        .onFailure { onError(it.message ?: "Не удалось создать код участника") }
                    busy = false
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(AppLocalization.text(if (busy) "Создаём код…" else "Создать код нового участника")) }
            OutlinedTextField(
                value = directProfileCode,
                onValueChange = { directProfileCode = it.trim().take(80) },
                label = { Text(AppLocalization.text("Код профиля участника для личного чата")) },
                singleLine = true,
                enabled = !directChatBusy,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                enabled = directProfileCode.isNotBlank() && !directChatBusy,
                onClick = {
                    scope.launch {
                        directChatBusy = true
                        runCatching { backend.createDirectConversation(directProfileCode.trim()) }
                            .onSuccess { onSelectConversation(it); directProfileCode = "" }
                            .onFailure { onError(it.message ?: "Не удалось открыть личный чат") }
                        directChatBusy = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(AppLocalization.text(if (directChatBusy) "Открываем чат…" else "Открыть личный чат участника")) }
            if (inviteCode.isNotBlank()) {
                val inviteLink = "${SupabaseConfig.URL}/functions/v1/family-invite?code=" + Uri.encode(inviteCode)
                Text(AppLocalization.text("Код: $inviteCode"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Text(AppLocalization.text("Ссылка для приглашения"), fontWeight = FontWeight.SemiBold)
                Text(inviteLink, style = MaterialTheme.typography.bodySmall)
                InviteQr(inviteLink)
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Вступить в семью «Моя семья»: $inviteLink")
                    }
                    context.startActivity(Intent.createChooser(send, "Отправить приглашение"))
                }, modifier = Modifier.fillMaxWidth()) { Text(AppLocalization.text("Поделиться ссылкой")) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(AppLocalization.text("Передавать мою геопозицию"), fontWeight = FontWeight.SemiBold)
                    Text(AppLocalization.text("Вы можете выключить её в любой момент"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = sharing, onCheckedChange = onSharing)
            }
            Text(AppLocalization.text("Моё имя в семье"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = myDisplayName,
                onValueChange = { myDisplayName = it.take(80) },
                label = { Text(AppLocalization.text("Отображаемое имя")) },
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
            ) { Text(AppLocalization.text(if (nameBusy) "Сохраняем…" else "Сохранить имя")) }
            var membersExpanded by remember { mutableStateOf(true) }
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = { membersExpanded = !membersExpanded }
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(AppLocalization.text("Участники семьи (${familyMembers.length()})"), modifier = Modifier.weight(1f),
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
                            val locationStatus = when {
                                !member.optBoolean("sharing_enabled", false) -> "Передача координат выключена"
                                location == null -> "Местоположение пока не получено"
                                location.optString("recorded_at").isBlank() -> "Последнее местоположение, время обновления неизвестно"
                                isLocationStale(location.optString("recorded_at")) ->
                                    "Последнее известное место: ${formatChatTimestamp(location.optString("recorded_at"))}"
                                else -> "Обновлено: ${formatChatTimestamp(location.optString("recorded_at"))}"
                            }
                            val memberOnline = member.optBoolean("sharing_enabled", false) &&
                                location != null && !isLocationStale(location.optString("recorded_at"))
                            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { selectedMemberId = profileId }) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                        Text(
                                            avatarEmoji(member.optString("avatar_key", "person")),
                                            modifier = Modifier.padding(10.dp),
                                            fontSize = 27.sp
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(member.optString("display_name", "Участник"),
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.SemiBold)
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = if (memberOnline) MaterialTheme.colorScheme.secondaryContainer
                                                    else MaterialTheme.colorScheme.surfaceVariant
                                            ) {
                                                Text(
                                                    if (memberOnline) "В сети" else "Не в сети",
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (memberOnline) MaterialTheme.colorScheme.onSecondaryContainer
                                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Text(AppLocalization.text(locationStatus), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall)
                                        location?.let {
                                            Text(AppLocalization.text("Широта: %.5f").format(it.optDouble("latitude")),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                style = MaterialTheme.typography.labelSmall)
                                            Text(AppLocalization.text("Долгота: %.5f").format(it.optDouble("longitude")),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                style = MaterialTheme.typography.labelSmall)
                                            val gpsTime = it.optString("recorded_at").ifBlank { it.optString("updated_at") }
                                            Text(
                                                AppLocalization.text(
                                                    if (gpsTime.isBlank()) "Время последней работы GPS неизвестно"
                                                    else "Последняя работа GPS: QZVAR0QZ"
                                                ).replace("QZVAR0QZ", if (gpsTime.isBlank()) "" else formatChatTimestamp(gpsTime)),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                            if (!it.isNull("battery_percent")) {
                                                Text(AppLocalization.text("Заряд: ${it.optInt("battery_percent")}%"),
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
            Spacer(Modifier.height(16.dp))
            NotebookSection(Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            PersonalCalendarSection(Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            PersonalAgentSummarySection(Modifier.fillMaxWidth())
        }
        if (error != null) Text(AppLocalization.text(error), color = MaterialTheme.colorScheme.error)
    }
    selectedMemberId?.let { selectedId ->
        val member = (0 until familyMembers.length()).mapNotNull { familyMembers.optJSONObject(it) }
            .firstOrNull { it.optString("profile_id").ifBlank { it.optString("user_id") } == selectedId }
        val location = (0 until familyLocations.length()).mapNotNull { familyLocations.optJSONObject(it) }
            .firstOrNull { it.optString("profile_id") == selectedId }
        val ownMember = (0 until familyMembers.length()).mapNotNull { familyMembers.optJSONObject(it) }
            .firstOrNull { it.optString("profile_id").ifBlank { it.optString("user_id") } == backend.deviceProfileId() }
        val canRemoveMember = ownMember?.optString("role") == "owner" && selectedId != backend.deviceProfileId()
        if (member != null && !confirmRemoveMember) {
            val sharingEnabled = member.optBoolean("sharing_enabled", false)
            AlertDialog(
                onDismissRequest = { if (!openingMemberChat) selectedMemberId = null },
                title = { Text(AppLocalization.text("Карточка участника")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text(avatarEmoji(member.optString("avatar_key", "person")),
                                modifier = Modifier.padding(12.dp), fontSize = 34.sp)
                        }
                        Text(member.optString("display_name", "Участник"),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.CenterHorizontally))
                        Text(AppLocalization.text(if (sharingEnabled) "Передача геопозиции включена" else "Передача геопозиции выключена"),
                            color = if (sharingEnabled) FamilyDesign.Success else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterHorizontally))
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(AppLocalization.text("Текущее местоположение"), fontWeight = FontWeight.SemiBold)
                                Text(
                                    when {
                                        !sharingEnabled -> "Участник отключил передачу координат."
                                        location == null -> "Местоположение ещё не получено."
                                        isLocationStale(location.optString("recorded_at")) ->
                                            "Последнее известное местоположение: ${formatChatTimestamp(location.optString("recorded_at"))}"
                                        else -> "Обновлено: ${formatChatTimestamp(location.optString("recorded_at"))}"
                                    },
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (location != null) {
                                    Text(AppLocalization.text("Координаты: %.5f, %.5f").format(
                                        location.optDouble("latitude"), location.optDouble("longitude")
                                    ), style = MaterialTheme.typography.bodySmall)
                                    if (!location.isNull("battery_percent")) {
                                        Text(AppLocalization.text("Заряд: ${location.optInt("battery_percent")}%"),
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = !openingMemberChat && selectedId != backend.deviceProfileId(), onClick = {
                        openingMemberChat = true
                        scope.launch {
                            runCatching { backend.createDirectConversation(selectedId) }
                                .onSuccess { conversationId ->
                                    selectedMemberId = null
                                    onSelectConversation(conversationId)
                                }
                                .onFailure { onError(it.message ?: "Не удалось открыть личный чат") }
                            openingMemberChat = false
                        }
                    }) { Text(AppLocalization.text(if (openingMemberChat) "Открываем…" else "Написать")) }
                },
                dismissButton = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (canRemoveMember) {
                            TextButton(
                                enabled = !openingMemberChat && !removingMember,
                                onClick = { confirmRemoveMember = true }
                            ) { Text(AppLocalization.text("Удалить"), color = MaterialTheme.colorScheme.error) }
                        }
                        TextButton(onClick = { selectedMemberId = null; onOpenRoute() }) { Text(AppLocalization.text("Маршрут")) }
                        TextButton(enabled = !openingMemberChat, onClick = { selectedMemberId = null }) { Text(AppLocalization.text("Закрыть")) }
                    }
                }
            )
        }
        if (confirmRemoveMember) {
            AlertDialog(
                onDismissRequest = { if (!removingMember) confirmRemoveMember = false },
                title = { Text(AppLocalization.text("Удалить участника?")) },
                text = { Text(AppLocalization.text("Участник потеряет доступ к семейной карте и семейным чатам. Чтобы вернуться, ему понадобится новое приглашение.")) },
                confirmButton = {
                    TextButton(enabled = !removingMember, onClick = {
                        removingMember = true
                        scope.launch {
                            runCatching {
                                backend.removeFamilyMember(selectedId)
                                backend.loadFamilyMembers() to backend.loadFamilyLocations()
                            }.onSuccess { (members, locations) ->
                                familyMembers = members
                                familyLocations = locations
                                selectedMemberId = null
                                confirmRemoveMember = false
                            }.onFailure {
                                onError(it.message ?: "Не удалось удалить участника")
                                confirmRemoveMember = false
                            }
                            removingMember = false
                        }
                    }) { Text(AppLocalization.text(if (removingMember) "Удаляем…" else "Удалить"), color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(enabled = !removingMember, onClick = { confirmRemoveMember = false }) { Text(AppLocalization.text("Отмена")) }
                }
            )
        }
    }
}


@Composable
private fun ChatScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, initialConversationId: String?, onConversationIdChange: (String) -> Unit, error: String?, onError: (String) -> Unit, onMessageSent: (String) -> Unit) {
    var conversationId by remember { mutableStateOf(initialConversationId) }
    var familyConversationId by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf(listOf<ChatLine>()) }
    var pendingChatMessages by remember { mutableStateOf(emptyList<PendingChatMessageEntity>()) }
    var draft by remember { mutableStateOf("") }
    var showLargeKeyboard by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var cacheMessage by remember { mutableStateOf<String?>(null) }
    var flyingMessageIds by remember { mutableStateOf(emptySet<String>()) }
    var observedOutgoingMessageIds by remember { mutableStateOf(emptySet<String>()) }
    var initialMessagesLoaded by remember { mutableStateOf(false) }
    var showFamilyMemberPicker by remember { mutableStateOf(false) }
    var familyMembersForChat by remember { mutableStateOf(JSONArray()) }
    var openingSelectedMember by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val localDao = remember { LocalFamilyDatabase.get(context).familyDao() }
    val ownProfileId = remember { backend.deviceProfileId() }
    val ownDisplayName = remember { backend.deviceProfileName().orEmpty() }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = conversationId
        if (uri != null && id != null) {
            scope.launch {
                uploading = true
                runCatching {
                    backend.uploadChatAttachment(id, uri)
                    var rows = backend.getMessages(id)
                    backend.markMessagesDelivered(id)
                    backend.markMessagesRead(id)
                    rows = backend.getMessages(id)
                    pendingChatMessages = localDao.pendingChatMessages(id)
                    val loadedMessages = (0 until rows.length()).mapNotNull { i ->
                        rows.optJSONObject(i)?.let { row ->
                            ChatLine(
                                row.optString("id"),
                                row.optString("sender_name", "Участник"),
                                row.optString("body"),
                                row.optString("attachment_path").takeIf { it.isNotBlank() },
                                row.optString("attachment_name").takeIf { it.isNotBlank() },
                                row.optString("attachment_mime").takeIf { it.isNotBlank() },
                                row.optString("created_at"),
                                row.optString("delivered_at").takeIf { it.isNotBlank() && it != "null" },
                                row.optString("read_at").takeIf { it.isNotBlank() && it != "null" },
                                row.optString("sender_id").takeIf { it.isNotBlank() && it != "null" },
                                false,
                                row.optString("client_message_id").takeIf { it.isNotBlank() && it != "null" }
                            )
                        }
                    }
                    val newOutgoingIds = loadedMessages
                        .filter { it.senderProfileId == ownProfileId }
                        .map { it.clientMessageId ?: it.id }
                        .filterNot { it in observedOutgoingMessageIds }
                    if (newOutgoingIds.isNotEmpty()) {
                        onMessageSent(id)
                    }
                    observedOutgoingMessageIds = observedOutgoingMessageIds + loadedMessages
                        .filter { it.senderProfileId == ownProfileId }
                        .map { it.clientMessageId ?: it.id }
                    initialMessagesLoaded = true
                    messages = loadedMessages
                }.onFailure { onError(it.message ?: "Не удалось отправить файл") }
                uploading = false
            }
        }
    }
    LaunchedEffect(initialConversationId) {
        if (initialConversationId != null && initialConversationId != conversationId) conversationId = initialConversationId
    }
    LaunchedEffect(familyId) {
        if (familyId != null) {
            runCatching { backend.familyConversationId() }
                .onSuccess { id ->
                    familyConversationId = id
                    if (conversationId == null) {
                        conversationId = id
                        onConversationIdChange(id)
                    }
                }
                .onFailure { onError(it.message ?: "Не удалось открыть семейный чат") }
        } else {
            familyConversationId = null
            conversationId = null
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(conversationId) {
        val id = conversationId ?: return@LaunchedEffect
        initialMessagesLoaded = false
        observedOutgoingMessageIds = emptySet()
        pendingChatMessages = localDao.pendingChatMessages(id)
        if (pendingChatMessages.isNotEmpty()) schedulePendingChatMessageDelivery(context)
    }
    LaunchedEffect(conversationId, lifecycleOwner) {
        val id = conversationId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching {
                    var rows = backend.getMessages(id)
                    backend.markMessagesDelivered(id)
                    backend.markMessagesRead(id)
                    rows = backend.getMessages(id)
                    pendingChatMessages = localDao.pendingChatMessages(id)
                    if (pendingChatMessages.isNotEmpty()) schedulePendingChatMessageDelivery(context)
                    val loadedMessages = (0 until rows.length()).mapNotNull { i ->
                        rows.optJSONObject(i)?.let { row ->
                            ChatLine(
                                row.optString("id"),
                                row.optString("sender_name", "Участник"),
                                row.optString("body"),
                                row.optString("attachment_path").takeIf { it.isNotBlank() },
                                row.optString("attachment_name").takeIf { it.isNotBlank() },
                                row.optString("attachment_mime").takeIf { it.isNotBlank() },
                                row.optString("created_at"),
                                row.optString("delivered_at").takeIf { it.isNotBlank() && it != "null" },
                                row.optString("read_at").takeIf { it.isNotBlank() && it != "null" },
                                row.optString("sender_id").takeIf { it.isNotBlank() && it != "null" },
                                false,
                                row.optString("client_message_id").takeIf { it.isNotBlank() && it != "null" }
                            )
                        }
                    }
                    val newOutgoingIds = loadedMessages
                        .filter { it.senderProfileId == ownProfileId }
                        .map { it.clientMessageId ?: it.id }
                        .filterNot { it in observedOutgoingMessageIds }
                    if (initialMessagesLoaded && newOutgoingIds.isNotEmpty()) {
                        onMessageSent(id)
                    }
                    observedOutgoingMessageIds = observedOutgoingMessageIds + loadedMessages
                        .filter { it.senderProfileId == ownProfileId }
                        .map { it.clientMessageId ?: it.id }
                    initialMessagesLoaded = true
                    messages = loadedMessages
                }.onFailure { onError(it.message ?: "Не удалось загрузить чат") }
                delay(45000)
            }
        }
    }
    if (showFamilyMemberPicker) {
        AlertDialog(
            onDismissRequest = { if (!openingSelectedMember) showFamilyMemberPicker = false },
            title = { Text(AppLocalization.text("Выберите участника для чата")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (index in 0 until familyMembersForChat.length()) {
                        val member = familyMembersForChat.optJSONObject(index) ?: continue
                        val profileId = member.optString("profile_id").ifBlank { member.optString("user_id") }
                        if (profileId.isBlank() || profileId == ownProfileId) continue
                        TextButton(
                            enabled = !openingSelectedMember,
                            onClick = {
                                scope.launch {
                                    openingSelectedMember = true
                                    runCatching { backend.createDirectConversation(profileId) }
                                        .onSuccess {
                                            conversationId = it
                                            onConversationIdChange(it)
                                            showFamilyMemberPicker = false
                                        }
                                        .onFailure { onError(it.message ?: "Не удалось открыть чат участника") }
                                    openingSelectedMember = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(member.optString("display_name", "Участник"), modifier = Modifier.weight(1f))
                            Icon(Icons.Default.ChatBubbleOutline, contentDescription = null)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFamilyMemberPicker = false }, enabled = !openingSelectedMember) {
                    Text(AppLocalization.text("Закрыть"))
                }
            }
        )
    }
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(AppLocalization.text("Очистить диалог?")) },
            text = { Text(AppLocalization.text("Вся переписка и вложения этого чата будут удалены у всех участников. Восстановить их нельзя.")) },
            confirmButton = {
                TextButton(enabled = !uploading && !clearing, onClick = {
                    showClearDialog = false
                    scope.launch {
                        val id = conversationId ?: return@launch
                        clearing = true
                        try {
                            backend.clearConversation(id)
                            localDao.clearPendingChatMessages(id)
                            pendingChatMessages = emptyList()
                            messages = emptyList()
                        } catch (e: Exception) {
                            onError(e.message ?: "Не удалось очистить диалог")
                        } finally {
                            clearing = false
                        }
                    }
                }) { Text(AppLocalization.text(if (clearing) "Очищаем…" else "Очистить у всех")) }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text(AppLocalization.text("Отмена")) } }
        )
    }
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (conversationId != null && conversationId == familyConversationId) "Семейный чат" else "Личная переписка",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            TextButton(
                enabled = familyConversationId != null && !uploading && !clearing,
                onClick = {
                    familyConversationId?.let {
                        conversationId = it
                        onConversationIdChange(it)
                    }
                }
            ) { Text(AppLocalization.text("Активный чат")) }
            IconButton(
                enabled = familyId != null && !uploading && !clearing && !openingSelectedMember,
                onClick = {
                    scope.launch {
                        runCatching { backend.loadFamilyMembers() }
                            .onSuccess { familyMembersForChat = it; showFamilyMemberPicker = true }
                            .onFailure { onError(it.message ?: "Не удалось загрузить участников семьи") }
                    }
                }
            ) { Icon(Icons.Default.PeopleAlt, contentDescription = AppLocalization.text("Выбрать участника для чата")) }
            IconButton(enabled = conversationId != null && !uploading && !clearing, onClick = { showClearDialog = true }) {
                Icon(Icons.Default.DeleteSweep, contentDescription = AppLocalization.text("Очистить диалог"))
            }
        }
        if (familyId == null) Text(AppLocalization.text("Сначала создайте семью или вступите по коду."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (familyConversationId != null && conversationId != familyConversationId) {
            TextButton(
                enabled = !uploading && !clearing,
                onClick = {
                    conversationId = familyConversationId
                    onConversationIdChange(familyConversationId!!)
                }
            ) { Text(AppLocalization.text("Открыть общий семейный чат")) }
        }
        val displayMessages = messages + pendingChatMessages
            .filterNot { pending -> messages.any { it.clientMessageId == pending.clientMessageId } }
            .map { pending ->
                ChatLine(
                    id = pending.clientMessageId,
                    senderName = ownDisplayName,
                    body = runCatching { LocalDataCipher.decrypt(pending.body) }.getOrDefault("Зашифрованное сообщение"),
                    attachmentPath = null,
                    attachmentName = null,
                    attachmentMime = null,
                    createdAt = java.time.Instant.ofEpochMilli(pending.createdAt).toString(),
                    senderProfileId = ownProfileId,
                    isSending = true,
                    clientMessageId = pending.clientMessageId
                )
            }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(displayMessages, key = { it.clientMessageId ?: it.id }) { message ->
                val isMine = message.senderProfileId != null && message.senderProfileId == ownProfileId
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
                ) {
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
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(formatChatTimestamp(message.createdAt), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            if (message.attachmentPath != null && message.attachmentName != null) {
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            val file = backend.downloadChatAttachment(message.attachmentPath, message.attachmentName)
                                            val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                                            val open = Intent(Intent.ACTION_VIEW).setDataAndType(contentUri, message.attachmentMime ?: "*/*")
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            context.startActivity(Intent.createChooser(open, "Открыть вложение"))
                                        }.onFailure { onError(it.message ?: "Не удалось открыть вложение") }
                                    }
                                }) {
                                    Icon(Icons.Default.AttachFile, contentDescription = null)
                                    Text(message.attachmentName)
                                }
                            } else {
                                Text(
                                    message.body,
                                    color = if (isMine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 28.sp
                                )
                            }
                        }
                    }
                    }
                    if (isMine) {
                        val flightId = message.clientMessageId ?: message.id
                        DoveFlightReceipt(
                            isDelivered = message.deliveredAt != null,
                            isRead = message.readAt != null,
                            isSending = message.isSending,
                            shouldFly = flightId in flyingMessageIds,
                            onFlightFinished = {
                                flyingMessageIds = flyingMessageIds - flightId
                            }
                        )
                    }
                    if (!isMine && message.readAt != null) {
                        IconButton(
                            enabled = !clearing,
                            onClick = {
                                scope.launch {
                                    runCatching { backend.dismissMessage(message.id) }
                                        .onSuccess { messages = messages.filterNot { it.id == message.id } }
                                        .onFailure { onError(it.message ?: "Не удалось скрыть сообщение") }
                                }
                            }
                        ) {
                            Icon(Icons.Default.Close, contentDescription = AppLocalization.text("Убрать прочитанное сообщение"))
                        }
                    }
                }
            }
        }
        if (cacheMessage != null) {
            Text(AppLocalization.text(cacheMessage!!), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (!showLargeKeyboard) Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("😀", "😂", "❤️", "👍", "🙏", "😢").forEach { emoji ->
                TextButton(
                    enabled = conversationId != null && !uploading && !clearing,
                    onClick = { draft += emoji }
                ) { Text(emoji) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = conversationId != null && !uploading && !clearing, onClick = { attachmentPicker.launch("*/*") }) {
                Icon(Icons.Default.AttachFile, contentDescription = AppLocalization.text("Прикрепить файл"))
            }
            TextButton(onClick = { showLargeKeyboard = !showLargeKeyboard }) {
                Text("АБВ", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { },
                readOnly = true,
                modifier = Modifier.weight(1f).clickable { showLargeKeyboard = true },
                placeholder = { Text(AppLocalization.text(if (clearing) "Очистка чата…" else if (uploading) "Отправка файла…" else "Сообщение"), fontSize = 19.sp, fontWeight = FontWeight.Bold) },
                textStyle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
                enabled = conversationId != null && !uploading && !clearing
            )
            IconButton(enabled = InputValidation.isMessageValid(draft) && conversationId != null && !uploading && !clearing, onClick = {
                val text = draft.trim()
                draft = ""
                showLargeKeyboard = false
                val id = conversationId
                if (id == null) {
                    onError("Чат не выбран")
                    return@IconButton
                }
                val pendingId = java.util.UUID.randomUUID().toString()
                flyingMessageIds = flyingMessageIds + pendingId
                messages = messages + ChatLine(
                    id = pendingId,
                    senderName = ownDisplayName,
                    body = text,
                    attachmentPath = null,
                    attachmentName = null,
                    attachmentMime = null,
                    createdAt = java.time.Instant.now().toString(),
                    senderProfileId = ownProfileId,
                    isSending = true,
                    clientMessageId = pendingId
                )
                scope.launch {
                    runCatching {
                        backend.sendMessage(id, text, pendingId)
                        observedOutgoingMessageIds = observedOutgoingMessageIds + pendingId
                        onMessageSent(id)
                        val rows = backend.getMessages(id)
                        messages = (0 until rows.length()).mapNotNull { index ->
                            rows.optJSONObject(index)?.let { row ->
                                ChatLine(
                                    row.optString("id"),
                                    row.optString("sender_name", "Участник"),
                                    row.optString("body"),
                                    row.optString("attachment_path").takeIf { it.isNotBlank() },
                                    row.optString("attachment_name").takeIf { it.isNotBlank() },
                                    row.optString("attachment_mime").takeIf { it.isNotBlank() },
                                    row.optString("created_at"),
                                    row.optString("delivered_at").takeIf { it.isNotBlank() && it != "null" },
                                    row.optString("read_at").takeIf { it.isNotBlank() && it != "null" },
                                row.optString("sender_id").takeIf { it.isNotBlank() && it != "null" },
                                false,
                                row.optString("client_message_id").takeIf { it.isNotBlank() && it != "null" }
                                )
                            }
                        }
                    }.onFailure { sendError ->
                        if (!hasValidatedInternetConnection(context) || sendError is java.io.IOException) {
                            localDao.enqueueChatMessage(
                                PendingChatMessageEntity(
                                    clientMessageId = pendingId,
                                    conversationId = id,
                                    body = LocalDataCipher.encrypt(text)
                                )
                            )
                            pendingChatMessages = localDao.pendingChatMessages(id)
                            schedulePendingChatMessageDelivery(context)
                            onError("Нет связи. Сообщение сохранено на телефоне и отправится автоматически.")
                        } else {
                            onError(sendError.message ?: "Не удалось отправить сообщение")
                        }
                    }
                    messages = messages.filterNot { it.id == pendingId }
                }
            }) { Icon(Icons.Default.Send, "Отправить") }
        }
        if (showLargeKeyboard) {
            FamilyLargeChatKeyboard(
                onCharacter = { draft += it },
                onBackspace = {
                    if (draft.isNotEmpty()) {
                        val end = draft.offsetByCodePoints(draft.length, -1)
                        draft = draft.substring(0, end)
                    }
                },
                onSpace = { draft += " " },
                onNewLine = { draft += "\\n" },
                onDone = { showLargeKeyboard = false }
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !uploading && !clearing, onClick = {
                runCatching { backend.clearChatCache() }
                    .onSuccess { cleared ->
                        cacheMessage = if (cleared > 0) "Очищено временных файлов: ${android.text.format.Formatter.formatShortFileSize(context, cleared)}"
                            else "Временный кэш вложений пуст."
                    }
                    .onFailure { onError(it.message ?: "Не удалось полностью очистить кэш") }
            }) { Text(AppLocalization.text("Очистить кэш на этом телефоне")) }
            if (uploading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
        if (error != null) Text(AppLocalization.text(error), color = MaterialTheme.colorScheme.error)
    }
}


@Composable
private fun FamilyLargeChatKeyboard(
    onCharacter: (String) -> Unit,
    onBackspace: () -> Unit,
    onSpace: () -> Unit,
    onNewLine: () -> Unit,
    onDone: () -> Unit
) {
    var english by remember { mutableStateOf(false) }
    var symbols by remember { mutableStateOf(false) }
    var upper by remember { mutableStateOf(false) }
    val rows = when {
        symbols -> listOf("1234567890", "@#$%&-+()", "*\"'!?.,:;")
        english && upper -> listOf("QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM")
        english -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        upper -> listOf("ЙЦУКЕНГШЩЗХЪ", "ФЫВАПРОЛДЖЭ", "ЯЧСМИТЬБЮ")
        else -> listOf("йцукенгшщзхъ", "фывапролджэ", "ячсмитьбю")
    }
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f), RoundedCornerShape(16.dp))
            .padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                row.forEach { character ->
                    LargeKeyboardKey(character.toString()) {
                        onCharacter(character.toString())
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LargeKeyboardKey(if (english) "EN" else "РУС", weight = 1.15f) { english = !english; symbols = false }
            LargeKeyboardKey("↑", weight = 0.8f) { upper = !upper }
            LargeKeyboardKey("ПРОБЕЛ", weight = 2.7f) { onSpace() }
            LargeKeyboardKey("⌫", weight = 0.9f) { onBackspace() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LargeKeyboardKey(if (symbols) "АБВ" else "123", weight = 1.1f) { symbols = !symbols }
            LargeKeyboardKey("↵", weight = 0.8f) { onNewLine() }
            LargeKeyboardKey("ГОТОВО", weight = 2f) { onDone() }
        }
    }
}

@Composable
private fun RowScope.LargeKeyboardKey(
    label: String,
    weight: Float = 1f,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.weight(weight).height(48.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                label,
                fontSize = if (label.length > 1) 14.sp else 20.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun MoreScreen(
    modifier: Modifier, backend: FamilyBackend, familyId: String?, darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit, notificationsGranted: Boolean,
    requestNotifications: () -> Unit, onSelectConversation: (String) -> Unit,
    onOpenChats: () -> Unit, onAddSafeZone: () -> Unit,
    languageCode: String, onLanguageChange: (String) -> Unit, onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val familyPreferences = remember { context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE) }
    var languageMenuExpanded by remember { mutableStateOf(false) }
    var greetingEnabled by remember { mutableStateOf(familyPreferences.getBoolean("greeting_enabled", true)) }
    var greetingVolume by remember { mutableFloatStateOf(familyPreferences.getFloat("greeting_volume", 0.8f)) }
    val greetingPreview = remember { FamilyGreeting(context) }
    DisposableEffect(greetingPreview) { onDispose { greetingPreview.shutdown() } }
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    var selectedOfflineArea by remember { mutableStateOf(OfflineMapManager.ukraineAreas.first()) }
    var offlineAreaMenuExpanded by remember { mutableStateOf(false) }
    var downloadedOfflineAreas by remember { mutableStateOf(emptyList<DownloadedMapArea>()) }
    var offlineMapBusy by remember { mutableStateOf(false) }
    var deletingOfflineRegionId by remember { mutableStateOf<Long?>(null) }
    var offlineMapStatus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { OfflineMapManager.listAreas(context) }
            .onSuccess { downloadedOfflineAreas = it }
            .onFailure { offlineMapStatus = "Не удалось прочитать сохранённые карты: ${it.message}" }
    }
    var avatarKey by remember { mutableStateOf(backend.deviceProfileAvatar()) }
    var avatarSaving by remember { mutableStateOf(false) }
    var avatarStatus by remember { mutableStateOf<String?>(null) }
    var batteryExempt by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    var appUpdateBusy by remember { mutableStateOf(false) }
    var appUpdateStatus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(familyId) {
        if (familyId != null) {
            runCatching { backend.loadFamilyMembers() }.onSuccess { members ->
                val own = (0 until members.length()).mapNotNull { members.optJSONObject(it) }
                    .firstOrNull { it.optString("profile_id").ifBlank { it.optString("user_id") } == backend.deviceProfileId() }
                avatarKey = own?.optString("avatar_key", "person") ?: avatarKey
            }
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
    Column(modifier.fillMaxSize().padding(FamilyDesign.PageMarginDp.dp).verticalScroll(rememberScrollState())) {
        Text(AppLocalization.text("Профиль"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), shape = RoundedCornerShape(FamilyDesign.CardRadiusDp.dp)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(avatarEmoji(avatarKey), modifier = Modifier.padding(10.dp), fontSize = 30.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(backend.deviceProfileName().orEmpty().ifBlank { "Участник семьи" },
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(AppLocalization.text("Профиль этого телефона"), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text(AppLocalization.text("Аватар участника"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "person", "woman", "man", "child", "family", "star", "heart", "sun",
                "cat", "dog", "fox", "bear", "rabbit", "panda", "lion", "dolphin", "whale",
                "fish", "turtle", "octopus", "crab", "flower", "rose", "tree", "leaf",
                "moon", "cloud", "rainbow", "fire", "lightning", "snow", "planet", "rocket",
                "alien", "football", "basketball", "bike", "car", "airplane", "ship",
                "music", "guitar", "headphones", "camera", "book", "art", "game", "crown",
                "diamond", "gift", "coffee", "pizza", "apple", "strawberry", "watermelon",
                "cake", "chef", "doctor", "builder", "astronaut", "sunglasses", "smile",
                "cool", "robot", "ghost", "penguin", "koala", "butterfly", "bee", "paw"
            ).forEach { option ->
                Surface(
                    shape = CircleShape,
                    color = if (avatarKey == option) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(48.dp).clickable(enabled = !avatarSaving) {
                        scope.launch {
                            avatarSaving = true
                            runCatching { backend.updateDeviceProfileAvatar(option) }
                                .onSuccess {
                                    avatarKey = option
                                    avatarStatus = "Аватар сохранён"
                                }
                                .onFailure {
                                    avatarStatus = it.message ?: "Не удалось сохранить аватар"
                                }
                            avatarSaving = false
                        }
                    }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(avatarEmoji(option), fontSize = 25.sp)
                    }
                }
            }
        }
        if (avatarStatus != null) {
            Text(AppLocalization.text(avatarStatus!!), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        Text(AppLocalization.text("Настройки"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(AppLocalization.text("Геопозиция передаётся только после явного согласия."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text(AppLocalization.text("Обновление приложения"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            AppLocalization.text("Проверяйте новые версии и устанавливайте их прямо из приложения. Данные семьи сохраняются."),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        Button(
            enabled = !appUpdateBusy,
            onClick = {
                scope.launch {
                    appUpdateBusy = true
                    appUpdateStatus = AppLocalization.text("Проверяем наличие обновления…")
                    try {
                        appUpdateStatus = FamilyAppUpdater.checkAndInstall(context)
                    } catch (error: Exception) {
                        appUpdateStatus = AppLocalization.text("Не удалось обновить приложение: ${error.message ?: "ошибка сети"}")
                    } finally {
                        appUpdateBusy = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            if (appUpdateBusy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            } else {
                Icon(Icons.Default.SystemUpdate, contentDescription = null)
                Spacer(Modifier.width(8.dp))
            }
            Text(AppLocalization.text(if (appUpdateBusy) "Проверяем…" else "Обновить приложение"))
        }
        if (appUpdateStatus != null) {
            Text(appUpdateStatus!!, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(AppLocalization.text("Тёмная тема"), fontWeight = FontWeight.SemiBold)
                Text(AppLocalization.text("Сохранится на этом телефоне"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = darkTheme, onCheckedChange = onDarkThemeChange)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(AppLocalization.text("Язык интерфейса"), fontWeight = FontWeight.SemiBold)
                Text(AppLocalization.text("Выберите язык"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Box {
                OutlinedButton(onClick = { languageMenuExpanded = true }) {
                    Text(AppLocalization.languageName(languageCode))
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                }
                DropdownMenu(
                    expanded = languageMenuExpanded,
                    onDismissRequest = { languageMenuExpanded = false }
                ) {
                    AppLocalization.availableLanguages.forEach { language ->
                        DropdownMenuItem(
                            text = { Text(language.label) },
                            onClick = {
                                languageMenuExpanded = false
                                onLanguageChange(language.code)
                            }
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(AppLocalization.text("Голосовое приветствие"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(AppLocalization.text("Проигрывать при открытии приложения"), fontWeight = FontWeight.SemiBold)
                Text(AppLocalization.text("По местному времени устройства. Навигация не озвучивается."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = greetingEnabled,
                onCheckedChange = {
                    greetingEnabled = it
                    familyPreferences.edit().putBoolean("greeting_enabled", it).apply()
                }
            )
        }
        Text(AppLocalization.text("Громкость: ${(greetingVolume * 100).toInt()}%"))
        Slider(
            value = greetingVolume,
            onValueChange = {
                greetingVolume = it
                familyPreferences.edit().putFloat("greeting_volume", it).apply()
            },
            valueRange = 0f..1f
        )
        OutlinedButton(
            onClick = { greetingPreview.speak(AppLocalization.text(FamilyGreeting.textForCurrentTime()), greetingVolume) },
            enabled = greetingEnabled,
            modifier = Modifier.fillMaxWidth()
        ) { Text(AppLocalization.text("Прослушать приветствие")) }
        Spacer(Modifier.height(18.dp))
        Text(AppLocalization.text("Карты областей Украины"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(AppLocalization.text("Нажмите на область — MapLibre сразу загрузит её карту на телефон. Повторная загрузка заменит старую карту этой же области."),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Box {
            OutlinedButton(
                enabled = !offlineMapBusy && deletingOfflineRegionId == null,
                onClick = { offlineAreaMenuExpanded = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(selectedOfflineArea.name, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(
                expanded = offlineAreaMenuExpanded,
                onDismissRequest = { offlineAreaMenuExpanded = false },
                modifier = Modifier.heightIn(max = 420.dp)
            ) {
                OfflineMapManager.ukraineAreas.forEach { area ->
                    DropdownMenuItem(
                        enabled = !offlineMapBusy && deletingOfflineRegionId == null,
                        text = { Text(area.name) },
                        onClick = {
                            selectedOfflineArea = area
                            offlineAreaMenuExpanded = false
                            scope.launch {
                                offlineMapBusy = true
                                offlineMapStatus = "Определяем границы области…"
                                runCatching {
                                    OfflineMapManager.downloadArea(context, area) { progress ->
                                        scope.launch { offlineMapStatus = progress }
                                    }
                                    downloadedOfflineAreas = OfflineMapManager.listAreas(context)
                                }.onSuccess {
                                    offlineMapStatus = "Карта «${area.name}» загружена и готова для офлайн-работы."
                                }.onFailure {
                                    offlineMapStatus = "Не удалось загрузить карту: ${it.message ?: "ошибка"}"
                                }
                                offlineMapBusy = false
                            }
                        }
                    )
                }
            }
        }
        if (downloadedOfflineAreas.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(AppLocalization.text("Карты на телефоне"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            downloadedOfflineAreas.forEach { savedArea ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        Text(savedArea.name, fontWeight = FontWeight.Medium)
                        Text(AppLocalization.text(if (savedArea.areaId == null) "Старая сохранённая карта" else "Доступна без интернета"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(
                        enabled = !offlineMapBusy && deletingOfflineRegionId == null,
                        onClick = {
                            scope.launch {
                                deletingOfflineRegionId = savedArea.regionId
                                runCatching {
                                    OfflineMapManager.deleteArea(context, savedArea.regionId)
                                    downloadedOfflineAreas = OfflineMapManager.listAreas(context)
                                }.onSuccess { offlineMapStatus = "Карта «${savedArea.name}» удалена с телефона." }
                                    .onFailure { offlineMapStatus = "Не удалось удалить карту: ${it.message}" }
                                deletingOfflineRegionId = null
                            }
                        }
                    ) {
                        if (deletingOfflineRegionId == savedArea.regionId) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Default.Delete, contentDescription = AppLocalization.text("Удалить карту"))
                    }
                }
            }
        }
        if (offlineMapStatus != null) {
            Text(AppLocalization.text(offlineMapStatus!!), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Text(AppLocalization.text("Загрузка больших областей может занять время и место в памяти телефона. Лучше скачивать карты через Wi‑Fi."),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(18.dp))
        Text(AppLocalization.text("Уведомления"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(AppLocalization.text(if (notificationsGranted) "Уведомления разрешены." else "Разрешите уведомления, чтобы получать важные сигналы и видеть состояние приложения."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            OutlinedButton(onClick = requestNotifications, modifier = Modifier.fillMaxWidth()) { Text(AppLocalization.text("Разрешить уведомления")) }
        }
        Spacer(Modifier.height(18.dp))
        Text(AppLocalization.text("Работа в фоне"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
            ) { Text(AppLocalization.text("Разрешить работу без ограничений батареи")) }
        }
        Text(AppLocalization.text("На телефонах Huawei дополнительно проверьте разрешение автозапуска и работу приложения в фоне в настройках системы."),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text(AppLocalization.text("Выйти из аккаунта")) }
    }
}



@Composable
private fun GeminiScreen(
    modifier: Modifier,
    backend: FamilyBackend,
    languageCode: String,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speaker = remember(context) { FamilyGreeting(context) }
    DisposableEffect(speaker) { onDispose { speaker.shutdown() } }

    var messages by remember { mutableStateOf(emptyList<GeminiLine>()) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var geminiConfigured by remember { mutableStateOf(false) }
    var checkingGemini by remember { mutableStateOf(true) }
    var keyDialog by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var keyBusy by remember { mutableStateOf(false) }
    var keyError by remember { mutableStateOf<String?>(null) }
    var voiceReplies by remember { mutableStateOf(true) }
    var attachment by remember { mutableStateOf<GeminiAttachment?>(null) }
    var attachmentError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { GeminiPrivateAgent.hasApiKey(context) || backend.isGeminiConfigured() }
            .onSuccess { geminiConfigured = it }
            .onFailure { keyError = it.message ?: "Не удалось проверить настройки Gemini." }
        checkingGemini = false
    }

    LaunchedEffect(Unit) {
        speaker.speak("Привет! Я Gemini, ваш семейный помощник. Я готов помочь и ответить на вопросы.")
    }

    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) draft = spoken
        }
    }
    val attachmentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                attachmentError = null
                runCatching {
                    val mime = context.contentResolver.getType(uri)
                        ?: error("Не удалось определить формат файла.")
                    val allowed = mime in setOf(
                        "image/jpeg", "image/png", "image/webp", "image/heic", "image/heif",
                        "application/pdf", "text/plain", "text/csv",
                        "audio/mpeg", "audio/mp4", "audio/wav", "audio/webm", "video/mp4"
                    )
                    require(allowed) { "Этот формат файла не поддерживается." }
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Не удалось прочитать вложение.")
                    require(bytes.size <= 9 * 1024 * 1024) { "Размер вложения не должен превышать 9 МБ." }
                    val name = uri.lastPathSegment?.substringAfterLast('/')?.take(120)
                        ?.takeIf { it.isNotBlank() } ?: "Вложение"
                    GeminiAttachment(name, mime, android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                }.onSuccess { attachment = it }
                    .onFailure { attachmentError = it.message ?: "Не удалось добавить файл." }
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Gemini", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    AppLocalization.text(when {
                        checkingGemini -> "Проверяем…"
                        geminiConfigured -> "Семейный помощник"
                        else -> "Настроить Gemini"
                    }),
                    color = if (geminiConfigured) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            IconButton(onClick = { voiceReplies = !voiceReplies }) {
                Icon(
                    if (voiceReplies) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                    contentDescription = AppLocalization.text("Озвучить"),
                    tint = if (voiceReplies) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!geminiConfigured || !GeminiPrivateAgent.hasApiKey(context)) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        AppLocalization.text(
                            when {
                                checkingGemini -> "Проверяем подключение к Gemini."
                                !GeminiPrivateAgent.hasApiKey(context) -> "Для автоматического анализа личного блокнота и календаря добавьте ключ Gemini на этот телефон."
                                else -> "Для запуска помощника подключите ключ Gemini. Он будет храниться в защищённом хранилище семьи."
                            }
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!keyError.isNullOrBlank()) Text(
                        AppLocalization.text(keyError.orEmpty()),
                        color = MaterialTheme.colorScheme.error
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(enabled = !checkingGemini, onClick = { keyDialog = true }) {
                            Text(AppLocalization.text(if (GeminiPrivateAgent.hasApiKey(context)) "Настроить Gemini" else "Подключить личного агента"))
                        }
                        TextButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")))
                            }.onFailure { onError(AppLocalization.text("Не удалось открыть страницу получения ключа.")) }
                        }) { Text(AppLocalization.text("Получить ключ")) }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            items(messages) { message ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (message.fromAssistant) Arrangement.Start else Arrangement.End
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (message.fromAssistant) MaterialTheme.colorScheme.surfaceVariant
                            else MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.widthIn(max = 320.dp)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                AppLocalization.text(if (message.fromAssistant) "Gemini" else "Вы"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(message.text)
                            if (message.fromAssistant) {
                                TextButton(onClick = { speaker.speak(message.text) }) {
                                    Icon(Icons.Default.VolumeUp, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text(AppLocalization.text("Озвучить"))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(AppLocalization.text("Gemini готовит ответ…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        attachment?.let { file ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AttachFile, contentDescription = null)
                    Text(file.name, modifier = Modifier.weight(1f), maxLines = 1)
                    IconButton(onClick = { attachment = null }) {
                        Icon(Icons.Default.Close, contentDescription = AppLocalization.text("Удалить"))
                    }
                }
            }
        }
        if (!attachmentError.isNullOrBlank()) {
            Text(AppLocalization.text(attachmentError.orEmpty()), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }

        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(enabled = !busy, onClick = {
                attachmentLauncher.launch("*/*")
            }) { Icon(Icons.Default.AttachFile, contentDescription = AppLocalization.text("Прикрепить файл")) }
            IconButton(enabled = !busy, onClick = {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageCode)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, AppLocalization.text("Говорите"))
                }
                runCatching { speechLauncher.launch(intent) }
                    .onFailure { onError(AppLocalization.text("Голосовой ввод недоступен на этом телефоне.")) }
            }) { Icon(Icons.Default.Mic, contentDescription = AppLocalization.text("Голосовой ввод")) }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(4000) },
                modifier = Modifier.weight(1f),
                enabled = geminiConfigured && !busy,
                placeholder = { Text(AppLocalization.text("Задайте вопрос…")) },
                maxLines = 4
            )
            IconButton(enabled = geminiConfigured && !busy && (draft.isNotBlank() || attachment != null), onClick = {
                val prompt = draft.trim().ifBlank { "Проанализируй прикреплённый файл." }
                val history = messages.takeLast(12).map {
                    (if (it.fromAssistant) "model" else "user") to it.text
                }
                val file = attachment
                draft = ""
                attachment = null
                messages = messages + GeminiLine(
                    if (file == null) prompt else "$prompt\n[Вложение: ${file.name}]",
                    false
                )
                busy = true
                scope.launch {
                    runCatching {
                        backend.askGemini(
                            prompt, languageCode, history,
                            file?.let { JSONObject().put("name", it.name).put("mime_type", it.mimeType).put("data", it.base64) }
                        )
                    }.onSuccess {
                        messages = messages + GeminiLine(it, true)
                        if (voiceReplies) speaker.speak(it)
                    }.onFailure { failure ->
                        val message = failure.message ?: "Gemini временно недоступен."
                        messages = messages + GeminiLine(AppLocalization.text(message), true)
                        onError(message)
                    }
                    busy = false
                }
            }) { Icon(Icons.Default.Send, contentDescription = AppLocalization.text("Отправить")) }
        }
        Text(
            AppLocalization.text("Личный блокнот и календарь агент отправляет напрямую Google Gemini для анализа, не в Supabase. Не отправляйте пароли и коды входа."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (keyDialog) {
        AlertDialog(
            onDismissRequest = { if (!keyBusy) { keyDialog = false; keyError = null } },
            title = { Text(AppLocalization.text("Ключ Gemini")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(AppLocalization.text("Ключ будет сохранён на этом телефоне в зашифрованном виде; для семейного чата он также сохраняется в защищённом хранилище семьи."))
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it.take(512) },
                        label = { Text(AppLocalization.text("Ключ Gemini")) },
                        singleLine = true,
                        enabled = !keyBusy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!keyError.isNullOrBlank()) Text(AppLocalization.text(keyError.orEmpty()),
                        color = MaterialTheme.colorScheme.error)
                    TextButton(enabled = !keyBusy, onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")))
                        }.onFailure { keyError = it.message ?: "Не удалось открыть страницу получения ключа." }
                    }) { Text(AppLocalization.text("Получить ключ")) }
                }
            },
            confirmButton = {
                TextButton(enabled = !keyBusy && keyDraft.trim().length in 20..512, onClick = {
                    scope.launch {
                        keyBusy = true
                        keyError = null
                        GeminiPrivateAgent.saveApiKey(context, keyDraft)
                        PersonalAgentScheduler.onAppOpened(context)
                        runCatching { backend.configureGeminiKey(keyDraft) }
                            .onFailure { onError("Личный агент настроен. Семейный чат Gemini пока не подключён: ${it.message ?: "ошибка"}") }
                        geminiConfigured = true
                        keyDialog = false
                        keyDraft = ""
                        keyBusy = false
                    }
                }) { Text(AppLocalization.text(if (keyBusy) "Сохраняем…" else "Сохранить ключ")) }
            },
            dismissButton = {
                TextButton(enabled = !keyBusy, onClick = { keyDialog = false; keyError = null }) {
                    Text(AppLocalization.text("Отмена"))
                }
            }
        )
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

private fun createDoveMarkerBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (44f * density).toInt().coerceAtLeast(44)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.save()
    canvas.scale(density, density)

    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    val branchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(22, 163, 74)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
    }
    val leafPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(34, 197, 94)
        style = Paint.Style.FILL
    }
    val beakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(245, 158, 11)
        style = Paint.Style.FILL
    }
    val body = Path().apply {
        moveTo(8f, 25f)
        cubicTo(12f, 28f, 21f, 28f, 27f, 22f)
        cubicTo(29f, 20f, 31f, 17f, 32f, 15f)
        cubicTo(30f, 14f, 27f, 15f, 25f, 16f)
        cubicTo(22f, 13f, 18f, 14f, 15f, 17f)
        cubicTo(13f, 20f, 10f, 23f, 8f, 25f)
        close()
    }
    val backWing = Path().apply {
        moveTo(19f, 19f)
        cubicTo(16f, 11f, 10f, 8f, 6f, 10f)
        cubicTo(9f, 14f, 13f, 18f, 17f, 20f)
        close()
    }
    val frontWing = Path().apply {
        moveTo(20f, 18f)
        cubicTo(16f, 9f, 9f, 6f, 4f, 9f)
        cubicTo(8f, 14f, 13f, 19f, 18f, 21f)
        close()
    }
    val beak = Path().apply {
        moveTo(31f, 15f)
        lineTo(35f, 14.2f)
        lineTo(32f, 17f)
        close()
    }
    val branch = Path().apply {
        moveTo(33.5f, 15.5f)
        cubicTo(36f, 16.2f, 37.5f, 18f, 38.5f, 20f)
    }
    canvas.drawPath(backWing, white)
    canvas.drawPath(body, white)
    canvas.drawPath(frontWing, white)
    canvas.drawPath(beak, beakPaint)
    canvas.drawPath(branch, branchPaint)
    canvas.drawOval(android.graphics.RectF(34.2f, 16.1f, 38.2f, 18.3f), leafPaint)
    canvas.drawOval(android.graphics.RectF(33.3f, 17.8f, 36.7f, 19.8f), leafPaint)
    canvas.restore()
    return bitmap
}

@Composable
private fun MapLibreMap(
    modifier: Modifier = Modifier,
    locations: List<LocationPin> = emptyList(),
    zones: List<SafeZoneEntity> = emptyList(),
    routes: List<FamilyRoutePin> = emptyList(),
    doveFlights: List<DoveFlight> = emptyList(),
    is3D: Boolean = false,
    onToggle3D: () -> Unit = {},
    onDoveFlightsFinished: (Set<String>) -> Unit = {},
    onMapTap: (LatLng) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val currentOnMapTap by rememberUpdatedState(onMapTap)
    val currentOnDoveFlightsFinished by rememberUpdatedState(onDoveFlightsFinished)
    val currentDoveFlights by rememberUpdatedState(doveFlights)
    val mapView = remember { mutableStateOf<MapView?>(null) }
    val nativeMap = remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    // Keep base map annotations separate so refreshing family data never erases flying doves.
    val baseMarkers = remember { mutableListOf<org.maplibre.android.annotations.Marker>() }
    val basePolylines = remember { mutableListOf<org.maplibre.android.annotations.Polyline>() }
    val basePolygons = remember { mutableListOf<org.maplibre.android.annotations.Polygon>() }
    LaunchedEffect(nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        val handledFlightIds = mutableSetOf<String>()
        val factory = IconFactory.getInstance(context)
        while (true) {
            val batch = currentDoveFlights.filter { it.id !in handledFlightIds }
            if (batch.isEmpty()) {
                delay(120)
                continue
            }

            val allCoordinates = batch.flatMap { flight ->
                listOf(
                    LatLng(flight.fromLatitude, flight.fromLongitude),
                    LatLng(flight.toLatitude, flight.toLongitude)
                )
            }
            if (allCoordinates.isNotEmpty()) {
                val north = allCoordinates.maxOf { it.latitude }
                val south = allCoordinates.minOf { it.latitude }
                val east = allCoordinates.maxOf { it.longitude }
                val west = allCoordinates.minOf { it.longitude }
                // Expand zero-width/zero-height bounds so two nearby devices still fit safely.
                val latitudePadding = maxOf((north - south) * 0.08, 0.0004)
                val longitudePadding = maxOf((east - west) * 0.08, 0.0004)
                val bounds = LatLngBounds.from(
                    minOf(90.0, north + latitudePadding),
                    minOf(180.0, east + longitudePadding),
                    maxOf(-90.0, south - latitudePadding),
                    maxOf(-180.0, west - longitudePadding)
                )
                map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 88), 900)
            }

            val completedIds = mutableSetOf<String>()
            for (flight in batch) {
                handledFlightIds += flight.id
                val marker = map.addMarker(
                    MarkerOptions()
                        .position(LatLng(flight.fromLatitude, flight.fromLongitude))
                        .icon(factory.fromBitmap(createDoveMarkerBitmap(context)))
                        .title("Голубь доставляет сообщение")
                )
                val frames = 72
                for (frame in 0..frames) {
                    val t = frame.toDouble() / frames
                    val eased = t * t * (3.0 - 2.0 * t)
                    val latitude = flight.fromLatitude + (flight.toLatitude - flight.fromLatitude) * eased
                    val longitude = flight.fromLongitude + (flight.toLongitude - flight.fromLongitude) * eased
                    val arc = kotlin.math.sin(Math.PI * t) *
                        maxOf(kotlin.math.abs(flight.toLatitude - flight.fromLatitude), 0.002) * 0.035
                    marker.position = LatLng((latitude + arc).coerceIn(-90.0, 90.0), longitude)
                    delay(35)
                }
                marker.position = LatLng(flight.toLatitude, flight.toLongitude)
                map.removeMarker(marker)
                completedIds += flight.id
            }
            if (completedIds.isNotEmpty()) currentOnDoveFlightsFinished(completedIds)
        }
    }
    LaunchedEffect(locations, zones, routes, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        baseMarkers.forEach(map::removeMarker)
        baseMarkers.clear()
        basePolylines.forEach(map::removePolyline)
        basePolylines.clear()
        basePolygons.forEach(map::removePolygon)
        basePolygons.clear()
        val routeColors = listOf(
            android.graphics.Color.rgb(15, 82, 56),
            android.graphics.Color.rgb(190, 92, 55),
            android.graphics.Color.rgb(54, 112, 154),
            android.graphics.Color.rgb(126, 91, 153)
        )
        routes.forEachIndexed { index, route ->
            basePolylines += map.addPolyline(
                PolylineOptions()
                    .addAll(route.points)
                    .color(routeColors[index % routeColors.size])
                    .width(5f)
            )
        }
        locations.forEach { pin ->
            baseMarkers += map.addMarker(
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
            basePolygons += map.addPolygon(
                PolygonOptions()
                    .addAll(safeZoneCircle(center, zone.radiusMeters))
                    // A visible filled radius area with a clear boundary; no pin at its center.
                    .fillColor(android.graphics.Color.argb(82, 28, 145, 105))
                    .strokeColor(android.graphics.Color.rgb(18, 112, 82))
            )
        }
    }
    LaunchedEffect(is3D, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        val current = map.cameraPosition
        map.cameraPosition = CameraPosition.Builder()
            .target(current.target)
            .zoom(if (is3D) maxOf(current.zoom, 14.5) else current.zoom)
            .bearing(current.bearing)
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
                map.setStyle(OnlineMapConfig.STYLE_URL) { style ->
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
                    map.cameraPosition = CameraPosition.Builder().target(LatLng(46.4825, 30.7233))
                        .zoom(if (is3D) 16.5 else 12.0).bearing(0.0).tilt(if (is3D) 60.0 else 0.0).build()
                    map.addOnMapClickListener { point ->
                        currentOnMapTap(point)
                        true
                    }
                }
            }
        } })
        Button(
            onClick = onToggle3D,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
        ) {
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
