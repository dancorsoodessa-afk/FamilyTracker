package ru.moyasemya.familytracker

import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.util.Locale

private enum class FamilyRouteMode(val title: String, val profile: String) {
    CAR("Автомобиль", "car"),
    FOOT("Пешком", "foot"),
    BIKE("Велосипед", "bike")
}

private data class FamilyRouteStep(val instruction: String, val distanceMeters: Double)
private data class FamilyRouteResult(
    val points: List<LatLng>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val steps: List<FamilyRouteStep>
)

private object FamilyRouteService {
    private fun getJson(url: String): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("User-Agent", "FamilyTracker/0.7.2 (Android)")
            setRequestProperty("Accept-Language", "ru")
        }
        try {
            if (connection.responseCode !in 200..299) error("Сервис маршрутов ответил: HTTP ${connection.responseCode}")
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun getArray(url: String): org.json.JSONArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("User-Agent", "FamilyTracker/0.7.2 (Android)")
            setRequestProperty("Accept-Language", "ru")
        }
        try {
            if (connection.responseCode !in 200..299) error("Поиск адреса ответил: HTTP ${connection.responseCode}")
            return org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    suspend fun calculate(from: String, to: String, mode: FamilyRouteMode): FamilyRouteResult =
        withContext(Dispatchers.IO) {
            val origin = geocode(from)
            // Nominatim's public service policy allows at most one request per second.
            Thread.sleep(1100)
            val destination = geocode(to)
            val coordinates = "${origin.first},${origin.second};${destination.first},${destination.second}"
            val url = "https://routing.openstreetmap.de/routed-${mode.profile}/route/v1/driving/$coordinates?overview=full&geometries=geojson&steps=true"
            val root = getJson(url)
            if (root.optString("code") != "Ok") error("Маршрут не найден. Проверьте адреса или выберите другой способ передвижения.")
            val route = root.optJSONArray("routes")?.optJSONObject(0) ?: error("Сервис не вернул маршрут")
            val geometry = route.optJSONObject("geometry")?.optJSONArray("coordinates") ?: error("Нет линии маршрута")
            val points = (0 until geometry.length()).mapNotNull { index ->
                geometry.optJSONArray(index)?.let { pair ->
                    if (pair.length() < 2) null else LatLng(pair.optDouble(1), pair.optDouble(0))
                }
            }
            val steps = mutableListOf<FamilyRouteStep>()
            val legs = route.optJSONArray("legs")
            if (legs != null) for (legIndex in 0 until legs.length()) {
                val leg = legs.optJSONObject(legIndex) ?: continue
                val rows = leg.optJSONArray("steps") ?: continue
                for (stepIndex in 0 until rows.length()) {
                    val step = rows.optJSONObject(stepIndex) ?: continue
                    val maneuver = step.optJSONObject("maneuver")
                    val type = maneuver?.optString("type").orEmpty()
                    val modifier = maneuver?.optString("modifier").orEmpty()
                    val street = step.optString("name").ifBlank { "дорога без названия" }
                    val action = when (type) {
                        "depart" -> "Начните движение"
                        "arrive" -> "Вы прибыли в пункт назначения"
                        "turn" -> "Поверните ${modifier.ifBlank { "по маршруту" }}"
                        "roundabout", "rotary" -> "На круговом движении продолжайте по маршруту"
                        "merge" -> "Перестройтесь"
                        "on ramp" -> "Выезжайте на съезд"
                        "off ramp" -> "Съезжайте с дороги"
                        "fork" -> "Выберите ответвление ${modifier}"
                        "end of road" -> "В конце дороги поверните ${modifier}"
                        else -> "Продолжайте движение"
                    }
                    steps += FamilyRouteStep("$action: $street", step.optDouble("distance"))
                }
            }
            if (points.size < 2) error("Маршрут получен без координат линии")
            FamilyRouteResult(points, route.optDouble("distance"), route.optDouble("duration"), steps)
        }

    private fun geocode(query: String): Pair<Double, Double> {
        val coordinateParts = query.trim().split(Regex("[,;\\s]+"))
        if (coordinateParts.size == 2) {
            val latitude = coordinateParts[0].toDoubleOrNull()
            val longitude = coordinateParts[1].toDoubleOrNull()
            if (latitude != null && longitude != null &&
                latitude in -90.0..90.0 && longitude in -180.0..180.0
            ) return longitude to latitude
        }
        require(query.trim().length >= 3) { "Введите полный адрес или название места" }
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val rows = getArray("https://nominatim.openstreetmap.org/search?q=$encoded&format=jsonv2&limit=1")
        val first = rows.optJSONObject(0) ?: error("Не удалось найти место: $query")
        val lat = first.optString("lat").toDoubleOrNull()
            ?: error("Не удалось определить широту: $query")
        val lon = first.optString("lon").toDoubleOrNull()
            ?: error("Не удалось определить долготу: $query")
        return lon to lat
    }
}

