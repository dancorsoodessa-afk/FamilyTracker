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
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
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

private data class LocationPin(val displayName: String, val latitude: Double, val longitude: Double, val battery: Int?, val recordedAt: String? = null, val profileId: String? = null, val lastSeenAt: String? = null)
private data class ChatLine(val id: String, val senderName: String, val body: String, val attachmentPath: String?, val attachmentName: String?, val attachmentMime: String?, val createdAt: String, val deliveredAt: String? = null, val readAt: String? = null, val senderProfileId: String? = null, val isSending: Boolean = false, val clientMessageId: String? = null, val isSystem: Boolean = false, val isFailed: Boolean = false, val deliveryStatus: String? = null, val recipientCount: Int = 0, val deliveredCount: Int = 0, val readCount: Int = 0)

private fun ChatLine.toStoredMessage(conversationId: String) = ChatMessageEntity(
    messageId = id,
    conversationId = conversationId,
    senderProfileId = senderProfileId,
    senderName = senderName,
    body = body,
    attachmentPath = attachmentPath,
    attachmentName = attachmentName,
    attachmentMime = attachmentMime,
    createdAt = createdAt,
    deliveredAt = deliveredAt,
    readAt = readAt,
    clientMessageId = clientMessageId,
    isSystem = isSystem,
    deliveryStatus = deliveryStatus,
    recipientCount = recipientCount,
    deliveredCount = deliveredCount,
    readCount = readCount
)

private fun ChatMessageEntity.toChatLine() = ChatLine(
    id = messageId,
    senderName = senderName,
    body = body,
    attachmentPath = attachmentPath,
    attachmentName = attachmentName,
    attachmentMime = attachmentMime,
    createdAt = createdAt,
    deliveredAt = deliveredAt,
    readAt = readAt,
    senderProfileId = senderProfileId,
    clientMessageId = clientMessageId,
    isSystem = isSystem,
    deliveryStatus = deliveryStatus,
    recipientCount = recipientCount,
    deliveredCount = deliveredCount,
    readCount = readCount
)
private data class FamilyNotification(val id: String, val message: String, val createdAt: String)
private data class GeminiLine(val text: String, val fromAssistant: Boolean)
private data class GeminiAttachment(val name: String, val mimeType: String, val base64: String)
private data class SosAlert(val id: String, val displayName: String, val message: String, val createdAt: String, val profileId: String? = null)
private data class FamilyRoutePin(val displayName: String, val originLabel: String, val destinationLabel: String, val points: List<LatLng>)

class MainActivity : ComponentActivity() {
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
        trackingGranted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        backgroundLocationGranted = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { PersonalCalendarAlarms.restoreAll(this@MainActivity) }
        }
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
            val greetingText = AppLocalization.text(FamilyGreeting.textForCurrentTime())
            greetingPlayer = FamilyGreeting(this).also {
                it.speak(greetingText, familyPreferences.getFloat("greeting_volume", 0.8f))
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
    pushConversationId: String?,
    onPushConversationHandled: () -> Unit,
    languageCode: String,
    onLanguageChange: (String) -> Unit,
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
    var pushWarning by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(signedIn, hasProfile) {
        if (signedIn && hasProfile) {
            PersonalAgentScheduler.onAppOpened(context)
            schedulePendingSosDelivery(context)
            // Cloud push is disabled while removing the Google-dependent FCM client.
            // SOS and chat data remain available through the backend and local notifications.
            pushWarning = "Облачные push-уведомления временно отключены.";
        } else {
            pushWarning = null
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
            FamilyHome(backend, trackingGranted, backgroundLocationGranted, notificationsGranted, requestNotifications, requestLocation, requestBackgroundLocation, startTracking, stopTracking, darkTheme, onDarkThemeChange, pushConversationId, onPushConversationHandled, languageCode, onLanguageChange, pushWarning = pushWarning) {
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
 
@Composable
private fun DoveFlightReceipt(
    isDelivered: Boolean,
    isRead: Boolean,
    shouldFly: Boolean,
    isFailed: Boolean,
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
    val state = resolveDoveMessageState(isDelivered, isRead, shouldFly, isFailed)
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
    pushConversationId: String?,
    onPushConversationHandled: () -> Unit,
    languageCode: String,
    onLanguageChange: (String) -> Unit,
    pushWarning: String?,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var showSafeZones by remember { mutableStateOf(false) }
    var activeConversationId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pushConversationId) {
        if (!pushConversationId.isNullOrBlank()) {
            activeConversationId = pushConversationId
            tab = 2
            onPushConversationHandled()
        }
    }
    var pendingDoveFlights by remember { mutableStateOf(emptyList<DoveFlight>()) }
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
                    newIncomingAlerts.forEach { SosVoiceAlert.start(context, it, languageCode) }
                }
                delay(15000)
            }
        }
    }

    LaunchedEffect(familyId, familyLoaded, lifecycleOwner) {
        if (familyId == null || !familyLoaded) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { backend.touchPresence() }
                delay(60000)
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
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Map, AppLocalization.text("Карта")) }, label = null)
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.PeopleAlt, AppLocalization.text("Семья")) }, label = null)
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.ChatBubbleOutline, AppLocalization.text("Чат")) }, label = null)
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Shield, AppLocalization.text("Безопасность")) }, label = null)
                NavigationBarItem(selected = tab == 4, onClick = { tab = 4 }, icon = { Icon(Icons.Default.Person, AppLocalization.text("Профиль")) }, label = null)
                NavigationBarItem(selected = tab == 6, onClick = { tab = 6 }, icon = { Icon(Icons.Default.AutoAwesome, AppLocalization.text("Gemini")) }, label = null)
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
                    scope.launch {
                        runCatching { backend.queueSos("Сигнал SOS! Нужна помощь.") }
                            .onSuccess {
                                error = AppLocalization.text("Сигнал SOS сохранён на телефоне. Отправка выполняется автоматически при наличии интернета.")
                            }
                            .onFailure { error = it.message ?: "Не удалось сохранить сигнал SOS на телефоне" }
                    }
                },
                error = error,
                securityOnly = false,
                doveFlights = pendingDoveFlights,
                onDoveFlightsFinished = { pendingDoveFlights = emptyList() },
                onOpenRoute = { tab = 5 },
                onCreateZone = { zoneSelectionRequested = true; tab = 0 }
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
                onSelectConversation = { activeConversationId = it; tab = 2 },
                onOpenRoute = { tab = 5 }, error = error, onError = { error = it })
            2 -> ChatScreen(
                Modifier.padding(padding), backend, languageCode, familyId, activeConversationId,
                { activeConversationId = it }, error, onError = { error = it },
                onMessageSent = { conversationId ->
                    scope.launch {
                        runCatching {
                            val ownProfileId = backend.deviceProfileId()
                            val members = backend.loadConversationMembers(conversationId)
                            val recipientIds = (0 until members.length()).mapNotNull { index ->
                                members.optJSONObject(index)?.optString("profile_id")
                                    ?.takeIf { it.isNotBlank() && it != ownProfileId }
                            }.toSet()
                            val rows = backend.loadFamilyLocations()
                            val ownRow = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                                .firstOrNull { it.optString("profile_id") == ownProfileId }
                            if (ownRow != null) {
                                val fromLat = ownRow.optDouble("latitude", Double.NaN)
                                val fromLon = ownRow.optDouble("longitude", Double.NaN)
                                if (fromLat.isFinite() && fromLon.isFinite()) {
                                    val flights = mutableListOf<DoveFlight>()
                                    for (index in 0 until rows.length()) {
                                        val row = rows.optJSONObject(index) ?: continue
                                        val recipientId = row.optString("profile_id")
                                        if (recipientId !in recipientIds) continue
                                        val toLat = row.optDouble("latitude", Double.NaN)
                                        val toLon = row.optDouble("longitude", Double.NaN)
                                        if (!toLat.isFinite() || !toLon.isFinite()) continue
                                        val sentAt = System.currentTimeMillis()
                                        val flightId = runCatching {
                                            backend.addDoveFlight(
                                                conversationId, recipientId,
                                                fromLat, fromLon, toLat, toLon
                                            )
                                        }.getOrElse {
                                            error = it.message ?: "Полёт не синхронизирован с другими телефонами"
                                            "local-$sentAt-$recipientId"
                                        }
                                        flights += DoveFlight(
                                            flightId, fromLat, fromLon, toLat, toLon,
                                            sender = backend.deviceProfileName().orEmpty(),
                                            recipient = row.optString("display_name", "Участник"),
                                            sentAt = sentAt
                                        )
                                    }
                                    pendingDoveFlights = flights
                                }
                            }
                        }.onFailure { error = it.message ?: "Не удалось подготовить анимацию доставки" }
                    }
                }
            )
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
                        scope.launch {
                            runCatching { backend.queueSos("Сигнал SOS! Нужна помощь.") }
                                .onSuccess {
                                    error = AppLocalization.text("Сигнал SOS сохранён на телефоне. Отправка выполняется автоматически при наличии интернета.")
                                }
                                .onFailure { error = it.message ?: "Не удалось сохранить сигнал SOS на телефоне" }
                        }
                    },
                    onOpenZones = { showSafeZones = true },
                    onCreateZone = { zoneSelectionRequested = true; tab = 0 }
                )
            }
            4 -> MoreScreen(
                Modifier.padding(padding), backend, familyId, darkTheme, onDarkThemeChange, notificationsGranted,
                requestNotifications, { activeConversationId = it }, { tab = 2 },
                { zoneSelectionRequested = true; tab = 0 }, languageCode, onLanguageChange, onSignOut, pushWarning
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
    val familyId = backend.familyId()
    val context = LocalContext.current
    val dao = remember(context) { LocalFamilyDatabase.get(context).familyDao() }
    var zones by remember { mutableStateOf(emptyList<SafeZoneEntity>()) }
    LaunchedEffect(familyId) {
        zones = if (familyId.isNullOrBlank()) emptyList()
        else runCatching { syncSafeZones(backend, dao, familyId) }
            .getOrElse { dao.zones(familyId).filter { zone -> zone.deletedAt == null } }
    }
    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(AppLocalization.text("Безопасность"), style = MaterialTheme.typography.headlineLarge)
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Shield, AppLocalization.text("Безопасность"), tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(34.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(AppLocalization.text("Безопасные зоны"), style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(AppLocalization.text("Активно: ${zones.count { it.enabled }}"),
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AppLocalization.text("Состояние телефона"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Icon(if (trackingGranted) Icons.Default.CheckCircle else Icons.Default.Warning, null,
                        tint = if (trackingGranted) FamilyDesign.Success else MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AppLocalization.text("Уведомления"), modifier = Modifier.weight(1f))
                    Icon(if (notificationsGranted) Icons.Default.CheckCircle else Icons.Default.Warning, null,
                        tint = if (notificationsGranted) FamilyDesign.Success else MaterialTheme.colorScheme.error)
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LocationOn, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(AppLocalization.text("Безопасные зоны"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(zones.count { it.enabled }.toString(), style = FamilyDesign.TechnicalData)
                    IconButton(onClick = onOpenZones) { Icon(Icons.Default.ChevronRight, AppLocalization.text("Открыть зоны")) }
                }
                OutlinedButton(onClick = onCreateZone, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.AddLocationAlt, null)
                    Spacer(Modifier.width(8.dp))
                    Text(AppLocalization.text("Добавить безопасную зону"))
                }
            }
        }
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
private fun MapScreen(modifier: Modifier, backend: FamilyBackend, familyId: String?, familyName: String, darkTheme: Boolean, onDarkThemeChange: (Boolean) -> Unit, granted: Boolean, sharing: Boolean, backgroundGranted: Boolean, enableLocation: () -> Unit, requestBackgroundLocation: () -> Unit, startZoneSelection: Boolean, onZoneSelectionHandled: () -> Unit, onSos: () -> Unit, error: String?, securityOnly: Boolean, doveFlights: List<DoveFlight>, onDoveFlightsFinished: () -> Unit, onOpenRoute: () -> Unit, onCreateZone: () -> Unit) {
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
    var selectedMapMember by remember { mutableStateOf<LocationPin?>(null) }
    var showMapMemberDetails by remember { mutableStateOf(false) }
    var mapRecipientMembers by remember { mutableStateOf(JSONArray()) }
    var showMapRecipientPicker by remember { mutableStateOf(false) }
    var mapRecipientLoading by remember { mutableStateOf(false) }
    var mapAttachmentUri by remember { mutableStateOf<Uri?>(null) }
    var mapAttachmentName by remember { mutableStateOf<String?>(null) }
    val mapAttachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            mapAttachmentUri = uri
            mapAttachmentName = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: "Файл"
        }
    }
    var locateMeRequest by remember { mutableIntStateOf(0) }
    var mapMessageDraft by remember { mutableStateOf("") }
    var mapMessageSending by remember { mutableStateOf(false) }
    var activeDoveFlight by remember { mutableStateOf<DoveFlight?>(null) }
    var queuedDoveFlights by remember { mutableStateOf(emptyList<DoveFlight>()) }
    val dovePrefs = remember { context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE) }
    var playedDoveFlightIds by remember {
        mutableStateOf(dovePrefs.getStringSet("played_dove_flight_ids", emptySet()).orEmpty().toSet())
    }
    val currentFamilyLocations by rememberUpdatedState(familyLocations)

    fun startDoveFlight(flight: DoveFlight) {
        activeDoveFlight = flight.copy(sentAt = System.currentTimeMillis())
    }

    fun enqueueDoveFlight(flight: DoveFlight) {
        if (flight.id.isBlank() || flight.id in playedDoveFlightIds ||
            flight.id == activeDoveFlight?.id || queuedDoveFlights.any { it.id == flight.id }) return
        if (activeDoveFlight == null) startDoveFlight(flight)
        else queuedDoveFlights = (queuedDoveFlights + flight).distinctBy { it.id }.takeLast(8)
    }

    var is3D by remember {
        mutableStateOf(context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE).getBoolean("map_3d", false))
    }
    LaunchedEffect(doveFlights) {
        if (doveFlights.isNotEmpty()) {
            doveFlights.forEach(::enqueueDoveFlight)
            onDoveFlightsFinished()
        }
    }

    LaunchedEffect(activeDoveFlight?.id) {
        val current = activeDoveFlight ?: return@LaunchedEffect
        delay((current.sentAt + 6500L - System.currentTimeMillis()).coerceAtLeast(0L))
        if (activeDoveFlight?.id == current.id) {
            val updated = (playedDoveFlightIds + current.id).toList().takeLast(100).toSet()
            playedDoveFlightIds = updated
            dovePrefs.edit().putStringSet("played_dove_flight_ids", updated).apply()
            val next = queuedDoveFlights.firstOrNull()
            queuedDoveFlights = queuedDoveFlights.drop(1)
            if (next == null) activeDoveFlight = null else startDoveFlight(next)
        }
    }

    LaunchedEffect(familyId, lifecycleOwner) {
        val currentFamilyId = familyId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            runCatching { backend.listDoveFlights() }.getOrNull()?.let { rows ->
                val now = System.currentTimeMillis()
                val recent = (0 until rows.length()).mapNotNull { index ->
                    val record = rows.optJSONObject(index) ?: return@mapNotNull null
                    val senderId = record.optString("sender_profile_id")
                    val recipientId = record.optString("recipient_profile_id")
                    parseDoveFlightRecord(
                        record,
                        currentFamilyLocations.firstOrNull { it.profileId == senderId }?.displayName ?: "Участник",
                        currentFamilyLocations.firstOrNull { it.profileId == recipientId }?.displayName ?: "Участник"
                    )
                }.filter { now - it.sentAt in 0L..86_400_000L }.takeLast(3)
                recent.forEach(::enqueueDoveFlight)
            }

            val realtime = FamilyMessageRealtime(backend, currentFamilyId) { record ->
                val senderId = record.optString("sender_profile_id")
                val recipientId = record.optString("recipient_profile_id")
                val flight = parseDoveFlightRecord(
                    record,
                    currentFamilyLocations.firstOrNull { it.profileId == senderId }?.displayName ?: "Участник",
                    currentFamilyLocations.firstOrNull { it.profileId == recipientId }?.displayName ?: "Участник"
                ) ?: return@FamilyMessageRealtime
                enqueueDoveFlight(flight)
            }
            realtime.connect()
            try {
                awaitCancellation()
            } finally {
                realtime.close()
            }
        }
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
            while (true) {
                try {
                    val location = requestCurrentPlatformLocation(context)
                    if (location != null) {
                        ownLocation = LocationPin(
                            backend.deviceProfileName()?.takeIf { it.isNotBlank() } ?: "Мой телефон",
                            location.latitude,
                            location.longitude,
                            (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                                .takeIf { it >= 0 },
                            java.time.Instant.ofEpochMilli(location.time).toString()
                        )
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
                                    row.optString("recorded_at").takeIf { it.isNotBlank() && it != "null" },
                                    row.optString("profile_id").takeIf { it.isNotBlank() && it != "null" },
                                    row.optString("last_seen_at").takeIf { it.isNotBlank() && it != "null" }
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
    Box(modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val hasMapDetails = securityOnly ||
            (familyLocations + listOfNotNull(ownLocation)).any { (it.battery ?: 100) <= 15 } ||
            familyRoutes.isNotEmpty() || mapStatus != null || sosAlerts.isNotEmpty() ||
            safeZones.isNotEmpty() || familyId == null || (granted && ownLocation == null) ||
            !granted || (granted && !backgroundGranted)
        Column(Modifier.fillMaxSize()) {
            if (!securityOnly) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            AppLocalization.text("Доброе утро, моя семья"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(familyName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        val onlineCount = familyLocations.count { !isLocationStale(it.lastSeenAt ?: it.recordedAt) } +
                            if (ownLocation != null) 1 else 0
                        Text(AppLocalization.text("На связи: $onlineCount"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onOpenRoute) {
                        Icon(Icons.Default.Route, contentDescription = AppLocalization.text("Маршрут"))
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
                }
            } else {
                Card(Modifier.fillMaxWidth().weight(if (hasMapDetails) 0.78f else 1f), shape = RoundedCornerShape(22.dp)) {
                    MapLibreMap(
                        Modifier.fillMaxSize(),
                        familyLocations.filterNot { it.displayName == "Я (этот телефон)" } + listOfNotNull(ownLocation),
                        safeZones,
                        routes = familyRoutes,
                        activeFlight = activeDoveFlight,
                        is3D = is3D,
                        onToggle3D = {
                            is3D = !is3D
                            context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
                                .edit().putBoolean("map_3d", is3D).apply()
                        },
                        onMemberTap = { selectedMapMember = it; showMapMemberDetails = true },
                        locateMeRequest = locateMeRequest,
                        onLocateMe = {
                            if (!granted) {
                                mapStatus = "Разрешите доступ к местоположению, чтобы найти этот телефон."
                            } else {
                                scope.launch {
                                    try {
                                        val location = requestCurrentPlatformLocation(context)
                                        if (location != null) {
                                            ownLocation = LocationPin(
                                                backend.deviceProfileName()?.takeIf { it.isNotBlank() } ?: "Мой телефон",
                                                location.latitude,
                                                location.longitude,
                                                (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                                                    .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                                                    .takeIf { it >= 0 },
                                                java.time.Instant.ofEpochMilli(location.time).toString()
                                            )
                                            locateMeRequest++
                                            mapStatus = null
                                        } else {
                                            mapStatus = "Не удалось определить местоположение. Проверьте GPS."
                                        }
                                    } catch (_: SecurityException) {
                                        mapStatus = "Нет разрешения на определение местоположения."
                                    } catch (_: Exception) {
                                        mapStatus = "Не удалось определить местоположение. Проверьте GPS."
                                    }
                                }
                            }
                        },
                        onMapTap = { point ->
                            if (selectingZonePoint) {
                                selectedZonePoint = point
                                showZoneDialog = true
                                mapStatus = null
                            }
                        }
                    )
                }
            if (hasMapDetails) Column(
                Modifier.weight(if (securityOnly) 1f else 0.22f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                (familyLocations + listOfNotNull(ownLocation)).filter { (it.battery ?: 100) <= 15 }.forEach { lowBattery ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(AppLocalization.text("Низкий заряд: ${lowBattery.displayName}"), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(AppLocalization.text("Осталось ${lowBattery.battery}% заряда"), color = MaterialTheme.colorScheme.onErrorContainer)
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
                            IconButton(onClick = { SosVoiceAlert.stop(context, alert.id) }) {
                                Icon(Icons.Default.VolumeOff, contentDescription = AppLocalization.text("Отключить звук SOS"), tint = Color(0xFF8A2D20))
                            }
                            IconButton(onClick = {
                                SosVoiceAlert.stop(context, alert.id)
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
            }
                if (mapAttachmentUri != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AttachFile, contentDescription = null)
                        Text(mapAttachmentName ?: AppLocalization.text("Файл"), modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        IconButton(onClick = { mapAttachmentUri = null; mapAttachmentName = null }) {
                            Icon(Icons.Default.Close, contentDescription = AppLocalization.text("Убрать вложение"))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = !mapRecipientLoading && !mapMessageSending,
                        onClick = {
                            scope.launch {
                                mapRecipientLoading = true
                                runCatching { backend.loadFamilyMembers() }
                                    .onSuccess { mapRecipientMembers = it; showMapRecipientPicker = true }
                                    .onFailure { mapStatus = it.message ?: "Не удалось загрузить участников семьи" }
                                mapRecipientLoading = false
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(selectedMapMember?.displayName ?: AppLocalization.text(if (mapRecipientLoading) "Загрузка…" else "Выберите"),
                            maxLines = 1)
                    }
                    IconButton(
                        enabled = selectedMapMember?.profileId != null && !mapMessageSending,
                        onClick = { mapAttachmentPicker.launch(arrayOf("*/*")) }
                    ) { Icon(Icons.Default.AttachFile, contentDescription = AppLocalization.text("Прикрепить файл")) }
                    OutlinedTextField(value = mapMessageDraft, onValueChange = { mapMessageDraft = it.take(1000) },
                        modifier = Modifier.weight(2f), placeholder = { Text(AppLocalization.text("Сообщение")) },
                        enabled = selectedMapMember != null && !mapMessageSending, singleLine = true)
                    IconButton(
                        enabled = selectedMapMember?.profileId != null &&
                            (mapMessageDraft.isNotBlank() || mapAttachmentUri != null) && !mapMessageSending,
                        onClick = {
                            val recipient = selectedMapMember ?: return@IconButton
                            val recipientId = recipient.profileId ?: return@IconButton
                            val body = mapMessageDraft.trim()
                            val attachment = mapAttachmentUri
                            val recipientHasLocation = familyLocations.any { it.profileId == recipientId }
                            mapMessageSending = true
                            scope.launch {
                                runCatching {
                                    val conversation = backend.createDirectConversation(recipientId)
                                    if (body.isNotBlank()) backend.sendMessage(conversation, body)
                                    if (attachment != null) backend.uploadChatAttachment(conversation, attachment)
                                    val origin = ownLocation ?: runCatching {
                                        val ownId = backend.deviceProfileId()
                                        val rows = backend.loadFamilyLocations()
                                        (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                                            .firstOrNull { it.optString("profile_id") == ownId }
                                            ?.let { row -> LocationPin(
                                                row.optString("display_name", "Мой телефон"),
                                                row.optDouble("latitude"), row.optDouble("longitude"),
                                                if (row.isNull("battery_percent")) null else row.optInt("battery_percent"),
                                                row.optString("recorded_at"), ownId
                                            ) }
                                    }.getOrNull()
                                    if (origin != null && recipientHasLocation) {
                                        val sentAt = System.currentTimeMillis()
                                        val flightId = runCatching {
                                            backend.addDoveFlight(
                                                conversation, recipientId,
                                                origin.latitude, origin.longitude,
                                                recipient.latitude, recipient.longitude
                                            )
                                        }.getOrElse {
                                            mapStatus = "Сообщение отправлено, но полёт не синхронизирован: ${it.message ?: "нет связи"}"
                                            "local-map-$sentAt"
                                        }
                                        enqueueDoveFlight(DoveFlight(
                                            flightId, origin.latitude, origin.longitude,
                                            recipient.latitude, recipient.longitude,
                                            sender = backend.deviceProfileName().orEmpty(),
                                            recipient = recipient.displayName,
                                            sentAt = sentAt
                                        ))
                                    }
                                    mapMessageDraft = ""
                                    mapAttachmentUri = null
                                    mapAttachmentName = null
                                }.onFailure { mapStatus = it.message ?: "Не удалось отправить сообщение" }
                                mapMessageSending = false
                            }
                        }
                    ) {
                        if (mapMessageSending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Default.Send, AppLocalization.text("Отправить сообщение"))
                    }
                }
            }
        }
    }
    if (showMapRecipientPicker) {
        val recipientOptions = (0 until mapRecipientMembers.length()).mapNotNull { index ->
            mapRecipientMembers.optJSONObject(index)?.let { member ->
                val id = member.optString("profile_id").ifBlank { member.optString("user_id") }
                if (id.isBlank() || id == backend.deviceProfileId()) null
                else id to (member.optString("display_name").ifBlank { "Участник" })
            }
        }
        AlertDialog(
            onDismissRequest = { showMapRecipientPicker = false },
            title = { Text(AppLocalization.text("Выберите участника")) },
            text = {
                if (recipientOptions.isEmpty()) {
                    Text(AppLocalization.text("В семье пока нет других участников."))
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        recipientOptions.forEach { (profileId, displayName) ->
                            val location = familyLocations.firstOrNull { it.profileId == profileId }
                            TextButton(
                                onClick = {
                                    selectedMapMember = location ?: LocationPin(displayName, 0.0, 0.0, null, null, profileId)
                                    showMapRecipientPicker = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(displayName, modifier = Modifier.weight(1f))
                                if (location == null) Text(AppLocalization.text("Без геопозиции"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMapRecipientPicker = false }) { Text(AppLocalization.text("Закрыть")) }
            }
        )
    }
    if (showMapMemberDetails) selectedMapMember?.let { member ->
        AlertDialog(
            onDismissRequest = { showMapMemberDetails = false },
            title = { Text(AppLocalization.text(member.displayName)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(AppLocalization.text(member.battery?.let { "Заряд батареи: $it%" } ?: "Заряд батареи: нет данных"))
                    val seenAt = member.lastSeenAt ?: member.recordedAt
                    Text(AppLocalization.text(seenAt?.let { "Последний заход: ${formatChatTimestamp(it)}" } ?: "Время последнего захода: нет данных"))
                }
            },
            confirmButton = {
                TextButton(onClick = { showMapMemberDetails = false }) { Text(AppLocalization.text("Закрыть")) }
            }
        )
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

private fun latestLocationTimestamp(row: JSONObject): String? {
    val latest = maxOf(
        parseServerTime(row.optString("recorded_at")) ?: 0L,
        parseServerTime(row.optString("updated_at")) ?: 0L,
        parseServerTime(row.optString("last_seen_at")) ?: 0L
    )
    return latest.takeIf { it > 0L }?.let { java.time.Instant.ofEpochMilli(it).toString() }
}

private fun isLocationStale(recordedAt: String?, maxAgeMinutes: Long = 15): Boolean {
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
        PersonalAgentHomeBanner(Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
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
            }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = FamilyDesign.Ral5003, contentColor = Color.White)
            ) { Text(AppLocalization.text(if (busy) "Создаём код…" else "Создать код нового участника")) }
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
                            val locationTimestamp = location?.optString("recorded_at")
                                ?.takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                            val presenceTimestamp = member.optString("last_seen_at")
                                .takeIf { it.isNotBlank() && it != "null" }
                                ?: location?.optString("last_seen_at")?.takeIf { it.isNotBlank() && it != "null" }
                                ?: locationTimestamp
                            val locationStatus = when {
                                location == null -> "Последнее местоположение: нет данных"
                                locationTimestamp.isBlank() -> "Последнее местоположение: время неизвестно"
                                else -> "Последнее местоположение: ${formatChatTimestamp(locationTimestamp)}"
                            }
                            val memberOnline = presenceTimestamp.isNotBlank() && !isLocationStale(presenceTimestamp)
                            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { selectedMemberId = profileId }) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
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
                                        Text(AppLocalization.text(
                                            if (presenceTimestamp.isNotBlank()) "Дата и время последнего получения: ${formatChatTimestamp(presenceTimestamp)}"
                                            else "Дата и время последнего получения: нет данных"
                                        ), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.labelSmall)
                                        Text(location?.let { AppLocalization.text("Широта: %.5f").format(it.optDouble("latitude")) }
                                            ?: AppLocalization.text("Широта: нет данных"),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.labelSmall)
                                        Text(location?.let { AppLocalization.text("Долгота: %.5f").format(it.optDouble("longitude")) }
                                            ?: AppLocalization.text("Долгота: нет данных"),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.labelSmall)
                                        Text(AppLocalization.text(
                                            location?.let {
                                                if (it.isNull("battery_percent")) "Заряд батареи: нет данных"
                                                else "Заряд батареи: ${it.optInt("battery_percent")}%"
                                            } ?: "Заряд батареи: нет данных"
                                        ), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.labelSmall)
                                    }
                                }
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
            val lastSeenTimestamp = member.optString("last_seen_at")
                .takeIf { it.isNotBlank() && it != "null" }
                ?: location?.optString("last_seen_at")?.takeIf { it.isNotBlank() && it != "null" }
                ?: location?.optString("recorded_at")?.takeIf { it.isNotBlank() && it != "null" }
            val locationTimestamp = location?.optString("recorded_at")
                ?.takeIf { it.isNotBlank() && it != "null" }
            val memberOnline = lastSeenTimestamp?.let { !isLocationStale(it) } ?: false
            AlertDialog(
                onDismissRequest = { if (!openingMemberChat) selectedMemberId = null },
                title = { Text(AppLocalization.text("Карточка участника")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(member.optString("display_name", "Участник"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                        Text(AppLocalization.text(if (memberOnline) "В сети" else "Не в сети"),
                            color = if (memberOnline) FamilyDesign.Success else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(AppLocalization.text("Последнее местоположение"))
                        Text(locationTimestamp?.let { formatChatTimestamp(it) } ?: AppLocalization.text("Нет данных"))
                        Text(AppLocalization.text("Дата и время последнего получения"))
                        Text(lastSeenTimestamp?.let { formatChatTimestamp(it) } ?: AppLocalization.text("Нет данных"))
                        Text(location?.let { AppLocalization.text("Широта: %.5f").format(it.optDouble("latitude")) }
                            ?: AppLocalization.text("Широта: нет данных"))
                        Text(location?.let { AppLocalization.text("Долгота: %.5f").format(it.optDouble("longitude")) }
                            ?: AppLocalization.text("Долгота: нет данных"))
                        Text(AppLocalization.text(
                            location?.let {
                                if (it.isNull("battery_percent")) "Заряд батареи: нет данных"
                                else "Заряд батареи: ${it.optInt("battery_percent")}%"
                            } ?: "Заряд батареи: нет данных"
                        ))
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
private fun ChatScreen(modifier: Modifier, backend: FamilyBackend, languageCode: String, familyId: String?, initialConversationId: String?, onConversationIdChange: (String) -> Unit, error: String?, onError: (String) -> Unit, onMessageSent: (String) -> Unit) {
    var conversationId by remember { mutableStateOf(initialConversationId) }
    var familyConversationId by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf(listOf<ChatLine>()) }
    var zoneNotifications by remember { mutableStateOf(emptyList<FamilyNotification>()) }
    var pendingChatMessages by remember { mutableStateOf(emptyList<PendingChatMessageEntity>()) }
    var draft by remember { mutableStateOf("") }
    var showClearDialog by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var flyingMessageIds by remember { mutableStateOf(emptySet<String>()) }
    var observedOutgoingMessageIds by remember { mutableStateOf(emptySet<String>()) }
    var initialMessagesLoaded by remember { mutableStateOf(false) }
    var realtimeRevision by remember { mutableIntStateOf(0) }
    var showFamilyMemberPicker by remember { mutableStateOf(false) }
    var familyMembersForChat by remember { mutableStateOf(JSONArray()) }
    var openingSelectedMember by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val familyPreferences = remember { context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE) }
    var autoTranslate by remember { mutableStateOf(familyPreferences.getBoolean("auto_translate_chat", true)) }
    var translatedMessages by remember { mutableStateOf(emptyMap<String, String>()) }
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
                                row.optString("client_message_id").takeIf { it.isNotBlank() && it != "null" },
                                    deliveryStatus = row.optString("delivery_status").takeIf { it.isNotBlank() && it != "null" },
                                    recipientCount = row.optInt("recipient_count"),
                                    deliveredCount = row.optInt("delivered_count"),
                                    readCount = row.optInt("read_count")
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
                    localDao.replaceChatMessages(id, loadedMessages.map { it.toStoredMessage(id) })
                    initialMessagesLoaded = true
                    messages = localDao.chatMessages(id).map { it.toChatLine() }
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
    LaunchedEffect(conversationId) {
        translatedMessages = emptyMap()
    }
    LaunchedEffect(messages, autoTranslate, languageCode, conversationId) {
        if (!autoTranslate || conversationId == null) return@LaunchedEffect
        val incoming = messages.filter {
            !it.isSystem &&
                it.senderProfileId != null &&
                it.senderProfileId != ownProfileId &&
                it.body.isNotBlank() &&
                it.id !in translatedMessages
        }.takeLast(20)
        if (incoming.isEmpty()) return@LaunchedEffect

        runCatching {
            val chunks = incoming.flatMap { message ->
                message.body.chunked(500).map { chunk -> message.id to chunk }
            }
            val translatedParts = linkedMapOf<String, MutableList<String>>()
            for (batch in chunks.chunked(20)) {
                val translated = backend.translateChatMessages(batch.map { it.second }, languageCode)
                require(translated.size == batch.size) { "Gemini вернул неполный пакет перевода." }
                batch.forEachIndexed { index, chunk ->
                    translatedParts.getOrPut(chunk.first) { mutableListOf() }.add(translated[index])
                }
            }
            val updates = incoming.associate { message ->
                message.id to translatedParts[message.id].orEmpty().joinToString("")
            }
            translatedMessages = translatedMessages + updates
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(conversationId, lifecycleOwner) {
        val id = conversationId ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val realtime = FamilyChatRealtime(backend, id) { realtimeRevision++ }
            realtime.connect()
            try {
                awaitCancellation()
            } finally {
                realtime.close()
            }
        }
    }
    LaunchedEffect(conversationId) {
        val id = conversationId ?: return@LaunchedEffect
        initialMessagesLoaded = false
        observedOutgoingMessageIds = emptySet()
        messages = localDao.chatMessages(id).map { it.toChatLine() }
        pendingChatMessages = localDao.pendingChatMessages(id)
        if (pendingChatMessages.isNotEmpty()) schedulePendingChatMessageDelivery(context)
    }
    LaunchedEffect(conversationId, lifecycleOwner, realtimeRevision) {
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
                    zoneNotifications = if (id == familyConversationId) runCatching {
                        val notifications = backend.loadFamilyNotifications()
                        (0 until notifications.length()).mapNotNull { index ->
                            notifications.optJSONObject(index)?.let { row ->
                                val notificationId = row.optString("id")
                                val text = row.optString("message").substringBefore(". Координаты:").trim()
                                if (notificationId.isBlank() || text.isBlank()) null
                                else FamilyNotification(notificationId, text, row.optString("occurred_at").ifBlank {
                                    row.optString("created_at").ifBlank { java.time.Instant.now().toString() }
                                })
                            }
                        }
                    }.getOrDefault(zoneNotifications) else emptyList()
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
                                row.optString("client_message_id").takeIf { it.isNotBlank() && it != "null" },
                                    deliveryStatus = row.optString("delivery_status").takeIf { it.isNotBlank() && it != "null" },
                                    recipientCount = row.optInt("recipient_count"),
                                    deliveredCount = row.optInt("delivered_count"),
                                    readCount = row.optInt("read_count")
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
                    localDao.replaceChatMessages(id, loadedMessages.map { it.toStoredMessage(id) })
                    initialMessagesLoaded = true
                    messages = localDao.chatMessages(id).map { it.toChatLine() }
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
                            val attachmentsRemoved = backend.clearConversation(id)
                            localDao.clearPendingChatMessages(id)
                            localDao.clearChatMessages(id)
                            pendingChatMessages = emptyList()
                            messages = emptyList()
                            if (!attachmentsRemoved) {
                                onError("Переписка удалена, но часть вложений не удалось удалить из хранилища.")
                            }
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
                "Чат",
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = {
                    autoTranslate = !autoTranslate
                    familyPreferences.edit().putBoolean("auto_translate_chat", autoTranslate).apply()
                }
            ) { Text(AppLocalization.text(if (autoTranslate) "Автоперевод: включён" else "Автоперевод: выключен")) }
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
        val displayMessages = (messages + pendingChatMessages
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
            } + zoneNotifications.map { notification ->
                ChatLine(
                    id = notification.id,
                    senderName = "",
                    body = notification.message,
                    attachmentPath = null,
                    attachmentName = null,
                    attachmentMime = null,
                    createdAt = notification.createdAt,
                    isSystem = true
                )
            }).sortedBy { it.createdAt }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(displayMessages, key = { it.clientMessageId ?: it.id }) { message ->
                val isMine = message.senderProfileId != null && message.senderProfileId == ownProfileId
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (message.isSystem) Alignment.CenterHorizontally else if (isMine) Alignment.End else Alignment.Start
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (message.isSystem) Arrangement.Center else if (isMine) Arrangement.End else Arrangement.Start
                    ) {
                    Card(
                        Modifier.widthIn(max = 320.dp).padding(vertical = 4.dp),
                        shape = RoundedCornerShape(FamilyDesign.CardRadiusDp.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = when {
                                message.isSystem -> MaterialTheme.colorScheme.tertiaryContainer
                                isMine -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        )
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            if (!message.isSystem) {
                                Surface(color = FamilyDesign.Ral5003, shape = RoundedCornerShape(6.dp)) {
                                    Text(message.senderName,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold))
                                }
                                Text(formatChatTimestamp(message.createdAt), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold))
                            }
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
                                    Text(message.attachmentName, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Text(
                                    message.body,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp),
                                    color = when {
                                        message.isSystem -> MaterialTheme.colorScheme.onTertiaryContainer
                                        isMine -> MaterialTheme.colorScheme.onPrimaryContainer
                                        else -> MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                translatedMessages[message.id]
                                    ?.takeIf { it.isNotBlank() && it != message.body }
                                    ?.let { translated ->
                                        Text(
                                            AppLocalization.text("Перевод"),
                                            color = MaterialTheme.colorScheme.secondary,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                        )
                                        Text(
                                            translated,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 18.sp, lineHeight = 25.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                            }
                        }
                    }
                    }
                    if (isMine) {
                        val flightId = message.clientMessageId ?: message.id
                        DoveFlightReceipt(
                            isDelivered = message.deliveryStatus == "delivered" || message.deliveryStatus == "read",
                            isRead = message.deliveryStatus == "read",
                            shouldFly = flightId in flyingMessageIds,
                            isFailed = message.isFailed,
                            onFlightFinished = {
                                flyingMessageIds = flyingMessageIds - flightId
                            }
                        )
                    }
                    if (!message.isSending) {
                        IconButton(enabled = !clearing, onClick = {
                            scope.launch {
                                runCatching {
                                    if (message.isSystem) backend.dismissFamilyNotification(message.id)
                                    else backend.dismissMessage(message.id)
                                }.onSuccess {
                                    if (message.isSystem) {
                                        zoneNotifications = zoneNotifications.filterNot { it.id == message.id }
                                    } else {
                                        localDao.deleteChatMessage(message.id)
                                        messages = messages.filterNot { it.id == message.id }
                                    }
                                }.onFailure { onError(it.message ?: "Не удалось удалить сообщение") }
                            }
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = AppLocalization.text(
                                if (message.isSystem) "Скрыть уведомление" else "Скрыть сообщение у меня"))
                        }
                    }
                }
            }
        }
        var emojiMenuExpanded by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            IconButton(enabled = conversationId != null && !uploading && !clearing,
                onClick = { emojiMenuExpanded = true }) {
                Icon(Icons.Default.EmojiEmotions, contentDescription = AppLocalization.text("Эмодзи"))
            }
            DropdownMenu(expanded = emojiMenuExpanded, onDismissRequest = { emojiMenuExpanded = false }) {
                listOf("😀","😃","😄","😁","😆","😂","🤣","😊","😍","🥰","😘","😎","🤔","😢","😭","😡","🙏","👏","👍","👎","❤️","💙","💚","🎉","🎂","🏠","🚗","🕊").forEach { emoji ->
                    DropdownMenuItem(text = { Text(emoji) }, onClick = {
                        draft += emoji
                        emojiMenuExpanded = false
                    })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = conversationId != null && !uploading && !clearing, onClick = { attachmentPicker.launch("*/*") }) {
                Icon(Icons.Default.AttachFile, contentDescription = AppLocalization.text("Прикрепить файл"))
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp),
                modifier = Modifier.weight(1f),
                placeholder = { Text(AppLocalization.text(if (clearing) "Очистка чата…" else if (uploading) "Отправка файла…" else "Сообщение"), fontSize = 20.sp, fontWeight = FontWeight.Bold) },
                enabled = conversationId != null && !uploading && !clearing,
                minLines = 2,
                maxLines = 4,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = FamilyDesign.Ral5003,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                    disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                    disabledBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedPlaceholderColor = Color.White.copy(alpha = 0.72f),
                    unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
            IconButton(enabled = InputValidation.isMessageValid(draft) && conversationId != null && !uploading && !clearing, onClick = {
                val text = draft.trim()
                draft = ""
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
                    var keepFailedMessage = false
                    runCatching {
                        backend.sendMessage(id, text, pendingId)
                        observedOutgoingMessageIds = observedOutgoingMessageIds + pendingId
                        onMessageSent(id)
                        val rows = backend.getMessages(id)
                        val loadedMessages = (0 until rows.length()).mapNotNull { index ->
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
                                    row.optString("client_message_id").takeIf { it.isNotBlank() && it != "null" },
                                    deliveryStatus = row.optString("delivery_status").takeIf { it.isNotBlank() && it != "null" },
                                    recipientCount = row.optInt("recipient_count"),
                                    deliveredCount = row.optInt("delivered_count"),
                                    readCount = row.optInt("read_count")
                                )
                            }
                        }
                        localDao.replaceChatMessages(id, loadedMessages.map { it.toStoredMessage(id) })
                        messages = localDao.chatMessages(id).map { it.toChatLine() }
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
                            keepFailedMessage = true
                            messages = messages.map { message ->
                                if (message.id == pendingId) message.copy(isSending = false, isFailed = true)
                                else message
                            }
                            flyingMessageIds = flyingMessageIds - pendingId
                            onError(sendError.message ?: "Не удалось отправить сообщение")
                        }
                    }
                    if (!keepFailedMessage) {
                        messages = messages.filterNot { it.id == pendingId }
                    }
                }
            }) { Icon(Icons.Default.Send, "Отправить") }
        }
        if (uploading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        if (error != null) Text(AppLocalization.text(error), color = MaterialTheme.colorScheme.error)
    }
}


@Composable
private fun MoreScreen(
    modifier: Modifier, backend: FamilyBackend, familyId: String?, darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit, notificationsGranted: Boolean,
    requestNotifications: () -> Unit, onSelectConversation: (String) -> Unit,
    onOpenChats: () -> Unit, onAddSafeZone: () -> Unit,
    languageCode: String, onLanguageChange: (String) -> Unit, onSignOut: () -> Unit,
    pushWarning: String?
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
    var avatarKey by remember { mutableStateOf(backend.deviceProfileAvatar()) }
    var avatarSaving by remember { mutableStateOf(false) }
    var avatarStatus by remember { mutableStateOf<String?>(null) }
    var batteryExempt by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    var appUpdateBusy by remember { mutableStateOf(false) }
    var appUpdateStatus by remember { mutableStateOf<String?>(null) }
    var keyboardSize by remember {
        mutableIntStateOf(familyPreferences.getInt("keyboard_size", 2).coerceIn(1, 3))
    }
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
        if (!pushWarning.isNullOrBlank()) {
            Card(Modifier.fillMaxWidth().padding(top = 12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(AppLocalization.text("Состояние уведомлений"), fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer)
                    Text(AppLocalization.text(pushWarning), color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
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
            listOf("person", "woman", "man", "child", "family", "star", "heart", "sun").forEach { option ->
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
        Text(AppLocalization.text("Крупная клавиатура"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            AppLocalization.text("Включите клавиатуру «Моя семья» в настройках Android. Доступны русский, украинский и английский языки. Переключение — кнопкой RU / UK / EN. Символы крупные и жирные."),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        Text("Размер символов клавиатуры", style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..3).forEach { size ->
                if (keyboardSize == size) {
                    Button(
                        onClick = {
                            keyboardSize = size
                            familyPreferences.edit().putInt("keyboard_size", size).apply()
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("$size") }
                } else {
                    OutlinedButton(
                        onClick = {
                            keyboardSize = size
                            familyPreferences.edit().putInt("keyboard_size", size).apply()
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("$size") }
                }
            }
        }
        Text("1 — обычный, 2 — крупный, 3 — очень крупный и жирный",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
        OutlinedButton(
            onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(AppLocalization.text("Подключить клавиатуру")) }
        OutlinedButton(
            onClick = {
                context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showInputMethodPicker()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(AppLocalization.text("Выбрать клавиатуру")) }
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
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = FamilyDesign.Ral5003, contentColor = Color.White)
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
    var voiceReplies by remember { mutableStateOf(false) }
    var attachment by remember { mutableStateOf<GeminiAttachment?>(null) }
    var attachmentError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { backend.isGeminiConfigured() }
            .onSuccess { geminiConfigured = it }
            .onFailure { keyError = it.message ?: "Не удалось проверить настройки Gemini." }
        checkingGemini = false
    }

    var speechListening by remember { mutableStateOf(false) }
    var voiceError by remember { mutableStateOf<String?>(null) }
    val submitGeminiPrompt: (String, GeminiAttachment?) -> Unit = { rawPrompt, file ->
        val prompt = rawPrompt.trim().ifBlank { "Проанализируй прикреплённый файл." }
        if (!geminiConfigured || busy) {
            voiceError = AppLocalization.text("Gemini сейчас недоступен.")
        } else {
            val history = messages.takeLast(12).map {
                (if (it.fromAssistant) "model" else "user") to it.text
            }
            draft = ""
            attachment = null
            messages = messages + GeminiLine(
                if (file == null) prompt else "$prompt\n[Вложение: ${file.name}]",
                false
            )
            busy = true
            voiceError = null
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
        }
    }
    val currentGeminiSubmit by rememberUpdatedState(submitGeminiPrompt)
    val currentGeminiAttachment by rememberUpdatedState(attachment)
    val speechRecognizer = remember(context) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context) else null
    }
    val recognitionIntent = remember(languageCode) {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageCode)
            putExtra(RecognizerIntent.EXTRA_PROMPT, AppLocalization.text("Говорите"))
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
    }
    DisposableEffect(speechRecognizer) {
        val recognizer = speechRecognizer
        if (recognizer != null) {
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { speechListening = true; voiceError = null }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) {
                    speechListening = false
                    voiceError = AppLocalization.text(
                        if (error == SpeechRecognizer.ERROR_NO_MATCH) "Не удалось распознать речь. Повторите."
                        else if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) "Не удалось услышать речь."
                        else "Ошибка голосового ввода. Попробуйте ещё раз."
                    )
                }
                override fun onResults(results: Bundle?) {
                    speechListening = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim()
                    if (!spoken.isNullOrBlank()) currentGeminiSubmit(spoken, currentGeminiAttachment)
                    else voiceError = AppLocalization.text("Не удалось распознать речь. Повторите.")
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim()
                    if (!partial.isNullOrBlank()) draft = partial.take(4000)
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
        onDispose {
            recognizer?.cancel()
            recognizer?.destroy()
        }
    }
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && speechRecognizer != null) {
            speechListening = true
            runCatching { speechRecognizer.startListening(recognitionIntent) }
                .onFailure { speechListening = false; voiceError = AppLocalization.text("Не удалось запустить распознавание речи.") }
        } else {
            voiceError = AppLocalization.text("Разрешите доступ к микрофону для голосового ввода.")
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

        if (!geminiConfigured) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        AppLocalization.text(
                            if (checkingGemini) "Проверяем подключение к Gemini."
                            else "Для запуска помощника подключите ключ Gemini. Он будет храниться в защищённом хранилище семьи."
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!keyError.isNullOrBlank()) Text(
                        AppLocalization.text(keyError.orEmpty()),
                        color = MaterialTheme.colorScheme.error
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(enabled = !checkingGemini, onClick = { keyDialog = true }) {
                            Text(AppLocalization.text("Настроить Gemini"))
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
        if (!voiceError.isNullOrBlank()) {
            Text(AppLocalization.text(voiceError.orEmpty()), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }

        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(enabled = !busy, onClick = {
                attachmentLauncher.launch("*/*")
            }) { Icon(Icons.Default.AttachFile, contentDescription = AppLocalization.text("Прикрепить файл")) }
            IconButton(enabled = !busy && !speechListening, onClick = {
                if (!SpeechRecognizer.isRecognitionAvailable(context) || speechRecognizer == null) {
                    voiceError = AppLocalization.text("Голосовой ввод недоступен на этом телефоне.")
                } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    speechListening = true
                    runCatching { speechRecognizer.startListening(recognitionIntent) }
                        .onFailure { speechListening = false; voiceError = AppLocalization.text("Не удалось запустить распознавание речи.") }
                }
            }) {
                Icon(if (speechListening) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = AppLocalization.text(if (speechListening) "Идёт запись речи" else "Голосовой ввод для Gemini"))
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(4000) },
                modifier = Modifier.weight(1f),
                enabled = geminiConfigured && !busy,
                placeholder = { Text(AppLocalization.text("Задайте вопрос…")) },
                maxLines = 4
            )
            IconButton(enabled = geminiConfigured && !busy && (draft.isNotBlank() || attachment != null), onClick = {
                submitGeminiPrompt(draft, attachment)
            }) { Icon(Icons.Default.Send, contentDescription = AppLocalization.text("Отправить")) }
        }
        Text(
            AppLocalization.text("Не отправляйте помощнику пароли и коды входа. Геопозиция и переписка не передаются автоматически."),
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
                    Text(AppLocalization.text("Ключ сохранится в защищённом хранилище семьи и не останется на телефоне."))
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
                        runCatching { backend.configureGeminiKey(keyDraft) }
                            .onSuccess {
                                geminiConfigured = true
                                keyDialog = false
                                keyDraft = ""
                                keyError = null
                            }
                            .onFailure { keyError = it.message ?: "Не удалось сохранить ключ Gemini." }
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

private fun createDoveMarkerBitmap(
    context: Context,
    bearingDegrees: Float,
    wingAngleDegrees: Float
): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (32f * density).toInt().coerceAtLeast(32)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val scale = size / 48f
    canvas.save()
    canvas.scale(scale, scale)

    // The body stays steady; only the head and beak turn toward the recipient.
    val body = Path().apply {
        moveTo(7f, 29f)
        cubicTo(12f, 34f, 25f, 34f, 33f, 25f)
        cubicTo(36f, 22f, 36f, 19f, 32f, 18f)
        cubicTo(29f, 18f, 27f, 19f, 25f, 21f)
        cubicTo(20f, 18f, 13f, 22f, 7f, 29f)
        close()
    }
    val wing = Path().apply {
        moveTo(22f, 23f)
        cubicTo(17f, 13f, 10f, 8f, 5f, 12f)
        cubicTo(8f, 19f, 14f, 25f, 23f, 28f)
        close()
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(242, 246, 250)
        style = Paint.Style.FILL
    }
    val wingFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(202, 214, 226)
        style = Paint.Style.FILL
    }
    val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(76, 91, 108)
        style = Paint.Style.STROKE
        strokeWidth = 1.1f
    }

    canvas.drawPath(body, fill)
    canvas.drawPath(body, outline)
    canvas.save()
    canvas.rotate(wingAngleDegrees, 22f, 24f)
    canvas.drawPath(wing, wingFill)
    canvas.drawPath(wing, outline)
    canvas.restore()

    canvas.save()
    canvas.rotate(calculateDoveHeadTurnDegrees(bearingDegrees), 32f, 19f)
    canvas.drawCircle(35f, 15.5f, 4.4f, fill)
    canvas.drawCircle(35f, 15.5f, 4.4f, outline)
    val beak = Path().apply {
        moveTo(38f, 15f)
        lineTo(46f, 13f)
        lineTo(39f, 19f)
        close()
    }
    canvas.drawPath(beak, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(224, 166, 72)
        style = Paint.Style.FILL
    })
    canvas.drawCircle(36.2f, 14.8f, 0.75f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(35, 45, 56)
        style = Paint.Style.FILL
    })
    canvas.restore()

    canvas.restore()
    return bitmap
}

@Composable
private fun MapLibreMap(
    modifier: Modifier = Modifier,
    locations: List<LocationPin> = emptyList(),
    zones: List<SafeZoneEntity> = emptyList(),
    routes: List<FamilyRoutePin> = emptyList(),
    activeFlight: DoveFlight? = null,
    is3D: Boolean = false,
    locateMeRequest: Int = 0,
    onToggle3D: () -> Unit = {},
    onMemberTap: (LocationPin) -> Unit = {},
    onLocateMe: () -> Unit = {},
    onMapTap: (LatLng) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val currentOnMapTap by rememberUpdatedState(onMapTap)
    val currentOnMemberTap by rememberUpdatedState(onMemberTap)
    val mapView = remember { mutableStateOf<MapView?>(null) }
    val nativeMap = remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    // Keep base map annotations separate so refreshing family data never erases flying doves.
    val baseMarkers = remember { mutableListOf<org.maplibre.android.annotations.Marker>() }
    val basePolylines = remember { mutableListOf<org.maplibre.android.annotations.Polyline>() }
    val basePolygons = remember { mutableListOf<org.maplibre.android.annotations.Polygon>() }
    val markerPins = remember { mutableMapOf<org.maplibre.android.annotations.Marker, LocationPin>() }
    LaunchedEffect(activeFlight?.id, nativeMap.value) {
        val flight = activeFlight ?: return@LaunchedEffect
        val map = nativeMap.value ?: return@LaunchedEffect
        val initialBearing = calculateDoveBearingDegrees(
            flight.fromLatitude, flight.fromLongitude, flight.toLatitude, flight.toLongitude
        )
        val marker = map.addMarker(
            MarkerOptions()
                .position(LatLng(flight.fromLatitude, flight.fromLongitude))
                .icon(IconFactory.getInstance(context).fromBitmap(createDoveMarkerBitmap(context, initialBearing, 0f)))
                .title("Голубь доставляет сообщение")
        )
        try {
            val durationMs = 5200L
            val startedAt = System.currentTimeMillis()
            while (true) {
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                val progress = (elapsed.toDouble() / durationMs).coerceIn(0.0, 1.0)
                val eased = (1.0 - kotlin.math.cos(progress * Math.PI)) / 2.0
                val latitude = flight.fromLatitude + (flight.toLatitude - flight.fromLatitude) * eased
                val longitude = flight.fromLongitude + (flight.toLongitude - flight.fromLongitude) * eased
                val arc = kotlin.math.sin(Math.PI * progress) * 0.0018
                val target = LatLng(latitude + arc, longitude)
                val bearing = calculateDoveBearingDegrees(latitude + arc, longitude, flight.toLatitude, flight.toLongitude)
                val wingAngle = (kotlin.math.sin(progress * Math.PI * 8.0) * 14.0).toFloat()
                marker.position = target
                marker.icon = IconFactory.getInstance(context).fromBitmap(
                    createDoveMarkerBitmap(context, bearing, wingAngle)
                )
                if (progress >= 1.0) break
                delay(50)
            }
            delay(350)
        } finally {
            map.removeMarker(marker)
        }
    }
    LaunchedEffect(locations, zones, routes, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        baseMarkers.forEach(map::removeMarker)
        baseMarkers.clear()
        markerPins.clear()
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
            val marker = map.addMarker(
                MarkerOptions()
                    .position(LatLng(pin.latitude, pin.longitude))
                    // Keep a stable marker-to-profile association; names are not unique identifiers.
                    .icon(IconFactory.getInstance(context).fromBitmap(createLocationMarkerBitmap(context, pin.displayName)))
                    .title(pin.displayName)
                    .snippet(buildString {
                        append(pin.battery?.let { "Заряд: $it%" } ?: "Заряд: нет данных")
                        val seenAt = pin.lastSeenAt ?: pin.recordedAt
                        append(" · ")
                        append(seenAt?.let { "Последний заход: ${formatChatTimestamp(it)}" } ?: "Время последнего захода: нет данных")
                    })
            )
            baseMarkers += marker
            // Keep every visible family marker tappable, even if the server omitted its profile ID.
            markerPins[marker] = pin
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
    LaunchedEffect(locateMeRequest, nativeMap.value) {
        if (locateMeRequest <= 0) return@LaunchedEffect
        val own = locations.firstOrNull { it.profileId == null } ?: return@LaunchedEffect
        nativeMap.value?.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(own.latitude, own.longitude), 15.5)
        )
    }
    LaunchedEffect(is3D, nativeMap.value) {
        val map = nativeMap.value ?: return@LaunchedEffect
        map.style?.getLayer("building-3d")?.setProperties(
            PropertyFactory.visibility(if (is3D) "visible" else "none")
        )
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
                                PropertyFactory.fillExtrusionOpacity(0.88f),
                                PropertyFactory.visibility(if (is3D) "visible" else "none")
                            )
                        }
                        style.addLayer(buildings)
                    }
                    style.getLayer("building-3d")?.setProperties(
                        PropertyFactory.visibility(if (is3D) "visible" else "none")
                    )
                    nativeMap.value = map
                    map.uiSettings.isCompassEnabled = false
                    map.cameraPosition = CameraPosition.Builder().target(LatLng(46.4825, 30.7233))
                        .zoom(if (is3D) 16.5 else 12.0).bearing(0.0).tilt(if (is3D) 60.0 else 0.0).build()
                    map.addOnMapClickListener { point ->
                        currentOnMapTap(point)
                        true
                    }
                    map.setOnMarkerClickListener { marker ->
                        val pin = markerPins[marker]
                        if (pin != null) {
                            currentOnMemberTap(pin)
                            true
                        } else false
                    }
                }
            }
        } })
        Button(
            onClick = onToggle3D,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (is3D) FamilyDesign.Ral5003 else MaterialTheme.colorScheme.secondaryContainer,
                contentColor = if (is3D) Color.White else MaterialTheme.colorScheme.onSecondaryContainer
            )
        ) {
            Text(if (is3D) "2D" else "3D")
        }
        FilledIconButton(
            onClick = onLocateMe,
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface)
        ) {
            Icon(Icons.Default.MyLocation, contentDescription = AppLocalization.text("Моё местоположение"))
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