@Composable
fun RoutePlannerScreen(modifier: Modifier = Modifier, locationGranted: Boolean = false, backend: FamilyBackend, onConversationOpened: (String) -> Unit) {
    var origin by remember { mutableStateOf("") }
    var destination by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(FamilyRouteMode.CAR) }
    var result by remember { mutableStateOf<FamilyRouteResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var locationLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var familyMembers by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var selectedProfileId by remember { mutableStateOf("") }
    var memberMenuExpanded by remember { mutableStateOf(false) }
    var sendingRoute by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(backend) {
        runCatching {
            val rows = backend.loadFamilyMembers()
            val ownId = backend.deviceProfileId()
            familyMembers = (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val id = row.optString("profile_id")
                val name = row.optString("display_name").ifBlank { "Участник" }
                if (id.isBlank() || id == ownId) null else id to name
            }
            if (familyMembers.none { it.first == selectedProfileId }) {
                selectedProfileId = familyMembers.firstOrNull()?.first.orEmpty()
            }
        }.onFailure { error = it.message ?: "Не удалось загрузить участников семьи" }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val routeAvailableWidth = maxWidth
        val routeMapHeight = if (maxHeight < 600.dp) 150.dp else 230.dp
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
        Text("Мой маршрут", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = origin,
            onValueChange = { origin = it },
            label = { Text("Откуда") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedButton(
            enabled = locationGranted && !locationLoading && !loading,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                locationLoading = true
                val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (!hasPermission) {
                    error = "Разрешите доступ к геопозиции, чтобы начать маршрут от текущего места."
                    locationLoading = false
                } else {
                    LocationServices.getFusedLocationProviderClient(context)
                        .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token)
                        .addOnSuccessListener { location ->
                            if (location != null) {
                                origin = "${location.latitude}, ${location.longitude}"
                                error = null
                            } else {
                                error = "Не удалось получить текущую геопозицию. Проверьте GPS."
                            }
                            locationLoading = false
                        }
                        .addOnFailureListener {
                            error = it.message ?: "Не удалось получить геопозицию."
                            locationLoading = false
                        }
                }
            }
        ) { Text(if (locationLoading) "Определяем местоположение…" else "Начать от моего местоположения") }
        OutlinedTextField(
            value = destination,
            onValueChange = { destination = it },
            label = { Text("Куда") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Text("Способ передвижения", style = MaterialTheme.typography.titleSmall)
        if (routeAvailableWidth < 380.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FamilyRouteMode.entries.forEach { option ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = mode == option, onClick = { mode = option })
                        Text(option.title, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FamilyRouteMode.entries.forEach { option ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = mode == option, onClick = { mode = option })
                        Text(option.title, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Button(
            enabled = !loading && origin.isNotBlank() && destination.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                loading = true
                error = null
                result = null
                scope.launch {
                    runCatching { FamilyRouteService.calculate(origin, destination, mode) }
                        .onSuccess { result = it }
                        .onFailure { error = it.message ?: "Не удалось построить маршрут" }
                    loading = false
                }
            }
        ) { Text(if (loading) "Строим маршрут…" else "Построить маршрут") }
        if (loading) CircularProgressIndicator()
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        result?.let { route ->
            Text(
                "${formatRouteDistance(route.distanceMeters)} · ${formatRouteDuration(route.durationSeconds)}",
                style = MaterialTheme.typography.titleMedium
            )
            RouteMap(route.points, Modifier.fillMaxWidth().height(routeMapHeight))
            Text("Отправить маршрут участнику", style = MaterialTheme.typography.titleMedium)
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(
                    enabled = familyMembers.isNotEmpty() && !sendingRoute,
                    onClick = { memberMenuExpanded = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(familyMembers.firstOrNull { it.first == selectedProfileId }?.second ?: "Выберите участника")
                }
                DropdownMenu(expanded = memberMenuExpanded, onDismissRequest = { memberMenuExpanded = false }) {
                    familyMembers.forEach { member ->
                        DropdownMenuItem(text = { Text(member.second) }, onClick = {
                            selectedProfileId = member.first
                            memberMenuExpanded = false
                        })
                    }
                }
            }
            Button(
                enabled = selectedProfileId.isNotBlank() && !sendingRoute,
                onClick = {
                    val recipient = familyMembers.firstOrNull { it.first == selectedProfileId } ?: return@Button
                    sendingRoute = true
                    scope.launch {
                        runCatching {
                            val conversation = backend.createDirectConversation(recipient.first)
                            val body = buildString {
                                append("Маршрут для ${recipient.second}\n")
                                append("Откуда: ${origin.trim()}\n")
                                append("Куда: ${destination.trim()}\n")
                                append("Способ: ${mode.title}\n")
                                append("Расстояние: ${formatRouteDistance(route.distanceMeters)}\n")
                                append("Время в пути: ${formatRouteDuration(route.durationSeconds)}")
                            }
                            backend.sendMessage(conversation, body)
                            onConversationOpened(conversation)
                        }.onFailure { error = it.message ?: "Не удалось отправить маршрут" }
                        sendingRoute = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                if (sendingRoute) CircularProgressIndicator()
                else Text("Отправить маршрут")
            }
            Text("Пошаговый маршрут", style = MaterialTheme.typography.titleMedium)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                route.steps.forEach { step ->
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Column(Modifier.fillMaxWidth().padding(10.dp)) {
                            Text(step.instruction)
                            Text(formatRouteDistance(step.distanceMeters), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        Text(
            "Маршрут строится по данным OpenStreetMap. Нужен интернет; доступность публичного сервиса и точность дорог не гарантируются. Голосовых подсказок нет.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        }
    }
}

@Composable
private fun RouteMap(points: List<LatLng>, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var mapView by remember { mutableStateOf<MapView?>(null) }
    var nativeMap by remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    LaunchedEffect(points, nativeMap) {
        val map = nativeMap ?: return@LaunchedEffect
        map.clear()
        map.addPolyline(PolylineOptions().addAll(points).color(AndroidColor.rgb(36, 133, 208)).width(6f))
        map.addMarker(MarkerOptions().position(points.first()).title("Начало маршрута"))
        map.addMarker(MarkerOptions().position(points.last()).title("Конец маршрута"))
        val boundsBuilder = LatLngBounds.Builder()
        points.forEach { boundsBuilder.include(it) }
        val bounds = boundsBuilder.build()
        val padding = (32 * context.resources.displayMetrics.density).toInt()
        mapView?.post {
            runCatching { map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, padding)) }
                .onFailure {
                    val middle = points[points.size / 2]
                    map.cameraPosition = CameraPosition.Builder().target(middle).zoom(12.0).build()
                }
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            MapLibre.getInstance(ctx)
            MapView(ctx).apply {
                mapView = this
                onCreate(null)
                getMapAsync { map ->
                    map.setStyle("https://tiles.openfreemap.org/styles/liberty") {
                        nativeMap = map
                    }
                }
            }
        }
    )
    DisposableEffect(lifecycleOwner) {
        val view = mapView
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
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view?.onPause()
            view?.onStop()
            view?.onDestroy()
            mapView = null
            nativeMap = null
        }
    }
}

private fun formatRouteDistance(meters: Double): String =
    if (meters >= 1000.0) String.format(Locale.getDefault(), "%.1f км", meters / 1000.0)
    else "${meters.toInt()} м"

private fun formatRouteDuration(seconds: Double): String {
    val minutes = (seconds / 60.0).toInt()
    return if (minutes >= 60) "${minutes / 60} ч ${minutes % 60} мин" else "${minutes} мин"
}
